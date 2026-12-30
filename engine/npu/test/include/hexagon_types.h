/* The vector unit's registers and the few instructions of it that hmx_prefill_dsp.c uses, in plain C, for a test on a
 * computer. Meanings are from Qualcomm's public Hexagon V73 HVX programmer's reference manual (80-N2040-54). */
#ifndef HVX_IN_C_H
#define HVX_IN_C_H
#include <stdint.h>
#include <string.h>
#define __fp16 _Float16
typedef union __attribute__((aligned(128))) {
    uint8_t b[128];
    uint16_t h[64];
    uint32_t w[32];
    _Float16 f[64];
    float q[64 / 2];
} HVX_Vector;
typedef struct { HVX_Vector lo, hi; } HVX_VectorPair;
#define EACH(n) for (int i = 0; i < (n); i++)
static inline HVX_Vector Q6_V_vsplat_R(uint32_t r) { HVX_Vector v; EACH(32) v.w[i] = r; return v; }
static inline HVX_Vector Q6_V_vzero(void) { return Q6_V_vsplat_R(0); }
static inline HVX_Vector Q6_V_vand_VV(HVX_Vector a, HVX_Vector b) { EACH(32) a.w[i] &= b.w[i]; return a; }
static inline HVX_Vector Q6_Vub_vlsr_VubR(HVX_Vector a, int n) { EACH(128) a.b[i] >>= n; return a; }
static inline HVX_Vector Q6_V_lo_W(HVX_VectorPair p) { return p.lo; }
static inline HVX_Vector Q6_V_hi_W(HVX_VectorPair p) { return p.hi; }
static inline HVX_VectorPair Q6_Wuh_vunpack_Vub(HVX_Vector a) {
    HVX_VectorPair p;
    EACH(64) { p.lo.h[i] = a.b[i]; p.hi.h[i] = a.b[64 + i]; }
    return p;
}
static inline HVX_Vector Q6_Vhf_equals_Vh(HVX_Vector a) { EACH(64) a.f[i] = (_Float16)(int16_t)a.h[i]; return a; }
static inline HVX_Vector Q6_Vhf_vadd_VhfVhf(HVX_Vector a, HVX_Vector b) { EACH(64) a.f[i] = a.f[i] + b.f[i]; return a; }
/* The chip keeps qf16 a little finer than fp16; fp16 is near enough here. */
static inline HVX_Vector Q6_Vqf16_vmpy_VhfVhf(HVX_Vector a, HVX_Vector b) { EACH(64) a.f[i] = a.f[i] * b.f[i]; return a; }
static inline HVX_Vector Q6_Vqf16_vadd_Vqf16Vhf(HVX_Vector a, HVX_Vector b) { return Q6_Vhf_vadd_VhfVhf(a, b); }
static inline HVX_Vector Q6_Vqf16_vadd_VhfVhf(HVX_Vector a, HVX_Vector b) { return Q6_Vhf_vadd_VhfVhf(a, b); }
static inline HVX_Vector Q6_Vhf_equals_Vqf16(HVX_Vector a) { return a; }
/* vshuff and vdeal swap or gather elements between two registers, one size after another, as the manual writes them. */
static inline HVX_VectorPair Q6_W_vshuff_VVR(HVX_Vector u, HVX_Vector v, int r) {
    for (int o = 1; o < 128; o <<= 1) {
        if (!(r & o)) continue;
        for (int k = 0; k < 128; k++) if (!(k & o)) { uint8_t t = u.b[k]; u.b[k] = v.b[k + o]; v.b[k + o] = t; }
    }
    return (HVX_VectorPair){ v, u };
}
static inline HVX_VectorPair Q6_W_vdeal_VVR(HVX_Vector u, HVX_Vector v, int r) {
    for (int o = 64; o > 0; o >>= 1) {
        if (!(r & o)) continue;
        for (int k = 0; k < 128; k++) if (!(k & o)) { uint8_t t = u.b[k]; u.b[k] = v.b[k + o]; v.b[k + o] = t; }
    }
    return (HVX_VectorPair){ v, u };
}
static inline void Q6_l2fetch_AP(void *a, uint64_t p) { (void)a; (void)p; }
#endif
