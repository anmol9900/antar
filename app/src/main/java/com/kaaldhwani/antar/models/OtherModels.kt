package com.kaaldhwani.antar.models

import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.model.ModelFile

// The kinds of models the engine opens besides Qwen 4, and those of them that Antar comes with. With these the engine
// only reads and writes: it always takes the likeliest word, doesn't think, keeps no file of a chat and reads on the
// graphics chip. Their files were checked against what the engine asks for; their speed only shows on the phone.

private val settings = mapOf(
    "TF_VK_MAX_CTX" to "$CONTEXT",
    "TF_VK_CHAT_MAX_TOKENS" to "1024",
    // The screen's own drawing goes before the model's work, so that the phone stays smooth.
    "TF_VK_QUEUE_LOW" to "1"
)

/** How many tokens of a conversation the model sees at once. The engine takes no more. */
internal const val CONTEXT = 4096

/** The size is always given: left to itself, the engine fills all free memory. */
private fun expertSettings(run: RunPlan) = settings + ("TF_VK_EXPERT_CACHE_MB" to "${run.cacheMb}")

/** The most the engine gives the expert cache when it chooses for itself. */
private val expertTuning = Tuning(cacheCapMb = 4096)

fun miniCpm5(source: Source) = ModelProfile(
    source,
    shortName = "MiniCPM5",
    fixedMb = 1400,
    minCacheMb = 512,
    tuning = expertTuning,
    engineSettings = ::expertSettings
)

fun inkling2(source: Source) = ModelProfile(
    source,
    shortName = "Inkling",
    fixedMb = 1300,
    minCacheMb = 512,
    tuning = expertTuning,
    engineSettings = ::expertSettings
)

/**
 * A small model that sits in memory whole: the basic profile. [bits] is how exactly its weights are kept, 8 or 4. At 4
 * the engine's makers saw MiniCPM5 2B choose another word 15 times in 100, at 8 bits once or twice.
 */
fun dense(source: Source, shortName: String, fixedMb: Int, bits: Int = 8) = ModelProfile(
    source,
    shortName = shortName,
    fixedMb = fixedMb,
    engineSettings = { settings + ("TF_VK_DENSE_BITS" to "$bits") }
)

private fun source(
    id: String,
    name: String,
    repo: String,
    revision: String,
    licence: String,
    about: String,
    files: List<ModelFile>
) = Source(id, name, "https://huggingface.co/$repo/resolve/$revision/", files, "huggingface.co/$repo", licence, about)

/** Small files first: a wrong address or a full phone shows in seconds, not after hours. */
val miniCpm15 = miniCpm5(
    source(
        id = "minicpm5-15b",
        name = "MiniCPM5 15B",
        repo = "ThinkOff/MiniCPM5-15B-A2.5B-NVFP4-experts",
        revision = "957bde59a6bcebacba1c597597d8c6dffd5dc9d1",
        licence = "Apache 2.0",
        about = "Lighter than Qwen 4. Made for phones, code and maths, in English and Chinese.",
        files = listOf(
            ModelFile("generation_config.json", 213, gitSha1 = "be1cb19dd96be786cf0dd4ee45630afe1c81238b"),
            ModelFile("config.json", 2_343, gitSha1 = "3cacbc834c1be9c51805c8fee525cd4b3fa8ef94"),
            ModelFile("chat_template.jinja", 5_862, gitSha1 = "4baf1cf2bd2e66ec9fdc67afcfdfeddfb60ffedf"),
            ModelFile("LICENSE", 11_358, gitSha1 = "d645695673349e3947e8e5ae42332d0ac3164cd7"),
            ModelFile("tokenizer_config.json", 94_391, gitSha1 = "ad02e349fb05fbc84230dcd8b3be7d6881963213"),
            ModelFile("model.safetensors.index.json", 3_719_473, gitSha1 = "1495cd66da823b602d24d016f858cedc72525af4"),
            ModelFile("tokenizer.json", 9_894_271, gitSha1 = "ec0bf9a34dc884738494ed1f74d0c5327b06d690"),
            ModelFile(
                "model-00000-of-00006.safetensors",
                1_512_385_940,
                sha256 = "c9cfe7a6893991e3a6379d9150e256f71c1542dca303c7450826091f38f964cd"
            ),
            ModelFile(
                "model-00001-of-00006.safetensors",
                1_510_882_320,
                sha256 = "4f244a2a78019d96386d4eb3b3e4fce8cc40272276373a96c078107685089377"
            ),
            ModelFile(
                "model-00002-of-00006.safetensors",
                1_510_886_096,
                sha256 = "b1ecd505432c0e66ba466b9e33b1e5eab44143ba1644d16cbfaa7ef170ec0d27"
            ),
            ModelFile(
                "model-00003-of-00006.safetensors",
                1_510_886_368,
                sha256 = "67d22196f41b297e29c7abb0a051a633ec538f7e8b7fbf3b68ca558eed479800"
            ),
            ModelFile(
                "model-00004-of-00006.safetensors",
                1_591_192_992,
                sha256 = "2d05941cccd4fcf93ae7f5f487262aae0c0c43556f166da6e657e2fe228cd81c"
            ),
            ModelFile(
                "model-00005-of-00006.safetensors",
                2_838_691_860,
                sha256 = "52619a64d0baef61f286c89eaa6d8c27f94587528da93e9d72e9fa8e6eb4ac95"
            )
        )
    )
)

val inklingMini = inkling2(
    source(
        id = "inkling2-mini",
        name = "Inkling 2 Mini",
        repo = "turboderp/Inkling-2-Mini-exl3",
        revision = "2af67b34f142f9bbea330dd506acedf23d475803",
        licence = "Apache 2.0",
        about = "An all-rounder for English, many other languages and code. Shrunk to about 3 bits, so less exact.",
        files = listOf(
            ModelFile("generation_config.json", 98, gitSha1 = "1b5d49d129001d2be58c2f254bfae3221eab6d96"),
            ModelFile("config.json", 3_595, gitSha1 = "aaf6d2d780586bd91bac779aff3e916e86af064c"),
            ModelFile("chat_template.jinja", 6_868, gitSha1 = "cae99e08917fe3d9ff21551a7c9a835981c69032"),
            ModelFile("tokenizer_config.json", 13_235, gitSha1 = "abf8fb60451e6c33d2cfa3c4dfab9f8c1e7516aa"),
            ModelFile("model.safetensors.index.json", 3_735_148, gitSha1 = "3fe68d89de58989c969512fadc0b8e1066a2f230"),
            ModelFile(
                "tokenizer.json",
                26_178_678,
                sha256 = "7f332727f9a3f093dd452a39cc978e6757627e5dad1b0673aa4e75174f236dd6"
            ),
            ModelFile(
                "model-00002-of-00002.safetensors",
                2_874_919_043,
                sha256 = "845d5825108e75c4aed404a99e5e0cb4bb3c1052ee1b853bebed6189b458739e"
            ),
            ModelFile(
                "model-00001-of-00002.safetensors",
                8_186_925_906,
                sha256 = "ba8302ca66735e1cbe6759e49f46d2c8dcd10138626d2abb71c1425ffe0326de"
            )
        )
    )
)

val miniCpm2 = dense(
    source(
        id = "minicpm5-2b",
        name = "MiniCPM5 2B",
        repo = "openbmb/MiniCPM5-2B",
        revision = "d51d4c66ed6602a87bb6db31e61f0517e04cac22",
        licence = "Apache 2.0",
        about = "Small, for short questions. Makes more mistakes than the big ones. Made for English and Chinese.",
        files = listOf(
            ModelFile("generation_config.json", 213, gitSha1 = "be1cb19dd96be786cf0dd4ee45630afe1c81238b"),
            ModelFile("config.json", 704, gitSha1 = "9860d7132a243c1c9ce58e39a2704c3f52ad6ea1"),
            ModelFile("chat_template.jinja", 5_435, gitSha1 = "603f4c287d9346b8a6d58d794af5d47aee827826"),
            ModelFile("model.safetensors.index.json", 31_378, gitSha1 = "6133ebe3ac1d320b6671b9c8d8dde62d859c7f5e"),
            ModelFile("tokenizer_config.json", 94_391, gitSha1 = "9df89e3f645a975cf87bd22379e9f77b28a1cf02"),
            ModelFile("tokenizer.json", 9_894_271, gitSha1 = "ec0bf9a34dc884738494ed1f74d0c5327b06d690"),
            ModelFile(
                "model-00000-of-00001.safetensors",
                5_033_557_096,
                sha256 = "14fb8e7f0a18d53d1f239773758bf581cee7e456a4523a54622c3a245b64402c"
            )
        )
    ),
    shortName = "MiniCPM5",
    fixedMb = 2520
)

val lfm3 = dense(
    source(
        id = "lfm3-1.7b",
        name = "LFM3 1.7B",
        repo = "LiquidAI/LFM3-1.7B",
        revision = "f72dfe953f534820b0cbbbff63b003fd2d43ced5",
        licence = "LFM Open License 1.0, commercial use only below 10 million dollars of revenue a year",
        about = "The smallest download, for short questions. Knows 16 languages, Hindi among them.",
        files = listOf(
            ModelFile("generation_config.json", 328, gitSha1 = "828e9a1ac7789d8b38af0dfe573ab6362598745b"),
            ModelFile("config.json", 1_454, gitSha1 = "99c878848ecd01f7b599148315c84634b5c5c656"),
            ModelFile("tokenizer_config.json", 1_545, gitSha1 = "562b1ed0762f36c964646b8737081ced6af40754"),
            ModelFile("LICENSE", 10_574, gitSha1 = "25e731c697c4fe4c52ee654cedf7106a827748d2"),
            ModelFile("chat_template.jinja", 12_463, gitSha1 = "af7462519fdfb861ccc6b5aa2a90f223d1a640ec"),
            ModelFile(
                "tokenizer.json",
                17_908_635,
                sha256 = "7e226e34bface23ccf6e495d157bf77186c1c30a7659880e1a8994db528c3701"
            ),
            ModelFile(
                "model.safetensors",
                3_457_635_448,
                sha256 = "135922caef64e81e52af88ede8b7c3ddaa9d6da220a9737fb3065275dbfb4330"
            )
        )
    ),
    shortName = "LFM3",
    fixedMb = 1900
)
