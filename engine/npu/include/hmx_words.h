/*
 * The NPU matrix unit's instructions as 32-bit words, as the open compiler in Zig doesn't know their names yet. Each
 * word is LLVM's own (llvm/lib/Target/Hexagon/HexagonDepInstrInfo.td) and matches the finished bytes in its test
 * llvm/test/MC/Hexagon/HexagonTestWriter/v68_hmx.s, both at commit 810d3e44e2c2. The registers are part of the word, so
 * each operand is pinned to the register named there.
 */
#ifndef HMX_WORDS_H
#define HMX_WORDS_H

#include <stdint.h>

/* Rs is bits 16-20 and Rt bits 8-12. */
#define HMX_WORD(base, rs, rt) ((base) | (rs) << 16 | (rt) << 8)
#define HMX_BIAS HMX_WORD(0x9200c3feu, 0u, 0u)   /* bias = mxmem2(r0) */
#define HMX_ACT HMX_WORD(0x920040e4u, 1u, 0u)    /* activation.hf = mxmem(r1, r0), and one more in the packet */
#define HMX_WEIGHT HMX_WORD(0x9200e0efu, 2u, 0u) /* weight.hf = mxmem(r2, r0), the end of the packet */
#define HMX_CLEAR 0xa6e0c013u                    /* mxclracc.hf */
#define HMX_STORE HMX_WORD(0xa6e0e004u, 0u, 1u)  /* mxmem(r0, r1):after.hf = acc */

static inline __attribute__((always_inline)) void hmx_word_bias(const void *scales) {
    register const void *r0 __asm__("r0") = scales;
    __asm__ volatile(".word %1" ::"r"(r0), "i"(HMX_BIAS) : "memory");
}

static inline __attribute__((always_inline)) void hmx_word_clear(void) {
    __asm__ volatile(".word %0" ::"i"(HMX_CLEAR) : "memory");
}

static inline __attribute__((always_inline)) void hmx_word_multiply(const void *act, const void *weight, uint32_t range) {
    register uint32_t r0 __asm__("r0") = range;
    register const void *r1 __asm__("r1") = act;
    register const void *r2 __asm__("r2") = weight;
    __asm__ volatile(".word %3\n.word %4" ::"r"(r0), "r"(r1), "r"(r2), "i"(HMX_ACT), "i"(HMX_WEIGHT) : "memory");
}

static inline __attribute__((always_inline)) void hmx_word_store(void *out, uint32_t scale) {
    register void *r0 __asm__("r0") = out;
    register uint32_t r1 __asm__("r1") = scale;
    __asm__ volatile(".word %2" ::"r"(r0), "r"(r1), "i"(HMX_STORE) : "memory");
}

#endif
