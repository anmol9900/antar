package com.kaaldhwani.antar.engine

/** Speed of one reply, as the engine measured it. */
data class ReplyStats(
    val tokens: Int = 0,
    val tokensPerSecond: Double = 0.0,
    /** What was read this time, without [reusedTokens]. */
    val promptTokens: Int = 0,
    val promptPerSecond: Double = 0.0,
    val reusedTokens: Int = 0,
    val loadMs: Long = 0,
    val cacheHitPercent: Int = 0,
    val draftPercent: Int = 0,
    /** Where the tokens came from that weren't read again: "memory" or "file". */
    val from: String = "",
    val npu: Boolean = false,
    // These the app adds.
    val firstTextSeconds: Double = 0.0,
    val totalSeconds: Double = 0.0,
    val cacheMb: Int = 0,
    val heat: Int = 0,
    val grouped: Boolean = false,
    /** Of [tokens], those the model thought with. */
    val thoughtTokens: Int = 0,
    val thoughtEnded: Thoughts.Ended? = null,
    val readMs: Long = 0,
    val writeMs: Long = 0,
    val spent: Spent? = null,
    val times: ReplyTimes? = null,
    /** The least memory the phone had free, and the most of the app that was pushed out, while it ran. */
    val leastFreeMb: Int = 0,
    val swappedMb: Int = 0
) {
    /**
     * Whether the reply ended at the [limit] of tokens it was given, or where the chat's [context] ends, and not
     * because the model was done.
     */
    fun cutOff(limit: Int, context: Int) =
        tokens > 0 && (tokens >= limit || promptTokens + reusedTokens + tokens >= context - 2)
}

/** Where the time between a question and the last word went, in seconds, over all rounds of a reply with tools. */
data class ReplyTimes(
    val loading: Double = 0.0,
    val searching: Double = 0.0,
    /** For the person's yes before a search. */
    val waiting: Double = 0.0,
    val reading: Double = 0.0,
    val writing: Double = 0.0,
    val total: Double = 0.0,
    /** From the question until the first words of the answer, without what it thought. 0: there were none. */
    val firstWords: Double = 0.0,
    /** The longest the text stood still on screen before it went on. */
    val stood: Double = 0.0,
    /** From the model's last word until the typing animation was done. It comes after [total]. */
    val showing: Double = 0.0
) {
    val other get() = (total - loading - searching - waiting - reading - writing).coerceAtLeast(0.0)

    fun with(s: ReplyStats) = copy(
        loading = loading + s.loadMs / 1000.0,
        reading = reading + s.readMs / 1000.0,
        writing = writing + s.writeMs / 1000.0
    )
}

/** Where the time of writing a reply went, as the engine added it up. In milliseconds. */
data class Spent(
    /** One step writes one word, or two when a guess was right. */
    val steps: Int,
    /** How long the chat was, in tokens, at the first and the last step. */
    val from: Int,
    val to: Int,
    val total: Double,
    /** Waiting for experts that had to come from storage. */
    val storage: Double,
    val chip: Double,
    /** Guessing the next word; the engine does it between the steps, so it is not in [total]. */
    val guessing: Double,
    /** Layers that look back at the whole chat, and so slow down as it grows; and those that don't. */
    val attention: Double,
    val delta: Double,
    val hits: Int,
    val misses: Int,
    /** Experts fetched ahead, and those of them that were needed. */
    val ahead: Int,
    val aheadUsed: Int
) {
    val rest get() = (total - storage - chip).coerceAtLeast(0.0)
}

/** How far the model is with reading before it answers. [skipped]: what it still knew. */
data class Reading(
    val done: Int,
    val total: Int,
    val skipped: Int,
    val from: String = "",
    /** When the engine said so, on [EngineLog.clock]. */
    val at: Long = 0,
    /** Measured over this question. Null until the first part is read. */
    val perSecond: Double? = null,
    /** How many tokens the engine reads between two reports. 0: it reports only at the start. */
    val part: Int = 0
) {
    /** Tokens read by now. Never past the part the engine is on, and never quite done before it says so. */
    fun estimate(now: Long, usualSpeed: Double): Int {
        val since = (perSecond ?: usualSpeed) * (now - at).coerceAtLeast(0) / 1000
        val rest = (total - done).coerceAtLeast(0)
        val next = if (part > 0) minOf(part, rest) else rest
        return done + since.coerceAtMost(next * 0.95).toInt()
    }

    val percent get() = if (total > skipped) (100 * (done - skipped) / (total - skipped)).coerceIn(0, 100) else 100
}

/** The last chat file the engine wrote. */
data class KeptFile(val tokens: Int, val mb: Int, val ms: Int)

data class LoadedInfo(
    val cacheMb: Int,
    val residentMb: Int,
    val swapMb: Int,
    val drafting: Boolean,
    val npu: Boolean,
    val chunk: Int = 0,
    /** The graphics chip reads prompts in groups. */
    val grouped: Boolean = false,
    val readAhead: Int = 0,
    val learnAhead: Boolean = false,
    /** How the layers that look back run while writing: "" as the engine's makers wrote it, "mb" or "2p". */
    val lookBack: String = "",
    /** Experts the cache holds. */
    val slots: Int = 0
)

/** Which chip reads the prompts, and how. */
fun readBy(npu: Boolean, grouped: Boolean) = if (npu) {
    "NPU and GPU"
} else if (grouped) {
    "GPU, in groups"
} else {
    "GPU"
}

/** Reads the engine's own log lines: it reports its measurements there and nowhere else. */
class EngineLog(private val keep: Int = 300, private val now: () -> Long = ::clock) {
    private val lines = ArrayDeque<String>()
    private var profile: Map<String, String> = emptyMap()
    private var lastHits = 0L
    private var lastMisses = 0L

    var loaded: LoadedInfo? = null
        private set
    var directReads: Boolean? = null
        private set
    var replies = 0
        private set
    var lastReply: ReplyStats? = null
        private set

    @Volatile
    var kept: KeptFile? = null
        private set

    /** Whether the phone's own drawing goes before the model's work. Null until the engine was loaded. */
    @Volatile
    var screenFirst: Boolean? = null
        private set
    private var readingSince = 0L
    private var grouped = false
    private var lookBack = ""
    private var thought: Map<String, String> = emptyMap()
    private var spent: Spent? = null

    /** The engine's own words when the NPU did not work and the graphics chip took over. Null while all is well. */
    @Volatile
    var npuProblem: String? = null
        private set

    /** Cleared by whoever asks a question, so that an old one is never shown. */
    @Volatile
    var reading: Reading? = null

    /** Of a text that is scored word by word: how many words are done, and of how many. Cleared like [reading]. */
    @Volatile
    var scoring: Pair<Int, Int>? = null

    /** Grows with every line, so that a silent engine can be told from a slow one. */
    @Volatile
    var heard = 0L
        private set

    @Synchronized
    fun add(line: String) {
        heard++
        if (lines.size == keep) lines.removeFirst()
        lines.addLast(line)
        when {
            line.startsWith("VK_ENGINE_READY") -> {
                val v = pairs(line)
                loaded = LoadedInfo(
                    cacheMb = v.int("cache_mb"),
                    residentMb = v.int("rss_mb"),
                    swapMb = v.int("swap_mb"),
                    drafting = v["mtp"] == "1",
                    npu = v["hmx_prefill"] == "1",
                    chunk = v.int("prefill_chunk"),
                    grouped = grouped,
                    readAhead = v.int("pf"),
                    learnAhead = v["pf_hist"] == "1",
                    lookBack = lookBack,
                    slots = v.int("cache_slots")
                )
                grouped = false
                lookBack = ""
                lastHits = 0
                lastMisses = 0
            }

            line.startsWith("VK_CHAT_PROFILE") -> {
                profile = pairs(line)
                thought = emptyMap()
                spent = null
            }

            line.startsWith("VK_CHAT_TIMES") -> spent = spent(pairs(line))

            line.startsWith("VK_CHAT_THOUGHT") -> thought = pairs(line)

            line.startsWith("VK_CHAT_READING") -> {
                val v = pairs(line)
                val done = v.int("done")
                val total = v.int("total")
                // The first line of a question says how much is known already; the later ones count up from there.
                val going = reading?.takeIf { it.total == total && done > it.done }
                val t = now()
                if (going == null) readingSince = t
                val seconds = (t - readingSince) / 1000.0
                // Two reports close together say nothing about the speed.
                val speed = going?.takeIf { seconds >= 1 }?.let { (done - it.skipped) / seconds }
                reading =
                    Reading(done, total, going?.skipped ?: done, v["from"].orEmpty(), t, speed, loaded?.chunk ?: 0)
            }

            line.startsWith("VK_CHAT_SCORING") -> scoring = pairs(line).let { it.int("done") to it.int("total") }

            line.startsWith("VK_CHAT_DONE") -> finish(line)

            line.startsWith("VK_STATE_SAVED tokens") -> {
                val v = pairs(line)
                kept = KeptFile(v.int("tokens"), v.int("mb"), v.int("ms"))
            }

            line.startsWith("VK_PREFILL_GPU_MB on=1") -> grouped = true

            line.startsWith("VK_QSA_WRITE") ->
                lookBack =
                    pairs(line)["mode"].orEmpty().takeIf { it != "upstream" }.orEmpty()

            line.startsWith("VK_HMX_READY") || line.startsWith("VK_HMX_RECONNECT_OK") -> npuProblem = null

            line.startsWith("VK_HMX") && npuFailure.containsMatchIn(line) -> npuProblem = line.take(160)

            line.startsWith("VK_QUEUE") -> screenFirst = "priority=low" in line

            line.startsWith("[vk_q2_pack] active") -> directReads = "odirect=true" in line

            line.startsWith("VK_ODIRECT off") -> directReads = false
        }
    }

    /** Another model comes next: what was said of the last one must not pass for this one's. */
    @Synchronized
    fun forget() {
        profile = emptyMap()
        thought = emptyMap()
        spent = null
        lastHits = 0
        lastMisses = 0
        loaded = null
        lastReply = null
        directReads = null
        kept = null
        grouped = false
        npuProblem = null
        reading = null
        scoring = null
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    private fun finish(line: String) {
        val v = pairs(line)
        val hits = v["hits"]?.toLongOrNull() ?: 0
        val misses = v["misses"]?.toLongOrNull() ?: 0
        // For Qwen the engine counts them since it was loaded, and this reply is the difference. For the other models,
        // which it names in this line, it counts each reply by itself.
        if ("engine" in v) {
            lastHits = 0
            lastMisses = 0
        }
        val h = (hits - lastHits).coerceAtLeast(0)
        val m = (misses - lastMisses).coerceAtLeast(0)
        lastHits = hits
        lastMisses = misses
        val (accepted, drafted) = (v["mtp_acc"] ?: "0/0").split("/").map { it.toLongOrNull() ?: 0 }
            .let { it.first() to it.last() }
        lastReply = ReplyStats(
            tokens = v.int("generated"),
            tokensPerSecond = Regex("""\(([\d.]+) tok/s\)""").find(line)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0,
            promptTokens = profile.int("prefill_tokens"),
            promptPerSecond = profile["prefill_tps"]?.toDoubleOrNull() ?: 0.0,
            reusedTokens = profile.int("prefix_reused"),
            loadMs = profile["load_ms"]?.toLongOrNull() ?: 0,
            cacheHitPercent = percent(h, h + m),
            draftPercent = percent(accepted, drafted),
            from = reading?.from.orEmpty(),
            npu = loaded?.npu == true && npuProblem == null,
            grouped = loaded?.grouped == true,
            thoughtTokens = thought.int("tokens"),
            thoughtEnded = Thoughts.Ended.entries.find { it.name.equals(thought["ended"], ignoreCase = true) },
            readMs = profile["prefill_ms"]?.toLongOrNull() ?: 0,
            writeMs = v["decode_ms"]?.toLongOrNull() ?: 0,
            spent = spent
        )
        replies++
    }

    private fun spent(v: Map<String, String>): Spent? {
        fun ms(key: String) = (v["${key}_us"]?.toLongOrNull() ?: 0) / 1000.0
        if (v.int("steps") == 0) return null
        val total = ms("total")
        return Spent(
            steps = v.int("steps"),
            from = v.int("from"),
            to = v.int("to"),
            total = total,
            storage = ms("missing"),
            // All that isn't the processor's own work: it goes on fetching ahead while the graphics chip computes.
            chip = (total - ms("missing") - ms("words") - ms("orders")).coerceAtLeast(0.0),
            guessing = ms("draft"),
            attention = ms("attention"),
            delta = ms("delta"),
            hits = v.int("w_hits"),
            misses = v.int("w_misses"),
            ahead = v.int("guesses"),
            aheadUsed = v.int("guesses_used")
        )
    }

    private val npuFailure = Regex("(?i)fail|wrong|could not|missing|fallback|_ERR")

    private fun percent(part: Long, whole: Long) = if (whole > 0) (100 * part / whole).toInt() else 0

    private fun Map<String, String>.int(key: String) = this[key]?.toIntOrNull() ?: 0

    private fun pairs(line: String) = line.split(' ').mapNotNull {
        val at = it.indexOf('=')
        if (at > 0) it.substring(0, at) to it.substring(at + 1) else null
    }.toMap()

    companion object {
        fun clock() = System.nanoTime() / 1_000_000
    }
}
