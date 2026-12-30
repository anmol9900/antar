#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <malloc.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "native.h"

/* The engine in use. The engine's thread changes it; "stop" and "pause" come from any thread. */
static const engine_fns *_Atomic engine;

typedef struct {
    JNIEnv *env;
    jobject target;
    jmethodID method;
} callback_ctx;

/* Text goes up as bytes: NewStringUTF wants Java's modified UTF-8 and aborts on emoji or a half-written letter. */
static void on_text(void *opaque, const uint8_t *utf8, size_t len) {
    callback_ctx *c = opaque;
    JNIEnv *env = c->env;
    if ((*env)->ExceptionCheck(env)) return;
    jbyteArray arr = (*env)->NewByteArray(env, (jsize)len);
    if (!arr) return;
    (*env)->SetByteArrayRegion(env, arr, 0, (jsize)len, (const jbyte *)utf8);
    (*env)->CallVoidMethod(env, c->target, c->method, arr);
    (*env)->DeleteLocalRef(env, arr);
    if ((*env)->ExceptionCheck(env)) atomic_load(&engine)->stop();
}

static int on_progress(void *opaque, int done, int total) {
    callback_ctx *c = opaque;
    jboolean go = (*c->env)->CallBooleanMethod(c->env, c->target, c->method, done, total);
    return !(*c->env)->ExceptionCheck(c->env) && go;
}

#define FN(ret, name) JNIEXPORT ret JNICALL Java_com_kaaldhwani_antar_engine_NativeEngine_##name

/* Opens an engine and uses it from now on. The one before must have been unloaded. */
FN(jboolean, choose)(JNIEnv *env, jobject self, jstring file) {
    (void)self;
    const char *f = (*env)->GetStringUTFChars(env, file, NULL);
    if (!f) return JNI_FALSE;
    const engine_fns *e = engine_open(f);
    (*env)->ReleaseStringUTFChars(env, file, f);
    if (e) atomic_store(&engine, e);
    return e != NULL;
}

FN(jboolean, isStandIn)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    return engine_is_stand_in(atomic_load(&engine));
}

FN(jboolean, canStandStill)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    const engine_fns *e = atomic_load(&engine);
    return e && e->pause && e->standing;
}

FN(void, standStill)(JNIEnv *env, jobject self, jboolean on) {
    (void)env; (void)self;
    const engine_fns *e = atomic_load(&engine);
    if (e && e->pause) e->pause(on);
}

FN(jboolean, standing)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    const engine_fns *e = atomic_load(&engine);
    return e && e->standing && e->standing();
}

FN(void, setEnv)(JNIEnv *env, jobject self, jstring name, jstring value) {
    (void)self;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    if (!n) return;
    if (value) {
        const char *v = (*env)->GetStringUTFChars(env, value, NULL);
        if (v) { setenv(n, v, 1); (*env)->ReleaseStringUTFChars(env, value, v); }
    } else {
        unsetenv(n);
    }
    (*env)->ReleaseStringUTFChars(env, name, n);
}

/* Points stderr, where the engine writes its measurements, at a pipe and returns the reading end. */
FN(jint, captureStderr)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    int p[2];
    if (pipe2(p, O_CLOEXEC) != 0) return -errno;
    if (dup2(p[1], STDERR_FILENO) < 0) { int e = errno; close(p[0]); close(p[1]); return -e; }
    close(p[1]);
    /* A full pipe must never stall the engine: lose the line instead. */
    fcntl(STDERR_FILENO, F_SETFL, fcntl(STDERR_FILENO, F_GETFL) | O_NONBLOCK);
    return p[0];
}

FN(jint, generate)(JNIEnv *env, jobject self, jstring dir, jbyteArray json, jobject sink) {
    (void)self;
    callback_ctx c = {env, sink, (*env)->GetMethodID(env, (*env)->GetObjectClass(env, sink), "onText", "([B)V")};
    const engine_fns *e = atomic_load(&engine);
    if (!c.method || !e) return 1;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    jsize len = (*env)->GetArrayLength(env, json);
    uint8_t *buf = malloc((size_t)len + 1);
    int rc = 1;
    if (d && buf) {
        (*env)->GetByteArrayRegion(env, json, 0, len, (jbyte *)buf);
        rc = e->generate(d, buf, (size_t)len, on_text, &c);
    }
    free(buf);
    if (d) (*env)->ReleaseStringUTFChars(env, dir, d);
    return rc;
}

FN(void, stop)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    const engine_fns *e = atomic_load(&engine);
    if (e) e->stop();
}

FN(void, answerNow)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    const engine_fns *e = atomic_load(&engine);
    if (e) e->answer_now();
}

FN(void, unload)(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    const engine_fns *e = atomic_load(&engine);
    if (e) e->unload();
    mallopt(M_PURGE, 0); /* hand the freed heap pages back to Android now */
}

FN(jint, save)(JNIEnv *env, jobject self, jstring path, jboolean check) {
    (void)self;
    const engine_fns *e = atomic_load(&engine);
    const char *p = e ? (*env)->GetStringUTFChars(env, path, NULL) : NULL;
    if (!p) return 3;
    jint rc = e->save(p, check);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return rc;
}

FN(jint, prepare)(JNIEnv *env, jobject self, jstring dir, jstring state) {
    (void)self;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL), *s = (*env)->GetStringUTFChars(env, state, NULL);
    const engine_fns *e = atomic_load(&engine);
    jint rc = d && s && e ? e->prepare(d, s) : 1;
    if (d) (*env)->ReleaseStringUTFChars(env, dir, d);
    if (s) (*env)->ReleaseStringUTFChars(env, state, s);
    return rc;
}

FN(jint, buildDraftHead)(JNIEnv *env, jobject self, jstring guPath, jlong guOff, jstring dnPath, jlong dnOff,
                         jstring source, jstring out, jobject progress) {
    (void)self;
    callback_ctx c = {env, progress,
                      (*env)->GetMethodID(env, (*env)->GetObjectClass(env, progress), "onProgress", "(II)Z")};
    if (!c.method) return -EINVAL;
    const char *a = (*env)->GetStringUTFChars(env, guPath, NULL), *b = (*env)->GetStringUTFChars(env, dnPath, NULL);
    const char *s = (*env)->GetStringUTFChars(env, source, NULL), *o = (*env)->GetStringUTFChars(env, out, NULL);
    int rc = a && b && s && o ? draft_head_build(a, guOff, b, dnOff, s, o, on_progress, &c) : -ENOMEM;
    if (a) (*env)->ReleaseStringUTFChars(env, guPath, a);
    if (b) (*env)->ReleaseStringUTFChars(env, dnPath, b);
    if (s) (*env)->ReleaseStringUTFChars(env, source, s);
    if (o) (*env)->ReleaseStringUTFChars(env, out, o);
    return rc;
}

FN(jint, punch)(JNIEnv *env, jobject self, jstring path, jlongArray offs, jlongArray lens) {
    (void)self;
    jsize n = (*env)->GetArrayLength(env, offs);
    if (n != (*env)->GetArrayLength(env, lens)) return -EINVAL;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    jlong *o = (*env)->GetLongArrayElements(env, offs, NULL), *l = (*env)->GetLongArrayElements(env, lens, NULL);
    int rc = p && o && l ? punch_hole(p, (const int64_t *)o, (const int64_t *)l, n) : -ENOMEM;
    if (o) (*env)->ReleaseLongArrayElements(env, offs, o, JNI_ABORT);
    if (l) (*env)->ReleaseLongArrayElements(env, lens, l, JNI_ABORT);
    if (p) (*env)->ReleaseStringUTFChars(env, path, p);
    return rc;
}

FN(jlong, readSpeed)(JNIEnv *env, jobject self, jstring path, jint threads, jint block, jlong total) {
    (void)self;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return -ENOMEM;
    jlong mbps = read_speed(p, threads, (size_t)block, total);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return mbps;
}

/* where: base, a, b and out offsets. shape: rows, cols, rank, is_f32. */
FN(jint, mergeAddOn)(JNIEnv *env, jobject self, jstring base, jstring addOn, jstring out, jlongArray where,
                     jintArray shape, jfloat scale, jdoubleArray stats) {
    (void)self;
    if ((*env)->GetArrayLength(env, where) != 4 || (*env)->GetArrayLength(env, shape) != 4 ||
        (*env)->GetArrayLength(env, stats) != 4) return -EINVAL;
    jlong w[4];
    jint s[4];
    jdouble t[4];
    (*env)->GetLongArrayRegion(env, where, 0, 4, w);
    (*env)->GetIntArrayRegion(env, shape, 0, 4, s);
    (*env)->GetDoubleArrayRegion(env, stats, 0, 4, t);
    add_on_job job = {w[0], w[1], w[2], w[3], s[0], s[1], s[2], s[3], scale};
    const char *a = (*env)->GetStringUTFChars(env, base, NULL), *b = (*env)->GetStringUTFChars(env, addOn, NULL);
    const char *o = (*env)->GetStringUTFChars(env, out, NULL);
    int rc = a && b && o ? add_on_merge(a, b, o, &job, t) : -ENOMEM;
    if (a) (*env)->ReleaseStringUTFChars(env, base, a);
    if (b) (*env)->ReleaseStringUTFChars(env, addOn, b);
    if (o) (*env)->ReleaseStringUTFChars(env, out, o);
    (*env)->SetDoubleArrayRegion(env, stats, 0, 4, t);
    return rc;
}

FN(jstring, graphics)(JNIEnv *env, jobject self) {
    (void)self;
    char facts[1024];
    return graphics_facts(facts, sizeof facts) ? (*env)->NewStringUTF(env, facts) : NULL;
}
