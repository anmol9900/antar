// Antar: checks on this computer's graphics card that the faster ways of QSA attention when writing give the same
// numbers, to the last bit, as qsa_attn.comp. Random queries, keys, values and gates; one token and a pair.
//   ref: qsa_attn.comp, one dispatch a token (what the engine did until 0.8)
//   mb:  qsa_attn_mb.comp, the program for reading, one dispatch for both tokens
//   2p:  qsa_score.comp + qsa_mix.comp, no barrier
// Run it with qsa-check.sh. It says nothing about speed on the phone.
#include "vk_layer0.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

enum { NQ = 16, NKV = 2, HD = 256, MAXC = 8192, QSA_PW = NQ * 2 * HD + 2 * NKV * HD };
enum { P_REF, P_MB, P_SCORE, P_MIX, P_COUNT };

typedef struct { uint32_t nq, nkv, hd, ntok; float scale; } PcRef;
typedef struct { uint32_t nq, nkv, hd, pos0, n_tok, qsa_pw; float scale; uint32_t tok_off; } PcMb;
typedef struct { uint32_t nq, nkv, hd, pos0, n_tok, stride; } PcScore;
typedef struct { uint32_t nq, nkv, hd, pos0, n_tok, qsa_pw; float scale; uint32_t stride; } PcMix;

static TfVkSpv load(const char *dir, const char *name, uint32_t bindings, uint32_t pc) {
    char path[1024];
    snprintf(path, sizeof path, "%s/%s.spv", dir, name);
    FILE *f = fopen(path, "rb");
    if (!f) { fprintf(stderr, "no %s\n", path); exit(2); }
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    uint32_t *w = malloc((size_t)n);
    if (fread(w, 1, (size_t)n, f) != (size_t)n) exit(2);
    fclose(f);
    return (TfVkSpv){ w, (size_t)n, bindings, pc };
}

static uint64_t rng = 0x9e3779b97f4a7c15ull;
static double uni(void) {
    rng ^= rng << 13; rng ^= rng >> 7; rng ^= rng << 17;
    return (double)(rng >> 11) / 9007199254740992.0;
}
static float normal(void) {
    double u = uni(), v = uni();
    if (u < 1e-12) u = 1e-12;
    return (float)(sqrt(-2.0 * log(u)) * cos(6.283185307179586 * v));
}
static uint16_t bf16(float x) {
    uint32_t b;
    memcpy(&b, &x, 4);
    return (uint16_t)((b + 0x7fffu + ((b >> 16) & 1u)) >> 16);
}
static void fill(uint16_t *p, size_t n, float scale) {
    for (size_t i = 0; i < n; i++) p[i] = bf16(normal() * scale);
}
static double now_ms(void) {
    struct timespec ts;
    timespec_get(&ts, TIME_UTC);
    return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6;
}

int main(int argc, char **argv) {
    const char *dir = argc > 1 ? argv[1] : ".";
    TfVkSpv pipes[P_COUNT] = {
        load(dir, "qsa_attn", 5, sizeof(PcRef)),
        load(dir, "qsa_attn_mb", 5, sizeof(PcMb)),
        load(dir, "qsa_score", 3, sizeof(PcScore)),
        load(dir, "qsa_mix", 4, sizeof(PcMix)),
    };
    void *vk = tf_vk_l0_open(pipes, P_COUNT);
    if (!vk) { fprintf(stderr, "no Vulkan device took the programs\n"); return 2; }

    const size_t q_b = 2 * NQ * HD * 2, p_b = 2 * QSA_PW * 2, kv_b = (size_t)MAXC * NKV * HD * 2;
    uint16_t *Q, *P, *KC, *VC, *O_ref, *O_mb, *O_2p;
    float *SC;
    int32_t bq = tf_vk_l0_alloc(vk, q_b, (void **)&Q), bp = tf_vk_l0_alloc(vk, p_b, (void **)&P);
    int32_t bk = tf_vk_l0_alloc(vk, kv_b, (void **)&KC), bv = tf_vk_l0_alloc(vk, kv_b, (void **)&VC);
    int32_t b_ref = tf_vk_l0_alloc(vk, q_b, (void **)&O_ref), b_mb = tf_vk_l0_alloc(vk, q_b, (void **)&O_mb);
    int32_t b_2p = tf_vk_l0_alloc(vk, q_b, (void **)&O_2p);
    int32_t bs = tf_vk_l0_alloc(vk, (size_t)2 * NQ * MAXC * 4, (void **)&SC);
    if (bq < 0 || bp < 0 || bk < 0 || bv < 0 || b_ref < 0 || b_mb < 0 || b_2p < 0 || bs < 0) return 2;

    const int32_t ref_ids[5] = { bq, bp, bk, bv, b_ref };
    const uint64_t off[5] = { NQ * HD * 2, QSA_PW * 2, 0, 0, NQ * HD * 2 };
    int32_t s_ref0 = tf_vk_l0_make_set(vk, P_REF, ref_ids, 5);
    int32_t s_ref1 = tf_vk_l0_make_set_ranged(vk, P_REF, ref_ids, off, off, 5);
    int32_t s_mb = tf_vk_l0_make_set(vk, P_MB, (int32_t[]){ bq, bp, bk, bv, b_mb }, 5);
    int32_t s_score = tf_vk_l0_make_set(vk, P_SCORE, (int32_t[]){ bq, bk, bs }, 3);
    int32_t s_mix = tf_vk_l0_make_set(vk, P_MIX, (int32_t[]){ bs, bp, bv, b_2p }, 4);
    if (s_ref0 < 0 || s_ref1 < 0 || s_mb < 0 || s_score < 0 || s_mix < 0) return 2;

    const uint32_t positions[] = { 0, 1, 2, 3, 5, 62, 63, 64, 65, 127, 128, 500, 1023, 2223, 4094, 8189 };
    const float spreads[] = { 1.0f, 0.05f, 6.0f };
    const float sc = 1.0f / sqrtf((float)HD);
    int bad = 0, cases = 0;
    double t_ref = 0, t_mb = 0, t_2p = 0;
    for (size_t si = 0; si < sizeof spreads / sizeof *spreads; si++) {
        fill(Q, 2 * NQ * HD, spreads[si]);
        fill(P, 2 * QSA_PW, 2.0f);
        fill(KC, (size_t)MAXC * NKV * HD, spreads[si]);
        fill(VC, (size_t)MAXC * NKV * HD, 1.0f);
        for (size_t pi = 0; pi < sizeof positions / sizeof *positions; pi++) {
            for (uint32_t n_tok = 1; n_tok <= 2; n_tok++) {
                const uint32_t pos = positions[pi];
                memset(O_ref, 0xee, q_b); memset(O_mb, 0xdd, q_b); memset(O_2p, 0xcc, q_b);
                for (size_t i = 0; i < (size_t)2 * NQ * MAXC; i++) SC[i] = NAN;

                double t0 = now_ms();
                tf_vk_l0_begin(vk);
                PcRef r0 = { NQ, NKV, HD, pos + 1, sc }, r1 = { NQ, NKV, HD, pos + 2, sc };
                tf_vk_l0_dispatch_nb(vk, P_REF, s_ref0, &r0, sizeof r0, NQ, 1, 1);
                if (n_tok == 2) tf_vk_l0_dispatch_nb(vk, P_REF, s_ref1, &r1, sizeof r1, NQ, 1, 1);
                tf_vk_l0_barrier(vk);
                if (tf_vk_l0_submit_wait(vk) != 0) return 2;
                double t1 = now_ms();

                tf_vk_l0_begin(vk);
                PcMb m = { NQ, NKV, HD, pos, n_tok, QSA_PW, sc, 0 };
                tf_vk_l0_dispatch(vk, P_MB, s_mb, &m, sizeof m, NQ, 1, 1);
                if (tf_vk_l0_submit_wait(vk) != 0) return 2;
                double t2 = now_ms();

                tf_vk_l0_begin(vk);
                PcScore ps = { NQ, NKV, HD, pos, n_tok, MAXC };
                tf_vk_l0_dispatch(vk, P_SCORE, s_score, &ps, sizeof ps, (pos + n_tok + 63) / 64, NQ / 4, n_tok);
                PcMix pm = { NQ, NKV, HD, pos, n_tok, QSA_PW, sc, MAXC };
                tf_vk_l0_dispatch(vk, P_MIX, s_mix, &pm, sizeof pm, NQ, n_tok, 1);
                if (tf_vk_l0_submit_wait(vk) != 0) return 2;
                double t3 = now_ms();
                t_ref += t1 - t0; t_mb += t2 - t1; t_2p += t3 - t2;

                const size_t n = (size_t)n_tok * NQ * HD;
                size_t d_mb = 0, d_2p = 0, zeros = 0;
                for (size_t i = 0; i < n; i++) {
                    d_mb += O_ref[i] != O_mb[i];
                    d_2p += O_ref[i] != O_2p[i];
                    zeros += (O_ref[i] & 0x7fff) == 0;
                }
                cases++;
                if (d_mb || d_2p || zeros > n / 2) {
                    bad++;
                    printf("DIFFERENT spread=%g pos=%u tokens=%u: mb %zu, 2p %zu of %zu (zeros %zu)\n",
                           spreads[si], pos, n_tok, d_mb, d_2p, n, zeros);
                }
            }
        }
    }
    printf("QSA_CHECK cases=%d different=%d ms: ref=%.0f mb=%.0f 2p=%.0f\n", cases, bad, t_ref, t_mb, t_2p);
    tf_vk_l0_close(vk);
    return bad ? 1 : 0;
}
