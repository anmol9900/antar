package com.kaaldhwani.antar.engine

/**
 * Finds a reply that has begun to write one passage again and again. A model that always takes its likeliest word
 * can fall into that and never leave: on a Galaxy S26 Ultra one sentence of 128 letters filled 2,800 tokens, eight
 * minutes, and the next replies copied it.
 *
 * Only an exact repeat counts, at least four times in a row and long: a chorus sung three times, a table's ruled
 * line and rows that differ in a number are never taken for one.
 */
object Loops {
    private const val PROBE = 24
    private const val MAX_PERIOD = 1200
    private const val SHORT_PERIOD = 60
    private const val MIN_LETTERS = 480
    private const val MIN_LETTERS_SHORT = 1200
    private const val COPIES = 4
    private const val TRIES = 6

    /** A line this short is often the same by right, such as a closing bracket. */
    private const val LINE = 16
    private const val LINE_LETTERS = 12

    private val verse = Regex(
        """\b(lyrics?|songs?|chorus|chants?|mantras?|poems?|verses?|hooks?|refrain|bhajan|aarti|geet|gaana|repeat|""" +
            """times)\b|गीत|गाना|मंत्र|भजन|आरती|कविता|दोहरा""",
        RegexOption.IGNORE_CASE
    )

    /** Whether the person asked for something in which a line may well come four times: a chorus or a chant. */
    fun mayRepeat(asked: List<String>) = asked.any { verse.containsMatchIn(it) }

    /** [line] is one that no list, table or program would have four times in a row. */
    private fun saysSomething(line: String) =
        line.length >= LINE && '\n' in line && line.count(Char::isLetter) >= LINE_LETTERS

    /**
     * The repeat is found from wherever it first matches, which can be a few marks before the passage really
     * ends: its full stop and line end also stand before its first time. Those still belong to it.
     */
    private fun wholeEnd(text: String, at: Int): Int {
        var end = at
        while (end < text.length && text[end - 1] != '\n' && text[end] in ".,;:!?)]}\"'…।\n ") end++
        return end
    }

    /**
     * Where [text] should end, after the passage's first time, if its end is such a repeat. Unless [patient], a line
     * that comes four times is enough, however short; not inside a program.
     */
    fun cut(text: String, patient: Boolean = true): Int? {
        val n = text.length
        if (n < if (patient) MIN_LETTERS else COPIES * LINE) return null
        val strict = !patient && text.split("```").size % 2 == 1
        val probe = text.substring(n - PROBE)
        // The nearest earlier place with the same last letters is not always one passage back: a passage can hold
        // those letters twice.
        var at = n - PROBE
        repeat(TRIES) {
            at = text.lastIndexOf(probe, at - 1)
            if (at < 0 || n - PROBE - at > MAX_PERIOD) return null
            val period = n - PROBE - at
            var start = n - period
            while (start > 0 && text[start - 1] == text[start - 1 + period]) start--
            val letters = n - start
            val enough = when {
                strict && saysSomething(text.substring(n - period)) -> 0
                period < SHORT_PERIOD -> MIN_LETTERS_SHORT
                else -> MIN_LETTERS
            }
            // A short passage that repeats, but not for long enough, is no loop at twice or four times its length
            // either.
            if (letters >= COPIES * period) return if (letters >= enough) wholeEnd(text, start + period) else null
        }
        return null
    }
}

/** Looks at a reply as it grows. The engine sends the whole text again for each token, so not every time. */
class LoopWatch(private val every: Int = 24, private val patient: Boolean = true) {
    private var seen = 0

    fun cut(text: String): Int? {
        if (text.length < seen + every) return null
        seen = text.length
        return Loops.cut(text, patient)
    }
}

/**
 * Watches one reply while it is written. Thinking that repeats is ended, so that the answer comes; an answer that
 * repeats is stopped, and keeps the passage once.
 */
class RepeatGuard(
    private val endThinking: () -> Unit,
    private val stop: () -> Unit,
    /** Lines may come again by right; see [Loops.mayRepeat]. */
    patient: Boolean = true
) {
    private val thoughts = LoopWatch(patient = patient)
    private val answers = LoopWatch(patient = patient)

    /** The thinking was ended for repeating. */
    var thinking = false
        private set

    /** Where the answer ends, if it was stopped for repeating. */
    var cutAt: Int? = null
        private set

    /** The [answer] so far as it should be shown; [thought] is the thinking before it, if there is any. */
    fun keep(thought: String?, answer: String): String {
        cutAt?.let { return answer.take(it) }
        if (answer.isEmpty()) {
            if (!thinking && thought != null && thoughts.cut(thought) != null) {
                thinking = true
                endThinking()
            }
            return answer
        }
        val at = answers.cut(answer) ?: return answer
        cutAt = at
        stop()
        return answer.take(at)
    }
}
