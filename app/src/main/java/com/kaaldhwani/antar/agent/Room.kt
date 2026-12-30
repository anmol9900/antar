package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.engine.ChatFile.Companion.estimateTokens
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.models.ThinkLevel

/** Keeps what tools brought back from crowding the conversation out of the model's small memory. */
object Room {
    /** The engine takes about 3,800 tokens at once in a chat of 4,096. The estimate is on the high side. */
    const val TOKENS = 3600

    /** What a chat that thinks leaves free on top, or there would be no room left to think in. */
    const val THINKING = 700

    /** What a chat of [context] tokens may hold before the model answers. */
    fun tokens(context: Int) = context - (Profiles.USUAL_CONTEXT - TOKENS)

    /** The most a level can think in a chat of [context] tokens: the engine leaves a third for the answer. */
    fun most(level: ThinkLevel, context: Int) = minOf(level.tokens, tokens(context) * 2 / 3)

    /** What a chat that thinks as [level] says leaves free on top: half of what the level may use, [THINKING] at least. */
    fun thinking(level: ThinkLevel?, context: Int) = if (level == null) 0 else maxOf(THINKING, most(level, context) / 2)

    /** The least of the guess that is believed: what comes next may be code, which takes more tokens a letter. */
    const val DENSEST = 0.7
    private const val TO_SPARE = 1.05
    private const val ENOUGH = 800

    /**
     * How much of the guess for a chat, [size], the engine really [counted]. The guess is on the high side, and by it
     * alone a chat would forget its beginning long before it is full. Null: too short to tell.
     */
    fun density(size: Int, counted: Int): Double? =
        if (size < ENOUGH || counted <= 0) null else (counted * TO_SPARE / size).coerceIn(DENSEST, 1.0)

    const val LEFT_OUT = "(left out to save room)"

    fun size(messages: List<ChatMessage>) = messages.sumOf { m ->
        val parts = m.parts.filter { !it.noted }.sumOf {
            estimateTokens(it.text) + size(it.thoughts) +
                estimateTokens(it.after)
        }
        parts + m.before.sumOf(::estimateTokens) + estimateTokens(m.prompt) + size(m.thoughts) + m.steps.sumOf {
            estimateTokens(it.text) + estimateTokens(it.result) + estimateTokens(it.after.orEmpty()) + size(it.thoughts)
        }
    }

    private fun size(t: Thoughts?) = t?.takeIf { it.kept }?.let { estimateTokens(it.text) } ?: 0

    /**
     * Leaves out what the model thought and what tools found for earlier questions, then for this one but for the newest. All at once and for
     * good: each such change makes the model read the conversation again from there.
     */
    fun fit(messages: List<ChatMessage>, room: Int = TOKENS): List<ChatMessage> {
        if (size(messages) <= room) return messages
        val earlier = messages.mapIndexed { i, m ->
            if (i < messages.lastIndex) {
                m.settled().copy(steps = m.steps.map(::empty))
            } else {
                m
            }
        }
        if (size(earlier) <= room) return earlier
        return earlier.mapIndexed { i, m ->
            if (i < messages.lastIndex) m else m.copy(steps = m.steps.dropLast(1).map(::empty) + m.steps.takeLast(1))
        }
    }

    /** A failure is short, and [Toolbox.lookedInVain] must still see it later. */
    private fun empty(s: ToolStep) = s.copy(result = if (s.worked) LEFT_OUT else s.result, thoughts = null)
}
