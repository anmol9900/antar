/* Stands in for the NPU part of the engine on a computer, which has none: every call says "not here", and the engine
 * goes on with the graphics chip alone, as it does on a phone without a Hexagon chip. Never part of the app. */
#include "vk_hmx_bridge.h"
int tf_hmx_init(void) { return 1; }
int tf_hmx_ready(void) { return 0; }
void tf_hmx_shutdown(void) {}
size_t tf_hmx_q4_bytes(uint32_t n, uint32_t k) { (void)n; (void)k; return 0; }
void *tf_hmx_pack_q4_from_vk(const uint8_t *w, const uint16_t *s, const uint16_t *b, uint32_t n, uint32_t k) {
    (void)w; (void)s; (void)b; (void)n; (void)k;
    return NULL;
}
void tf_hmx_free_weight(void *p) { (void)p; }
int tf_hmx_gemm_q4_bf16(const uint16_t *a, uint32_t as, const void *w, uint16_t *c, uint32_t cs, uint32_t co, uint32_t m,
                        uint32_t k, uint32_t n) {
    (void)a; (void)as; (void)w; (void)c; (void)cs; (void)co; (void)m; (void)k; (void)n;
    return 1;
}
