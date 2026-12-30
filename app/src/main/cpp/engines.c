/* The app holds two engines: its own newest one, and the one of Antar 0.8, to compare with and to fall back on. Their
 * functions have the same names, so they are opened while the app runs, and each sees only its own. */
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>

#include "native.h"

#ifdef ANTAR_FAKE_ENGINE
static const engine_fns stand_in = {
    tf_vk_chat_generate_messages, tf_vk_chat_stop, tf_vk_chat_answer_now, tf_vk_chat_unload,
    tf_vk_chat_save,              tf_vk_chat_prepare, NULL,               NULL,
};
int engine_is_stand_in(const engine_fns *e) { return e == &stand_in; }
#else
int engine_is_stand_in(const engine_fns *e) { (void)e; return 0; }
#endif

static int look_up(void *lib, engine_fns *f) {
    *(void **)&f->generate = dlsym(lib, "tf_vk_chat_generate_messages");
    *(void **)&f->stop = dlsym(lib, "tf_vk_chat_stop");
    *(void **)&f->answer_now = dlsym(lib, "tf_vk_chat_answer_now");
    *(void **)&f->unload = dlsym(lib, "tf_vk_chat_unload");
    *(void **)&f->save = dlsym(lib, "tf_vk_chat_save");
    *(void **)&f->prepare = dlsym(lib, "tf_vk_chat_prepare");
    /* The older one has neither. */
    *(void **)&f->pause = dlsym(lib, "tf_vk_chat_pause");
    *(void **)&f->standing = dlsym(lib, "tf_vk_chat_standing");
    return f->generate && f->stop && f->answer_now && f->unload && f->save && f->prepare;
}

const engine_fns *engine_open(const char *file) {
    static struct { char file[64]; engine_fns fns; } known[2];
    static int n;
    for (int i = 0; i < n; ++i) if (strcmp(known[i].file, file) == 0) return &known[i].fns;
    void *lib = n < 2 && strlen(file) < sizeof known[0].file ? dlopen(file, RTLD_NOW | RTLD_LOCAL) : NULL;
    if (lib && look_up(lib, &known[n].fns)) {
        strcpy(known[n].file, file);
        return &known[n++].fns;
    }
#ifdef ANTAR_FAKE_ENGINE
    return &stand_in;
#else
    const char *why = dlerror();
    fprintf(stderr, "ANTAR_ENGINE %s: %s\n", file, why ? why : "it lacks a function");
    return NULL;
#endif
}
