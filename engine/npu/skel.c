/*
 * The NPU side of the app's calls: takes one call apart, checks it and passes it to hmx_prefill_dsp.c. Written for the
 * call format in vulkan_m1/vk_hmx_bridge.c, in place of the file Qualcomm's qaic tool would write.
 */
#include "tf_dsp.h"

typedef struct { void *data; size_t bytes; } Buffer;
_Static_assert(sizeof(Buffer) == 8, "a call's buffer is a 32-bit pointer and a 32-bit length");

/* A call's number: 5 bits of method, then 8 bits of buffers in, 8 out, and 4 + 4 of handles. */
static unsigned method_of(uint32_t call) { return call >> 24 & 0x1f; }
static int has(uint32_t call, uint32_t in, uint32_t out) { return (call & 0xffffff) == (in << 16 | out << 8); }

static int gemm(Buffer *b) {
    if (!b[0].data || b[0].bytes < 24 || (uintptr_t)b[0].data & 3) return AEE_EBADPARM;
    /* The three lengths, then M, K and N. */
    const uint32_t *n = b[0].data;
    if (n[0] > INT32_MAX || n[1] > INT32_MAX || n[2] > INT32_MAX) return AEE_EBADPARM;
    if (b[1].bytes / 2 < n[0] || b[2].bytes < n[1] || b[3].bytes / 2 < n[2]) return AEE_EBADPARM;
    /* Whole vectors are read and written, which the DSP does only at multiples of 128 bytes. */
    for (int i = 1; i < 4; i++) {
        if (!b[i].data || (uintptr_t)b[i].data & 127) return AEE_EBADPARM;
    }
    return hmx_prefill_gemm_q4(b[1].data, (int)n[0], b[2].data, (int)n[1], b[3].data, (int)n[2], (int)n[3], (int)n[4],
                               (int)n[5]);
}

/*
 * The loader calls this form, without a handle, when the app opens "hmx_prefill" (quic/fastrpc, src/mod_table.c). An
 * address with "_modver=1.0" would add a handle in front of the arguments, so the app must not use one.
 */
__attribute__((visibility("default"))) int hmx_prefill_skel_invoke(uint32_t call, Buffer *b) {
    switch (method_of(call)) {
        case 0:
            /* The loader itself calls with nothing at all to see whether the library answers. */
            if (!has(call, 0, 1) || !b || !b[0].data || b[0].bytes < 4) return AEE_EBADPARM;
            return hmx_prefill_open_session(b[0].data);
        case 1:
            return has(call, 3, 1) && b ? gemm(b) : AEE_EBADPARM;
        case 2:
            return has(call, 0, 0) ? hmx_prefill_close_session() : AEE_EBADPARM;
        default:
            return AEE_EUNSUPPORTED;
    }
}
