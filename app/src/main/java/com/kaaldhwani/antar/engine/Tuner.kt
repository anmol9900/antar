package com.kaaldhwani.antar.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** One round: what one set of settings did on a freshly loaded engine. */
data class Trial(
    val writing: Double,
    val reading: Double = 0.0,
    /** Writing speed while copying a text, where guessing the next word nearly always works. */
    val copying: Double = 0.0,
    /** What the model wrote. It always picks its likeliest word, so the same prompt should get the same reply. */
    val text: String = "",
    val copied: String = "",
    /** Why these numbers say nothing about the settings, such as a setting the engine did not take. */
    val invalid: String? = null
)

/** One thing to try. */
class Idea(
    val label: String,
    /** Measured and shown, but the everyday settings stay as they are. */
    val reportOnly: Boolean = false,
    /** The reply must be the same letter for letter. Off for ideas that round their numbers in another way. */
    val sameText: Boolean = true,
    val change: (Tuning) -> Tuning
)

/** Ideas that are measured against each other and against the settings in use. */
class TestPart(
    val id: String,
    val label: String,
    val about: String,
    val ideas: List<Idea>,
    /** They are meant to read prompts faster, and must not slow the writing. They get a long prompt. */
    val forReading: Boolean = false,
    /** They are meant for long chats: writing is measured after a long prompt, in fewer rounds, as each is slow. */
    val longChat: Boolean = false
) {
    /** Reading differs by half or more, writing by a few percent, which takes more rounds to see. */
    val blocks get() = if (longChat) {
        3
    } else if (forReading) {
        4
    } else {
        6
    }
    val rounds get() = 1 + blocks * (ideas.size + 1)
}

/** How much faster (above 0) or slower something was. [wobble]: how far the average may be off, one standard error. */
data class Change(val percent: Double, val wobble: Double) {
    fun surely(atLeast: Double) = percent >= atLeast && percent > 2 * wobble

    companion object {
        /** From pairs of (with the idea, without it), measured one soon after the other. */
        fun of(pairs: List<Pair<Double, Double>>): Change? {
            val logs = pairs.filter { it.first > 0 && it.second > 0 }.map { ln(it.first / it.second) }
            if (logs.isEmpty()) return null
            val mean = logs.average()
            val spread = if (logs.size < 2) 0.0 else sqrt(logs.sumOf { (it - mean) * (it - mean) } / (logs.size - 1))
            return Change(100 * (exp(mean) - 1), 100 * spread / sqrt(logs.size.toDouble()))
        }
    }
}

/** What came of one idea. [change] is null when it was not measured; [verdict] then says why. */
data class Score(
    val label: String,
    val verdict: String,
    val rounds: Int = 0,
    val change: Change? = null,
    val copying: Change? = null,
    val better: Boolean = false
)

/** [drift]: how much the phone itself changed from the first rounds to the last, in percent. */
data class PartResult(
    val part: TestPart,
    val now: Trial,
    val scores: List<Score>,
    val drift: Double,
    val tuning: Tuning,
    val kept: String?
)

/**
 * Compares settings on this very phone. The same settings measured twice came out up to 20% apart on a Galaxy S26
 * Ultra, and a warm phone slows down by as much, so a single round proves nothing. Therefore:
 * - the settings in use and all ideas take turns in blocks, each second block backwards, so that a phone that slows
 *   steadily slows them all alike;
 * - each idea is compared with the settings in use of the same block, never with a round from long ago;
 * - it counts as faster only if the gain is over twice the wobble of its average.
 */
class Tuner(
    /** Why it can't be tried, or null. The trial is the first round, with the settings in use. */
    private val obstacle: (Tuning, Tuning, Trial) -> String?,
    /** Lets the phone cool before a block. */
    private val cool: suspend () -> Unit = {},
    /** Null when the engine failed. */
    private val measure: suspend (Tuning, TestPart, String) -> Trial?
) {
    suspend fun run(part: TestPart, start: Tuning): PartResult? {
        val first = measure(start, part, WARM_UP) ?: return null
        val out = mutableMapOf<Idea, Score>()
        val tries = part.ideas.associateWith { mutableListOf<Trial>() }
        val now = mutableListOf<Trial>()
        for (idea in part.ideas) {
            obstacle(idea.change(start), start, first)?.let { out[idea] = Score(idea.label, it) }
        }
        fun racing() = part.ideas.filter { it !in out }
        var block = 0
        while (block < part.blocks && racing().isNotEmpty()) {
            cool()
            for (idea in order(block, racing())) {
                if (idea == null) {
                    now += measure(start, part, NOW) ?: return null
                    continue
                }
                val t = measure(idea.change(start), part, idea.label)
                val why = if (t == null) "the engine failed with it" else t.invalid
                if (why != null) out[idea] = Score(idea.label, why, tries.getValue(idea).size) else tries[idea]!! += t!!
            }
            block++
            for (idea in racing()) {
                val mine = tries.getValue(idea)
                if (block >= 2 && !agrees(part, idea, mine, now)) {
                    out[idea] = Score(idea.label, "wrote another text, so it is not used", mine.size)
                } else if (block == 2 && part.blocks > 2 && hopeless(part, mine, now)) {
                    out[idea] = judge(part, idea, mine, now, 0.0)
                }
            }
        }
        val drift = drift(part, now)
        for (idea in racing()) out[idea] = judge(part, idea, tries.getValue(idea), now, drift)
        val scores = part.ideas.map { out.getValue(it) }
        val best = part.ideas.filter { out.getValue(it).better && !it.reportOnly }
            .maxByOrNull { out.getValue(it).change!!.percent }
        return PartResult(
            part,
            Trial(mean(now) { it.writing }, mean(now) { it.reading }, mean(now) { it.copying }),
            scores,
            drift,
            best?.change?.invoke(start) ?: start,
            best?.label
        )
    }

    private fun speed(part: TestPart, t: Trial) = if (part.forReading) t.reading else t.writing

    private fun judge(part: TestPart, idea: Idea, mine: List<Trial>, now: List<Trial>, drift: Double): Score {
        val pairs = mine.zip(now)
        val change = Change.of(pairs.map { (a, b) -> speed(part, a) to speed(part, b) })
        val side = Change.of(
            pairs.map { (a, b) ->
                if (part.forReading) {
                    a.writing to b.writing
                } else {
                    a.copying to
                        b.copying
                }
            }
        )
        val need = if (part.forReading) READING_GAIN else GAIN
        val verdict = when {
            change == null -> "nothing was measured"
            mine.size < part.blocks -> "slower in the first $FIRST_LOOK rounds, so left at that"
            abs(drift) > MAX_DRIFT -> "unclear, the phone's own speed changed too much"
            change.percent <= -need && -change.percent > 2 * change.wobble -> "slower"
            !change.surely(need) -> "no clear difference"
            side != null && side.percent < -MAX_LOSS -> if (part.forReading) "slows the writing" else "slows copying"
            idea.reportOnly -> "faster, not switched on"
            else -> "faster"
        }
        return Score(
            idea.label,
            verdict,
            mine.size,
            change,
            side.takeIf { !part.forReading },
            better = verdict.startsWith("faster")
        )
    }

    private fun hopeless(part: TestPart, mine: List<Trial>, now: List<Trial>) =
        (Change.of(mine.zip(now).map { (a, b) -> speed(part, a) to speed(part, b) })?.percent ?: 0.0) < HOPELESS

    /**
     * Reading ahead or keeping more in memory changes no sum, so the reply must be the same letter for letter. If the
     * settings in use don't repeat their own reply, only the first words can be asked for.
     */
    private fun agrees(part: TestPart, idea: Idea, mine: List<Trial>, now: List<Trial>): Boolean {
        val steady = now.all { it.text == now[0].text && it.copied == now[0].copied }
        return if (idea.sameText && !part.forReading && steady) {
            mine.all { it.text == now[0].text && it.copied == now[0].copied }
        } else {
            mine.zip(now).all { (a, b) -> a.text.commonPrefixWith(b.text).length >= minOf(SAME_LETTERS, b.text.length) }
        }
    }

    private fun drift(part: TestPart, now: List<Trial>): Double {
        if (now.size < 2 * FIRST_LOOK) return 0.0
        val before = mean(now.take(FIRST_LOOK)) { speed(part, it) }
        return if (before > 0) 100 * (mean(now.takeLast(FIRST_LOOK)) { speed(part, it) } / before - 1) else 0.0
    }

    private fun mean(of: List<Trial>, what: (Trial) -> Double) = if (of.isEmpty()) 0.0 else of.map(what).average()

    companion object {
        const val WARM_UP = "Warm-up"
        const val NOW = "As it is now"
        private const val FIRST_LOOK = 2
        private const val GAIN = 3.0
        private const val READING_GAIN = 10.0

        /** Worse than this after two rounds, an idea can't be worth the time and heat of four more. */
        private const val HOPELESS = -5.0
        private const val MAX_LOSS = 8.0
        private const val MAX_DRIFT = 25.0
        private const val SAME_LETTERS = 60

        /** Null stands for the settings in use. Every two blocks, each one's places add up to the same. */
        fun <T : Any> order(block: Int, ideas: List<T>): List<T?> {
            val all = listOf<T?>(null) + ideas
            val by = (block / 2) % all.size
            val turned = all.drop(by) + all.take(by)
            return if (block % 2 == 0) turned else turned.reversed()
        }
    }
}
