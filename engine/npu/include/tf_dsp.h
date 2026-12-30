/*
 * The few names of the Hexagon DSP's system software that hmx_prefill_dsp.c calls, so it builds without Qualcomm's
 * SDK. Layouts and values follow Qualcomm's public documentation (80-77512-1, HAP_power.h and HAP_compute_res.h) and
 * were checked against npu-cleanroom-kit's include/tf_hap.h (MIT, (c) 2026 npu-cleanroom-kit contributors).
 *
 * The compute_resource_* functions are weak: a phone without one of them answers "not supported" and the engine reads
 * the prompt on the GPU.
 */
#ifndef TF_DSP_H
#define TF_DSP_H

#include <stddef.h>
#include <stdint.h>

typedef int AEEResult;
#define AEE_SUCCESS 0
#define AEE_EFAILED 1
#define AEE_ENOMEMORY 2
#define AEE_EBADPARM 14
#define AEE_EUNSUPPORTED 20
#define AEE_ERESOURCENOTFOUND 40
#define TRUE 1
#define FALSE 0

typedef unsigned char boolean;

#define DSP_IMPORT extern __attribute__((visibility("default")))
#define DSP_WEAK extern __attribute__((weak, visibility("default")))

/* --- Clock and power --- */

typedef enum { HAP_power_set_HVX = 2, HAP_power_set_DCVS_v3 = 12, HAP_power_set_HMX = 13 } HAP_Power_request_type;
typedef enum { HAP_DCVS_V2_PERFORMANCE_MODE = 0x10 } HAP_power_dcvs_v2_payload_option;
typedef enum { HAP_DCVS_VCORNER_DISABLE = 0, HAP_DCVS_VCORNER_MAX = 255 } HAP_dcvs_voltage_corner_t;

typedef struct {
    HAP_dcvs_voltage_corner_t target_corner, min_corner, max_corner;
    uint32_t param1, param2, param3;
} HAP_dcvs_params_t;

typedef struct {
    boolean set_dcvs_enable, dcvs_enable;
    HAP_power_dcvs_v2_payload_option dcvs_option;
    boolean set_latency;
    uint32_t latency;
    boolean set_core_params;
    HAP_dcvs_params_t core_params;
    boolean set_bus_params;
    HAP_dcvs_params_t bus_params;
    boolean set_dcvs_v3_params;
    uint32_t dcvs_v3_params[6];
    boolean set_sleep_disable;
    unsigned char sleep_disable;
} HAP_power_dcvs_v3_payload;

typedef struct { boolean power_up; } HAP_power_unit_payload;

typedef struct {
    HAP_Power_request_type type;
    union {
        HAP_power_unit_payload hvx, hmx;
        HAP_power_dcvs_v3_payload dcvs_v3;
        uint64_t size_of_the_real_union[14];
    };
} HAP_power_request_t;

DSP_IMPORT int HAP_power_set(void *context, HAP_power_request_t *request);

/* --- The matrix unit and its fast memory --- */

#define HAP_COMPUTE_RES_NOT_SUPPORTED ((int)0x80000404U)
#define HAP_COMPUTE_RES_AUTONOMOUS_PREEMPTION 2U
#define HAP_COMPUTE_RES_HMX_LOCK4 16U

typedef enum { HAP_COMPUTE_RES_PREEMPTION_CAPABILITY = 1 } compute_res_capability_id;
typedef enum { HAP_COMPUTE_RES_HMX_NON_SHARED = 0, HAP_COMPUTE_RES_HMX_SHARED = 1 } compute_res_hmx_type_t;
typedef struct { unsigned long long attributes[20]; } compute_res_attr_t;
typedef struct {
    void *mutex;
    void (*lock)(void *mutex);
    void (*unlock)(void *mutex);
} compute_res_hmx_mutex_t;

/* Hexagon stores a small enum in one byte; the structs above are wrong if a build turns that off. */
_Static_assert(sizeof(HAP_Power_request_type) == 1 && sizeof(HAP_dcvs_voltage_corner_t) == 1, "short enums");
_Static_assert(sizeof(HAP_dcvs_params_t) == 16, "clock settings");
_Static_assert(sizeof(HAP_power_dcvs_v3_payload) == 80, "power settings");
_Static_assert(sizeof(HAP_power_request_t) == 120, "power request");
_Static_assert(offsetof(HAP_power_request_t, dcvs_v3) == 8, "power request");
_Static_assert(sizeof(compute_res_attr_t) == 160 && sizeof(compute_res_hmx_mutex_t) == 12, "matrix unit");

DSP_WEAK int crm_query_capability(compute_res_capability_id id, unsigned int *capability);
DSP_WEAK int compute_resource_attr_init_v2(compute_res_attr_t *a, unsigned int size, unsigned int version);
DSP_WEAK int compute_resource_attr_init(compute_res_attr_t *a);
DSP_WEAK int compute_resource_attr_set_vtcm_param(compute_res_attr_t *a, unsigned int size, unsigned char one_page);
DSP_WEAK int compute_resource_attr_set_hmx_param(compute_res_attr_t *a, unsigned char hmx);
DSP_WEAK unsigned int compute_resource_acquire(compute_res_attr_t *a, unsigned int timeout);
DSP_WEAK void *compute_resource_attr_get_vtcm_ptr(compute_res_attr_t *a);
DSP_WEAK int compute_resource_release(unsigned int id);
DSP_WEAK int crm_hmx_lock4(unsigned int id, unsigned int **busy, unsigned int timeout);
DSP_WEAK int crm_hmx_unlock4(unsigned int id, unsigned int *busy);
DSP_WEAK int crm_hmx_lock3(unsigned int id, compute_res_hmx_type_t t, compute_res_hmx_mutex_t *m, unsigned int timeout);
DSP_WEAK int crm_hmx_unlock3(unsigned int id, compute_res_hmx_type_t t, compute_res_hmx_mutex_t *m);
DSP_WEAK int compute_resource_hmx_lock(unsigned int id);
DSP_WEAK int compute_resource_hmx_unlock(unsigned int id);

#define DSP_CALL(name, ...) (name ? name(__VA_ARGS__) : HAP_COMPUTE_RES_NOT_SUPPORTED)

static inline int HAP_compute_res_query_capability(compute_res_capability_id id, unsigned int *capability) {
    return DSP_CALL(crm_query_capability, id, capability);
}
static inline int HAP_compute_res_attr_init(compute_res_attr_t *a) {
    if (DSP_CALL(compute_resource_attr_init_v2, a, sizeof(*a), 0x0300U) == 0) return 0;
    return DSP_CALL(compute_resource_attr_init, a);
}
static inline int HAP_compute_res_attr_set_vtcm_param(compute_res_attr_t *a, unsigned int size, unsigned char one_page) {
    return DSP_CALL(compute_resource_attr_set_vtcm_param, a, size, one_page);
}
static inline int HAP_compute_res_attr_set_hmx_param(compute_res_attr_t *a, unsigned char hmx) {
    return DSP_CALL(compute_resource_attr_set_hmx_param, a, hmx);
}
static inline unsigned int HAP_compute_res_acquire(compute_res_attr_t *a, unsigned int timeout) {
    return compute_resource_acquire ? compute_resource_acquire(a, timeout) : 0U;
}
static inline void *HAP_compute_res_attr_get_vtcm_ptr(compute_res_attr_t *a) {
    return compute_resource_attr_get_vtcm_ptr ? compute_resource_attr_get_vtcm_ptr(a) : NULL;
}
static inline int HAP_compute_res_release(unsigned int id) { return DSP_CALL(compute_resource_release, id); }
static inline int HAP_compute_res_hmx_lock4(unsigned int id, unsigned int **busy, unsigned int timeout) {
    return DSP_CALL(crm_hmx_lock4, id, busy, timeout);
}
static inline int HAP_compute_res_hmx_unlock4(unsigned int id, unsigned int *busy) {
    return DSP_CALL(crm_hmx_unlock4, id, busy);
}
static inline int HAP_compute_res_hmx_lock3(
    unsigned int id, compute_res_hmx_type_t t, compute_res_hmx_mutex_t *m, unsigned int timeout) {
    return DSP_CALL(crm_hmx_lock3, id, t, m, timeout);
}
static inline int HAP_compute_res_hmx_unlock3(unsigned int id, compute_res_hmx_type_t t, compute_res_hmx_mutex_t *m) {
    return DSP_CALL(crm_hmx_unlock3, id, t, m);
}
static inline int HAP_compute_res_hmx_lock(unsigned int id) { return DSP_CALL(compute_resource_hmx_lock, id); }
static inline int HAP_compute_res_hmx_unlock(unsigned int id) { return DSP_CALL(compute_resource_hmx_unlock, id); }

/* --- What the app calls (hmx_prefill.idl) --- */

AEEResult hmx_prefill_open_session(int *lock_api_used);
AEEResult hmx_prefill_gemm_q4(const unsigned short *A_fp16, int A_fp16Len, const unsigned char *B_q4, int B_q4Len,
                              unsigned short *C_fp16, int C_fp16Len, int M, int K, int N);
AEEResult hmx_prefill_close_session(void);

#endif
