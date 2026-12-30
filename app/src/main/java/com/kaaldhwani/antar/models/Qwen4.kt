package com.kaaldhwani.antar.models

import com.kaaldhwani.antar.engine.BuildProgress
import com.kaaldhwani.antar.engine.Idea
import com.kaaldhwani.antar.engine.NativeEngine
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.engine.TestPart
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.model.ModelFile
import com.kaaldhwani.antar.model.Safetensors
import com.kaaldhwani.antar.model.readShardIndex
import java.io.File
import java.io.IOException

private const val REPO = "RadixArk/Qwen4-35B-A3B-NVFP4"
private const val REVISION = "b5e5f103d0413640b83981af5b9cb932fd0e6d53"
private const val CONTEXT_TOKENS = Profiles.USUAL_CONTEXT
private const val LONG_CONTEXT = 8192
private const val REPLY_TOKENS = 1024
private const val NPU_CHUNK = 1024
private val NO_GUESSING = mapOf("TF_VK_MTP" to "0")

// What the engine's makers use on the Snapdragon 8 Elite Gen 5, but for the reading: in groups on the graphics chip it
// went from 21 to 45 tokens a second on a Galaxy S26 Ultra with parts of 256, and to 56 with larger ones.
private val TUNING = Tuning(readerThreads = 8, draftDepth = 1, promptChunk = 512, cacheCapMb = 3072, grouped = true)

/**
 * The full test on the Galaxy S26 Ultra (30 Dec 2026): the three switches took 6.3, 4.0 and 7.0% off a step, and a cache
 * of 2,048 MB fitted. 14.6 words a second instead of 12.0, and 12.4 instead of 9.0 in a long chat.
 */
private val S26_ULTRA = TUNING.copy(
    cacheMb = 2048,
    cacheCapMb = 2048,
    switches = setOf(Switch.SPIN, Switch.BIG_CORES, Switch.LIGHT_GUESS),
    draftDepth = 3,
    fewerWhenUnsure = true,
    context = LONG_CONTEXT
)

/** The way of drawing that Qwen's model card gives for answers without thinking; for thinking it has another. */
const val MAKERS = "makers"
val MAKERS_DRAW = drawing("0.7", "0.8") + ("TF_VK_PRESENCE" to "1.5")

/** Qwen4-35B-A3B in the 4-bit form the engine reads. */
val qwen4 = qwen4(
    Source(
        id = "qwen4-35b-a3b",
        name = "Qwen 4 35B",
        baseUrl = "https://huggingface.co/$REPO/resolve/$REVISION/",
        files = files(),
        page = "huggingface.co/$REPO",
        licence = "Apache 2.0",
        about = "The strongest here, and what Antar was built for. Thinks, searches the web and reads GitHub projects."
    )
)

/** Qwen4-35B-A3B or a model made from it. [guesses]: it still has the part that guesses the next word. */
fun qwen4(source: Source, guesses: Boolean = true) = ModelProfile(
    source,
    shortName = "Qwen",
    madeFiles = listOfNotNull(
        MadeFile(DRAFT_HEAD, 453_120_000, SetupStage.DRAFT, ::buildDraftHead).takeIf { guesses },
        MadeFile("experts_q2.bin", 10_400_000_000, SetupStage.PACK)
    ),
    finer = MadeFile("experts_q3.bin", 14_488_178_688, SetupStage.PACK),
    keepsChats = true,
    reports = true,
    tools = true,
    fixedMb = 1200,
    minCacheMb = 512,
    tuning = TUNING,
    s26Ultra = if (guesses) S26_ULTRA else S26_ULTRA.copy(draftDepth = 1, fewerWhenUnsure = false),
    tests = listOf(
        TestPart(
            "ahead",
            "Fetching experts ahead",
            "Learns from wrong guesses; fetches 4 or 8 ahead instead of 2",
            listOf(
                Idea("Learn from wrong guesses") { it.copy(learnAhead = true) },
                Idea("Fetch 4 ahead") { it.copy(readAhead = 4) },
                Idea("Fetch 8 ahead") { it.copy(readAhead = 8) }
            )
        ),
        TestPart(
            "cache",
            "Expert cache",
            "2,048 and 2,304 MB, if the phone keeps enough memory free",
            listOf(
                Idea("Cache of 2,048 MB") { it.copy(cacheMb = 2048, cacheCapMb = maxOf(it.cacheCapMb, 2048)) },
                Idea("Cache of 2,304 MB") { it.copy(cacheMb = 2304, cacheCapMb = maxOf(it.cacheCapMb, 2304)) }
            )
        ),
        // Both give the same numbers as the engine's own way, so the reply must come out the same letter for letter.
        TestPart(
            "look",
            "Looking back in a long chat",
            "Two faster ways for the layers that look back at the chat. Each round reads a long text first",
            listOf(
                Idea("With the program for reading") { it.copy(lookBack = "mb") },
                Idea("In two passes without waiting") { it.copy(lookBack = "2p") }
            ),
            longChat = true
        ),
        TestPart(
            "other",
            "Storage readers and guessed words",
            "4 storage readers instead of 8; guesses two words ahead",
            listOf(
                Idea("4 storage readers") { it.copy(readerThreads = 4) },
                Idea("Guess two words ahead", sameText = false) { it.copy(draftDepth = 2) }
            )
        ),
        TestPart(
            "reading",
            "Reading long prompts",
            "Ways of reading on the graphics chip and, where there is one, the NPU",
            listOf(
                Idea("Read in groups", sameText = false) {
                    it.copy(grouped = true, promptChunk = it.promptChunk.coerceAtLeast(256))
                },
                Idea("Read in larger parts", sameText = false) { it.copy(promptChunk = 512) }
            ),
            forReading = true
        )
    ),
    withoutGuessing = if (guesses) NO_GUESSING else emptyMap(),
    npu = NpuNeeds(memoryMb = 900),
    measuring = mapOf("TF_VK_PROFILE" to "1"),
    isUnread = ::isUnread,
    adjustable = mapOf(
        "TF_VK_CHAT_MAX_TOKENS" to Regex("""6[4-9]|[7-9]\d|[1-9]\d\d|10[01]\d|102[0-4]"""),
        "TF_VK_IO_CHUNKS" to Regex("[12]"),
        "TF_VK_SPEC_TOPK" to Regex("""\d|1[0-2]"""),
        "TF_VK_SPEC_MAX" to Regex("[0-4]"),
        "TF_VK_SPEC_MARGIN" to Regex("""0(\.\d{1,3})?"""),
        "TF_VK_EVICT" to Regex("lru|lfu"),
        "TF_VK_QUEUE_LOW" to Regex("[01]")
    ),
    addOnTarget = ::addOnTarget,
    // Qwen's own levels. It was trained on their names, but not on a limit: the limits are Antar's, because the
    // question, the thinking and the answer share the chat's tokens. The last one has no limit of its own.
    thinking = listOf(
        ThinkLevel("low", "Short", 512, "For a plan or an easy puzzle."),
        ThinkLevel("high", "Long", 1024, "For maths, code and hard choices."),
        ThinkLevel("xhigh", "Longest", 1792, "For the hardest questions. Best in a new chat, where there is room."),
        ThinkLevel(
            "max",
            "Maximum",
            LONG_CONTEXT,
            "Thinks until it is done, with two thirds of the room the chat has left. Ask in a new chat.",
            word = "xhigh"
        )
    ),
    contexts = listOf(CONTEXT_TOKENS, LONG_CONTEXT),
    styles = listOf(
        AnswerStyle(
            "exact",
            "Exact",
            "Always the most likely word: the fastest, and the same every time. With thinking on, it draws as Qwen's makers set it.",
            emptyMap()
        ),
        AnswerStyle(
            MAKERS,
            "As its makers set it",
            "What Qwen's makers advise for answers without thinking. It hardly repeats itself. With thinking on, the same as Exact.",
            MAKERS_DRAW
        ),
        AnswerStyle("balanced", "Balanced", "Some variety in the wording.", drawing("0.7", "0.8")),
        AnswerStyle(
            "creative",
            "Creative",
            "Much variety, for ideas and lyrics. Check facts more carefully.",
            drawing("1.0", "0.95")
        )
    ),
    thinkSettings = ::thinkSettings,
    engineSettings = { if (guesses) engineSettings(it) else engineSettings(it) + NO_GUESSING }
)

private const val DRAFT_HEAD = "mtp_experts_nvfp4.safetensors"

/** Draws among the 20 likeliest words. 1.0 and 0.95 are what Qwen's makers use. */
private fun drawing(temperature: String, topP: String) =
    mapOf("TF_VK_TEMPERATURE" to temperature, "TF_VK_TOP_P" to topP, "TF_VK_TOP_K" to "20")

/**
 * The answer keeps the room it always had; the thinking comes on top. Neither may ask for more than the chat holds:
 * the engine then gives what is left, two thirds of it to the thinking.
 */
private fun thinkSettings(level: ThinkLevel, env: Map<String, String>): Map<String, String> {
    val context = env["TF_VK_MAX_CTX"]?.toIntOrNull() ?: CONTEXT_TOKENS
    val reply = env["TF_VK_CHAT_MAX_TOKENS"]?.toIntOrNull() ?: REPLY_TOKENS
    // Qwen's model card gives thinking one setting: temperature 1.0, top-p 0.95, top-k 20 (its generation_config.json
    // says the same), and names none that always takes the likeliest word. That way it went round in circles on the
    // phone, three times out of three at the longest level (29 Dec 2026). A style that draws by itself comes after
    // this and stays as it is.
    return env + drawing("1.0", "0.95") + mapOf(
        "TF_VK_THINK" to level.word,
        "TF_VK_THINK_BUDGET" to "${minOf(level.tokens, context)}",
        "TF_VK_CHAT_MAX_TOKENS" to "${minOf(reply + level.tokens, context)}"
    )
}

private fun engineSettings(run: RunPlan) = buildMap {
    val chunk = if (run.npu) NPU_CHUNK else run.tuning.promptChunk
    put("TF_VK_MAX_CTX", "${run.tuning.context.takeIf { it > 0 } ?: CONTEXT_TOKENS}")
    if (run.tuning.lookBack.isNotEmpty()) put("TF_VK_QSA_WRITE", run.tuning.lookBack)
    put("TF_VK_CHAT_MAX_TOKENS", "$REPLY_TOKENS")
    put("TF_VK_EXP_Q2", "1")
    put("TF_VK_Q2_PACK", "1")
    put("TF_VK_CACHE_MB", "${run.cacheMb}")
    put("TF_VK_IO_THREADS", "${run.tuning.readerThreads}")
    put("TF_VK_MTP_DEPTH", "${run.tuning.draftDepth}")
    put("TF_VK_PREFILL_CHUNK", "$chunk")
    put("TF_VK_PF_MAX", "${run.tuning.readAhead}")
    // Steps that check a guess have a limit of their own, which is 2 unless engine 2 is told otherwise.
    if (run.tuning.readAhead > 2) put("TF_VK_PF_PAIR", "${run.tuning.readAhead}")
    if (run.tuning.learnAhead) put("TF_VK_PF_HIST", "1")
    if (run.tuning.fewerWhenUnsure) put("TF_VK_MTP_ADAPT", "1")
    // Taken anew at every reply, by the thread that gives the orders. TF_VK_PIN would tie the storage readers to the
    // same two cores, because they start from that thread.
    put("TF_VK_SWITCHES", run.tuning.switchMask.toString(16))
    if (Switch.LIGHT_GUESS in run.tuning.switches) put("TF_VK_HEAD1B", "2")
    // The body rounded as the engine's makers do it: the finer way loaded twice as long and brought nothing.
    put("TF_VK_BODY", "plain")
    // One line after each reply about where the time went. It only reads the clock.
    put("TF_VK_DECODE_SUM", "1")
    // The screen's own drawing goes before the model's work, so that the phone stays smooth.
    put("TF_VK_QUEUE_LOW", "1")
    if (chunk > 0) put("TF_VK_PREFILL_MOE_MB", "1")
    // After slimming the originals are gone, so the packed experts must never be rebuilt from them.
    if (run.slimmed) put("TF_VK_Q2_PACK_REQUIRED", "1")
    run.addOn?.let { put("TF_VK_OVERLAY", it) }
    val grouped = run.tuning.grouped && chunk > 0
    if (run.npu || grouped) put("TF_VK_PREFILL_MB", "1")
    if (grouped) put("TF_VK_PREFILL_GPU_MB", "1")
    if (run.npu) put("TF_VK_HMX_PREFILL", "1")
}

private val expert =
    Regex("""model\.language_model\.layers\.\d+\.mlp\.experts\.\d+\.(gate|up|down)_proj\.weight(_scale)?""")

/**
 * The 4-bit experts, the draft head's original experts and the picture part: about 20 GB that nothing reads once the
 * packed 2-bit experts and the draft head exist. The two tiny scale numbers of each expert stay, because the engine
 * checks them when it opens the model.
 */
private fun isUnread(tensor: String) = tensor.startsWith("model.visual.") ||
    tensor == "mtp.layers.0.mlp.experts.gate_up_proj" ||
    tensor == "mtp.layers.0.mlp.experts.down_proj" ||
    expert.matches(tensor)

private val shortName = Regex("""model\.(?:language_model\.)?(layers\.\d+\.(?:linear_attn|self_attn|mlp)\..+)""")

/** The experts are used from the packed file, so an add-on can't change them. */
private fun addOnTarget(name: String): String? =
    shortName.matchEntire(name)?.groupValues?.get(1)?.takeIf { ".experts." !in it }
        ?.let { "model.language_model.$it.weight" }

/** Turns the draft head's experts from 16 to 4 bits, the form the engine wants. */
private fun buildDraftHead(dir: File, onProgress: (Int, Int) -> Boolean) {
    val prefix = "mtp.layers.0.mlp.experts."
    val files = mutableMapOf<String, String>()
    readShardIndex(File(dir, "model.safetensors.index.json").inputStream()) { tensor, file ->
        if (tensor.startsWith(prefix)) files[tensor] = file
    }

    fun find(name: String): Pair<File, Long> {
        val tensor = prefix + name
        val shard = files[tensor]?.let { File(dir, it) } ?: throw IOException("The model has no $name")
        val span = Safetensors.spans(shard).find { it.name == tensor }
        return shard to (span?.start ?: throw IOException("${shard.name} has no $name"))
    }
    val (gateUp, gateUpAt) = find("gate_up_proj")
    val (down, downAt) = find("down_proj")
    val rc = NativeEngine.buildDraftHead(
        gateUp.path,
        gateUpAt,
        down.path,
        downAt,
        REPO.substringAfter('/'),
        File(dir, DRAFT_HEAD).path,
        object : BuildProgress {
            override fun onProgress(done: Int, total: Int) = onProgress(done, total)
        }
    )
    if (rc != 0) throw IOException("Making the draft head failed (${-rc})")
}

private fun shard(n: Int, size: Long, sha: String) =
    ModelFile("model-%05d-of-00011.safetensors".format(n), size, sha256 = sha)

/** Small files first: a wrong address or a full phone shows in seconds, not after hours. */
private fun files() = listOf(
    ModelFile("config.json", 26_083, gitSha1 = "22f230fca0c2edbb68674ba3b05cc97bff976845"),
    ModelFile("generation_config.json", 201, gitSha1 = "8fd7f7dbbded6006f8dd45e83fca0bafe48f4a04"),
    ModelFile("LICENSE", 11_544, gitSha1 = "f938136e3adacfd92be087f6e113b5d6d97f678f"),
    ModelFile(
        "chat_template.jinja",
        11_897,
        gitSha1 = "b197b4ac286fe3d94b5958305738eb4467f7fd0c",
        remote = "tokenizer-compat/chat_template.jinja"
    ),
    ModelFile(
        "tokenizer_config.json",
        8_645,
        gitSha1 = "3d4cff7c4b6ccdd4b1eecebdd23568b6508997ca",
        remote = "tokenizer-compat/tokenizer_config.json"
    ),
    ModelFile(
        "tokenizer.json",
        13_305_274,
        sha256 = "acfb8b5f1aefe5b6705cb33f4bd82e0525efcd6c26658f26a15397696983262e",
        remote = "tokenizer-compat/tokenizer.json"
    ),
    ModelFile(
        "model.safetensors.index.json",
        13_708_825,
        sha256 = "d9a3a102b669ec1be69fb9fd532e4f8dab63a6505240c677ae3a276ab215294c"
    ),
    shard(11, 1_620_050_576, "367f88bb517355a26207ba4414cec3eca215340f5c0816bf7f2e21a9f29dade5"),
    shard(6, 5_001_858_732, "ffb28872f4e6b7ded5d607543b3efe7a2e4227997cd6688b8d3a22da18c4899f"),
    shard(7, 5_003_655_704, "a9c6ee89bdf9226257a667c6dde66d8a9ae981f1ae8282a8c8937439642b5bd3"),
    shard(8, 4_985_053_736, "44312db528b88f06f84f33a2b18a5c8635ecbfa9d56fbfb10ab4474d2564239d"),
    shard(9, 5_003_360_472, "268bd47f06b70c160ecd70a151e2ed5cc18c30af3c3b3f939b7841445fc8a307"),
    shard(10, 4_783_456_968, "090252248c2837f16c172572f091256ec74f6af20f6911c111b66f9273f3168e"),
    shard(1, 4_320_101_152, "566336d97ebfd9aeb83093cf024d40a73240790201dc6c4010e3aa442f189f63"),
    shard(2, 4_320_101_160, "8cb0444328c504137fca8ade50c3b4a9f6220cdd94c4a41e25a0bd77d30d5ab5"),
    shard(3, 4_320_101_160, "af172e98b6e71431dcaf0ce3c54c418af3b5771703d15d6bb11c19e52de9d35a"),
    shard(4, 4_320_101_168, "082608a9178ef1ef898637e4efcdf538db94a22257f704cc9d359254e13950f3"),
    shard(5, 3_200_074_952, "8fbb9547980711d6650a4711561d72df9495c657912726d5c567cf24070a970b")
)
