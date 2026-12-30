package com.kaaldhwani.antar.agent

/**
 * Answers in parts. When the thinking reaches its limit, the model first writes what it is sure of. The person reads
 * that while it thinks on, and the answer goes on from there. The chip can't do both at once, but it writes faster
 * than people read, and the time this leaves goes to the thinking.
 */
object ThinkOn {
    /** When the first part of the answer comes. */
    enum class Way {
        OFF,

        /** When the level's time to think is up. */
        AT_LIMIT,

        /** After [FIRST] tokens of thinking. All the level allows still follows, while the person reads. */
        EARLY
    }

    /** What [Way.EARLY] thinks before the first part. */
    const val FIRST = 512

    /** So often it thinks at most for one answer. */
    const val ROUNDS = 3

    /** A part is about this long, in tokens: it ends with the next sentence, or half as much again later. */
    const val PART = 160
    private const val LONGEST_PART = PART * 3 / 2

    /** Less thinking than this isn't worth another round. */
    private const val LEAST = 320

    /** What the rest of the answer needs. */
    private const val ANSWER = 512

    /** What [after] says at most, and the marks around it. */
    const val TELLING = 240

    /** The last words of a thought that goes on later, in the model's own voice. */
    const val PARTING = "\n\nMy time to think is up for the moment, and I will think on right after this. So now I " +
        "only write the first part of the answer: what I am already sure of, in a few sentences. I leave the final " +
        "result for later.\n"

    /** What the model is told after a part. */
    const val AFTER = "The person is reading that first part now. Think on from where you stopped. Then write only " +
        "what comes next in your answer, without repeating what is already there. If something in it turned out " +
        "to be wrong, begin with \"Correction:\" and give the right version openly."

    private const val MOST_FAULTS = 2
    private const val LONGEST_FAULT = 60
    private val marked = Regex("""(?im)^\W*correction\W*:""")

    /**
     * [AFTER], with what code found wrong in the sums of [part]. The code looks while nothing waits for it, and the
     * model hears of it before it thinks on.
     */
    fun after(part: String): String {
        val whole = part.trimEnd()
        // It may have been cut in the middle of a number.
        val sure = if (whole.lastOrNull()?.isDigit() == true) whole.dropLastWhile { !it.isWhitespace() } else whole
        val wrong = Sums.check(sure).wrong.filter { it.length <= LONGEST_FAULT }.take(MOST_FAULTS)
        if (wrong.isEmpty()) return AFTER
        return "Antar checked the sums in that part by code, exactly: ${wrong.joinToString(" ")} $AFTER"
    }

    /** How often a later part openly corrects an earlier one. */
    fun corrections(answer: String) = marked.findAll(answer).count()

    /** One round: at most [budget] tokens of thinking. [last]: the answer after it is the end of it. */
    data class Round(val budget: Int, val last: Boolean) {
        /** The engine's settings on top of those for the level; [reply]: the tokens an answer may have. */
        fun env(reply: Int, context: Int) = buildMap {
            put("TF_VK_THINK_BUDGET", "$budget")
            put("TF_VK_CHAT_MAX_TOKENS", "${minOf(reply + budget, context)}")
            if (!last) {
                put("TF_VK_PART", "$PART")
                put("TF_VK_PART_WORDS", PARTING)
            }
        }
    }

    /**
     * Round [number], counted from 0, for a level that thinks for [level] tokens, with room for [left] more in the
     * chat, after [thought] tokens of thinking. Null: there is no room for another round, so at 0 the answer comes in
     * one piece, as without all this. All rounds together never think less than the level would in one piece.
     */
    fun round(number: Int, level: Int, left: Int, way: Way = Way.AT_LIMIT, thought: Int = 0): Round? {
        fun after(budget: Int) = LONGEST_PART + TELLING + maxOf(LEAST, level - thought - budget) + ANSWER
        if (number == 0) {
            val first = if (way == Way.EARLY) minOf(level, FIRST) else level
            return if (left >= first + after(first)) Round(first, last = false) else null
        }
        if (left < LEAST + ANSWER) return null
        if (number < ROUNDS - 1 && way == Way.EARLY) {
            // Half of what is left to think, so that the text goes on in between.
            val half = maxOf(FIRST, (level - thought) / 2).coerceAtMost(level)
            if (left >= half + after(half)) return Round(half, last = false)
        }
        val another = after(level)
        val more = way != Way.EARLY && number < ROUNDS - 1 && left >= LEAST + another
        return Round(minOf(level, left - if (more) another else ANSWER), last = !more)
    }

    /** What is left of a chat of [context] tokens after [used], and after telling the model to think on. */
    fun left(context: Int, used: Int) = context - used - TELLING
}
