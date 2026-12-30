package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.Chat
import com.kaaldhwani.antar.engine.ChatFile.Companion.estimateTokens
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Thoughts

/**
 * Makes a long chat short again without forgetting it. In the quiet moment after a reply the model writes notes on the
 * chat it has just read, so that it only has to read the request for them. The chat then goes on from the notes and the
 * newest messages: less to read, a faster step, and room to think. The person still sees everything.
 */
object Compaction {
    /** The notes at most, in tokens. */
    const val NOTES = 420

    /** What a model that thinks in this chat may think first. */
    private const val THOUGHT = 64

    /** The newest messages stay word for word as far as they fit in this, in tokens; the last question always does. */
    private const val KEEP = 1200

    /** A file, or a pasted text of so many tokens: notes can't replace it, so it stays as long as there is room. */
    private const val LONG_TEXT = 1000

    /** What the notes stand for must be so many times as long as they are, or little is gained by writing them. */
    private const val STANDS_FOR = 3

    /** The shorter chat must be at most this much of the longer one, or the reading isn't worth it. */
    private const val WORTH = 0.6

    private const val LEAST_LETTERS = 40
    private const val MOST_LETTERS = 2400

    const val REQUEST =
        "This is Antar, not the person. This conversation is getting long, so it will go on from your notes " +
            "instead of its whole text. Write those notes now: at most 200 words, in short lines that begin with " +
            "\"- \". Keep what later answers need: what the person wants, their instructions and choices, names, " +
            "numbers, dates and results exactly as they are above, what was decided, and what is still open. Keep " +
            "what earlier notes say if it still holds. Write only what was really said, in the language of the " +
            "conversation. No heading, no closing words, and don't call a function."

    /** The engine's settings for the notes, on top of the chat's own; [thinks]: this chat does. */
    fun env(thinks: Boolean, limit: Int = limit(thinks)) = buildMap {
        put("TF_VK_CHAT_MAX_TOKENS", "$limit")
        put("TF_VK_TEMPERATURE", "0")
        put("TF_VK_PRESENCE", "0")
        if (thinks) put("TF_VK_THINK_BUDGET", "$THOUGHT")
    }

    fun limit(thinks: Boolean) = NOTES + if (thinks) THOUGHT else 0

    /**
     * From which message on the chat stays word for word, or null when there is nothing to gain yet. That is once it
     * fills half of its [context]; [full]: the next question has no room, so it can't wait any longer. What was thought
     * on the way doesn't count: that can be left out without any notes.
     */
    fun due(chat: Chat, context: Int, full: Boolean): Int? {
        val used = tokens(chat, kept(chat, chat.contextStart))
        if (!full && used < context / 2) return null
        val start = start(chat) ?: return null
        val old = chat.messages.subList(chat.contextStart, start)
        val whole = old.any { it.files.isNotEmpty() || (it.fromUser && estimateTokens(it.text) > LONG_TEXT) }
        if (!full && whole) return null
        val stays = tokens(chat, kept(chat, start))
        return start.takeIf { used - stays >= NOTES * STANDS_FOR && stays + NOTES <= used * WORTH }
    }

    /** The last question, or an earlier one if all that follows it is short. */
    private fun start(chat: Chat): Int? {
        val questions = (chat.contextStart + 1 until chat.messages.size).filter { chat.messages[it].fromUser }
        return questions.firstOrNull { tokens(chat, kept(chat, it)) <= KEEP } ?: questions.lastOrNull()
    }

    /** As it all is read anew, what was thought on the way can go. */
    private fun kept(chat: Chat, start: Int) = chat.messages.drop(start).map { if (it.fromUser) it else it.settled() }

    private fun tokens(chat: Chat, messages: List<ChatMessage>) = (Room.size(messages) * chat.density).toInt()

    /** The chat as it goes on from [notes] and the messages from [start] on. It still has to be briefed. */
    fun apply(chat: Chat, start: Int, notes: String) =
        chat.copy(messages = chat.messages.take(start) + kept(chat, start), contextStart = start, notes = notes)

    /**
     * What of the model's [reply] is good for notes on [messages], or null when it is no use. A line with a number that
     * nobody mentioned is left out: a small model changes one now and then. [cut]: it had to stop at its limit.
     */
    fun clean(reply: String, messages: List<ChatMessage>, cut: Boolean = false, most: Int = MOST_LETTERS): String? {
        val known = messages.flatMap { m ->
            listOf(m.prompt, m.whole, m.thinking?.text.orEmpty()) + m.before +
                m.steps.flatMap { listOf(it.text, it.result) }
        }.flatMapTo(mutableSetOf(), ::numbers)
        val all = ToolCall.visible(Thoughts.split(reply).second).trim().lines().map { it.trim() }
            .filter { line -> line.any { it.isLetterOrDigit() } }
        val whole = if (cut && all.size > 1) all.dropLast(1) else all
        val told = whole.distinct()
        val sure = told.filter { known.containsAll(numbers(it)) }
        val notes = sure.joinToString("\n")
        val good = notes.length in LEAST_LETTERS..most && sure.size * 2 > whole.size
        return notes.takeIf { good }
    }

    private val between = Regex("""(?<=\d)[,\u00A0\u202F](?=\d{2,3}(\D|$|,))""")
    private val number = Regex("""\d{2,}""")

    /** Numbers of two digits or more, whichever way thousands are parted. */
    private fun numbers(text: String) = number.findAll(text.replace(between, "")).map { it.value }.toSet()
}
