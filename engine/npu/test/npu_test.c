/* The app's side, the NPU's side and the matrix kernels as one program, with the chip itself imitated in C. */
#define __ANDROID__ 1
#include <stdlib.h>
#ifdef __hexagon__
#include "sim.h"
#endif
#include "../../TensorFold/vulkan_m1/vk_hmx_bridge.c"
#undef CDSP_DOMAIN_ID
#ifdef PREBUILT /* The app's own build of the NPU side is linked in. */
#include "tf_dsp.h"
typedef struct { void *data; size_t bytes; } Buffer;
int hmx_prefill_skel_invoke(uint32_t call, Buffer *b);
#else
#include "../../TensorFold/vulkan_m1/hmx/hmx_prefill_dsp.c"
#include "../skel.c"
#endif

#ifndef __hexagon__
double hmx_acc[32][32];
int hmx_store_clears;
static _Alignas(4096) uint8_t vtcm[2 << 20];
#define VTCM_BYTES sizeof(vtcm)
#endif
static int opens, resets;

int HAP_power_set(void *c, HAP_power_request_t *r) { (void)c; (void)r; return 0; }
int crm_query_capability(compute_res_capability_id id, unsigned *cap) { (void)id; *cap = 0; return 0; }
int compute_resource_attr_init_v2(compute_res_attr_t *a, unsigned s, unsigned v) { (void)a; (void)s; (void)v; return 0; }
int compute_resource_attr_init(compute_res_attr_t *a) { (void)a; return 0; }
int compute_resource_attr_set_vtcm_param(compute_res_attr_t *a, unsigned s, unsigned char p) { (void)a; (void)p; return s > VTCM_BYTES; }
int compute_resource_attr_set_hmx_param(compute_res_attr_t *a, unsigned char h) { (void)a; (void)h; return 0; }
unsigned compute_resource_acquire(compute_res_attr_t *a, unsigned t) { (void)a; (void)t; return 1; }
void *compute_resource_attr_get_vtcm_ptr(compute_res_attr_t *a) { (void)a; return vtcm; }
int compute_resource_release(unsigned id) { (void)id; return 0; }
int crm_hmx_lock4(unsigned a, unsigned **b, unsigned c) { (void)a; (void)b; (void)c; return 1; }
int crm_hmx_unlock4(unsigned a, unsigned *b) { (void)a; (void)b; return 1; }
int crm_hmx_lock3(unsigned a, compute_res_hmx_type_t b, compute_res_hmx_mutex_t *c, unsigned d) { (void)a; (void)b; (void)c; (void)d; return 1; }
int crm_hmx_unlock3(unsigned a, compute_res_hmx_type_t b, compute_res_hmx_mutex_t *c) { (void)a; (void)b; (void)c; return 1; }
int compute_resource_hmx_lock(unsigned id) { (void)id; return 0; }
int compute_resource_hmx_unlock(unsigned id) { (void)id; return 0; }

static int given, closed, ended;
static void *give(int heap, uint32_t flags, int size) { (void)heap; (void)flags; given++; return _aligned_malloc((size_t)size, 4096); }
static void take(void *p) { given--; _aligned_free(p); }
static void nothing(void) {}
static int control(uint32_t r, void *d, uint32_t n) { (void)d; (void)n; if (r == 7) resets++; return 0; }
static int open_it(const char *n, remote_handle *h) { (void)n; opens++; if (!resets) return RPC_ECONNRESET; *h = 5; return 0; }
static int close_it(remote_handle h) { (void)h; closed++; return 0; }
static int invoke(remote_handle h, uint32_t sc, remote_arg *a) {
    (void)h;
    if ((sc >> 24 & 15) == 2) ended++;
    return hmx_prefill_skel_invoke(sc, (Buffer *)a);
}

/* What the engine finds in the phone's libcdsprpc.so. */
void *fake_symbol(const char *name) {
    if (!strcmp(name, "remote_session_control")) return control;
    if (!strcmp(name, "remote_handle_open")) return open_it;
    if (!strcmp(name, "remote_handle_invoke")) return invoke;
    if (!strcmp(name, "remote_handle_close")) return close_it;
    if (!strcmp(name, "rpcmem_alloc")) return give;
    if (!strcmp(name, "rpcmem_free")) return take;
    return nothing;
}

/* Arguments: what tf_hmx_init must answer, then "clears" for a chip whose store empties the sum. */
int main(int argc, char **argv) {
#ifdef __hexagon__
    (void)argc;
    (void)argv;
    int want = 0;
    sim_start();
#else
    int want = atoi(argv[1]);
    hmx_store_clears = argc > 2;
    /* Left by another program. */
    for (int i = 0; i < 1024; i++) hmx_acc[i / 32][i % 32] = 3;
#endif
    int rc = tf_hmx_init();
    int ready = tf_hmx_ready(), kept = given;
    fprintf(stderr, "init=%d ready=%d after %d opens and %d reset, buffers %d, ended %d, closed %d\n", rc, ready, opens, resets, kept, ended, closed);
    int ok = rc == want && ready == (rc == 0) && resets == 1;
    if (rc == 0) {
        ok = ok && kept == 2 && !closed;
        tf_hmx_shutdown();
    }
    /* Used, refused or switched off: nothing may stay open. */
    ok = ok && given == 0 && ended == 1 && closed == 1 && !tf_hmx_ready();
    fprintf(stderr, ok ? "as it should be\n" : "NOT AS IT SHOULD BE\n");
    return !ok;
}
