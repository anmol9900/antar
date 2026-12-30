/* Asks the engine questions the way the app does, through the same exported functions, from a script of orders:
 *
 *   engine_run <libtensorfold_vulkan.so> <model folder> < orders
 *
 *   set NAME VALUE | unset NAME     a setting, as the app gives it
 *   new                             a new chat
 *   ask TEXT                        a question; the reply joins the chat
 *   long N TEXT                     the same, with N made-up letters before it
 *   stop N                          the next question is stopped after N pieces of its reply
 *   stopms N                        the next question is stopped after N milliseconds
 *   pause N MS                      the next question stands still for so long after N pieces of its reply
 *   tell TEXT                       a word from the app to the model, after its reply
 *   more                            the model goes on without a question
 *   ahead                           reads the chat up to the next question, as the app does while nobody waits
 *   again                           the last question once more, as the app does to go on with a reply that was stopped
 *   save FILE CHECK | load FILE     the chat's memory (CHECK 1: prove the file)
 *   unload                          let the engine go
 *   use LIBRARY                     go on with another engine in the same process, as the app does; unload first
 *   dirty                           leave junk where the engine will put its variables, as another engine does
 *   say TEXT                        a heading
 *
 * One line per question goes to stdout: a number that stands for the reply, its length, and the time. SHOW=400 in the
 * environment also prints the first 400 letters of each. The engine's own lines go to stderr. Never part of the app. */
#include <dlfcn.h>
#include <malloc.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

typedef void (*Say)(void *, const uint8_t *, size_t);
static int (*ask_engine)(const char *, const uint8_t *, size_t, Say, void *);
static void (*stop_engine)(void), (*unload_engine)(void), (*pause_engine)(int);
static int (*standing)(void);
static int (*save_engine)(const char *, int), (*prepare_engine)(const char *, const char *);
static char chat[4 << 20], reply[1 << 20], think[1 << 20], answer[1 << 20], last[1 << 20];
static size_t chat_len, reply_len, last_at;
static int stop_after, stop_ms, pause_after, pause_ms, stood, pieces, last_more;

static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (double)t.tv_sec + (double)t.tv_nsec / 1e9;
}
static void nap(int ms) {
    struct timespec t = { ms / 1000, (ms % 1000) * 1000000L };
    nanosleep(&t, NULL);
}
static void *stop_later(void *arg) {
    nap((int)(intptr_t)arg);
    stop_engine();
    return NULL;
}
static void *go_later(void *arg) {
    nap((int)(intptr_t)arg);
    stood = standing();
    pause_engine(0);
    return NULL;
}
static void later(void *(*what)(void *), int ms) {
    pthread_t t;
    if (pthread_create(&t, NULL, what, (void *)(intptr_t)ms) == 0) pthread_detach(t);
}
static void hear(void *ctx, const uint8_t *text, size_t len) {
    (void)ctx;
    if (len >= sizeof reply) len = sizeof reply - 1;
    memcpy(reply, text, len);
    reply[reply_len = len] = 0;
    if (++pieces == stop_after && stop_engine) stop_engine();
    if (pieces == pause_after && pause_engine) {
        pause_engine(1);
        later(go_later, pause_ms);
    }
}
static void quoted(const char *s) {
    chat[chat_len++] = '"';
    for (; *s && chat_len < sizeof chat - 16; ++s) {
        unsigned char c = (unsigned char)*s;
        if (c == '"' || c == '\\') { chat[chat_len++] = '\\'; chat[chat_len++] = (char)c; }
        else if (c < 32) chat_len += (size_t)sprintf(chat + chat_len, "\\u%04x", c);
        else chat[chat_len++] = (char)c;
    }
    chat[chat_len++] = '"';
}
static void add(const char *s) { chat_len += (size_t)sprintf(chat + chat_len, "%s", s); }
static uint64_t number(const char *s, size_t n) {
    uint64_t h = 1469598103934665603ull;
    for (size_t i = 0; i < n; ++i) h = (h ^ (uint8_t)s[i]) * 1099511628211ull;
    return h;
}
static void message(const char *role, const char *text) {
    add(chat_len == 0 ? "[{\"role\":\"" : ",{\"role\":\"");
    add(role);
    add("\",\"content\":");
    quoted(text);
    add("}");
}
static void ahead(const char *model) {
    const size_t keep = chat_len;
    message("user", "?");
    add("]");
    setenv("TF_VK_READ_AHEAD", "1", 1);
    printf("ahead rc=%d\n", ask_engine(model, (const uint8_t *)chat, chat_len, hear, NULL));
    unsetenv("TF_VK_READ_AHEAD");
    chat_len = keep;
}
static void ask(const char *model, const char *text) {
    last_at = chat_len;
    last_more = !text;
    if (text && text != last) snprintf(last, sizeof last, "%s", text);
    if (text) message("user", text);
    reply_len = 0;
    pieces = 0;
    reply[0] = 0;
    const size_t keep = chat_len;
    add("]");
    const double t = now();
    stood = 0;
    if (stop_ms) later(stop_later, stop_ms);
    const int rc = ask_engine(model, (const uint8_t *)chat, chat_len, hear, NULL);
    printf("reply %016llx letters=%zu pieces=%d rc=%d %.1f s%s\n", (unsigned long long)number(reply, reply_len), reply_len, pieces, rc, now() - t, stood ? ", stood still" : "");
    fflush(stdout);
    if (getenv("SHOW")) { printf("[[%.*s]]\n", atoi(getenv("SHOW")), reply); fflush(stdout); }
    chat_len = keep;
    stop_after = stop_ms = pause_after = 0;
    const char *said = reply, *end;
    int thought = !strncmp(reply, "<think>", 7);
    if (thought) {
        said = reply + 7;
        end = strstr(said, "</think>");
        snprintf(think, sizeof think, "%.*s", end ? (int)(end - said) : (int)strlen(said), said);
        snprintf(answer, sizeof answer, "%s", end ? end + 8 : "");
    } else {
        snprintf(answer, sizeof answer, "%s", reply);
    }
    add(",{\"role\":\"assistant\",");
    if (thought) { add("\"reasoning_content\":"); quoted(think); add(","); }
    add("\"content\":");
    quoted(answer);
    add("}");
}

static __attribute__((noinline)) void dirty(void) {
    volatile unsigned char junk[2 << 20];
    for (size_t i = 0; i < sizeof junk; ++i) junk[i] = 0xA5;
}

/* As in the app, a library stays open. */
static int use(const char *file) {
    void *lib = dlopen(file, RTLD_NOW | RTLD_LOCAL);
    if (!lib) return fprintf(stderr, "%s\n", dlerror()), 0;
    *(void **)&ask_engine = dlsym(lib, "tf_vk_chat_generate_messages");
    *(void **)&stop_engine = dlsym(lib, "tf_vk_chat_stop");
    *(void **)&unload_engine = dlsym(lib, "tf_vk_chat_unload");
    *(void **)&save_engine = dlsym(lib, "tf_vk_chat_save");
    *(void **)&prepare_engine = dlsym(lib, "tf_vk_chat_prepare");
    *(void **)&pause_engine = dlsym(lib, "tf_vk_chat_pause");
    *(void **)&standing = dlsym(lib, "tf_vk_chat_standing");
    if (!ask_engine) fprintf(stderr, "no engine in %s\n", file);
    return ask_engine != NULL;
}

int main(int argc, char **argv) {
    if (argc < 3) return fprintf(stderr, "engine_run <library> <model> < orders\n"), 2;
    mallopt(M_DECAY_TIME, 1); /* Android does so for apps: freed memory is handed out again with what was in it */
    if (!use(argv[1])) return 1;
    static char line[1 << 20], text[1 << 20];
    while (fgets(line, sizeof line, stdin)) {
        line[strcspn(line, "\r\n")] = 0;
        char *rest = strchr(line, ' ');
        if (rest) *rest++ = 0; else rest = line + strlen(line);
        if (!line[0] || line[0] == '#') continue;
        if (!strcmp(line, "set")) {
            char *v = strchr(rest, ' ');
            if (v) *v++ = 0;
            setenv(rest, v ? v : "", 1);
        } else if (!strcmp(line, "unset")) unsetenv(rest);
        else if (!strcmp(line, "new")) chat_len = 0;
        else if (!strcmp(line, "say")) { printf("%s\n", rest); fprintf(stderr, "== %s\n", rest); }
        else if (!strcmp(line, "stop")) stop_after = atoi(rest);
        else if (!strcmp(line, "stopms")) stop_ms = atoi(rest);
        else if (!strcmp(line, "pause")) sscanf(rest, "%d %d", &pause_after, &pause_ms);
        else if (!strcmp(line, "again")) { chat_len = last_at; ask(argv[2], last_more ? NULL : last); }
        else if (!strcmp(line, "tell")) message("system", rest);
        else if (!strcmp(line, "more")) ask(argv[2], NULL);
        else if (!strcmp(line, "ahead")) ahead(argv[2]);
        else if (!strcmp(line, "ask")) ask(argv[2], rest);
        else if (!strcmp(line, "long")) {
            size_t n = (size_t)strtoul(rest, &rest, 10), i = 0;
            uint32_t r = 12345;
            for (; i < n; ++i) { r = r * 1664525u + 1013904223u; text[i] = (r >> 24) % 6 ? (char)('a' + (r >> 16) % 26) : ' '; }
            snprintf(text + i, sizeof text - i, "%s", rest);
            ask(argv[2], text);
        } else if (!strcmp(line, "save")) {
            char *v = strchr(rest, ' ');
            if (v) *v++ = 0;
            printf("saved rc=%d\n", save_engine ? save_engine(rest, v ? atoi(v) : 0) : -1);
        } else if (!strcmp(line, "load")) printf("loaded rc=%d\n", prepare_engine ? prepare_engine(argv[2], rest) : -1);
        else if (!strcmp(line, "unload")) { if (unload_engine) unload_engine(); mallopt(M_PURGE, 0); }
        else if (!strcmp(line, "dirty")) dirty();
        else if (!strcmp(line, "use")) { if (!use(rest)) return 1; }
        else return fprintf(stderr, "unknown order: %s\n", line), 2;
        fflush(stdout);
    }
    if (unload_engine) unload_engine();
    return 0;
}
