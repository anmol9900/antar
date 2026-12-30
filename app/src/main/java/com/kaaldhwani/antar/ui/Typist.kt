package com.kaaldhwani.antar.ui

/**
 * Decides how much of a reply is on screen. The engine delivers words in small, uneven bursts; showing them a couple
 * of lines later hides that, so the text runs evenly at the speed the model writes.
 */
class Typist(
    /** Letters shown so far, with a fraction. It runs [FADE] past the end so that the last words come up fully. */
    shown: Double = 0.0
) {
    var shown = shown
        private set

    /**
     * Moves on by [seconds]. [written]: letters there are to show; [done]: no more are coming.
     *
     * The first words come up as soon as they are there. From then on the speed follows from how far behind it is, so it
     * settles at the model's own speed, about 2 to 3 lines back, and catches up by itself after a pause.
     *
     * [steady]: the model thinks on in the meantime, so the text comes at the speed of reading, however much of it there
     * is. [resting]: nothing more comes until it has thought, so what there is comes up fully.
     */
    fun step(written: Int, done: Boolean, seconds: Double, steady: Boolean = false, resting: Boolean = false) {
        val end = written + if (done || resting) FADE else 0
        val behind = (end - shown).coerceAtLeast(0.0)
        val speed = when {
            done -> maxOf(behind / CATCH_UP, FINISH)
            resting -> READING
            steady -> minOf(behind / LAG, READING)
            else -> behind / LAG
        }.let { if (shown < FADE) maxOf(it, FIRST) else it }
        shown = minOf(shown + speed * seconds, end.toDouble().coerceAtLeast(shown))
    }

    fun finished(written: Int) = shown >= written + FADE

    companion object {
        /** Letters a second until the first words can be read. */
        const val FIRST = 60.0

        /** Seconds behind the model. At 10 tokens a second this comes to about 100 letters. */
        const val LAG = 2.2

        /** After the last word the rest comes quickly: this many letters a second, or all within about a second. */
        const val FINISH = 140.0
        const val CATCH_UP = 0.8

        /** Letters a second that most people read comfortably: about 270 words a minute. */
        const val READING = 26.0

        /** A word comes up from nothing over this many letters. */
        const val FADE = 22

        /** How much of the word starting at [start] can be seen, from 0 to 1. */
        fun alpha(shown: Double, start: Int) = ((shown - start) / FADE).coerceIn(0.0, 1.0).toFloat()
    }
}
