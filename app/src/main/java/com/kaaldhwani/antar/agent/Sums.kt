package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.engine.ChatFile
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What a look at the sums in a reply found: how many there were, and the ones that come out differently. */
data class SumCheck(val checked: Int = 0, val wrong: List<String> = emptyList())

/**
 * Sums, dates, durations and counts done by code. A model of words gets them wrong now and then, and takes seconds
 * of thinking for what code does at once and always right. So Antar works out what it can see in a question before
 * the model reads it, and afterwards checks the sums the model wrote.
 */
object Sums {
    private val PRECISE = MathContext(30, RoundingMode.HALF_EVEN)
    private val HUNDRED = BigDecimal(100)
    private const val DECIMALS = 10
    private const val MOST = 6
    private const val MOST_DATES = 3
    private val EN = Locale.ENGLISH
    private val DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu", EN)
    private val DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", EN)

    private const val NUM = """(?:\d{1,3}(?:,\d{3})+|\d{1,2}(?:,\d{2})+,\d{3}|\d+)(?:\.\d+)?%?"""
    private const val OP = """(?:\s*(?:[+*×÷/^·−–-]|[xX](?=\s*[\d(−-]))\s*|(?<=%)\s+of\s+)"""
    private const val EXPR = """\(*[−-]?$NUM\)*(?:$OP\(*[−-]?$NUM\)*)+"""
    private val asked = Regex("""(?<![\w.,])$EXPR(?!\w)""")
    private val stated = Regex("""(?<![\w.,])($EXPR)\s*(=|≈|≃)\s*([−-]?$NUM)(?!\w|[.,]\d)""")

    // An operator that can be nothing else: 16/9, 3-4 and 1920x1080 are not sums.
    private val clear = Regex("""[+*×÷^·]|\sof\s|\s[xX/−–-]\s""")
    private val range = Regex("""\d[\d,.]*\s[−–-]\s\d[\d,.]*""")

    /** [expr] worked out exactly, or null if it is no sum. */
    fun work(expr: String): BigDecimal? {
        val plain = expr.replace(Regex("""(?<=\d),(?=\d)"""), "").replace(Regex("""\s+of\s+"""), "*")
            .replace(Regex("[×xX·]"), "*").replace('÷', '/').replace(Regex("[−–]"), "-")
        return Parser(plain).whole()
    }

    /** As a person writes it: 69,104 and 0.25, never 6.9104E+4. */
    fun show(v: BigDecimal): String {
        val cut = if (v.scale() > DECIMALS) v.setScale(DECIMALS, RoundingMode.HALF_EVEN) else v
        val plain = cut.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()
        val whole = plain.substringBefore('.').removePrefix("-")
        val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
        return (if (plain.startsWith("-")) "-" else "") + grouped +
            plain.substring(plain.indexOf('.').let { if (it < 0) plain.length else it })
    }

    /**
     * What code can say for sure about a question, each as a sentence for the model: the sums in it, durations that
     * are to be added, the dates it names, and the size of its files when it asks for a count.
     */
    fun forQuestion(
        text: String,
        files: List<ChatFile> = emptyList(),
        today: LocalDate = LocalDate.now(),
        /** The model was told the day already, as it is with the internet on. */
        dayTold: Boolean = false
    ): List<String> = (sums(text) + listOfNotNull(durations(text)) + dates(text, today, dayTold) + counts(text, files))
        .take(MOST)

    private fun sums(text: String) = asked.findAll(text).mapNotNull { m ->
        val expr = m.value.trim()
        if (!clear.containsMatchIn(expr)) return@mapNotNull null
        // "5 - 10 minutes" is from 5 to 10.
        if (range.matches(expr) && (work(expr)?.signum() ?: 0) < 0) return@mapNotNull null
        work(expr)?.let { "${tidy(expr)} = ${show(it)}" }
    }.distinct().toList()

    private fun tidy(expr: String) = expr.replace(Regex("""\s+"""), " ")

    // --- Durations ---

    private val clock = Regex("""(?<![\d:.])(\d{1,3}):([0-5]\d)(?::([0-5]\d))?(?![\d:])""")
    private val added = Regex(
        """\b(total|in all|add|adds|added|sum|altogether|combined|together|how long|runtime|run time|length|duration)\b""",
        RegexOption.IGNORE_CASE
    )
    private val ofTheDay =
        Regex("""\b\d{1,2}:\d\d\s*(am|pm|a\.m|p\.m|o'clock|ist|utc|gmt)\b""", RegexOption.IGNORE_CASE)

    private fun durations(text: String): String? {
        val all = clock.findAll(text).toList()
        if (all.size < 2 || !added.containsMatchIn(text) || ofTheDay.containsMatchIn(text)) return null
        val seconds = all.sumOf { m ->
            val (a, b, c) = m.destructured
            if (c.isEmpty()) a.toLong() * 60 + b.toLong() else a.toLong() * 3600 + b.toLong() * 60 + c.toLong()
        }
        val hours = all.any { it.groupValues[3].isNotEmpty() }
        val read = if (hours) "" else ", read as minutes:seconds,"
        return "The ${all.size} durations$read add up to ${asClock(seconds)} (${show(seconds.toBigDecimal())} seconds)."
    }

    fun asClock(seconds: Long): String {
        val s = "%02d".format(EN, seconds % 60)
        val m = seconds / 60 % 60
        return if (seconds >= 3600) "${seconds / 3600}:${"%02d".format(EN, m)}:$s" else "$m:$s"
    }

    // --- Dates ---

    private val months = listOf(
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november",
        "december"
    )
    private const val MONTH =
        "january|february|march|april|may|june|july|august|september|october|november|december|" +
            "jan|feb|mar|apr|jun|jul|aug|sept|sep|oct|nov|dec"
    private val dayFirst = Regex(
        """\b(\d{1,2})(?:st|nd|rd|th)?(?:\s+of)?\s+($MONTH)\b\.?,?(?:\s+(\d{4})\b)?""",
        RegexOption.IGNORE_CASE
    )
    private val monthFirst = Regex(
        """\b($MONTH)\b\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b(?!:)(?:,?\s+(\d{4})\b)?""",
        RegexOption.IGNORE_CASE
    )
    private val iso = Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""")
    private val aboutDays = Regex(
        """\b(today|tomorrow|yesterday|tonight|this week|next week|this month|next month|deadline|what day|""" +
            """which day|what date|todays date|today's date|weekday|""" +
            """days? (until|till|to|left|ago|from|before|after)|""" +
            """weeks? (until|till|to|left|ago|from|before|after)|monday|tuesday|wednesday|thursday|friday|saturday|""" +
            """sunday)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun dates(text: String, today: LocalDate, dayTold: Boolean): List<String> {
        val found = sortedMapOf<Int, LocalDate>()
        fun add(at: Int, year: String, month: Int, day: String) {
            val d = try {
                if (year.isNotEmpty()) {
                    LocalDate.of(year.toInt(), month, day.toInt())
                } else {
                    // Without a year it is the next such day.
                    LocalDate.of(today.year, month, day.toInt()).let { if (it < today) it.plusYears(1) else it }
                }
            } catch (_: DateTimeException) {
                return
            }
            found.putIfAbsent(at, d)
        }
        fun month(name: String) = months.indexOfFirst { it.startsWith(name.lowercase().take(3)) } + 1
        dayFirst.findAll(text).forEach {
            // "5 may come" is no date; "5 May" and "5 may 2027" are.
            if (it.groupValues[2] == "may" && it.groupValues[3].isEmpty()) return@forEach
            add(it.range.first, it.groupValues[3], month(it.groupValues[2]), it.groupValues[1])
        }
        monthFirst.findAll(text).forEach {
            // "may 5 people come" is no date; "May 5" is.
            if (it.groupValues[1] == "may") return@forEach
            add(it.range.first, it.groupValues[3], month(it.groupValues[1]), it.groupValues[2])
        }
        iso.findAll(text).forEach {
            add(it.range.first, it.groupValues[1], it.groupValues[2].toInt(), it.groupValues[3])
        }
        val named = found.values.distinct().take(MOST_DATES)
        if (named.isEmpty() && !aboutDays.containsMatchIn(text)) return emptyList()
        val said = mutableListOf<String>()
        if (!dayTold || named.isNotEmpty()) said += "Today is ${today.format(DAY)}."
        named.forEach { d ->
            val days = ChronoUnit.DAYS.between(today, d)
            val far = when {
                days == 0L -> "today"
                days > 0 -> "${days(days)} after today"
                else -> "${days(-days)} before today"
            }
            said +=
                "${d.format(DATE)} ${if (days < 0) "was" else "is"} a ${d.dayOfWeek.getDisplayName(FULL, EN)}, $far."
        }
        if (named.size == 2) {
            val (a, b) = named.sorted()
            said += "From ${a.format(DATE)} to ${b.format(DATE)} it is ${days(ChronoUnit.DAYS.between(a, b))}."
        }
        return said
    }

    private val FULL = java.time.format.TextStyle.FULL

    private fun days(n: Long): String {
        val plain = if (n == 1L) "1 day" else "${show(n.toBigDecimal())} days"
        return if (n < 14) plain else "$plain (${n / 7} weeks${if (n % 7 > 0) " and ${n % 7}" else ""})"
    }

    // --- Counts ---

    private val counted = Regex(
        """\b(how many|count|number of)\b.{0,40}\b(words?|lines?|letters?|characters?|chars?)\b|\bword count\b""",
        RegexOption.IGNORE_CASE
    )

    private fun counts(text: String, files: List<ChatFile>): List<String> {
        if (files.isEmpty() || !counted.containsMatchIn(text)) return emptyList()
        return files.take(MOST_DATES).map { f ->
            val words = f.text.split(Regex("""\s+""")).count { it.isNotEmpty() }
            val lines = if (f.text.isEmpty()) 0 else f.text.trimEnd('\n').count { it == '\n' } + 1
            val part = if (f.cut) "The part of \"${f.name}\" that you can see" else "\"${f.name}\""
            "$part has ${show(words.toBigDecimal())} words, ${show(lines.toBigDecimal())} lines and " +
                "${show(f.text.length.toBigDecimal())} letters with spaces."
        }
    }

    // --- The sums in a reply ---

    private val fence = Regex("""```.*?(```|$)""", RegexOption.DOT_MATCHES_ALL)
    private val marks = Regex("""\*\*|`|\$|₹|€|£|\\[,;! ]|\\left|\\right|\bRs\.?\s?""")

    /** Looks at every "sum = number" in [reply] outside its code. */
    fun check(reply: String): SumCheck {
        val text = reply.replace(fence, " ").replace("\\times", "×").replace("\\cdot", "·").replace("\\div", "÷")
            .replace("\\approx", "≈").replace("\\%", "%").replace(marks, "")
        var checked = 0
        val wrong = mutableListOf<String>()
        for (m in stated.findAll(text)) {
            // Part of something longer, such as "a + 2 × 3 = 7" or "= 400 + 8 = 408": not for this check.
            val before = text.substring(0, m.range.first).trimEnd().lastOrNull()
            val after = text.substring(m.range.last + 1).trimStart().firstOrNull()
            if ((before != null && before in "=+*×÷/^·(≈") || (after != null && after in "+*×÷/^·(=≈")) continue
            val expr = m.groupValues[1].trim()
            val exact = work(expr) ?: continue
            val number = m.groupValues[3].replace('−', '-')
            val said = number.removeSuffix("%").replace(",", "").toBigDecimalOrNull() ?: continue
            checked++
            val percent = number.endsWith("%") || '%' in expr
            val about = m.groupValues[2] != "="
            val fits = same(exact, said, about) ||
                (percent && (same(exact.multiply(HUNDRED), said, about) || same(exact, said.divide(HUNDRED), about)))
            if (!fits) wrong += "${tidy(expr)} is ${show(exact)}, not $number."
        }
        return SumCheck(checked, wrong.distinct())
    }

    /** Rounded or cut to the decimals that were written counts as right. */
    private fun same(exact: BigDecimal, said: BigDecimal, about: Boolean): Boolean {
        val off = exact.subtract(said).abs()
        if (off.signum() == 0) return true
        if (about && off <= exact.abs().multiply(BigDecimal("0.02"))) return true
        val places = maxOf(said.scale(), 0)
        return listOf(RoundingMode.HALF_UP, RoundingMode.DOWN).any { exact.setScale(places, it).compareTo(said) == 0 }
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun whole(): BigDecimal? = try {
            val v = sum()
            skip()
            v.takeIf { i == s.length }
        } catch (_: ArithmeticException) {
            null
        } catch (_: NumberFormatException) {
            null
        }

        private fun skip() {
            while (i < s.length && s[i] == ' ') i++
        }

        private fun next(): Char {
            skip()
            return if (i < s.length) s[i] else '\u0000'
        }

        private fun sum(): BigDecimal {
            var v = product()
            while (true) {
                when (next()) {
                    '+' -> {
                        i++
                        v = v.add(product())
                    }

                    '-' -> {
                        i++
                        v = v.subtract(product())
                    }

                    else -> return v
                }
            }
        }

        private fun product(): BigDecimal {
            var v = signed()
            while (true) {
                when (next()) {
                    '*' -> {
                        i++
                        v = v.multiply(signed(), PRECISE)
                    }

                    '/' -> {
                        i++
                        v = v.divide(signed(), PRECISE)
                    }

                    else -> return v
                }
            }
        }

        private fun signed(): BigDecimal {
            if (next() == '-') {
                i++
                return signed().negate()
            }
            return power()
        }

        private fun power(): BigDecimal {
            val base = single()
            if (next() != '^') return base
            i++
            val n = signed().intValueExact()
            if (n !in 0..MOST_POWER) throw ArithmeticException()
            return base.pow(n, PRECISE)
        }

        private fun single(): BigDecimal {
            if (next() == '(') {
                i++
                val v = sum()
                if (next() != ')') throw NumberFormatException()
                i++
                return percent(v)
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (start == i || i - start > MOST_DIGITS) throw NumberFormatException()
            return percent(BigDecimal(s.substring(start, i)))
        }

        private fun percent(v: BigDecimal): BigDecimal {
            if (i < s.length && s[i] == '%') {
                i++
                return v.divide(HUNDRED)
            }
            return v
        }
    }

    private const val MOST_POWER = 200
    private const val MOST_DIGITS = 30
}
