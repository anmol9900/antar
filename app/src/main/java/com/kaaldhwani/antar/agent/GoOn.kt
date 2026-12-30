package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.Chat
import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Thoughts

/**
 * Lets an answer go on until it is done. It may use all the room its chat has. When that is used up in the middle, the
 * model notes how far its work has come, and goes on from the question, those notes and the end of what it wrote. The
 * person sees one answer that keeps growing.
 */
object GoOn {
    /** The notes on the work at most, in tokens, and what may be thought before them. */
    private const val NOTES = 600
    private const val THOUGHT = 64

    /** What a chat leaves free at its end, so that notes can still be asked for: the request and the notes. */
    const val RESERVE = 960

    /** So often it makes room for one answer. That is up to about two hours on a Galaxy S26 Ultra. */
    const val MOST = 8

    /** Less room than this isn't worth another round. */
    private const val LEAST = 1000

    /** What the text after a thought needs. */
    private const val ANSWER = 512

    /** An answer gets at least this much. What is left of [RESERVE] then is still enough to ask for notes. */
    private const val LEAST_REPLY = 256

    /** The end of the answer that the model still reads word for word, in letters. */
    private const val TAIL = 1200

    /** Of a line that was cut off so much is given up at most. The model writes it again. */
    private const val GIVE_UP = 400

    /** After making room at most this share of the chat may be taken, or it would be full again at once. */
    private const val WORTH = 0.6

    private const val MOST_LETTERS = 3600
    private const val SENTENCE_ENDS = ".!?।"

    const val REQUEST =
        "This is Antar, not the person. The room for this answer is used up, so you will go on from your notes. The " +
            "person's last question and the end of your answer stay; everything else above will be gone. " +
            "Write the notes now: at most 300 words, in short lines that begin with \"- \". Keep what earlier notes " +
            "say if it still holds, what was said before the question that still matters, what you have found and " +
            "checked so far with every number and formula exactly as " +
            "above, which ways turned out wrong, and the next steps to the finished answer. No heading, no closing " +
            "words, and don't call a function."

    private const val ONWARD = "Your notes above say how far your work has come, and the person has read your answer " +
        "up to this point. "
    private const val WRITE = "Go on with the answer right after its last words, without repeating what is there, " +
        "until it is complete. If something in it turned out to be wrong, begin with \"Correction:\" and give " +
        "the right version openly."

    /** What the model is told when its answer had to stop. [noted]: it made room, and now has its notes. */
    fun order(thinks: Boolean, noted: Boolean) =
        (if (noted) ONWARD else "") + (if (thinks) "Think on from there first. Then: " else "") + WRITE

    /** The engine's settings for the notes, on top of the chat's own. */
    fun env(thinks: Boolean) = Compaction.env(thinks, limit(thinks))

    fun limit(thinks: Boolean) = NOTES + if (thinks) THOUGHT else 0

    /** The tokens that an answer may have before [end], of which [used] are taken. */
    fun left(end: Int, used: Int) = maxOf(end - used, LEAST_REPLY)

    /** An answer that had to stop has so much room [left] that it can go on as it is. */
    fun hasRoom(left: Int) = left >= LEAST

    /** The question leaves enough room beside it, so that starting again from it and some notes helps. */
    fun canMakeRoom(chat: Chat, context: Int): Boolean {
        val question = chat.messages.lastOrNull { it.fromUser } ?: return false
        return Room.size(listOf(question)) * chat.density + NOTES + TAIL / 3 <= context * WORTH
    }

    /**
     * Round [number] of thinking, counted from 0, with room for [left] tokens. The first ends when the level's time is
     * up, so that there is something to read. From then on it thinks as long as it needs, or as there is room. No round
     * is known to be the last: that is the one whose thought ends by itself. Null: make room first.
     */
    fun round(number: Int, level: Int, left: Int, way: ThinkOn.Way): ThinkOn.Round? {
        if (left < LEAST) return null
        // The engine keeps a third for the answer.
        val most = minOf(left - ANSWER, left * 2 / 3)
        val wanted = when {
            number > 0 -> most
            way == ThinkOn.Way.EARLY -> minOf(level, ThinkOn.FIRST)
            else -> level
        }
        return ThinkOn.Round(minOf(wanted, most), last = false)
    }

    /** It writes a part and thinks on after it: [thought] has the words that Antar ends such a thought with. */
    fun thinksOnAfter(thought: String?) = thought != null && ThinkOn.PARTING.trim().take(40) in thought

    /** The model's notes from its [reply], or null when they are no use. */
    fun notes(reply: String, chat: Chat, parts: List<AnswerPart>, cut: Boolean): String? {
        val read = chat.visibleToModel + ChatMessage(false, "", parts = parts)
        return Compaction.clean(reply, read, cut, MOST_LETTERS)
    }

    /** What stands in for the notes when the model wrote none: the earlier ones, and its last thoughts. */
    fun withoutNotes(chat: Chat, parts: List<AnswerPart>): String {
        val last = parts.mapNotNull { it.thoughts?.text }.lastOrNull().orEmpty().replace(ThinkOn.PARTING.trim(), "")
        val thought = last.trim().takeLast(TAIL).substringAfter(' ').replace(Regex("\\s+"), " ")
        return listOf(chat.notes, if (thought.isEmpty()) "" else "- The last I thought: $thought")
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    /**
     * The chat with room again: it begins with the question that is being answered, and [notes]. Of the answer the
     * model reads only the end. Null when that would hardly help, as after a question that fills the chat by itself.
     */
    fun makeRoom(chat: Chat, parts: List<AnswerPart>, notes: String, thinks: Boolean, context: Int): Roomier? {
        val question = chat.messages.indexOfLast { it.fromUser }
        val last = parts.lastOrNull() ?: return null
        if (question < 0) return null
        val text = if (last.cut) whole(last.text) else last.text
        val (gone, stays) = split(text)
        val head = listOfNotNull(gone?.let { AnswerPart(it, null, "", noted = true, cut = true) })
        val tail = AnswerPart(
            stays,
            last.thoughts?.copy(kept = false),
            order(thinks, noted = true),
            // After a whole sentence what follows is a paragraph of its own.
            cut = last.cut && SENTENCE_ENDS.none { text.trimEnd(' ').endsWith(it) }
        )
        val all = parts.dropLast(1).map { it.copy(noted = true) } + head + tail
        // Nothing it was told holds any more, as it reads everything anew.
        val new = chat.copy(contextStart = question, notes = notes, told = null)
        val first = new.messages[question].copy(earlier = notes)
        val size = Room.size(listOf(first, ChatMessage(false, "", parts = all)))
        return Roomier(new, all).takeIf { size * chat.density <= context * WORTH }
    }

    class Roomier(val chat: Chat, val parts: List<AnswerPart>)

    /** [text] as far as it is whole, after it was cut off in the middle of a line. "2." may be a line just begun. */
    fun whole(text: String): String {
        val ends = Regex("""(?<!\d)[.!?।](?=\s)|\n""").findAll(text).lastOrNull()?.range?.last ?: -1
        if (ends >= 0 && text.length - ends <= GIVE_UP) return text.take(ends + 1)
        // The engine stops in the middle of words and numbers too.
        val word = text.lastIndexOf(' ')
        return if (word > 0 && text.length - word <= GIVE_UP) text.take(word) else text
    }

    /**
     * A long text in two: what only the notes stand for, and what the model still reads. It is parted before a
     * paragraph if there is one, or a line, or a word. The break stays with the first, so that they join as they were.
     */
    internal fun split(text: String): Pair<String?, String> {
        if (text.length <= TAIL * 3 / 2) return null to text
        val from = text.length - TAIL
        val at = listOf("\n\n", "\n", " ").firstNotNullOfOrNull { mark ->
            text.lastIndexOf(mark, from).takeIf { it > 0 && it >= from - TAIL / 2 }?.let { it + mark.length }
        } ?: from
        return text.take(at) to text.substring(at)
    }
}
