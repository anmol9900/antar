package com.kaaldhwani.antar.bench

import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.PartResult
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.Score
import com.kaaldhwani.antar.engine.Spent
import com.kaaldhwani.antar.engine.TestPart
import com.kaaldhwani.antar.engine.Trial
import com.kaaldhwani.antar.engine.Tuner
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.ModelProfile
import java.io.File
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A test the person can tick. */
data class TestChoice(val id: String, val label: String, val about: String, val seconds: Int) {
    val minutes get() = ceil(seconds / 60.0).toInt()
}

/** What one test found, ready to be shown and written down. */
data class TestResult(val title: String, val rows: List<Pair<String, String>>, val note: String = "")

data class Answer(val text: String, val stats: ReplyStats)

/** How the phone is doing at one moment. What a phone doesn't tell is null. */
data class Climate(
    /** Android's own scale; from 1 on it slows the chips. */
    val heat: Int = 0,
    /** 1.0 is where Android slows the phone hard. */
    val headroom: Float? = null,
    val batteryPercent: Int? = null,
    val batteryC: Double? = null,
    val gpuMhz: Long? = null,
    /** The fastest core's. */
    val cpuMhz: Long? = null
)

/** What the tests need from the app. */
interface TestRig {
    /**
     * Does [work] on a freshly loaded engine while the person looks on. If they leave in the middle, it starts again,
     * as Android slows an app that is out of sight. Null when that happens too often, or when [work] gives null.
     */
    suspend fun <T : Any> fresh(work: suspend () -> T?): T?

    /** One question. [more] goes on top of the settings that [tuning] leads to. Null when the engine failed. */
    suspend fun ask(tuning: Tuning, messages: List<ChatMessage>, more: Map<String, String> = emptyMap()): Answer?

    /** Why the engine isn't running as [tuning] says, or null. */
    fun notInUse(tuning: Tuning): String?

    /** Why [tuning] can't be tried next to [now], which was just measured with [stats]; or null. */
    fun obstacle(tuning: Tuning, now: Tuning, stats: ReplyStats): String?

    /** Android's own scale; from 1 on it slows the chips. */
    fun heat(): Int

    fun climate(): Climate = Climate(heat())

    /** Rest already when Android forecasts heat, in the tries that follow. */
    fun easeEarly(on: Boolean) = Unit

    /** Where the engine may write down which experts it uses, or null if that can't be done here. */
    fun traceFile(): File? = null

    /** How many experts the loaded engine's cache holds, and in how many MB. */
    fun cacheSlots(): Pair<Int, Int>? = null

    suspend fun pause(ms: Long)
}

/** Runs the tests that were ticked, one after the other. Everything measured is written down as soon as it is there. */
class TestRuns(
    private val model: ModelProfile,
    private val parts: List<TestPart>,
    /** A text of about 2,000 tokens. */
    private val longText: () -> String,
    private val rig: TestRig,
    private val write: (String, List<Pair<String, Any?>>) -> Unit,
    /** What is being done, how much of the whole is done, and about how many seconds are left. */
    private val onStep: (String, Float, Int) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    val choices = listOf(TestChoice(TIMES, "Where the time goes", TIMES_ABOUT, TIMES_ROUNDS * ROUND_S))
        .filter { model.reports } +
        parts.map { TestChoice(it.id, it.label, it.about, it.rounds * ROUND_S) } +
        TestChoice(QUESTIONS, "30 fixed questions", QUESTIONS_ABOUT, Questions.all.size * QUESTION_S) +
        listOf(
            TestChoice(STAMINA, STAMINA_LABEL, STAMINA_ABOUT, STAMINA_S + STAMINA_SPARE_S),
            TestChoice(STAMINA_EASED, EASED_LABEL, EASED_ABOUT, STAMINA_S + STAMINA_SPARE_S)
        ).filter { model.reports } +
        listOf(TestChoice(RECORD, RECORD_LABEL, RECORD_ABOUT, RECORD_ROUNDS * ROUND_S)).filter {
            rig.traceFile() != null
        }

    private var total = 1
    private var done = 0
    private var label = ""
    private var begun = 0L

    /** [onResult] gets each test's result and, if a faster setting was found, the settings to keep. */
    suspend fun run(chosen: Set<String>, start: Tuning, onResult: (TestResult, Tuning?) -> Unit) {
        val todo = choices.filter { it.id in chosen }
        total = todo.sumOf { it.seconds }.coerceAtLeast(1)
        done = 0
        begun = clock()
        var tuning = start
        for (c in todo) {
            val doneBefore = done
            write("test", listOf("is" to c.label, "settings" to tuning))
            val part = parts.find { it.id == c.id }
            var found: Tuning? = null
            val result = guarded(c.label) {
                when {
                    part != null -> compare(part, tuning)?.let { r ->
                        found = r.tuning.takeIf { r.kept != null }
                        show(r)
                    }

                    c.id == TIMES -> times(tuning)

                    c.id == RECORD -> record(tuning)

                    c.id == STAMINA -> stamina(tuning, STAMINA_LABEL, eased = false)

                    c.id == STAMINA_EASED -> stamina(tuning, EASED_LABEL, eased = true)

                    else -> questions(tuning)
                }
            }
            result.rows.forEach { (k, v) -> write("result", listOf("of" to c.id, "what" to k, "is" to v)) }
            write("result", listOf("of" to c.id, "note" to result.note.ifEmpty { null }, "keeps" to found))
            found?.let { tuning = it }
            done = doneBefore + c.seconds
            onResult(result, found)
        }
    }

    /** A mistake in one test must neither close the app nor take the other tests along. */
    private suspend fun guarded(title: String, test: suspend () -> TestResult?): TestResult = try {
        test() ?: TestResult(
            title,
            emptyList(),
            "It could not finish: the engine failed, or Antar was left too often."
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        write("failed", listOf("test" to title, "why" to e.stackTraceToString().take(TRACE_CHARS)))
        TestResult(title, emptyList(), "A mistake in the app ended this test. The test report says where.")
    }

    private fun step(what: String, seconds: Int) {
        label = what
        tell()
        done += seconds
    }

    private fun tell(what: String = label) {
        val left = total - done
        // The estimate follows this phone's own pace once there is something to go by.
        val pace = if (done >= PACE_AFTER_S) ((clock() - begun) / 1000.0 / done).coerceIn(0.2, 4.0) else 1.0
        onStep(what, (done.toFloat() / total).coerceIn(0f, 1f), (left * pace).roundToInt().coerceAtLeast(0))
    }

    /** A warm phone runs slower, so it gets a rest. The wait has an end: some phones never get cool. */
    private suspend fun cool() {
        val from = rig.heat()
        var left = if (from >= HOT) HOT_WAIT_S else WARM_WAIT_S
        while (rig.heat() > 0 && left > 0) {
            tell("Letting the phone cool, at most $left s")
            rig.pause(COOL_STEP_S * 1000L)
            left -= COOL_STEP_S
        }
        if (from > 0) write("cooled", listOf("from" to from, "to" to rig.heat()))
    }

    // --- Settings against each other ---

    private suspend fun compare(part: TestPart, start: Tuning): PartResult? {
        var last: ReplyStats? = null
        val tuner = Tuner(
            obstacle = { tuning, now, _ -> last?.let { rig.obstacle(tuning, now, it) } },
            cool = ::cool
        ) { tuning, _, name ->
            step("${part.label}: $name", ROUND_S)
            rig.fresh {
                val more = SHORT_REPLY + if (part.forReading) model.measuring else emptyMap()
                val prompt = when {
                    part.longChat -> longChat()
                    part.forReading -> Prompts.NOTES + Prompts.EXPLAIN
                    else -> Prompts.EXPLAIN
                }
                val prose = rig.ask(tuning, question(prompt), more) ?: return@fresh null
                val copy = if (part.forReading || part.longChat) {
                    null
                } else {
                    rig.ask(tuning, question(Prompts.COPY), more)
                        ?: return@fresh null
                }
                last = prose.stats
                val trial = Trial(
                    writing = prose.stats.tokensPerSecond,
                    reading = prose.stats.promptPerSecond,
                    copying = copy?.stats?.tokensPerSecond ?: 0.0,
                    text = prose.text,
                    copied = copy?.text.orEmpty(),
                    invalid = rig.notInUse(tuning)
                )
                note(part.id, name, prose, trial.invalid)
                copy?.let { note(part.id, "$name, copying", it, null) }
                trial
            }
        }
        return tuner.run(part, start)
    }

    private fun note(test: String, name: String, a: Answer, invalid: String?) {
        val s = a.stats
        write(
            "round",
            listOf(
                "of" to test,
                "with" to name,
                "writing" to s.tokensPerSecond,
                "tokens" to s.tokens,
                "reading" to s.promptPerSecond.takeIf { s.promptTokens >= LONG_ENOUGH },
                "from_memory" to "${s.cacheHitPercent}%",
                "guesses_kept" to "${s.draftPercent}%",
                "cache_mb" to s.cacheMb,
                "least_free_mb" to s.leastFreeMb,
                "swapped_mb" to s.swappedMb,
                "heat" to s.heat,
                // Enough to see whether two replies are the same one.
                "text" to "${a.text.length}:%08x".format(a.text.hashCode()),
                "spent" to s.spent,
                "problem" to invalid
            )
        )
    }

    private fun show(r: PartResult): TestResult {
        val unit = "tokens a second"
        val now = if (r.part.forReading) {
            "%.0f read, %.1f written".format(EN, r.now.reading, r.now.writing)
        } else {
            "%.1f, copying %.1f".format(EN, r.now.writing, r.now.copying)
        }
        val drift = if (abs(r.drift) >= 5) " The phone itself got ${percent(r.drift)} during the test." else ""
        val kept =
            r.kept?.let { "Now in use: ${it.replaceFirstChar(Char::lowercase)}." } ?: "Your settings stay as they are."
        return TestResult(
            r.part.label,
            // Without an idea that could run, the settings in use were not measured either.
            listOfNotNull(
                ("Now, in $unit" to now).takeIf {
                    r.now.writing > 0
                }
            ) + r.scores.map { it.label to show(it) },
            kept + drift
        )
    }

    private fun show(s: Score): String {
        val c = s.change ?: return s.verdict.replaceFirstChar(Char::uppercase)
        return "%+.0f%% ±%.0f, %s".format(EN, c.percent, c.wobble, s.verdict)
    }

    private fun percent(p: Double) = "%.0f%% ".format(EN, abs(p)) + if (p < 0) "slower" else "faster"

    /** A chat of about 2,200 tokens that ends in the short question. */
    private fun longChat() = longText() + "\n\n" + Prompts.NOTES + "Leave all of this aside now. " + Prompts.EXPLAIN

    // --- Which experts are used ---

    /**
     * Has the engine write down every expert it asks for in a short chat, in copying and in a long chat. The report
     * file takes the recording along, and this says at once what other cache sizes would have found at hand.
     */
    private suspend fun record(tuning: Tuning): TestResult? {
        val file = rig.traceFile() ?: return null
        val more = mapOf("TF_VK_EXPERT_TRACE" to file.path)
        val slots = rig.fresh {
            file.delete()
            step("Recording: a short chat", ROUND_S)
            rig.ask(tuning, question(Prompts.EXPLAIN), more) ?: return@fresh null
            step("Recording: copying", ROUND_S)
            rig.ask(tuning, question(Prompts.COPY), more) ?: return@fresh null
            step("Recording: a long chat", ROUND_S)
            rig.ask(tuning, question(longChat()), more) ?: return@fresh null
            rig.cacheSlots() ?: (0 to 0)
        } ?: return null
        val keys = if (file.exists()) CacheReplay.keys(file.readBytes()) else IntArray(0)
        if (keys.isEmpty()) {
            return TestResult(RECORD_LABEL, emptyList(), "The engine recorded nothing: it is too old for this.")
        }
        val (held, mb) = slots
        val rows = mutableListOf(
            "Recorded" to "%,d uses of %,d different experts".format(EN, keys.size, keys.distinct().size)
        )
        if (held > 0 && mb > 0) {
            REPLAY_MB.filter { it != mb }.plus(mb).sorted().forEach { size ->
                val found = CacheReplay.found(keys, (held.toLong() * size / mb).toInt())
                rows += "Cache of %,d MB".format(EN, size) + (if (size == mb) " (now)" else "") to
                    "about %.0f%% at hand".format(EN, found * 100)
            }
        }
        return TestResult(
            RECORD_LABEL,
            rows,
            "Counted from a cold start, by a simple rule. The recording goes into the report file."
        )
    }

    // --- Ten minutes ---

    /** A reply that began at [atMs]; [climate] is how the phone was at [endMs], when it was done. */
    private class Round(
        val atMs: Long,
        val endMs: Long,
        val text: String,
        val stats: ReplyStats,
        val climate: Climate
    ) {
        val minute get() = (atMs / MINUTE_MS).toInt() + 1
        val endMinute get() = (endMs / MINUTE_MS).toInt() + 1
    }

    /**
     * Writes the same short answer again and again for ten minutes. A phone is fastest when it is cool: what counts in
     * a long sitting is the speed at the end.
     */
    private suspend fun stamina(tuning: Tuning, title: String, eased: Boolean): TestResult? {
        cool()
        rig.easeEarly(eased)
        try {
            val start = rig.climate()
            val planned = done
            val rounds = rig.fresh {
                done = planned
                val begun = clock()
                val all = mutableListOf<Round>()
                while (clock() - begun < STAMINA_S * 1000L) {
                    val at = clock() - begun
                    done = planned + (at / 1000).toInt()
                    tell("$title: minute ${at / 60_000 + 1} of ${STAMINA_S / 60}")
                    val a = rig.ask(tuning, question(Prompts.EXPLAIN), STAMINA_REPLY) ?: return@fresh null
                    val now = rig.climate()
                    all += Round(at, clock() - begun, a.text, a.stats, now)
                    write(
                        "minute",
                        listOf(
                            "at_s" to at / 1000,
                            "tokens_per_s" to a.stats.tokensPerSecond,
                            "tokens" to a.stats.tokens,
                            "heat" to now.heat,
                            "headroom" to now.headroom,
                            "battery" to now.batteryPercent,
                            "battery_c" to now.batteryC,
                            "gpu_mhz" to now.gpuMhz,
                            "cpu_mhz" to now.cpuMhz
                        )
                    )
                }
                all.toList()
            } ?: return null
            return staminaResult(title, start, rounds, eased)
        } finally {
            rig.easeEarly(false)
        }
    }

    private fun staminaResult(title: String, start: Climate, rounds: List<Round>, eased: Boolean): TestResult {
        if (rounds.isEmpty()) return TestResult(title, emptyList(), "Nothing was written.")
        // Tokens over the time they took, not the mean of the speeds: a slow reply weighs as much as it lasted.
        fun speed(of: List<Round>): Double {
            val seconds = of.sumOf {
                if (it.stats.tokensPerSecond > 0) it.stats.tokens / it.stats.tokensPerSecond else 0.0
            }
            return if (seconds > 0) of.sumOf { it.stats.tokens } / seconds else 0.0
        }
        val end = rounds.last()
        val first = speed(rounds.filter { it.atMs < MINUTE_MS }.ifEmpty { rounds.take(1) })
        val last = speed(rounds.filter { it.atMs >= end.atMs - MINUTE_MS })
        val slowest = rounds.minBy { it.stats.tokensPerSecond }
        val warmFrom = rounds.firstOrNull { it.climate.heat >= HOT }?.endMinute
        val texts = rounds.map { it.text }.distinct().size
        fun one(v: Double) = "%.1f".format(EN, v)
        val rows = listOfNotNull(
            "First minute" to "${one(first)} tokens a second",
            "Last minute" to one(last) + if (first > 0) ", " + percent((last / first - 1) * 100) else "",
            "Slowest reply" to "${one(slowest.stats.tokensPerSecond)}, in minute ${slowest.minute}",
            "Heat" to "level ${start.heat} at the start, ${end.climate.heat} at the end" +
                (warmFrom?.let { "; level $HOT from minute $it" } ?: ""),
            end.climate.headroom?.let { h ->
                "Heat forecast" to (start.headroom?.let { "%.2f at the start, ".format(EN, it) } ?: "") +
                    "%.2f at the end (1.00 is where Android slows the phone hard)".format(EN, h)
            },
            end.climate.batteryPercent?.let { b ->
                "Battery" to (start.batteryPercent?.let { "from $it% to " } ?: "") + "$b%" +
                    (end.climate.batteryC?.let { ", %.1f °C at the end".format(EN, it) } ?: "")
            },
            listOfNotNull(
                end.climate.gpuMhz?.let { "graphics $it MHz" },
                end.climate.cpuMhz?.let { "fastest core $it MHz" }
            ).takeIf { it.isNotEmpty() }?.let { "Chip clocks at the end" to it.joinToString(", ") },
            "Replies" to "${rounds.size}, " + if (texts == 1) "the same text every time" else "$texts different texts"
        )
        val note = "In a long sitting the speed that counts is the last minute's." +
            if (eased) " Here Antar rested a little whenever Android forecast heat: compare with the other run." else ""
        return TestResult(title, rows, note)
    }

    // --- Where the time goes ---

    private suspend fun times(tuning: Tuning): TestResult? {
        val explain = question(Prompts.EXPLAIN)
        val long = question(longChat())
        suspend fun take(name: String, messages: List<ChatMessage>, more: Map<String, String> = emptyMap()): Answer? {
            step("Where the time goes: $name", ROUND_S)
            return rig.ask(tuning, messages, SHORT_REPLY + more)?.also { note(TIMES, name, it, null) }
        }
        cool()
        val (short, far, same) = rig.fresh {
            // The first round fills the cache, and shows that measuring doesn't change what is written.
            val plain = take("short chat, not measured", explain, TIMER_OFF) ?: return@fresh null
            val before = take("short chat", explain) ?: return@fresh null
            val far = take("long chat", long) ?: return@fresh null
            val after = take("short chat again", explain) ?: return@fresh null
            Triple(listOf(before, after), far, plain.text == before.text)
        } ?: return null
        val alone = model.withoutGuessing.takeIf { it.isNotEmpty() }?.let { off ->
            cool()
            rig.fresh { take("without guessed words", explain, off) }
        }
        val s = short.mapNotNull { it.stats.spent }
        val f = far.stats.spent
        val speed = short.map { it.stats.tokensPerSecond }.average()
        val rows =
            mutableListOf("Speed" to "%.1f and %.1f tokens a second".format(EN, speed, far.stats.tokensPerSecond))
        if (s.isNotEmpty() && f != null) {
            fun row(name: String, of: (Spent) -> Double) {
                rows += name to "%.0f and %.0f ms".format(EN, s.map { of(it) / it.steps }.average(), of(f) / f.steps)
            }
            row("One step of writing") { it.total + it.guessing }
            row("Waiting for storage") { it.storage }
            row("Graphics chip") { it.chip }
            row("Guessing the next word") { it.guessing }
            row("The rest") { it.rest }
            row("Layers that look back") { it.attention }
            row("Layers that don't") { it.delta }
            rows += "Fetched ahead and used" to "${used(s)} and ${used(listOf(f))}"
        }
        alone?.let {
            rows += "Without guessed words" to "%.1f tokens a second".format(EN, it.stats.tokensPerSecond)
        }
        val words = f?.let { "The long chat had ${it.from} tokens. " }.orEmpty()
        return TestResult(
            "Where the time goes",
            rows,
            "First number: short chat, second: long chat. $words" +
                if (same) "Measuring did not change the reply." else "Careful: measuring changed the reply."
        )
    }

    private fun used(of: List<Spent>) =
        of.sumOf { it.ahead }.let { all -> if (all == 0) "none" else "${100 * of.sumOf { it.aheadUsed } / all}%" }

    // --- The fixed questions ---

    private suspend fun questions(tuning: Tuning): TestResult? {
        val right = mutableMapOf<Question, Boolean>()
        cool()
        val before = done
        rig.fresh {
            right.clear()
            done = before
            var talk = emptyList<ChatMessage>()
            for (q in Questions.all) {
                step("Question ${right.size + 1} of ${Questions.all.size}: ${q.kind.label}", QUESTION_S)
                val long = q.kind == Question.Kind.LONG
                val text = if (long && talk.isEmpty()) longText() + "\n\n" + q.text else q.text
                val asked = (if (long) talk else emptyList()) + ChatMessage(true, text)
                val a = rig.ask(tuning, asked, QUESTION_REPLY) ?: return@fresh null
                if (long) talk = asked + ChatMessage(false, a.text)
                right[q] = q.right(a.text)
                write(
                    "question",
                    listOf(
                        "id" to q.id,
                        "right" to right[q],
                        "seconds" to a.stats.totalSeconds,
                        "tokens" to a.stats.tokens,
                        // These are the app's own questions, never the person's.
                        "answer" to a.text.take(ANSWER_CHARS)
                    )
                )
            }
            right
        } ?: return null
        val rows = Question.Kind.entries.map { k ->
            val of = right.filterKeys { it.kind == k }.values
            k.label to "${of.count { it }} of ${of.size}"
        }
        val wrong = right.filterValues { !it }.keys.joinToString { it.id }
        return TestResult(
            "30 fixed questions",
            listOf("Right" to "${right.values.count { it }} of ${right.size}") + rows,
            if (wrong.isEmpty()) "All of them right." else "Not right: $wrong. The answers are in the test report."
        )
    }

    private fun question(text: String) = listOf(ChatMessage(true, text))

    companion object {
        const val TIMES = "times"
        const val QUESTIONS = "questions"
        const val STAMINA = "stamina"
        const val RECORD = "record"
        private const val RECORD_LABEL = "Which experts are used"
        private const val RECORD_ABOUT =
            "Records which parts of the model each word needs, to try cache sizes without wearing the phone"
        private const val RECORD_ROUNDS = 3
        private val REPLAY_MB = listOf(1024, 1536, 2048, 2560, 3072)
        const val STAMINA_EASED = "stamina_eased"
        private const val STAMINA_LABEL = "Ten minutes of writing"
        private const val STAMINA_ABOUT =
            "The first minute against the last, with heat, chip clocks and battery. Warms the phone"
        private const val EASED_LABEL = "Ten minutes, resting early"
        private const val EASED_ABOUT =
            "The same, with a short rest whenever Android forecasts heat. Run both to compare"
        private const val STAMINA_S = 600
        private const val STAMINA_SPARE_S = 60
        private const val MINUTE_MS = 60_000L

        // Short replies, so that every minute has its own numbers.
        private val STAMINA_REPLY = mapOf("TF_VK_CHAT_MAX_TOKENS" to "192")
        private val EN = Locale.ENGLISH
        private const val TIMES_ABOUT = "What each word waits for, in a short and a long chat"
        private const val QUESTIONS_ABOUT = "English, Hindi, code, exact JSON and finding facts in a text"
        private const val TIMES_ROUNDS = 5

        /** Seconds a round takes with loading, from the rounds of 0.7 and the copying that came on top. */
        private const val ROUND_S = 40
        private const val QUESTION_S = 12
        private const val TRACE_CHARS = 1200
        private const val PACE_AFTER_S = 120
        private const val HOT = 2
        private const val HOT_WAIT_S = 240
        private const val WARM_WAIT_S = 60
        private const val COOL_STEP_S = 5
        private const val LONG_ENOUGH = 200
        private const val ANSWER_CHARS = 240

        /** Enough for the test's answers, so that one that never ends doesn't hold up the test. */
        private val SHORT_REPLY = mapOf("TF_VK_CHAT_MAX_TOKENS" to "320")
        private val QUESTION_REPLY = mapOf("TF_VK_CHAT_MAX_TOKENS" to "240")
        private val TIMER_OFF = mapOf("TF_VK_DECODE_SUM" to "0")
    }
}
