// Antar: checks Qwen's own look-back (qsa_index.comp, qsa_pick.comp, qsa_attn_ix.comp) on this computer's graphics card
// against the same steps written out plainly for the processor: norm, turn, block means, scores, the best 512, softmax.
//   1. a chat fed one token at a time, two, four, and in chunks, must leave the same bits in every buffer;
//   2. those numbers must be what the plain steps give (the last bit of a 16-bit number may differ);
//   3. where everything is looked at, the result must be qsa_attn.comp's to the last bit;
//   4. of equal scores the earlier block wins.
// Run it with lookback-check.sh. It says nothing about speed on the phone.
#include "vk_layer0.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { NQ = 16, NKV = 2, HD = 256, DI = 128, IH = 4, PW = 640, RING = 2048, TOP = 512, ROW = 514, MAXC = 16384, BIG = 512 };
enum { QSA_PW = NQ * 2 * HD + 2 * NKV * HD };
enum { P_REF, P_INDEX, P_PICK, P_ATTN, P_COUNT };
static const float EPS = 1e-6f;

typedef struct { uint32_t nq, nkv, hd, ntok; float scale; } PcRef;
typedef struct { uint32_t pos0, n_tok, tok_off, first; float eps, log2base; } PcIndex;
typedef struct { uint32_t pos0, n_tok, tok_off; } PcPick;
typedef struct { uint32_t nq, nkv, hd, pos0, n_tok, qsa_pw; float scale; uint32_t tok_off; } PcAttn;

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
static uint16_t to16(float x) {
    uint32_t b;
    memcpy(&b, &x, 4);
    return (uint16_t)((b + 0x7fffu + ((b >> 16) & 1u)) >> 16);
}
static float of16(uint16_t h) {
    uint32_t b = (uint32_t)h << 16;
    float x;
    memcpy(&x, &b, 4);
    return x;
}
static float cut(double x) { return of16(to16((float)x)); }

/* The plain steps. x: 128 raw numbers, turned as the token at [pos]. */
static void norm_turn(const float *x, const float *w, uint32_t pos, uint16_t *out) {
    double s = 0;
    float y[DI];
    for (int d = 0; d < DI; ++d) s += (double)x[d] * x[d];
    const double inv = 1.0 / sqrt(s / DI + EPS);
    for (int d = 0; d < DI; ++d) y[d] = cut(x[d] * inv * w[d]);
    for (int d = 0; d < DI; ++d) {
        double v = y[d];
        if (d < 64) {
            const double a = pos * pow(1e7, -(d % 32) / 32.0);
            v = d < 32 ? y[d] * cos(a) - y[d + 32] * sin(a) : y[d - 32] * sin(a) + y[d] * cos(a);
        }
        out[d] = to16((float)v);
    }
}

typedef struct { double score; uint32_t block; } Rank;
static int by_rank(const void *a, const void *b) {
    const Rank *x = a, *y = b;
    if (x->score != y->score) return x->score < y->score ? 1 : -1;
    return x->block < y->block ? -1 : 1;
}
static int by_block(const void *a, const void *b) { return (int)*(const uint32_t *)a - (int)*(const uint32_t *)b; }

/* The best 512 of [full] blocks in rising order; also how far the last one in is ahead of the first one out. */
static double best(const uint16_t *iq, const uint16_t *pool, uint32_t full, uint32_t *out) {
    static Rank r[MAXC / 4];
    for (uint32_t b = 0; b < full; ++b) {
        double sum = 0;
        for (int h = 0; h < IH; ++h) {
            double v = 0;
            for (int d = 0; d < DI; ++d) v += (double)of16(iq[h * DI + d]) * of16(pool[b * DI + d]);
            if (v > 0) sum += v;
        }
        r[b] = (Rank){ sum, b };
    }
    qsort(r, full, sizeof *r, by_rank);
    for (int i = 0; i < TOP; ++i) out[i] = r[i].block;
    qsort(out, TOP, sizeof *out, by_block);
    return full > TOP ? (r[TOP - 1].score - r[TOP].score) / (r[0].score + 1e-9) : 1;
}

static void *vk;
static uint16_t *P, *IQ, *IK, *POOL, *SEL, *Q, *G, *KC, *VC, *OUT, *REF;
static float *QW, *KW;
static float *q_, *g_, *kc_, *vc_; // the processor's copies: the card's memory is slow to read one by one
static int32_t s_index, s_pick, s_attn, s_ref;

static int run(uint32_t pos0, uint32_t n, int attend) {
    const float log2base = (float)log2(1e7), sc = 1.0f / 16;
    tf_vk_l0_begin(vk);
    PcIndex pi = { pos0, n, 0, 0, EPS, log2base };
    tf_vk_l0_dispatch(vk, P_INDEX, s_index, &pi, sizeof pi, 6, n, 1);
    PcPick pp = { pos0, n, 0 };
    tf_vk_l0_dispatch(vk, P_PICK, s_pick, &pp, sizeof pp, 1, n, 1);
    if (attend) {
        PcAttn pa = { NQ, NKV, HD, pos0, n, QSA_PW, sc, 0 };
        tf_vk_l0_dispatch(vk, P_ATTN, s_attn, &pa, sizeof pa, NQ, n, 1);
    }
    return tf_vk_l0_submit_wait(vk);
}

static int off_by(uint16_t a, uint16_t b) {
    if (((a ^ b) & 0x8000) && ((a | b) & 0x7fff)) return 99;
    return abs((int)(a & 0x7fff) - (int)(b & 0x7fff));
}

int main(int argc, char **argv) {
    const char *dir = argc > 1 ? argv[1] : ".";
    TfVkSpv pipes[P_COUNT] = {
        load(dir, "qsa_attn", 5, sizeof(PcRef)),
        load(dir, "qsa_index", 6, sizeof(PcIndex)),
        load(dir, "qsa_pick", 3, sizeof(PcPick)),
        load(dir, "qsa_attn_ix", 6, sizeof(PcAttn)),
    };
    vk = tf_vk_l0_open(pipes, P_COUNT);
    if (!vk) { fprintf(stderr, "no Vulkan device took the programs\n"); return 2; }
    const size_t kv = (size_t)MAXC * NKV * HD * 2;
    int32_t bp = tf_vk_l0_alloc(vk, BIG * PW * 2, (void **)&P), bqw = tf_vk_l0_alloc(vk, DI * 4, (void **)&QW), bkw = tf_vk_l0_alloc(vk, DI * 4, (void **)&KW);
    int32_t biq = tf_vk_l0_alloc(vk, BIG * IH * DI * 2, (void **)&IQ), bik = tf_vk_l0_alloc(vk, RING * DI * 2, (void **)&IK);
    int32_t bpool = tf_vk_l0_alloc(vk, MAXC / 4 * DI * 2, (void **)&POOL), bsel = tf_vk_l0_alloc(vk, BIG * ROW * 2, (void **)&SEL);
    int32_t bq = tf_vk_l0_alloc(vk, BIG * NQ * HD * 2, (void **)&Q), bg = tf_vk_l0_alloc(vk, (size_t)BIG * QSA_PW * 2, (void **)&G);
    int32_t bk = tf_vk_l0_alloc(vk, kv, (void **)&KC), bv = tf_vk_l0_alloc(vk, kv, (void **)&VC);
    int32_t bo = tf_vk_l0_alloc(vk, BIG * NQ * HD * 2, (void **)&OUT), br = tf_vk_l0_alloc(vk, NQ * HD * 2, (void **)&REF);
    s_index = tf_vk_l0_make_set(vk, P_INDEX, (int32_t[]){ bp, bqw, bkw, biq, bik, bpool }, 6);
    s_pick = tf_vk_l0_make_set(vk, P_PICK, (int32_t[]){ biq, bpool, bsel }, 3);
    s_attn = tf_vk_l0_make_set(vk, P_ATTN, (int32_t[]){ bq, bg, bk, bv, bsel, bo }, 6);
    s_ref = tf_vk_l0_make_set(vk, P_REF, (int32_t[]){ bq, bg, bk, bv, br }, 5);
    if (s_index < 0 || s_pick < 0 || s_attn < 0 || s_ref < 0) return 2;

    /* A whole chat's numbers. Neighbouring tokens are alike, as in a text, so that blocks differ in how well they suit. */
    float *raw = malloc((size_t)MAXC * PW * 4);
    static float topic[8][PW];
    for (int t = 0; t < 8; ++t) for (int i = 0; i < PW; ++i) topic[t][i] = normal();
    for (int p = 0; p < MAXC; ++p) for (int i = 0; i < PW; ++i) raw[(size_t)p * PW + i] = of16(to16(topic[(p / 90) % 8][i] * 0.6f + normal()));
    for (int d = 0; d < DI; ++d) { QW[d] = 1 + 0.2f * normal(); KW[d] = 1 + 0.2f * normal(); }
    kc_ = malloc(kv * 2), vc_ = malloc(kv * 2), q_ = malloc((size_t)BIG * NQ * HD * 4), g_ = malloc((size_t)BIG * QSA_PW * 4);
    for (size_t i = 0; i < kv / 2; ++i) { KC[i] = to16(kc_[i] = cut(normal())); VC[i] = to16(vc_[i] = cut(normal())); }
    for (size_t i = 0; i < (size_t)BIG * NQ * HD; ++i) Q[i] = to16(q_[i] = cut(normal()));
    for (size_t i = 0; i < (size_t)BIG * QSA_PW; ++i) G[i] = to16(g_[i] = cut(2 * normal()));

    int bad = 0;
    const uint32_t END = 4300;
    static const uint32_t sizes[][6] = { { 1, 1, 1, 1, 1, 1 }, { 2, 2, 1, 2, 2, 2 }, { 4, 3, 1, 4, 2, 4 }, { 37, 64, 5, 128, 511, 512 }, { 512, 512, 512, 512, 512, 512 } };
    uint16_t *iq1 = malloc((size_t)END * IH * DI * 2), *pool1 = malloc(MAXC / 4 * DI * 2), *sel1 = malloc((size_t)END * ROW * 2);
    for (int w = 0; w < 5; ++w) {
        memset(IK, 0xee, RING * DI * 2);
        memset(POOL, 0xee, MAXC / 4 * DI * 2);
        size_t d_iq = 0, d_sel = 0;
        uint32_t pos = 0, i = 0;
        while (pos < END) {
            uint32_t n = sizes[w][i++ % 6];
            if (n > END - pos) n = END - pos;
            /* Every seventh short step a guess that turns out wrong is read first, and written over by the right token. */
            if (n < 5 && i % 7 == 0 && pos + n < END) {
                for (uint32_t k = 0; k < (n + 1) * PW; ++k) P[k] = to16(normal());
                if (run(pos, n + 1, 0) != 0) return 2;
            }
            for (uint32_t k = 0; k < n * PW; ++k) P[k] = to16(raw[(size_t)pos * PW + k]);
            memset(SEL, 0xff, (size_t)n * ROW * 2);
            if (run(pos, n, 0) != 0) return 2;
            for (uint32_t t = 0; t < n; ++t) {
                const size_t at = (size_t)(pos + t);
                if (w == 0) {
                    memcpy(iq1 + at * IH * DI, IQ + t * IH * DI, IH * DI * 2);
                    memcpy(sel1 + at * ROW, SEL + t * ROW, ROW * 2);
                } else {
                    d_iq += memcmp(iq1 + at * IH * DI, IQ + t * IH * DI, IH * DI * 2) != 0;
                    /* the last place of a row is unused */
                    d_sel += memcmp(sel1 + at * ROW, SEL + t * ROW, (TOP + 1) * 2) != 0;
                }
            }
            pos += n;
        }
        if (w == 0) memcpy(pool1, POOL, END / 4 * DI * 2);
        else {
            const int d_pool = memcmp(pool1, POOL, END / 4 * DI * 2) != 0;
            printf("%s fed %u, %u, %u .. at a time: %zu queries, %zu choices and %s block keys differ from one at a time\n", d_iq || d_sel || d_pool ? "WRONG" : "ok   ",
                   sizes[w][0], sizes[w][1], sizes[w][2], d_iq, d_sel, d_pool ? "some" : "no");
            bad += d_iq || d_sel || d_pool;
        }
    }

    /* Against the plain steps. */
    /* Both sides round to 16 bits before the turn, so a number that falls between two may go either way: one last bit of
     * a number up to 4 is 1/64. More than that would be a mistake. */
    double off = 0;
    size_t far = 0, one = 0, all = 0, wrong_set = 0, near_tie = 0, sets = 0;
    static uint16_t want[IH * DI];
#define tell(a, b) do { const int o = off_by(a, b); const double e = fabs(of16(a) - of16(b)); ++all; one += o == 1; far += o > 1; if (e > off) off = e; } while (0)
    uint16_t *pool2 = malloc(MAXC / 4 * DI * 2);
    for (uint32_t b = 0; b < END / 4; ++b) {
        float mean[DI];
        for (int d = 0; d < DI; ++d) {
            double s = 0;
            for (int k = 0; k < 4; ++k) s += raw[(size_t)(b * 4 + k) * PW + 512 + d];
            mean[d] = cut(s / 4);
        }
        norm_turn(mean, KW, b * 4, pool2 + b * DI);
        for (int d = 0; d < DI; ++d) tell(pool1[b * DI + d], pool2[b * DI + d]);
    }
    for (uint32_t p = 0; p < END; p += 7) {
        for (int h = 0; h < IH; ++h) norm_turn(raw + (size_t)p * PW + h * DI, QW, p, want + h * DI);
        for (int d = 0; d < IH * DI; ++d) tell(iq1[(size_t)p * IH * DI + d], want[d]);
        const uint32_t full = (p + 1) / 4;
        if (full <= TOP) continue;
        uint32_t chosen[TOP];
        const double gap = best(iq1 + (size_t)p * IH * DI, pool1, full, chosen);
        int same = sel1[(size_t)p * ROW + TOP] == full;
        for (int k = 0; k < TOP; ++k) same &= sel1[(size_t)p * ROW + k] == chosen[k];
        ++sets;
        if (!same) { if (gap < 1e-6) ++near_tie; else ++wrong_set; }
    }
    const int turned = off < 1.0 / 60 && one + far < all / 100;
    printf("%s queries and block keys against the plain steps: %zu numbers, %.3f%% rounded the other way, largest error %.5f\n", turned ? "ok   " : "WRONG", all, 100.0 * (one + far) / all, off);
    printf("%s choices against the plain steps: %zu tokens, %zu wrong, %zu different where two blocks are equally good\n", wrong_set ? "WRONG" : "ok   ", sets, wrong_set, near_tie);
    bad += !turned + (wrong_set != 0);

    /* Attention: on both sides of the border, near the end of what fits, and in one batch across the border. */
    static const uint32_t at[][2] = { { 0, 3 }, { 500, 2 }, { 2046, 8 }, { 2049, 1 }, { 2050, 1 }, { 2051, 1 }, { 2052, 2 }, { 3000, 4 }, { 4096, 5 }, { 16380, 4 } };
    for (int d = 0; d < MAXC / 4 * DI; ++d) POOL[d] = to16(normal());
    for (size_t c = 0; c < sizeof at / sizeof *at; ++c) {
        const uint32_t pos0 = at[c][0], n = at[c][1];
        for (uint32_t k = 0; k < n * PW; ++k) P[k] = to16(normal());
        if (run(pos0, n, 1) != 0) return 2;
        size_t differ = 0, dense = 0, numbers = 0;
        double worst = 0;
        for (uint32_t t = 0; t < n; ++t) {
            const uint32_t end = pos0 + t + 1, full = end / 4;
            const int chosen = full > TOP;
            const uint32_t m = chosen ? TOP * 4 + end % 4 : end;
            if (!chosen && t == 0) {
                tf_vk_l0_begin(vk);
                PcRef r = { NQ, NKV, HD, end, 1.0f / 16 };
                tf_vk_l0_dispatch(vk, P_REF, s_ref, &r, sizeof r, NQ, 1, 1);
                if (tf_vk_l0_submit_wait(vk) != 0) return 2;
                differ += memcmp(REF, OUT, NQ * HD * 2) != 0;
                ++dense;
            }
            uint32_t pick[TOP];
            if (chosen) best(IQ + t * IH * DI, POOL, full, pick);
            for (int h = 0; h < NQ; h += 5) {
                static double p[MAXC], v[HD];
                double top = -1e30, sum = 0;
                for (uint32_t j = 0; j < m; ++j) {
                    const uint32_t tok = !chosen ? j : j < TOP * 4 ? pick[j / 4] * 4 + j % 4 : full * 4 + (j - TOP * 4);
                    double s = 0;
                    for (int d = 0; d < HD; ++d) s += (double)q_[((size_t)t * NQ + h) * HD + d] * kc_[((size_t)tok * NKV + h / 8) * HD + d];
                    p[j] = s / 16;
                    if (p[j] > top) top = p[j];
                }
                memset(v, 0, sizeof v);
                for (uint32_t j = 0; j < m; ++j) {
                    const uint32_t tok = !chosen ? j : j < TOP * 4 ? pick[j / 4] * 4 + j % 4 : full * 4 + (j - TOP * 4);
                    const double w = exp(p[j] - top);
                    sum += w;
                    for (int d = 0; d < HD; ++d) v[d] += w * vc_[((size_t)tok * NKV + h / 8) * HD + d];
                }
                for (int d = 0; d < HD; ++d) {
                    const double g = g_[(size_t)t * QSA_PW + h * 2 * HD + HD + d];
                    const double y = cut(v[d] / sum) * cut(1 / (1 + exp(-g)));
                    const double e = fabs(of16(OUT[((size_t)t * NQ + h) * HD + d]) - y) / fmax(1, fabs(y));
                    if (e > worst) worst = e;
                    ++numbers;
                }
            }
        }
        const int ok = !differ && worst < 1.0 / 250; /* half a last bit of a 16-bit number is 1/256 of it at most */
        bad += !ok;
        printf("%s attention at %u, %u tokens: largest error %.5f of the number's size over %zu numbers", ok ? "ok   " : "WRONG", pos0, n, worst, numbers);
        if (dense) printf(", %s qsa_attn.comp", differ ? "NOT the same as" : "bit for bit the same as");
        printf("\n");
    }

    /* Equal scores: every block the same, then 300 better ones at the end. */
    for (int b = 0; b < MAXC / 4; ++b) for (int d = 0; d < DI; ++d) POOL[b * DI + d] = to16(d % 3 ? 0.5f : 0.25f);
    for (uint32_t k = 0; k < PW; ++k) P[k] = to16(k < 512 ? 1 : 0);
    const uint32_t p = 4 * 2000 + 1;
    if (run(p, 1, 0) != 0) return 2;
    int first = 1;
    for (int k = 0; k < TOP; ++k) first &= SEL[k] == k;
    for (int b = 1700; b < 2000; ++b) for (int d = 0; d < DI; ++d) POOL[b * DI + d] = to16(d % 3 ? 1.0f : 0.5f);
    if (run(p, 1, 0) != 0) return 2;
    int then = SEL[TOP] == 2000;
    for (int k = 0; k < TOP; ++k) then &= SEL[k] == (k < 212 ? k : 1700 + k - 212);
    printf("%s of equal blocks the earlier ones are taken%s\n", first && then ? "ok   " : "WRONG", first && !then ? ", but not beside better ones" : "");
    bad += !(first && then);
    printf("%d wrong\n", bad);
    tf_vk_l0_close(vk);
    return bad != 0;
}
