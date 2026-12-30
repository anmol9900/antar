/* Makes a small made-up Qwen 4: the real one's shapes, names and number formats, but 3 layers instead of 40 and 8,192
 * words instead of 248,320. With it the whole engine runs in the emulator, so that two builds of the engine, or two ways
 * of reading the same text, can be compared number by number. Its answers mean nothing.
 *
 *   tiny_model <folder> [how sure]        about 2.3 GB; the same bytes every time
 *
 * Each word has a fixed next word (a full cycle through the first 8,000), which the output table knows and the layers
 * blur. "How sure" (default SURE, in thousandths) says how well it knows it: with the default the draft head is right
 * about two times in five, so both a right and a wrong guess get tested. */
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

enum { HID = 2048, STREAMS = 4, WIDE = HID * STREAMS, LOW = 256, EXPERTS = 256, MID = 512, VOCAB = 8192, PLAIN = 8000 };
enum { HEADS = 16, KV = 2, HEAD = 256, KEYS = 16, VALUES = 32, PART = 128, INDEX = 128, INDEX_HEADS = 4 };
enum { QKV = 2 * KEYS * PART + VALUES * PART, VAL = VALUES * PART, LAYERS = 3, NGRAM = 3, NHEADS = 16, NBASE = 5000 };
enum { SHARDS = 8, SEED = 1234, SURE = 2 };
enum Kind { GAUSS, GAUSS32, EMBED, HEADROWS, DIAG, NIBBLES, SCALES, ONE32, ONE16, LONGS, TABLE, ALOG, DTBIAS };

typedef struct {
    char name[128];
    const char *type;
    int rank;
    long dim[3];
    enum Kind kind;
    float a, b;
    const int64_t *longs;
    uint64_t bytes, at;
} Tensor;

static Tensor list[16384];
static int count;
static float gauss_f[65536];
static uint8_t nibbles[65536];
static int64_t mult[NGRAM], sizes[NHEADS], offsets[NHEADS];
static int before[PLAIN];

static uint64_t mix(uint64_t v) {
    v += 0x9E3779B97F4A7C15ull;
    v = (v ^ (v >> 30)) * 0xBF58476D1CE4E5B9ull;
    v = (v ^ (v >> 27)) * 0x94D049BB133111EBull;
    return v ^ (v >> 31);
}
typedef struct { uint64_t s[2]; } Rng;
static Rng rng_of(const char *name, uint64_t more) {
    uint64_t h = 1469598103934665603ull;
    for (; *name; ++name) h = (h ^ (uint8_t)*name) * 1099511628211ull;
    Rng r = { { mix(h ^ more), mix(h + 77 + more) } };
    return r;
}
static inline uint64_t next(Rng *r) {
    uint64_t a = r->s[0], b = r->s[1], out = a + b;
    b ^= a;
    r->s[0] = ((a << 55) | (a >> 9)) ^ b ^ (b << 14);
    r->s[1] = (b << 36) | (b >> 28);
    return out;
}
static uint16_t bf16(float f) {
    uint32_t u;
    memcpy(&u, &f, 4);
    return (uint16_t)((u + 0x7fff + ((u >> 16) & 1)) >> 16);
}
static size_t width(const char *t) {
    return !strcmp(t, "I64") ? 8 : !strcmp(t, "F32") ? 4 : !strcmp(t, "BF16") ? 2 : 1;
}
static Tensor *add(const char *name, const char *type, enum Kind kind, float a, float b, long d0, long d1, long d2) {
    Tensor *t = &list[count++];
    memset(t, 0, sizeof *t);
    snprintf(t->name, sizeof t->name, "%s", name);
    t->type = type; t->kind = kind; t->a = a; t->b = b;
    t->dim[0] = d0; t->dim[1] = d1; t->dim[2] = d2;
    t->rank = d2 ? 3 : d1 ? 2 : d0 ? 1 : 0;
    t->bytes = width(type);
    for (int i = 0; i < t->rank; ++i) t->bytes *= (uint64_t)t->dim[i];
    return t;
}
static void dense(const char *stem, const char *tail, long n, long k, float std) {
    char b[160];
    snprintf(b, sizeof b, "%s.%s.weight", stem, tail);
    add(b, "BF16", GAUSS, 0, std, n, k, 0);
}
static void vec(const char *stem, const char *tail, long n, float std) {
    char b[160];
    snprintf(b, sizeof b, "%s.%s", stem, tail);
    add(b, "BF16", GAUSS, 0, std, n, 0, 0);
}
static void hyper(const char *stem, int inject) {
    vec(stem, "hc_norm.weight", WIDE, 0.05f);
    dense(stem, "input_mix_weight_down", LOW, WIDE, 0.02f);
    dense(stem, "input_mix_weight_up", WIDE, LOW, 0.03f);
    if (inject) dense(stem, "block_inject_weight", STREAMS, WIDE, 0.02f);
}
static void attention(const char *layer) {
    char s[160];
    snprintf(s, sizeof s, "%s.self_attn", layer);
    dense(s, "q_proj", 2 * HEADS * HEAD, HID, 0.02f);
    dense(s, "k_proj", KV * HEAD, HID, 0.02f);
    dense(s, "v_proj", KV * HEAD, HID, 0.02f);
    dense(s, "o_proj", HID, HEADS * HEAD, 0.01f);
    dense(s, "indexer.index_qk_proj", (INDEX_HEADS + 1) * INDEX, HID, 0.02f);
    vec(s, "q_norm.weight", HEAD, 0.05f);
    vec(s, "k_norm.weight", HEAD, 0.05f);
    vec(s, "indexer.q_layernorm.weight", INDEX, 0.05f);
    vec(s, "indexer.k_layernorm.weight", INDEX, 0.05f);
}
static void router(const char *layer) {
    char s[160];
    snprintf(s, sizeof s, "%s.mlp", layer);
    dense(s, "gate", EXPERTS, HID, 0.02f);
    dense(s, "shared_expert_gate", 1, HID, 0.02f);
    dense(s, "shared_expert.gate_proj", MID, HID, 0.02f);
    dense(s, "shared_expert.up_proj", MID, HID, 0.02f);
    dense(s, "shared_expert.down_proj", HID, MID, 0.02f);
}

static void fill(const Tensor *t, FILE *f) {
    enum { CHUNK = 1 << 20 };
    static uint8_t buf[CHUNK];
    Rng r = rng_of(t->name, 0);
    const uint64_t n = t->bytes / width(t->type);
    uint16_t *h = (uint16_t *)buf;
    float *w = (float *)buf;
    switch (t->kind) {
    case NIBBLES:
    case SCALES:
    case TABLE:
        for (uint64_t left = t->bytes; left;) {
            size_t take = left < CHUNK ? (size_t)left : CHUNK;
            for (size_t i = 0; i < take; i += 4) {
                uint64_t v = next(&r);
                for (int k = 0; k < 4; ++k, v >>= 16)
                    buf[i + k] = t->kind == NIBBLES ? nibbles[v & 65535]
                        : t->kind == SCALES       ? (uint8_t)(104 + (v & 15))                           /* 64 to 240 */
                                                  : (uint8_t)(((v & 128)) | (40 + (v & 31)));          /* ±0.03 to 0.9 */
            }
            fwrite(buf, 1, take, f);
            left -= take;
        }
        break;
    case GAUSS: {
        static uint16_t scaled[65536];
        for (int i = 0; i < 65536; ++i) scaled[i] = bf16(t->a + t->b * gauss_f[i]);
        for (uint64_t left = n; left;) {
            size_t take = left < CHUNK / 2 ? (size_t)left : CHUNK / 2;
            for (size_t i = 0; i < take; i += 4) {
                uint64_t v = next(&r);
                for (int k = 0; k < 4 && i + k < CHUNK / 2; ++k, v >>= 16) h[i + k] = scaled[v & 65535];
            }
            fwrite(h, 2, take, f);
            left -= take;
        }
        break;
    }
    case GAUSS32:
        for (uint64_t i = 0; i < n; ++i) w[i % (CHUNK / 4)] = t->a + t->b * gauss_f[next(&r) & 65535];
        fwrite(w, 4, (size_t)n, f);
        break;
    case EMBED:
    case HEADROWS:
        for (long row = 0; row < t->dim[0]; ++row) {
            const int head = t->kind == HEADROWS, of = head ? (row < PLAIN ? before[row] : -1) : (int)row;
            Rng e = rng_of("word", (uint64_t)(of < 0 ? 100000 + row : of));
            for (int i = 0; i < HID; ++i) {
                float x = gauss_f[next(&e) & 65535];
                h[i] = bf16(head ? (of < 0 ? 0 : t->a) * x + t->b * gauss_f[next(&r) & 65535] : t->a * x);
            }
            fwrite(h, 2, HID, f);
        }
        break;
    case DIAG:
        for (long row = 0; row < t->dim[0]; ++row) {
            for (int i = 0; i < HID; ++i) h[i] = bf16((i == row ? t->a : 0) + t->b * gauss_f[next(&r) & 65535]);
            fwrite(h, 2, HID, f);
        }
        break;
    case ONE32: w[0] = t->a; fwrite(w, 4, 1, f); break;
    case ONE16: h[0] = bf16(t->a); fwrite(h, 2, 1, f); break;
    case LONGS: fwrite(t->longs, 8, (size_t)n, f); break;
    case ALOG: for (uint64_t i = 0; i < n; ++i) w[i] = logf(1.0f + 15.0f * (float)i / (float)(n - 1)); fwrite(w, 4, n, f); break;
    case DTBIAS:
        for (uint64_t i = 0; i < n; ++i) {
            float dt = expf(logf(0.001f) + (logf(0.1f) - logf(0.001f)) * (float)(next(&r) & 65535) / 65535.0f);
            w[i] = dt + logf(-expm1f(-dt));
        }
        fwrite(w, 4, n, f);
        break;
    }
}
static FILE *make(const char *dir, const char *name) {
    char p[512];
    snprintf(p, sizeof p, "%s/%s", dir, name);
    FILE *f = fopen(p, "wb");
    if (!f) { perror(p); exit(1); }
    return f;
}
static void shard(const char *dir, const char *name) {
    static char json[8 << 20];
    size_t len = 0;
    uint64_t at = 0;
    len += (size_t)sprintf(json + len, "{\"__metadata__\":{\"format\":\"pt\"}");
    for (int i = 0; i < count; ++i) {
        Tensor *t = &list[i];
        t->at = at;
        at += t->bytes;
        len += (size_t)sprintf(json + len, ",\"%s\":{\"dtype\":\"%s\",\"shape\":[", t->name, t->type);
        for (int d = 0; d < t->rank; ++d) len += (size_t)sprintf(json + len, d ? ",%ld" : "%ld", t->dim[d]);
        len += (size_t)sprintf(json + len, "],\"data_offsets\":[%llu,%llu]}", (unsigned long long)t->at, (unsigned long long)at);
    }
    json[len++] = '}';
    while (len % 8) json[len++] = ' ';
    FILE *f = make(dir, name);
    uint64_t l64 = len;
    fwrite(&l64, 8, 1, f);
    fwrite(json, 1, len, f);
    for (int i = 0; i < count; ++i) fill(&list[i], f);
    if (ferror(f) || fclose(f)) { perror(name); exit(1); }
    printf("%s: %d parts, %.0f MB\n", name, count, (double)at / 1e6);
    count = 0;
}
static void expert(const char *stem, int e, const char *proj, long n, long k) {
    char b[160];
    Rng r = rng_of(stem, (uint64_t)e);
    const float overall = 3.0e-5f * (0.8f + 0.4f * (float)(next(&r) & 65535) / 65535.0f);
    snprintf(b, sizeof b, "%s.%d.%s.weight", stem, e, proj);
    add(b, "U8", NIBBLES, 0, 0, n, k / 2, 0);
    snprintf(b, sizeof b, "%s.%d.%s.weight_scale", stem, e, proj);
    add(b, "F8_E4M3", SCALES, 0, 0, n, k / 16, 0);
    snprintf(b, sizeof b, "%s.%d.%s.weight_scale_2", stem, e, proj);
    add(b, "F32", ONE32, overall, 0, 0, 0, 0);
}

static int prime(uint64_t n) {
    for (uint64_t d = 2; d * d <= n; ++d) if (n % d == 0) return 0;
    return n > 1;
}
static void tables(void) {
    /* The bell curve's values at 65,536 equal steps (Newton on erf), and the 4-bit code nearest to each. */
    static const float level[8] = { 0, 0.5f, 1, 1.5f, 2, 3, 4, 6 };
    double x = -4.3;
    static uint8_t code[65536];
    for (int i = 0; i < 65536; ++i) {
        const double p = (i + 0.5) / 65536.0;
        for (int k = 0; k < 40; ++k) {
            const double d = 0.5 * erfc(-x / sqrt(2.0)) - p, slope = exp(-x * x / 2) / sqrt(2 * M_PI);
            const double step = d / slope;
            x -= step > 0.5 ? 0.5 : step < -0.5 ? -0.5 : step;
            if (fabs(step) < 1e-12) break;
        }
        gauss_f[i] = (float)x;
        const float v = fabsf((float)x) * 2.8f;
        int best = 0;
        for (int k = 1; k < 8; ++k) if (fabsf(level[k] - v) < fabsf(level[best] - v)) best = k;
        code[i] = (uint8_t)(best | (x < 0 ? 8 : 0));
    }
    Rng r = rng_of("nibbles", 0);
    for (int i = 0; i < 65536; ++i) {
        const uint64_t v = next(&r);
        nibbles[i] = (uint8_t)(code[v & 65535] | (code[(v >> 16) & 65535] << 4));
    }
    for (int t = 0; t < PLAIN; ++t) before[(21 * t + 4099) % PLAIN] = t;
    const uint64_t half = ((((uint64_t)1 << 63) - 1) / VOCAB) / 2;
    for (int i = 0; i < NGRAM; ++i) {
        /* splitmix64 of the layer's seed plus the golden ratio times (place + 1); the first table has ordinal 0 */
        const uint64_t v = SEED + 0x9E3779B97F4A7C15ull * (uint64_t)(i + 1);
        mult[i] = (int64_t)(2 * (mix(v) % half) + 1);
    }
    uint64_t p = NBASE - 1;
    int64_t at = 0;
    for (int i = 0; i < NHEADS; ++i) {
        do ++p; while (!prime(p));
        sizes[i] = (int64_t)p;
        offsets[i] = at;
        at += (int64_t)p;
    }
}

static void put_byte(FILE *f, int b) {
    /* GPT-2's letters for bytes: printable ones stand for themselves, the others start at 256. */
    int same = (b >= 33 && b <= 126) || (b >= 161 && b <= 172) || (b >= 174 && b <= 255), c = b;
    if (!same) {
        c = 256;
        for (int i = 0; i < b; ++i) if (!((i >= 33 && i <= 126) || (i >= 161 && i <= 172) || (i >= 174 && i <= 255))) ++c;
    }
    if (c == '"' || c == '\\') fprintf(f, "\\%c", c);
    else if (c < 128) fputc(c, f);
    else { fputc(0xC0 | (c >> 6), f); fputc(0x80 | (c & 63), f); }
}
static void words(const char *dir) {
    static const char *own[] = { "<|endoftext|>", "<|im_start|>", "<|im_end|>", "<think>", "</think>" };
    FILE *f = make(dir, "tokenizer.json");
    fprintf(f, "{\"version\":\"1.0\",\"truncation\":null,\"padding\":null,\"added_tokens\":[");
    for (int i = PLAIN; i < VOCAB; ++i) {
        char name[32];
        if (i - PLAIN < 5) snprintf(name, sizeof name, "%s", own[i - PLAIN]); else snprintf(name, sizeof name, "<|extra_%d|>", i);
        fprintf(f, "%s{\"id\":%d,\"content\":\"%s\",\"single_word\":false,\"lstrip\":false,\"rstrip\":false,\"normalized\":false,\"special\":%s}",
                i > PLAIN ? "," : "", i, name, i - PLAIN < 3 ? "true" : "false");
    }
    fprintf(f, "],\"normalizer\":{\"type\":\"NFC\"},\"pre_tokenizer\":{\"type\":\"ByteLevel\",\"add_prefix_space\":false,\"trim_offsets\":false,\"use_regex\":true},"
               "\"post_processor\":null,\"decoder\":{\"type\":\"ByteLevel\",\"add_prefix_space\":false,\"trim_offsets\":false,\"use_regex\":false},"
               "\"model\":{\"type\":\"BPE\",\"dropout\":null,\"unk_token\":null,\"continuing_subword_prefix\":\"\",\"end_of_word_suffix\":\"\","
               "\"fuse_unk\":false,\"byte_fallback\":false,\"ignore_merges\":false,\"vocab\":{");
    for (int i = 0; i < PLAIN; ++i) {
        if (i) fputc(',', f);
        fputc('"', f);
        /* a capital and two small letters: a reply can be cut back into its words by eye */
        if (i < 256) put_byte(f, i);
        else fprintf(f, "%c%c%c", 'A' + (i - 256) / 676, 'a' + (i - 256) / 26 % 26, 'a' + (i - 256) % 26);
        fprintf(f, "\":%d", i);
    }
    fprintf(f, "},\"merges\":[]}}");
    fclose(f);
    f = make(dir, "tokenizer_config.json");
    fprintf(f, "{\"bos_token\":null,\"eos_token\":\"<|im_end|>\",\"pad_token\":\"<|endoftext|>\",\"model_max_length\":8192}");
    fclose(f);
    f = make(dir, "chat_template.jinja");
    fprintf(f,
            "{%%- if enable_thinking %%}{%%- set effort = reasoning_effort if reasoning_effort is defined else 'high' %%}{%%- else %%}{%%- set effort = 'off' %%}{%%- endif %%}\n"
            "{{- '<|im_start|>system\\n' }}\n"
            "{%%- if messages[0].role == 'system' %%}{{- messages[0].content + '\\n' }}{%%- endif %%}\n"
            "{{- 'Reasoning effort is set to ' + effort + '.<|im_end|>\\n' }}\n"
            "{%%- for message in messages %%}\n"
            "{%%- if message.role == 'user' %%}{{- '<|im_start|>user\\n' + message.content + '<|im_end|>\\n' }}\n"
            "{%%- elif message.role == 'assistant' %%}\n"
            "{{- '<|im_start|>assistant\\n<think>' + (message.reasoning_content if message.reasoning_content is defined else '') + '</think>' + message.content + '<|im_end|>\\n' }}\n"
            "{%%- endif %%}\n{%%- endfor %%}\n"
            "{%%- if add_generation_prompt %%}{{- '<|im_start|>assistant\\n<think>' }}{%%- if not enable_thinking %%}{{- '</think>' }}{%%- endif %%}{%%- endif %%}\n");
    fclose(f);
}
static void settings(const char *dir) {
    FILE *f = make(dir, "config.json");
    fprintf(f,
            "{\"architectures\":[\"Qwen4MoeForConditionalGeneration\"],\"model_type\":\"qwen4_moe\",\"tie_word_embeddings\":false,\"text_config\":{"
            "\"model_type\":\"qwen4_moe_text\",\"attention_bias\":false,\"attention_dropout\":0.0,\"dtype\":\"bfloat16\",\"eos_token_id\":%d,"
            "\"full_attention_interval\":%d,\"layer_types\":[\"linear_attention\",\"linear_attention\",\"full_attention\"],"
            "\"hc_count\":4,\"hc_lowrank\":256,\"head_dim\":256,\"heads_per_ngram\":8,\"hidden_act\":\"silu\",\"hidden_size\":2048,"
            "\"indexer_budget\":2048,\"indexer_compress_ratio\":4,\"indexer_head_dim\":128,\"indexer_kv_heads\":1,\"indexer_n_heads\":4,"
            "\"linear_conv_kernel_dim\":4,\"linear_key_head_dim\":128,\"linear_num_key_heads\":16,\"linear_num_value_heads\":32,\"linear_value_head_dim\":128,"
            "\"make_ngram_vocab_size_divisible_by\":512,\"mamba_ssm_dtype\":\"float32\",\"max_position_embeddings\":1048576,\"moe_intermediate_size\":512,"
            "\"mtp\":{\"num_hidden_layers\":1},\"mtp_num_hidden_layers\":1,\"mtp_use_dedicated_embeddings\":false,\"ngram_size\":3,\"ngram_vocab_size_base\":%d,"
            "\"num_attention_heads\":16,\"num_experts\":256,\"num_experts_per_tok\":8,\"num_hidden_layers\":%d,\"num_key_value_heads\":2,"
            "\"output_gate_type\":\"sigmoid\",\"partial_rotary_factor\":0.25,\"ple_conv_kernel_size\":4,\"ple_embed_dim\":2048,\"ple_layer_ids\":[2],"
            "\"rms_norm_eps\":1e-06,\"rope_parameters\":{\"mrope_interleaved\":true,\"mrope_section\":[11,11,10],\"partial_rotary_factor\":0.25,\"rope_theta\":10000000,\"rope_type\":\"default\"},"
            "\"shared_expert_intermediate_size\":512,\"split_ngram_parts\":%d,\"tie_word_embeddings\":false,\"vocab_size\":%d},"
            "\"quantization_config\":{\"quant_method\":\"modelopt\",\"quant_algo\":\"MIXED_PRECISION\",\"quantized_layers\":{",
            PLAIN, LAYERS, NBASE, LAYERS, SHARDS, VOCAB);
    for (int l = 0; l < LAYERS; ++l)
        fprintf(f, "\"model.language_model.layers.%d.mlp.experts\":{\"quant_algo\":\"NVFP4\",\"group_size\":16},", l);
    fprintf(f, "\"model.language_model.layers.1.ple.ple_embedding.ngram_embedding\":{\"quant_algo\":\"FP8\"}}}}");
    fclose(f);
}

int main(int argc, char **argv) {
    if (argc < 2) return fprintf(stderr, "tiny_model <folder> [how sure]\n"), 2;
    const char *dir = argv[1];
    const float sure = 0.001f * (argc > 2 ? (float)atof(argv[2]) : SURE);
    char s[160], b[200];
    mkdir(dir, 0755);
    tables();
    settings(dir);
    words(dir);

    add("model.language_model.embed_tokens.weight", "BF16", EMBED, 2.0f, 0, VOCAB, HID, 0);
    add("lm_head.weight", "BF16", HEADROWS, sure, 0.02f, VOCAB, HID, 0);
    hyper("model.language_model.hyper_connection_mixer", 0);
    for (int l = 0; l < LAYERS; ++l) {
        snprintf(s, sizeof s, "model.language_model.layers.%d", l);
        snprintf(b, sizeof b, "%s.attn_hyper_connection", s);
        hyper(b, 1);
        snprintf(b, sizeof b, "%s.mlp_hyper_connection", s);
        hyper(b, 1);
        router(s);
        if (l == LAYERS - 1) {
            attention(s);
        } else {
            snprintf(b, sizeof b, "%s.linear_attn", s);
            dense(b, "in_proj_qkv", QKV, HID, 0.02f);
            dense(b, "in_proj_z", VAL, HID, 0.02f);
            dense(b, "in_proj_b", VALUES, HID, 0.02f);
            dense(b, "in_proj_a", VALUES, HID, 0.02f);
            dense(b, "out_proj", HID, VAL, 0.01f);
            char n[260];
            snprintf(n, sizeof n, "%s.conv1d.weight", b);
            add(n, "BF16", GAUSS, 0.25f, 0.1f, QKV, 1, 4);
            snprintf(n, sizeof n, "%s.A_log", b);
            add(n, "F32", ALOG, 0, 0, VALUES, 0, 0);
            snprintf(n, sizeof n, "%s.dt_bias", b);
            add(n, "F32", DTBIAS, 0, 0, VALUES, 0, 0);
            vec(b, "norm.weight", PART, 0.05f);
        }
        if (l == 1) {
            long rows = 0;
            snprintf(b, sizeof b, "%s.ple", s);
            dense(b, "key_proj", WIDE, HID, 0.02f);
            dense(b, "value_proj", HID, HID, 0.02f);
            vec(b, "norm_key.weight", WIDE, 0.05f);
            vec(b, "norm_query.weight", WIDE, 0.05f);
            vec(b, "norm_conv.weight", WIDE, 0.05f);
            char n[260];
            snprintf(n, sizeof n, "%s.conv1d.weight", b);
            add(n, "BF16", GAUSS, 0.25f, 0.1f, WIDE, 1, 4);
            snprintf(n, sizeof n, "%s.ple_embedding.layer_multipliers", b);
            add(n, "I64", LONGS, 0, 0, NGRAM, 0, 0)->longs = mult;
            snprintf(n, sizeof n, "%s.ple_embedding.ngram_heads_vocab_sizes", b);
            add(n, "I64", LONGS, 0, 0, NHEADS, 0, 0)->longs = sizes;
            snprintf(n, sizeof n, "%s.ple_embedding.ngram_heads_offsets", b);
            add(n, "I64", LONGS, 0, 0, NHEADS, 0, 0)->longs = offsets;
            for (int i = 0; i < NHEADS; ++i) rows += sizes[i];
            rows = (rows + 511) / 512 * 512;
            for (int i = 0; i < SHARDS; ++i) {
                snprintf(n, sizeof n, "%s.ple_embedding.ngram_embedding.shard_%d.weight", b, i);
                add(n, "F8_E4M3", TABLE, 0, 0, rows / SHARDS, HID / NHEADS, 0);
            }
            snprintf(n, sizeof n, "%s.ple_embedding.ngram_embedding.weight_scale", b);
            add(n, "F32", ONE32, 1.5f, 0, 1, 0, 0);
        }
    }
    add("mtp.fc_embedding.weight", "BF16", DIAG, 1.0f, 0.004f, HID, HID, 0);
    add("mtp.fc_hidden.weight", "BF16", GAUSS, 0, 0.004f, HID, HID, 0);
    vec("mtp", "pre_fc_norm_embedding.weight", HID, 0.05f);
    vec("mtp", "pre_fc_norm_hidden.weight", WIDE, 0.05f);
    hyper("mtp.hyper_connection_mixer", 0);
    hyper("mtp.layers.0.attn_hyper_connection", 1);
    hyper("mtp.layers.0.mlp_hyper_connection", 1);
    attention("mtp.layers.0");
    router("mtp.layers.0");
    shard(dir, "model-00001-of-00002.safetensors");

    static const char *proj[3] = { "gate_proj", "up_proj", "down_proj" };
    for (int l = 0; l < LAYERS; ++l)
        for (int e = 0; e < EXPERTS; ++e)
            for (int p = 0; p < 3; ++p) {
                snprintf(s, sizeof s, "model.language_model.layers.%d.mlp.experts", l);
                expert(s, e, proj[p], p == 2 ? HID : MID, p == 2 ? MID : HID);
            }
    shard(dir, "model-00002-of-00002.safetensors");
    /* The draft head's experts lie one after another without names of their own that anyone reads. */
    for (int e = 0; e < EXPERTS; ++e)
        for (int p = 0; p < 3; ++p) expert("mtp.layers.0.mlp.experts", e, proj[p], p == 2 ? HID : MID, p == 2 ? MID : HID);
    shard(dir, "mtp_experts_nvfp4.safetensors");
    return 0;
}
