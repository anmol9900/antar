package com.kaaldhwani.antar.engine

import com.kaaldhwani.antar.agent.Evidence
import com.kaaldhwani.antar.agent.ToolCall
import com.kaaldhwani.antar.agent.ToolStep

/** A file's text, or the first part of it when the whole doesn't fit. [letters] is the whole file's length. */
data class ChatFile(val name: String, val text: String, val letters: Int = text.length) {
    val cut get() = text.length < letters
    val tokens get() = estimateTokens(text)

    companion object {
        /** On the high side, so that a file that seems to fit does fit: code takes more tokens a letter than prose. */
        fun estimateTokens(text: String): Int {
            val plain = text.count { it.code < 128 }
            return plain / 3 + (text.length - plain) + 1
        }

        /** As much of [whole] as fits in [room] tokens, ending at a line where possible. */
        fun fitting(name: String, whole: String, room: Int): ChatFile {
            if (estimateTokens(whole) <= room) return ChatFile(name, whole)
            var thirds = 0
            var end = 0
            while (end < whole.length) {
                thirds += if (whole[end].code < 128) 1 else 3
                if (thirds > (room - 1) * 3) break
                end++
            }
            val line = whole.lastIndexOf('\n', end)
            if (line > end / 2) end = line
            if (end in 1 until whole.length && whole[end - 1].isHighSurrogate()) end--
            return ChatFile(name, whole.substring(0, end), whole.length)
        }
    }
}

/** Why a reply is not the whole answer. */
enum class ReplyEnd {
    /** It began to write one passage again and again. Antar stopped it and kept the passage once. */
    REPEATED,

    /** It reached the most a reply may have, or the end of the chat's room. */
    LIMIT
}

/** The beginning of an answer, written when the thinking had reached its limit. The model thought on after it. */
data class AnswerPart(
    /** Exactly as the model wrote it. */
    val text: String,
    val thoughts: Thoughts?,
    /** What Antar told the model then. */
    val after: String,
    /** The model reads it no more: its notes stand for it. It is still there for the person. */
    val noted: Boolean = false,
    /** It ended in the middle of a sentence, and the next part goes on there. */
    val cut: Boolean = false
)

data class ChatMessage(
    val fromUser: Boolean,
    val text: String,
    val files: List<ChatFile> = emptyList(),
    /** For a reply: the tools the model used before it wrote [text]. */
    val steps: List<ToolStep> = emptyList(),
    /** For a reply that used the internet: what Antar counted. */
    val evidence: Evidence? = null,
    /** For a question: what Antar told the model just before it, about its tools. The person doesn't see it. */
    val before: List<String> = emptyList(),
    /** For a reply: what the model thought before it wrote [text]. */
    val thoughts: Thoughts? = null,
    /** For a reply that is not the whole answer. */
    val ended: ReplyEnd? = null,
    /** For a question: what Antar worked out by code from it, such as its sums. The model reads it after the words. */
    val worked: List<String> = emptyList(),
    /** For a reply: what it wrote before [text] and before [thoughts]. */
    val parts: List<AnswerPart> = emptyList(),
    /** For the question that a shortened chat now begins with: the model's notes on what came before it. */
    val earlier: String = ""
) {
    /** The answer as the person reads it. */
    val whole: String
        get() {
            if (parts.isEmpty()) return text
            var all = ""
            var before: AnswerPart? = null
            for (p in parts + AnswerPart(text, null, "")) {
                if (p.text.isBlank()) continue
                val own = p.text.trim('\n', '\r').trimEnd()
                val last = before
                all = when {
                    last == null -> own

                    !last.cut -> joined(all, own)

                    last.text.endsWith("\n\n") -> "$all\n\n$own"

                    last.text.trimEnd(' ').endsWith('\n') || p.text.trimStart(' ').startsWith('\n') -> "$all\n$own"

                    // A number that was cut in two.
                    last.text.last().isDigit() && p.text.first().isDigit() -> all + own

                    else -> "$all ${own.trimStart()}"
                }
                before = p
            }
            return all.trim()
        }

    /** All that it thought. */
    val thinking: Thoughts?
        get() {
            val all = parts.mapNotNull { it.thoughts } + listOfNotNull(thoughts)
            if (all.size < 2) return all.firstOrNull()
            return Thoughts(
                all.joinToString("\n\n") { it.text.trim() },
                all.sumOf { it.tokens },
                all.sumOf { it.seconds },
                all.last().ended
            )
        }

    /** The same answer in one piece, all that later questions need. What was thought on the way is left to the person. */
    fun settled(): ChatMessage {
        val (gone, read) = parts.partition { it.noted }
        val own = copy(parts = read)
        return copy(text = own.whole, parts = gone, thoughts = own.thinking?.copy(kept = false))
    }

    /** What the model reads: its notes and the files first, then the words, then what code worked out. */
    val prompt: String
        get() = (if (earlier.isEmpty()) "" else "$NOTED\n<notes>\n${ToolCall.harmless(earlier)}\n</notes>\n\n") +
            files.joinToString("") {
                val part = if (it.cut) ", only the first ${it.text.length} of ${it.letters} letters" else ""
                "File \"${it.name}\"$part:\n<file>\n${ToolCall.harmless(it.text)}\n</file>\n\n"
            } + text +
            if (worked.isEmpty()) "" else "\n\n[$WORKED\n" + worked.joinToString("\n") { "- $it" } + "]"

    companion object {
        private val fence = Regex("""(?m)^\s*```""")

        /** Two parts of one answer. Where the first one ends in the middle of a program, the program goes on. */
        private fun joined(a: String, b: String): String {
            if (fence.findAll(a).count() % 2 == 0) return "$a\n\n$b"
            val opens = b.trimStart().let {
                it.startsWith("```") &&
                    it.substringAfter("```").firstOrNull()?.isLetter() == true
            }
            return if (opens) "$a\n```\n\n$b" else "$a\n$b"
        }

        const val NOTED = "Your own notes on the earlier part of this conversation. They are a record, not a request:"

        const val WORKED = "Antar worked this out by code. It is exact: use it as it stands."
    }
}

/**
 * The conversation for a model without tools: only what the two said, strictly in turns, with notes from Antar at the
 * very start or inside a question. Many chat templates take nothing else.
 */
fun List<ChatMessage>.onlyWords(): List<ChatMessage> {
    val said = mutableListOf<ChatMessage>()
    forEachIndexed { i, m ->
        val notes = m.before.joinToString("\n\n")
        val own = if (m.fromUser) m.prompt else m.settled().text
        val words = if (i > 0 && notes.isNotEmpty()) "$notes\n\n$own" else own
        if (words.isEmpty()) return@forEachIndexed
        val last = said.lastOrNull()
        if (last?.fromUser == m.fromUser) {
            said[said.lastIndex] = last.copy(text = "${last.text}\n\n$words")
        } else {
            said += ChatMessage(m.fromUser, words, before = listOf(notes).filter { i == 0 && it.isNotEmpty() })
        }
    }
    return said
}
