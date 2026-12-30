package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.engine.Thoughts
import org.json.JSONException
import org.json.JSONObject

/** A change to a file that Qwen proposes. The person decides; [state] is what they decided. */
data class Change(val path: String, val old: String, val new: String, val state: State = State.OFFERED) {
    enum class State { OFFERED, MADE, REFUSED }
}

/** One use of a tool: what the model wrote ([text]), what it got back, and the line the person sees. */
data class ToolStep(
    val text: String,
    val shown: String,
    val result: String,
    val change: Change? = null,
    /** What Antar told the model after the answer: that a project is open now, or that it must answer. */
    val after: String? = null,
    /** What the model thought before it called the tool. */
    val thoughts: Thoughts? = null
) {
    /** What the model said to the person before it called the tool. */
    val said get() = ToolCall.visible(text).trim()

    /** [after] with something more to tell. */
    fun with(said: String) = listOfNotNull(after, said).joinToString("\n\n")

    val worked get() = !result.startsWith(FAILED)

    companion object {
        const val FAILED = "This didn't work: "
    }
}

/** What the model asked for. An argument it gave without a name is under the name "". */
data class ToolCall(val name: String, val args: Map<String, String>) {
    companion object {
        private val call = Regex(
            """<function(?:=|\s+name=)\s*"?([A-Za-z_]+)"?([^>\n]*)>(.*?)(</function>|</tool_call>|$)""",
            RegexOption.DOT_MATCHES_ALL
        )
        private val arg = Regex(
            """<parameter(?:=|\s+name=)\s*"?([A-Za-z_]+)"?\s*>\n?(.*?)\n?(</parameter>|(?=<parameter)|$)""",
            RegexOption.DOT_MATCHES_ALL
        )
        private const val NAMES = "query|where|url|find|part|repo|folder|text|path|from_line|old|new"
        private val tag = Regex("""<($NAMES)>\n?(.*?)\n?</\1>""", RegexOption.DOT_MATCHES_ALL)
        private val given = Regex("""\b([A-Za-z_]+)\s*=\s*"([^"]*)"""")
        private val line = Regex("""\s*"?($NAMES)"?\s*[:=]\s*(.+)""")
        private val anyMark = Regex("""</?(?:parameter|function|tool_call)\b=?|</?($NAMES)>""")
        private val leadingName = Regex("""^(query|text|url|repo|path)["'\s:=>]+""")
        private val loose = Regex("""<tool_call>\s*(.*?)\s*</tool_call>""", RegexOption.DOT_MATCHES_ALL)
        private val written = Regex("""([A-Za-z_]+)\s*\((.*)\)""", RegexOption.DOT_MATCHES_ALL)
        private val marks = listOf("<tool_call>", "<function=", "<function name=")

        /**
         * The first call in a reply. Only a call that was written to its end counts. The model was trained on one way
         * of writing a call and mostly keeps to it, but not always, so the arguments are looked for in other ways too.
         */
        fun find(text: String): ToolCall? {
            val m = call.find(text) ?: return findLoose(text)
            if (m.groupValues[4].isEmpty()) return null
            return ToolCall(m.groupValues[1], given(m.groupValues[2]) + args(m.groupValues[3]))
        }

        private fun findLoose(text: String): ToolCall? {
            val body = loose.find(text)?.groupValues?.get(1) ?: return null
            json(body)?.let { o ->
                val name = o.optString("name").ifEmpty { return null }
                val inner = o.optJSONObject("arguments") ?: o.optJSONObject("parameters")
                return ToolCall(name, inner?.let(::pairs).orEmpty())
            }
            val w = written.matchEntire(body) ?: return null
            val named = given(w.groupValues[2])
            return ToolCall(w.groupValues[1], named.ifEmpty { bare(w.groupValues[2]) })
        }

        private fun args(body: String): Map<String, String> {
            val named = pairs(arg, body).ifEmpty { pairs(tag, body) }
            if (named.isNotEmpty()) return named
            json(body)?.let { o ->
                return pairs(o.optJSONObject("arguments") ?: o.optJSONObject("parameters") ?: o)
            }
            val lines = body.replace(anyMark, "").lines().filter { it.isNotBlank() }
            val said = lines.mapNotNull { line.matchEntire(it) }
            if (said.isNotEmpty() && said.size == lines.size) {
                return said.associate { it.groupValues[1] to it.groupValues[2].trim().trim('"', '>') }
            }
            return bare(body)
        }

        private fun bare(body: String): Map<String, String> {
            val text = body.replace(anyMark, " ").trim { it.isWhitespace() || it in "<>\"'{}=" }
                .replace(leadingName, "").trim()
            return if (text.isEmpty()) emptyMap() else mapOf("" to text)
        }

        private fun pairs(r: Regex, text: String) = r.findAll(text).associate {
            it.groupValues[1] to
                it.groupValues[2]
        }

        private fun pairs(o: JSONObject) = o.keys().asSequence().associateWith { o.get(it).toString() }

        private fun given(text: String) = pairs(given, text)

        private fun json(text: String): JSONObject? {
            val from = text.indexOf('{')
            val to = text.lastIndexOf('}')
            if (from < 0 || to < from || text.substring(0, from).any { it.isLetter() && '<' !in text }) return null
            return try {
                JSONObject(text.substring(from, to + 1))
            } catch (_: JSONException) {
                null
            }
        }

        /** A reply without its call, nor the first letters of one that is still being written. */
        fun visible(text: String): String {
            val at = marks.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull()
            if (at != null) return text.substring(0, at).trimEnd()
            val open = text.lastIndexOf('<')
            return if (open >= 0 &&
                marks.any { it.startsWith(text.substring(open)) }
            ) {
                text.substring(0, open).trimEnd()
            } else {
                text
            }
        }

        private val word = Regex("""\p{L}+""")
        private val digits = Regex("""\d+""")
        private val ownWords = (
            "$NAMES|tool|call|function|parameter|name|arguments|parameters|from|line|search|open|page|get|list|files|" +
                "code|read|file|edit|web|wikipedia|github"
            ).split('|', '_').toSet()

        /** How a call was written, for the test log: its marks and Antar's own words, every other word as "a". */
        fun shape(text: String): String {
            val from = marks.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return "no call"
            val masked = text.substring(from).replace(word) { if (it.value in ownWords) it.value else "a" }
                .replace(digits, "9").replace("\n", "/")
            return "$from+" + masked.replace(Regex("""a( a)+""")) { "a*${it.value.count { c -> c == 'a' }}" }
                .take(SHAPE)
        }

        private const val SHAPE = 260

        private val control = Regex("""<(?=\||/?tool_|/?function|/?parameter|/?think)""")

        /** Text from outside must not be able to pass for the chat's own marks. */
        fun harmless(text: String) = text.replace(control, "< ")
    }
}
