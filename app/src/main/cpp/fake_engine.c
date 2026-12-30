/* Stand-in for the emulator: streams a canned reply and prints the lines the real engine prints. No model. */
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "native.h"

static atomic_int stopped, answer_now;

/* Shaped like a real answer, to see how the app lays one out and types it. */
static const char *long_reply =
    "A parkour webgame sounds fun! Here's what I'd need to help you **build** or *fix* it:\n\n"
    "**1. The tech stack**\n- What languages are you using? (HTML/CSS/JavaScript, Phaser, Unity WebGL)\n"
    "- Is it a **2D** or **3D** game?\n\n"
    "### 2. The core mechanics\n\n1. Jumping and wall-running\n2. Sliding under obstacles\n   - with `slide_time` in seconds\n"
    "3. Timers and checkpoints\n\n"
    "| Move | Key |\n|------|-----|\n| Jump | Space |\n| Slide | Shift |\n\n"
    "A first jump could look like this:\n\n```js\nif (keys.space && player.onGround) {\n  player.vy = -12;\n}\n```\n\n"
    "> Paste the code straight into the chat.\n\n---\n\nWould you like to start with the **jump**? 42 ideas are waiting.";
static char loaded[64];

/* The conversation it "remembers", to see that the app never changes what was already read. */
static char *held;

static int number(const char *name, int otherwise) {
    const char *v = getenv(name);
    return v ? atoi(v) : otherwise;
}

static int on(const char *name) { return number(name, 0) == 1; }

static void load(const char *cache) {
    if (strcmp(cache, loaded) == 0) return;
    usleep(300000);
    snprintf(loaded, sizeof loaded, "%s", cache);
    if (on("TF_VK_PREFILL_GPU_MB")) fprintf(stderr, "VK_PREFILL_GPU_MB on=1\n");
    fprintf(stderr, "VK_ENGINE_READY layers=40 cache_slots=%d banks=2 cache_mb=%s rss_mb=4100 swap_mb=0 max_ctx=4096 "
                    "mtp=%d q4=1 exp_bits=2 pf=%d chunks=2 evict=lfu prefill_chunk=256 hmx_prefill=0 pf_hist=%d\n",
            atoi(cache), cache, number("TF_VK_MTP", 1), number("TF_VK_PF_MAX", 2), on("TF_VK_PF_HIST"));
}

/* Some settings make it a little faster, and no two rounds are alike: something for the speed test to find. */
static double speed(void) {
    static unsigned round;
    double s = 16.0 + (round++ * 7 % 5) * 0.15;
    if (on("TF_VK_PF_HIST")) s *= 1.08;
    if (number("TF_VK_PF_MAX", 2) == 8) s *= 0.85;
    if (number("TF_VK_CACHE_MB", 0) >= 2048) s *= 1.06;
    return number("TF_VK_MTP", 1) ? s : s * 0.6;
}

static const char *cache_mb(void) {
    const char *c = getenv("TF_VK_CACHE_MB");
    return c ? c : "0";
}

static char *read_all(const char *path) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    char *s = calloc(1, 1 << 20);
    if (s) s[fread(s, 1, (1 << 20) - 1, f)] = 0;
    fclose(f);
    return s;
}

/* How much of the new conversation is known already: all of the held one but its closing bracket, or nothing. */
static size_t known(const char *json, const char *was) {
    size_t n = was ? strlen(was) : 0;
    return n > 1 && strncmp(json, was, n - 1) == 0 ? n - 1 : 0;
}

/* The held one, or the longest of the saved ones that fits. */
static size_t known_or_loaded(const char *json, const char **from) {
    size_t best = known(json, held);
    *from = best ? "memory" : "nothing";
    if (best) return best;
    const char *list = getenv("TF_VK_STATE_FILES");
    char *paths = strdup(list ? list : ""), *next = paths;
    for (char *p; (p = strsep(&next, "\n"));) {
        char *s = *p ? read_all(p) : NULL;
        size_t n = s ? known(json, s) : 0;
        if (n > best) { best = n; *from = "file"; }
        free(s);
    }
    free(paths);
    return best;
}

/* Asks for a tool the way Qwen does: one call per round, by the number of answers already in the conversation. */
static const char *tool_reply(const char *json) {
    static const char *repo[] = {
        "I'll get the project first.\n\n<tool_call>\n<function=get_repo>\n<parameter=repo>\noctocat/Hello-World\n</parameter>\n</function>\n</tool_call>",
        "<tool_call>\n<function=read_file>\n<parameter=path>\nREADME\n</parameter>\n</function>\n</tool_call>",
        ("<tool_call>\n<function=edit_file>\n<parameter=path>\nREADME\n</parameter>\n<parameter=old>\nHello World!\n</parameter>\n"
        "<parameter=new>\nHello Antar!\n</parameter>\n</function>\n</tool_call>"),
        "The project holds **one file**, and I suggested a new greeting for it."};
    static const char *wiki[] = {
        "<tool_call>\n<function=search>\n<parameter=query>\nsitar\n</parameter>\n<parameter=where>\nwikipedia\n</parameter>\n</function>\n</tool_call>",
        "<tool_call>\n<function=open_page>\n<parameter=url>\nhttps://en.wikipedia.org/wiki/Sitar\n</parameter>\n<parameter=find>\nstrings\n</parameter>\n</function>\n</tool_call>",
        "The sitar has **18 to 21 strings**, as the page says."};
    static const char *facts[] = {
        "<tool_call>\n<function=search>\n<parameter=query>\nhow many strings does a sitar have\n</parameter>\n<parameter=where>\nweb\n</parameter>\n</function>\n</tool_call>",
        "**True.** A sitar has 18 to 21 strings.\n\nSources:\n- [Wikipedia](https://en.wikipedia.org/wiki/Sitar)\nConfidence: 9/10, from sources: 8/10"};
    if (!strstr(json, "# Tools")) return NULL;
    int n = 0;
    /* Only for the newest question, so that each one starts afresh. */
    const char *from = json;
    for (const char *p = json; (p = strstr(p, "\"role\":\"user\"")); p++) from = p;
    for (const char *p = from; (p = strstr(p, "\"role\":\"tool\"")); p++) n++;
    /* A model that is stuck: it makes the same search until it is told, by the person's side, to answer. */
    if (strstr(json, "same search")) return strstr(from, "Answer the person now") ? "I could not find more." : facts[0];
    if (strstr(json, "fact check")) return facts[n < 1 ? n : 1];
    if (strstr(json, "greeting")) return repo[n < 3 ? n : 3];
    if (strstr(json, "sitar strings")) return wiki[n < 2 ? n : 2];
    return NULL;
}

int tf_vk_chat_generate_messages(const char *dir, const uint8_t *json, size_t len, tf_token_fn fn, void *ctx) {
    (void)dir;
    const char *text =
        "This is the emulator's stand-in engine, not Qwen. \xE0\xA4\xA8\xE0\xA4\xAE\xE0\xA4\xB8\xE0\xA5\x8D\xE0\xA4\xA4\xE0\xA5\x87! "
        "The real model runs only on the phone. \xF0\x9F\x99\x8F The answer to the self-check is 42.";
    atomic_store(&stopped, 0);
    atomic_store(&answer_now, 0);
    char *copy = strndup((const char *)json, len);
    if (copy && strstr(copy, "parkour")) text = long_reply;
    const char *tool = copy ? tool_reply(copy) : NULL;
    if (tool) text = tool;
    if (!copy || strstr(copy, "FAKE_TOO_LONG")) { free(copy); fn(ctx, (const uint8_t *)"PromptTooLong", 13); return 1; }
    load(cache_mb());
    const char *from;
    size_t old = known_or_loaded(copy, &from);
    for (size_t at = old; at < len && !atomic_load(&stopped); at += 1000) {
        fprintf(stderr, "VK_CHAT_READING done=%zu total=%zu from=%s\n", at / 4, len / 4, from);
        usleep(at == old ? 10000 : 250000);
    }
    /* The first message is kept as a file of its own, as the real engine does. */
    const char *base = getenv("TF_VK_STATE_BASE"), *end = strstr(copy, "\"},{\"role\"");
    FILE *f = old == 0 && base && end ? fopen(base, "wb") : NULL;
    if (f) {
        fwrite(copy, 1, (size_t)(end + 2 - copy), f);
        fputc(']', f);
        fclose(f);
    }
    free(held);
    held = copy;
    fprintf(stderr, "VK_CHAT_PROFILE load_ms=300 prefill_tokens=%zu prefix_reused=%zu prefill_ms=200 prefill_tps=40.00 mtp=1 "
                    "prefill_chunk=0 chunked_tokens=0 prefill_expert_loads=9\n", (len - old) / 4, old / 4);
    int words = 0;
    char said[8192] = "";
    /* Thinks in a circle until it has used up its limit or is asked for the answer. */
    if (getenv("TF_VK_THINK")) {
        static const char *thought[] = {"\nThe", " person", " asks", " about", " this.", " Let", " me", " look", " at",
                                        " it", " from", " another", " side,", " step", " by", " step."};
        const char *limit = getenv("TF_VK_THINK_BUDGET");
        int budget = limit ? atoi(limit) : 512, asked = 0;
        strcpy(said, "<think>");
        while (words < 160 && words < budget && !atomic_load(&stopped) && !(asked = atomic_load(&answer_now))) {
            strcat(said, thought[words++ % 16]);
            fn(ctx, (const uint8_t *)said, strlen(said));
            usleep(60000);
        }
        if (!atomic_load(&stopped)) strcat(said, "\n</think>\n\n");
        fprintf(stderr, "VK_CHAT_THOUGHT tokens=%d budget=%d ended=%s\n", words, budget,
                atomic_load(&stopped) ? "stopped" : asked ? "asked" : words == budget ? "budget" : "itself");
    }
    size_t at = strlen(said);
    if (at + strlen(text) < sizeof said) text = strcat(said, text);
    size_t n = strlen(text);
    while (at < n && !atomic_load(&stopped)) {
        do { at++; } while (at < n && text[at] != ' ' && text[at] != '\n');
        words++;
        fn(ctx, (const uint8_t *)text, at);
        usleep(60000);
    }
    if (on("TF_VK_DECODE_SUM")) {
        /* The longer the chat, the more of a step goes into looking back. */
        int steps = words * 2 / 3 + 1, look = 3000 + (int)(len / 4) * 8, all = 60000 + look;
        fprintf(stderr, "VK_CHAT_TIMES steps=%d from=%zu to=%zu total_us=%d words_us=%d missing_us=%d orders_us=%d ahead_us=%d "
                        "wait_us=%d delta_us=%d attention_us=%d output_us=%d draft_us=%d w_hits=%d w_misses=%d guesses=%d "
                        "guesses_used=%d\n", steps, len / 4, len / 4 + (size_t)words, steps * all, steps * 1000, steps * 22000,
                steps * 3000, steps * 9000, steps * (all - 35000), steps * 24000, steps * look, steps * 2000, steps * 12000,
                steps * 500, steps * 60, steps * 70, steps * 41);
    }
    double tps = speed();
    fprintf(stderr, "VK_CHAT_DONE generated=%d decode_ms=%d (%.2f tok/s) mtp_acc=5/9 hits=900 misses=100 logits_sha=off\n",
            words, (int)(words * 1000 / tps), tps);
    return 0;
}

void tf_vk_chat_stop(void) { atomic_store(&stopped, 1); }
void tf_vk_chat_answer_now(void) { atomic_store(&answer_now, 1); }
void tf_vk_chat_unload(void) {
    loaded[0] = 0;
    free(held);
    held = NULL;
}

int tf_vk_chat_save(const char *path, int check) {
    if (!held) return 1;
    FILE *f = fopen(path, "wb");
    if (!f) return 3;
    fputs(held, f);
    fclose(f);
    if (check) usleep(500000);
    fprintf(stderr, "VK_STATE_SAVED tokens=%zu mb=0 ms=1 check=%s check_ms=0\n", strlen(held) / 4, check ? "same" : "off");
    return 0;
}

int tf_vk_chat_prepare(const char *dir, const char *state) {
    (void)dir;
    load(cache_mb());
    if (!held && *state) held = read_all(state);
    if (*state) fprintf(stderr, "VK_STATE_LOADED tokens=%zu ms=1\n", held ? strlen(held) / 4 : 0);
    return 0;
}
