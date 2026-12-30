package com.kaaldhwani.antar.agent

import java.math.BigDecimal

/** What code found in a reply: what holds, and what does not. */
data class Checked(val fine: List<String> = emptyList(), val faults: List<String> = emptyList()) {
    /** For under the reply, or null when there was nothing to check. */
    val line: String?
        get() = when {
            faults.isNotEmpty() -> "Checked by code: " + faults.joinToString(" ")
            fine.isNotEmpty() -> "Checked by code: " + fine.joinToString(", ") + "."
            else -> null
        }
}

/**
 * Looks at a finished reply with code: its sums, whether its JSON can be read by a program, and whether a list has
 * as many entries and as many seconds as were asked for. Only what is wrong is then asked for again.
 */
object Checks {
    fun of(question: String, reply: String): Checked {
        val fine = mutableListOf<String>()
        val faults = mutableListOf<String>()
        val sums = Sums.check(reply)
        faults += sums.wrong
        if (sums.checked > sums.wrong.size) {
            val right = sums.checked - sums.wrong.size
            fine += if (right == 1) "1 sum right" else "$right sums right"
        }
        var data: Any? = null
        json(reply)?.let { text ->
            try {
                data = Json.parse(text)
                fine += "JSON well-formed"
            } catch (e: JsonFault) {
                val line = text.take(e.at).count { it == '\n' } + 1
                faults += "The JSON can't be read by a program: ${e.message} in its line $line."
            }
        }
        val list = entries(data)
        val wanted = wanted(question)
        val got = wanted?.let { headed(reply, it.second) } ?: list?.size ?: table(reply)?.rows?.size ?: numbered(reply)
        if (wanted != null && got != null) {
            if (got == wanted.first) {
                fine += "${wanted.first} ${wanted.second}"
            } else {
                faults += "You were asked for ${wanted.first} ${wanted.second}; the answer has $got."
            }
        }
        val total = seconds(question)
        val each = (list?.let(::secondsOf) ?: table(reply)?.let(::secondsOf))
        if (total != null && each != null) {
            val sum = each.fold(BigDecimal.ZERO, BigDecimal::add)
            when {
                sum.compareTo(total) == 0 -> fine += "${Sums.show(sum)} seconds in all"

                // "12 shots of 5 seconds each" names the length of one.
                each.all { it.compareTo(total) == 0 } -> Unit

                else -> faults += "The seconds add up to ${Sums.show(sum)}, not ${Sums.show(total)}."
            }
        }
        return Checked(fine, faults)
    }

    /** What to ask the model, so that it mends only what is wrong. */
    fun fix(c: Checked) = "Antar checked your last answer by code and found this: ${c.faults.joinToString(" ")} " +
        "Correct only that and write the whole answer again. Change nothing else."

    // --- JSON ---

    private val fenced = Regex("""```([A-Za-z]*)[ \t]*\n(.*?)(```|$)""", RegexOption.DOT_MATCHES_ALL)

    /** The JSON in a reply: a block marked as such, or a reply that is nothing else. */
    private fun json(reply: String): String? {
        val whole = reply.trim()
        if (whole.startsWith("{") || whole.startsWith("[")) return whole
        return fenced.findAll(reply).firstOrNull {
            val body = it.groupValues[2].trimStart()
            val named = it.groupValues[1]
            named.equals("json", true) || (named.isEmpty() && (body.startsWith("{") || body.startsWith("[")))
        }?.groupValues?.get(2)?.trim()
    }

    /** The list a JSON answer is: the whole of it, or the only list in it. */
    private fun entries(data: Any?): List<*>? = when (data) {
        is List<*> -> data
        is Map<*, *> -> data.values.filterIsInstance<List<*>>().singleOrNull()
        else -> null
    }

    // --- How many were asked for ---

    private const val THINGS = "shots|scenes|items|ideas|titles|captions|points|steps|tips|names|options|hashtags|" +
        "tags|questions|verses|hooks|prompts|variations|versions|examples|rows|bullets|reasons|ways|songs|tracks|" +
        "posts|reels|clips|keywords|beats|slides|panels|headlines|taglines|lines"
    private val words =
        listOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    private val count = Regex(
        """\b(\d{1,3}|${words.joinToString("|")})\s+(?:[a-z-]+\s+){0,2}?($THINGS)\b""",
        RegexOption.IGNORE_CASE
    )

    /** How many of what, if the question names exactly one such number. */
    private fun wanted(question: String): Pair<Int, String>? {
        val all = count.findAll(question).map { m ->
            val n = m.groupValues[1].toIntOrNull() ?: (words.indexOf(m.groupValues[1].lowercase()) + 2)
            n to m.groupValues[2].lowercase()
        }.distinct().toList()
        return all.singleOrNull()?.takeIf { it.first > 1 }
    }

    /** Entries that each begin with their name and number, such as "### Shot 3". */
    private fun headed(reply: String, things: String): Int? {
        val one = Regex.escape(things.removeSuffix("s"))
        val numbers = Regex("""(?im)^[\s#>*_|-]{0,8}$one\s+(\d{1,3})\b""").findAll(reply)
            .map { it.groupValues[1].toInt() }.toSet()
        return numbers.size.takeIf { it > 1 }
    }

    private val item = Regex("""(?m)^ {0,1}(\d{1,3})[.)]\s+\S""")

    /** Entries of the one numbered list, if it counts from 1 without a gap. */
    private fun numbered(reply: String): Int? {
        val numbers = item.findAll(reply.replace(Regex("""```.*?(```|$)""", RegexOption.DOT_MATCHES_ALL), ""))
            .map { it.groupValues[1].toInt() }.toList()
        return numbers.size.takeIf { it > 1 && numbers == (1..it).toList() }
    }

    // --- Tables ---

    private class Table(val head: List<String>, val rows: List<List<String>>)

    private val ruled = Regex("""^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?$""")

    /** The first table of a reply. */
    private fun table(reply: String): Table? {
        val lines = reply.lines().map { it.trim() }
        val rule = lines.indexOfFirst { ruled.matches(it) && '|' in it }
        if (rule < 1 || '|' !in lines[rule - 1]) return null
        fun cells(line: String) = line.trim('|').split('|').map { it.trim().replace("*", "") }
        val rows = lines.drop(rule + 1).takeWhile { '|' in it }.map(::cells)
        return Table(cells(lines[rule - 1]), rows).takeIf { rows.isNotEmpty() }
    }

    // --- Seconds ---

    private val secondsAsked = Regex("""\b(\d{1,4})[\s-]*(seconds?|secs?|s)\b""", RegexOption.IGNORE_CASE)
    private val minutesAsked = Regex("""\b(\d{1,3})[\s-]*(minutes?|mins?)\b""", RegexOption.IGNORE_CASE)
    private val timed = Regex("""(?i)^(seconds?|secs?|duration|length|dur|time)(_?(s|secs?|seconds))?$""")
    private val timedHead = Regex("""(?i)\b(seconds?|secs?|duration|length)\b""")
    private val amount = Regex("""^(\d+(?:\.\d+)?)\s*(s|secs?|seconds?)?$""", RegexOption.IGNORE_CASE)

    /** The one length the question names, in seconds. */
    private fun seconds(question: String): BigDecimal? {
        val all = secondsAsked.findAll(question).map { it.groupValues[1].toBigDecimal() }.toList() +
            minutesAsked.findAll(question).map { it.groupValues[1].toBigDecimal() * BigDecimal(60) }
        return all.distinctBy { it.stripTrailingZeros() }.singleOrNull()
    }

    private fun amount(cell: Any?): BigDecimal? = when (cell) {
        is BigDecimal -> cell
        is String -> amount.matchEntire(cell.trim())?.groupValues?.get(1)?.toBigDecimal()
        else -> null
    }

    /** The seconds of every entry, if each has them under one name. */
    private fun secondsOf(list: List<*>): List<BigDecimal>? {
        val maps = list.map { it as? Map<*, *> ?: return null }
        val key = maps.firstOrNull()?.keys?.firstOrNull { it is String && timed.matches(it) } ?: return null
        return maps.map { amount(it[key]) ?: return null }
    }

    private fun secondsOf(t: Table): List<BigDecimal>? {
        val column = t.head.indexOfFirst { timedHead.containsMatchIn(it) }.takeIf { it >= 0 } ?: return null
        return t.rows.map { amount(it.getOrNull(column)) ?: return null }
    }
}

/** Where and why a text is not JSON. */
class JsonFault(message: String, val at: Int) : Exception(message)

/**
 * JSON as a strict program reads it. Android's own reader forgives a missing quote or a comma too many; the program
 * the answer is for may not.
 */
object Json {
    /** Maps, lists, strings, [BigDecimal]s, booleans and null. */
    fun parse(text: String): Any? {
        val p = Reader(text)
        val v = p.value()
        p.space()
        if (p.i < text.length) throw JsonFault("there is more after its end", p.i)
        return v
    }

    private class Reader(private val s: String) {
        var i = 0

        fun space() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }

        private fun fail(why: String): Nothing = throw JsonFault(why, minOf(i, s.length))

        fun value(): Any? {
            space()
            if (i >= s.length) fail("it ends too early")
            return when (val c = s[i]) {
                '{' -> map()
                '[' -> list()
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else fail("\"$c\" can't stand there")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            if (!s.startsWith(w, i)) fail("a word without quotes")
            i += w.length
            return v
        }

        private fun number(): BigDecimal {
            val m = NUMBER.matchAt(s, i) ?: fail("a number is written wrongly")
            i = m.range.last + 1
            return BigDecimal(m.value)
        }

        private fun string(): String {
            val out = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) fail("a quote is not closed")
                val c = s[i++]
                when {
                    c == '"' -> return out.toString()

                    c == '\\' -> {
                        if (i >= s.length) fail("a quote is not closed")
                        when (val e = s[i++]) {
                            'u' -> {
                                val code = s.substring(i, minOf(i + 4, s.length)).toIntOrNull(16)
                                if (code == null || i + 4 > s.length) fail("a \\u sign is written wrongly")
                                out.append(code.toChar())
                                i += 4
                            }

                            else -> out.append(ESCAPES[e] ?: fail("\\$e is not allowed in a text"))
                        }
                    }

                    c < ' ' -> {
                        i--
                        fail("a line break inside a text")
                    }

                    else -> out.append(c)
                }
            }
        }

        private fun list(): List<Any?> {
            val out = mutableListOf<Any?>()
            i++
            space()
            if (i < s.length && s[i] == ']') {
                i++
                return out
            }
            while (true) {
                out += value()
                space()
                if (i >= s.length) fail("a list is not closed")
                when (s[i++]) {
                    ']' -> return out

                    ',' -> {
                        space()
                        if (i < s.length && s[i] == ']') fail("a comma too many")
                    }

                    else -> {
                        i--
                        fail("a comma is missing")
                    }
                }
            }
        }

        private fun map(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            i++
            space()
            if (i < s.length && s[i] == '}') {
                i++
                return out
            }
            while (true) {
                space()
                if (i >= s.length) fail("an entry is not closed")
                if (s[i] == '}') fail("a comma too many")
                if (s[i] != '"') fail("a name without double quotes")
                val key = string()
                space()
                if (i >= s.length || s[i] != ':') fail("a colon is missing")
                i++
                out[key] = value()
                space()
                if (i >= s.length) fail("an entry is not closed")
                when (s[i++]) {
                    '}' -> return out

                    ',' -> Unit

                    else -> {
                        i--
                        fail("a comma is missing")
                    }
                }
            }
        }
    }

    private val NUMBER = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")
    private val ESCAPES = mapOf(
        '"' to '"',
        '\\' to '\\',
        '/' to '/',
        'b' to '\b',
        'f' to '\u000C',
        'n' to '\n',
        'r' to '\r',
        't' to '\t'
    )
}
