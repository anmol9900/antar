/* Works an add-on (LoRA) into one of the model's bf16 matrices: out = base + scale * B x A. */
#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "native.h"

#define THREADS 6
#define ROWS 64   /* rows a thread reads and writes at a time */
#define GROUP 64  /* the engine's 4-bit weights share a scale by 64s */
#define SAMPLE 16 /* every 16th row is checked for changed 4-bit weights */

static inline float widen(uint16_t v) {
    uint32_t u = (uint32_t)v << 16;
    float f;
    memcpy(&f, &u, 4);
    return f;
}

/* Nearest bf16, ties to even. */
static inline uint16_t narrow(float f) {
    uint32_t u;
    memcpy(&u, &f, 4);
    return (uint16_t)((u + 0x7fffu + ((u >> 16) & 1u)) >> 16);
}

static int read_all(int fd, void *buf, size_t len, int64_t off) {
    for (size_t at = 0; at < len;) {
        ssize_t n = pread(fd, (char *)buf + at, len - at, off + (int64_t)at);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return n < 0 ? -errno : -EIO;
        at += (size_t)n;
    }
    return 0;
}

static int write_all(int fd, const void *buf, size_t len, int64_t off) {
    for (size_t at = 0; at < len;) {
        ssize_t n = pwrite(fd, (const char *)buf + at, len - at, off + (int64_t)at);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return n < 0 ? -errno : -EIO;
        at += (size_t)n;
    }
    return 0;
}

/* The add-on's own matrices, as floats. Anything that isn't a number is refused. */
static int read_floats(int fd, int64_t off, size_t n, int is_f32, float *out) {
    uint16_t *half = is_f32 ? NULL : malloc(n * 2);
    if (!is_f32 && !half) return -ENOMEM;
    int rc = is_f32 ? read_all(fd, out, n * 4, off) : read_all(fd, half, n * 2, off);
    for (size_t i = 0; rc == 0 && i < n; i++) {
        if (half) out[i] = widen(half[i]);
        if (!isfinite(out[i])) rc = -EDOM;
    }
    free(half);
    return rc;
}

/* The engine's 4-bit form of one group (loadQ4Chunked in vk_engine.zig). */
static void four_bit(const float *v, uint8_t *q) {
    float lo = v[0], hi = v[0];
    for (int i = 1; i < GROUP; i++) {
        lo = fminf(lo, v[i]);
        hi = fmaxf(hi, v[i]);
    }
    float scale = widen(narrow((hi - lo) / 15.0f)), bias = widen(narrow(lo));
    float inv = scale > 0 ? 1.0f / scale : 0.0f;
    for (int i = 0; i < GROUP; i++) q[i] = (uint8_t)fminf(fmaxf(roundf((v[i] - bias) * inv), 0.0f), 15.0f);
}

typedef struct {
    const add_on_job *j;
    int base, out;
    const float *a, *b;
    int first, last;
    double base2, delta2, changed, checked;
    int rc;
} part;

static void *merge_rows(void *opaque) {
    part *p = opaque;
    const add_on_job *j = p->j;
    size_t k = (size_t)j->cols, row = k * 2;
    uint16_t *w = malloc(ROWS * row);
    float *old = malloc(k * 4), *add = malloc(k * 4);
    if (!w || !old || !add) p->rc = -ENOMEM;
    for (int at = p->first; p->rc == 0 && at < p->last; at += ROWS) {
        int rows = p->last - at < ROWS ? p->last - at : ROWS;
        p->rc = read_all(p->base, w, (size_t)rows * row, j->base_off + (int64_t)at * (int64_t)row);
        for (int r = 0; p->rc == 0 && r < rows; r++) {
            uint16_t *line = w + (size_t)r * k;
            const float *b = p->b + (size_t)(at + r) * (size_t)j->rank;
            memset(add, 0, k * 4);
            for (int t = 0; t < j->rank; t++) {
                const float f = b[t] * j->scale, *restrict a = p->a + (size_t)t * k;
                float *restrict d = add;
                for (size_t i = 0; i < k; i++) d[i] += f * a[i];
            }
            double b2 = 0, d2 = 0;
            for (size_t i = 0; i < k; i++) {
                old[i] = widen(line[i]);
                b2 += (double)old[i] * old[i];
                d2 += (double)add[i] * add[i];
                float v = old[i] + add[i];
                if (!isfinite(v)) p->rc = -EDOM;
                line[i] = narrow(v);
            }
            p->base2 += b2;
            p->delta2 += d2;
            if ((at + r) % SAMPLE == 0) {
                for (size_t g = 0; g + GROUP <= k; g += GROUP) {
                    uint8_t before[GROUP], after[GROUP];
                    float now[GROUP];
                    for (int i = 0; i < GROUP; i++) now[i] = widen(line[g + (size_t)i]);
                    four_bit(old + g, before);
                    four_bit(now, after);
                    for (int i = 0; i < GROUP; i++) p->changed += before[i] != after[i];
                    p->checked += GROUP;
                }
            }
        }
        if (p->rc == 0) p->rc = write_all(p->out, w, (size_t)rows * row, j->out_off + (int64_t)at * (int64_t)row);
    }
    free(w); free(old); free(add);
    return NULL;
}

int add_on_merge(const char *base_path, const char *add_on_path, const char *out_path, const add_on_job *j,
                 double stats[4]) {
    if (j->rows < 1 || j->cols < 1 || j->rank < 1) return -EINVAL;
    int base = open(base_path, O_RDONLY | O_CLOEXEC), add = open(add_on_path, O_RDONLY | O_CLOEXEC);
    int out = open(out_path, O_WRONLY | O_CLOEXEC);
    int rc = base < 0 || add < 0 || out < 0 ? -errno : 0;
    size_t na = (size_t)j->rank * (size_t)j->cols, nb = (size_t)j->rows * (size_t)j->rank;
    float *a = malloc(na * 4), *b = malloc(nb * 4);
    if (rc == 0 && (!a || !b)) rc = -ENOMEM;
    if (rc == 0) rc = read_floats(add, j->a_off, na, j->is_f32, a);
    if (rc == 0) rc = read_floats(add, j->b_off, nb, j->is_f32, b);
    if (rc == 0) {
        pthread_t ids[THREADS];
        part p[THREADS];
        int each = (j->rows + THREADS - 1) / THREADS, started = 0;
        for (; started < THREADS && started * each < j->rows; started++) {
            int first = started * each, last = first + each < j->rows ? first + each : j->rows;
            p[started] = (part){j, base, out, a, b, first, last, 0, 0, 0, 0, 0};
            rc = -pthread_create(&ids[started], NULL, merge_rows, &p[started]);
            if (rc != 0) break;
        }
        for (int i = 0; i < started; i++) {
            pthread_join(ids[i], NULL);
            if (rc == 0) rc = p[i].rc;
            stats[0] += p[i].base2;
            stats[1] += p[i].delta2;
            stats[2] += p[i].changed;
            stats[3] += p[i].checked;
        }
    }
    free(a); free(b);
    if (base >= 0) close(base);
    if (add >= 0) close(add);
    if (out >= 0 && close(out) != 0 && rc == 0) rc = -errno;
    return rc;
}
