/* The matrix unit in plain C. Tiles hold rows two by two: value [row][col] is at [row / 2][col][row % 2]. */
#include <stdint.h>
extern double hmx_acc[32][32];
extern int hmx_store_clears;
static inline void hmx_word_bias(const void *s) { (void)s; }
#ifdef WITHOUT_CLEAR
static inline void hmx_word_clear(void) {}
#else
static inline void hmx_word_clear(void) { memset(hmx_acc, 0, sizeof(double) * 1024); }
#endif
static inline void hmx_word_multiply(const void *act, const void *weight, uint32_t range) {
    const _Float16 *a = act, *w = weight;
    (void)range;
    for (int r = 0; r < 32; r++) for (int c = 0; c < 32; c++) for (int k = 0; k < 32; k++)
        hmx_acc[r][c] += (double)a[r / 2 * 64 + k * 2 + r % 2] * (double)w[k / 2 * 64 + c * 2 + k % 2];
}
static inline void hmx_word_store(void *out, uint32_t s) {
    _Float16 *o = out;
    (void)s;
    for (int r = 0; r < 32; r++) for (int c = 0; c < 32; c++) o[r / 2 * 64 + c * 2 + r % 2] = (_Float16)hmx_acc[r][c];
    if (hmx_store_clears) memset(hmx_acc, 0, sizeof(double) * 1024);
}
