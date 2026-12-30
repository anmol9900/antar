#ifndef ANTAR_NATIVE_H
#define ANTAR_NATIVE_H
#include <stddef.h>
#include <stdint.h>

/* The engine's C interface (TensorFold, Apache 2.0; all but the first two functions are our patch). */
typedef void (*tf_token_fn)(void *ctx, const uint8_t *utf8, size_t len);
typedef struct {
    int (*generate)(const char *model_dir, const uint8_t *json, size_t len, tf_token_fn fn, void *ctx);
    void (*stop)(void);
    void (*answer_now)(void);
    void (*unload)(void);
    int (*save)(const char *path, int check);
    int (*prepare)(const char *model_dir, const char *state);
    /* Stands still between two words, with everything in place, until told to go on. NULL: this engine can't. */
    void (*pause)(int on);
    int (*standing)(void);
} engine_fns;

/* Opens the engine in this file, or gives the one that is open. NULL when the phone can't use it. Call it from the
 * engine's thread. */
const engine_fns *engine_open(const char *file);
int engine_is_stand_in(const engine_fns *e);

#ifdef ANTAR_FAKE_ENGINE
int tf_vk_chat_generate_messages(const char *model_dir, const uint8_t *json, size_t len, tf_token_fn fn, void *ctx);
void tf_vk_chat_stop(void);
void tf_vk_chat_answer_now(void);
void tf_vk_chat_unload(void);
int tf_vk_chat_save(const char *path, int check);
int tf_vk_chat_prepare(const char *model_dir, const char *state);
#endif

/* Returns non-zero to go on, 0 to cancel. */
typedef int (*progress_fn)(void *ctx, int done, int total);

/* Requantizes the draft head's 256 bf16 experts to NVFP4, as the engine's requant_mtp_nvfp4.py does.
 * gate_up: [256][1024][2048] bf16 at gate_up_off; down: [256][2048][512] bf16 at down_off.
 * Returns 0, or -errno (-ECANCELED when the callback says stop). Writes <out>.tmp, then renames it. */
int draft_head_build(const char *gate_up_path, int64_t gate_up_off, const char *down_path, int64_t down_off,
                     const char *source_name, const char *out_path, progress_fn fn, void *ctx);

/* Gives [off, off+len) back to the file system; the file keeps its length and reads zeros there. 0 or -errno. */
int punch_hole(const char *path, const int64_t *off, const int64_t *len, int n);

/* Reads about [total] bytes in blocks from random places, past Android's cache, the way the engine reads experts.
 * Returns MB/s, or -errno. */
int64_t read_speed(const char *path, int threads, size_t block, int64_t total);

/* One bf16 matrix [rows][cols] of the model and the add-on's A [rank][cols] and B [rows][rank] (bf16 or f32). */
typedef struct {
    int64_t base_off, a_off, b_off, out_off;
    int rows, cols, rank, is_f32;
    float scale;
} add_on_job;

/* Writes base + scale * B x A into an existing file. Adds to stats: the base's and the change's sums of squares, and
 * how many of the sampled weights changed their 4-bit value, of how many. 0 or -errno; -EDOM: not a number. */
int add_on_merge(const char *base_path, const char *add_on_path, const char *out_path, const add_on_job *job,
                 double stats[4]);

/* Four lines: the graphics chip's name, its Vulkan version, its driver's version, and what the driver says of itself.
 * 0 when there is none. */
int graphics_facts(char *out, size_t size);
#endif
