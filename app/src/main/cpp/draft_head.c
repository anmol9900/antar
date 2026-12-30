/* Port of TensorFold's requant_mtp_nvfp4.py (Apache 2.0): bf16 experts to NVFP4
 * (e2m1 values, an e4m3 scale per 16 values, one f32 scale per matrix), one expert in memory at a time. */
#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "native.h"

#define EXPERTS 256
#define HIDDEN 2048
#define INNER 512

static float fp8_lut[127], fp8_mids[126];
static const float fp4_mids[7] = {0.25f, 0.75f, 1.25f, 1.75f, 2.5f, 3.5f, 5.0f};

static void init_tables(void) {
    for (int code = 0; code < 127; code++) {
        int e = (code >> 3) & 15, m = code & 7;
        fp8_lut[code] = e == 0 ? (float)(m / 512.0) : (float)((1.0 + m / 8.0) * ldexp(1.0, e - 7));
    }
    for (int i = 0; i < 126; i++) fp8_mids[i] = 0.5f * (fp8_lut[i] + fp8_lut[i + 1]);
}

/* numpy.searchsorted(a, x, side="right") */
static int upper_bound(const float *a, int n, float x) {
    int lo = 0, hi = n;
    while (lo < hi) {
        int mid = (lo + hi) / 2;
        if (x < a[mid]) hi = mid; else lo = mid + 1;
    }
    return lo;
}

static inline float bf16(uint16_t v) {
    uint32_t u = (uint32_t)v << 16;
    float f;
    memcpy(&f, &u, 4);
    return f;
}

static float quantize(const uint16_t *src, int rows, int cols, uint8_t *w, uint8_t *sc) {
    size_t n = (size_t)rows * cols;
    float peak = 0;
    for (size_t i = 0; i < n; i++) {
        float v = fabsf(bf16(src[i]));
        if (v > peak) peak = v;
    }
    float gs = peak > 0 ? (float)((double)peak / (6.0 * 448.0)) : 1.0f;
    float six_gs = 6.0f * gs;
    for (size_t g = 0; g < n / 16; g++) {
        float v[16], bmax = 0;
        for (int i = 0; i < 16; i++) {
            v[i] = bf16(src[g * 16 + i]);
            if (fabsf(v[i]) > bmax) bmax = fabsf(v[i]);
        }
        int code = upper_bound(fp8_mids, 126, bmax / six_gs);
        sc[g] = (uint8_t)code;
        float denom = fp8_lut[code] * gs;
        float inv = denom > 0 ? 1.0f / denom : 0.0f;
        for (int i = 0; i < 16; i += 2) {
            uint8_t out = 0;
            for (int k = 0; k < 2; k++) {
                float s = v[i + k] * inv;
                uint8_t nib = (uint8_t)((s < 0 ? 8 : 0) | upper_bound(fp4_mids, 7, fabsf(s)));
                out |= (uint8_t)(nib << (4 * k));
            }
            w[g * 8 + i / 2] = out;
        }
    }
    return gs;
}

static int read_all(int fd, void *buf, size_t len, int64_t off) {
    size_t done = 0;
    while (done < len) {
        ssize_t r = pread64(fd, (char *)buf + done, len - done, off + (int64_t)done);
        if (r < 0 && errno == EINTR) continue;
        if (r < 0) return -errno;
        if (r == 0) return -EIO;
        done += (size_t)r;
    }
    return 0;
}

static int put(FILE *f, const void *buf, size_t len) {
    return fwrite(buf, 1, len, f) == len ? 0 : -(errno ? errno : EIO);
}

/* Python's json.dumps(separators=(",", ":")) of the same header, padded with spaces to 8 bytes. */
static char *make_header(const char *source, size_t *len) {
    static const char *names[3] = {"gate_proj", "up_proj", "down_proj"};
    size_t cap = 768 * 512 + 4096 + strlen(source), n = 0;
    char *h = malloc(cap);
    if (!h) return NULL;
    n += (size_t)snprintf(h, cap, "{\"__metadata__\":{\"format\":\"pt\",\"source_checkpoint\":\"%s\","
                                  "\"quant\":\"nvfp4_e2m1_g16_e4m3_f32\"}", source);
    long long off = 0;
    for (int e = 0; e < EXPERTS; e++) {
        for (int p = 0; p < 3; p++) {
            int rows = p == 2 ? HIDDEN : INNER, cols = p == 2 ? INNER : HIDDEN;
            long long w = (long long)rows * (cols / 2), s = (long long)rows * (cols / 16);
            char stem[80];
            snprintf(stem, sizeof stem, "mtp.layers.0.mlp.experts.%d.%s", e, names[p]);
            n += (size_t)snprintf(h + n, cap - n,
                ",\"%s.weight\":{\"dtype\":\"U8\",\"shape\":[%d,%d],\"data_offsets\":[%lld,%lld]}"
                ",\"%s.weight_scale\":{\"dtype\":\"F8_E4M3\",\"shape\":[%d,%d],\"data_offsets\":[%lld,%lld]}"
                ",\"%s.weight_scale_2\":{\"dtype\":\"F32\",\"shape\":[],\"data_offsets\":[%lld,%lld]}",
                stem, rows, cols / 2, off, off + w, stem, rows, cols / 16, off + w, off + w + s,
                stem, off + w + s, off + w + s + 4);
            off += w + s + 4;
        }
    }
    h[n++] = '}';
    while (n % 8) h[n++] = ' ';
    *len = n;
    return h;
}

int draft_head_build(const char *gate_up_path, int64_t gate_up_off, const char *down_path, int64_t down_off,
                     const char *source_name, const char *out_path, progress_fn fn, void *ctx) {
    init_tables();
    const size_t gu_bytes = (size_t)2 * INNER * HIDDEN * 2, dn_bytes = (size_t)HIDDEN * INNER * 2;
    char tmp[4096];
    if (snprintf(tmp, sizeof tmp, "%s.tmp", out_path) >= (int)sizeof tmp) return -ENAMETOOLONG;
    int rc = 0, gu = -1, dn = -1;
    FILE *out = NULL;
    size_t hlen = 0;
    char *header = make_header(source_name, &hlen);
    uint16_t *a = malloc(gu_bytes), *b = malloc(dn_bytes);
    uint8_t *w = malloc((size_t)INNER * HIDDEN / 2), *sc = malloc((size_t)INNER * HIDDEN / 16);
    if (!header || !a || !b || !w || !sc) { rc = -ENOMEM; goto done; }
    if ((gu = open(gate_up_path, O_RDONLY | O_CLOEXEC)) < 0) { rc = -errno; goto done; }
    if ((dn = open(down_path, O_RDONLY | O_CLOEXEC)) < 0) { rc = -errno; goto done; }
    if (!(out = fopen(tmp, "wbe"))) { rc = -errno; goto done; }
    uint64_t hl = hlen; /* little-endian on every Android ABI */
    if ((rc = put(out, &hl, 8)) || (rc = put(out, header, hlen))) goto done;
    for (int e = 0; e < EXPERTS; e++) {
        if ((rc = read_all(gu, a, gu_bytes, gate_up_off + (int64_t)gu_bytes * e))) goto done;
        if ((rc = read_all(dn, b, dn_bytes, down_off + (int64_t)dn_bytes * e))) goto done;
        for (int p = 0; p < 3; p++) {
            const uint16_t *src = p == 0 ? a : p == 1 ? a + (size_t)INNER * HIDDEN : b;
            float gs = quantize(src, p == 2 ? HIDDEN : INNER, p == 2 ? INNER : HIDDEN, w, sc);
            if ((rc = put(out, w, (size_t)INNER * HIDDEN / 2)) || (rc = put(out, sc, (size_t)INNER * HIDDEN / 16)) ||
                (rc = put(out, &gs, 4))) goto done;
        }
        if (fn && !fn(ctx, e + 1, EXPERTS)) { rc = -ECANCELED; goto done; }
    }
    if (fflush(out) != 0 || fsync(fileno(out)) != 0) rc = -errno;
done:
    if (out && fclose(out) != 0 && rc == 0) rc = -errno;
    if (gu >= 0) close(gu);
    if (dn >= 0) close(dn);
    free(header); free(a); free(b); free(w); free(sc);
    if (rc == 0 && rename(tmp, out_path) != 0) rc = -errno;
    if (rc != 0) unlink(tmp);
    return rc;
}
