package com.kaaldhwani.antar.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/** One piece of a reply. [length] is how many letters it shows, which the typing animation counts. */
sealed interface Block {
    val length: Int

    data class Paragraph(val text: AnnotatedString) : Block {
        override val length get() = text.length
    }

    data class Heading(val level: Int, val text: AnnotatedString) : Block {
        override val length get() = text.length
    }

    /** A line of a list: [mark] is a bullet or a number, [depth] how far it is set in. */
    data class Item(val depth: Int, val mark: String, val text: AnnotatedString) : Block {
        override val length get() = text.length
    }

    data class Quote(val text: AnnotatedString) : Block {
        override val length get() = text.length
    }

    data class Code(val language: String, val text: String) : Block {
        override val length get() = text.length
    }

    data class Table(val rows: List<List<AnnotatedString>>) : Block {
        override val length get() = rows.sumOf { r -> r.sumOf { it.length } }
    }

    data object Rule : Block {
        override val length get() = 1
    }
}

/**
 * Turns the marks a model writes (stars, hashes, dashes, bars) into structure. It knows what models use, not all of
 * Markdown, and leaves anything else as it was written.
 *
 * While a reply is still being written, marks at its end may be half there. With [writing] they are read as the start
 * of what they will most likely become, so that text already on screen doesn't change its look later.
 */
object Markdown {
    private val heading = Regex("""^ {0,3}(#{1,6})\s+(.*?)\s*#*$""")
    private val item = Regex("""^(\s*)([-*+•]|\d{1,3}[.)])\s+(.*)$""")
    private val rule = Regex("""^ {0,3}([-*_])(\s*\1){2,}\s*$""")
    private val fence = Regex("""^\s*(`{3,}|~{3,})\s*([^`\s]*).*$""")
    private val quote = Regex("""^ {0,3}> ?(.*)$""")
    private val loneMark = Regex("""^\s*([#*+_`~-]{1,4}|\d{1,3}[.)]?)\s*$""")
    private val divider = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$""")

    fun parse(text: String, writing: Boolean = false): List<Block> {
        val lines = text.split('\n')
        val out = mutableListOf<Block>()
        val words = mutableListOf<String>()
        fun inline(s: String, last: Boolean) = Inline(s.trim(), writing && last).run()
        fun flush(last: Boolean = false) {
            if (words.any { it.isNotBlank() }) {
                out += Block.Paragraph(inline(words.joinToString("\n") { it.trim() }, last))
            }
            words.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val last = i == lines.lastIndex
            val open = fence.find(line)
            val table =
                line.trimStart().startsWith("|") || ('|' in line && i < lines.lastIndex && isDivider(lines[i + 1]))
            when {
                open != null -> {
                    flush()
                    val mark = open.groupValues[1]
                    val body = mutableListOf<String>()
                    while (++i < lines.size &&
                        !lines[i].trim().let { it.startsWith(mark) && it.all { c -> c == mark[0] } }
                    ) {
                        body += lines[i]
                    }
                    // A closing fence that is only half written must not show up as code.
                    if (writing && i >= lines.size &&
                        body.lastOrNull()?.trim()?.let { it.isNotEmpty() && mark.startsWith(it) } == true
                    ) {
                        body.removeAt(body.lastIndex)
                    }
                    if (body.isNotEmpty() || !writing) {
                        out += Block.Code(open.groupValues[2], body.joinToString("\n").trimIndent())
                    }
                }

                line.isBlank() -> flush()

                rule.matches(line) -> {
                    flush()
                    out += Block.Rule
                }

                table && (writing || (i < lines.lastIndex && isDivider(lines[i + 1]))) -> {
                    flush()
                    val rows = mutableListOf<List<AnnotatedString>>()
                    while (i < lines.size && '|' in lines[i]) {
                        if (!isDivider(lines[i])) rows += cells(lines[i]).map { inline(it, i == lines.lastIndex) }
                        i++
                    }
                    i--
                    val wide = rows.maxOfOrNull { it.size } ?: 0
                    if (wide > 0) out += Block.Table(rows.map { r -> r + List(wide - r.size) { AnnotatedString("") } })
                }

                heading.matches(line) -> {
                    flush()
                    val (marks, said) = heading.find(line)!!.destructured
                    // Bold in a heading says nothing more: it is bold already.
                    out += Block.Heading(marks.length, inline(said.replace("**", ""), last))
                }

                item.matches(line) -> {
                    flush()
                    val (space, mark, said) = item.find(line)!!.destructured
                    val depth = (space.replace("\t", "    ").length + 1) / 2
                    out += Block.Item(depth.coerceAtMost(4), if (mark[0].isDigit()) mark else "•", inline(said, last))
                }

                quote.matches(line) -> {
                    flush()
                    val said = mutableListOf<String>()
                    while (i < lines.size && quote.matches(lines[i])) said += quote.find(lines[i++])!!.groupValues[1]
                    i--
                    out += Block.Quote(inline(said.joinToString("\n"), i == lines.lastIndex))
                }

                // A lone mark at the very end is the start of a list, heading or rule whose text is still to come.
                writing && last && loneMark.matches(line) -> flush()

                // An indented line under a list item goes on with that item.
                words.isEmpty() && line.startsWith(
                    "  "
                ) && out.lastOrNull() is Block.Item && lines[i - 1].isNotBlank() -> {
                    val before = out.removeAt(out.lastIndex) as Block.Item
                    out += before.copy(
                        text = buildAnnotatedString {
                            append(before.text)
                            append('\n')
                            append(inline(line, last))
                        }
                    )
                }

                else -> words += line
            }
            i++
        }
        flush(last = true)
        return out
    }

    /**
     * What a person typed. Only code between fences and simple lists get their shape; every other letter stays, as a
     * star, a backslash or an indent in a question is meant as it is.
     */
    fun typed(text: String): List<Block> {
        val out = mutableListOf<Block>()
        val words = mutableListOf<String>()
        fun flush() {
            val said = words.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.joinToString("\n")
            if (said.isNotEmpty()) out += Block.Paragraph(AnnotatedString(said))
            words.clear()
        }
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            val open = fence.find(lines[i])
            val end = if (open ==
                null
            ) {
                -1
            } else {
                (i + 1 until lines.size).firstOrNull { lines[it].trim() == open.groupValues[1] } ?: -1
            }
            val point = item.find(lines[i])?.takeIf { it.groupValues[1].isEmpty() }
            when {
                open != null && end > 0 -> {
                    flush()
                    out += Block.Code(open.groupValues[2], lines.subList(i + 1, end).joinToString("\n"))
                    i = end
                }

                point != null -> {
                    flush()
                    val (_, mark, said) = point.destructured
                    out += Block.Item(0, if (mark[0].isDigit()) mark else "•", AnnotatedString(said))
                }

                else -> words += lines[i]
            }
            i++
        }
        flush()
        return out
    }

    private fun isDivider(line: String) = '-' in line && '|' in line && divider.matches(line)

    private fun cells(line: String): List<String> {
        val out = mutableListOf<String>()
        val cell = StringBuilder()
        var code = false
        val inner = line.trim().removePrefix("|").let {
            if (it.endsWith("|") &&
                !it.endsWith("\\|")
            ) {
                it.dropLast(1)
            } else {
                it
            }
        }
        for ((i, c) in inner.withIndex()) {
            if (c == '`') code = !code
            when {
                c == '|' && !code && inner.getOrNull(i - 1) != '\\' -> {
                    out += cell.toString()
                    cell.clear()
                }

                c == '|' && inner.getOrNull(i - 1) == '\\' -> cell[cell.lastIndex] = '|'

                else -> cell.append(c)
            }
        }
        return out + cell.toString()
    }

    /** Bold, italic, crossed out, code and links inside a line. */
    private class Inline(text: String, private val writing: Boolean) {
        // Marks at the very end are unclear until the next letter arrives.
        private val s = if (writing) text.trimEnd('*', '_', '`', '~') else text
        private val out = AnnotatedString.Builder()

        fun run(): AnnotatedString {
            read(0, s.length)
            return out.toAnnotatedString()
        }

        private fun read(from: Int, to: Int) {
            var i = from
            while (i < to) {
                i = when (val c = s[i]) {
                    '\\' if i + 1 < to && s[i + 1] in "\\`*_~#[]()|>-.!+" -> {
                        out.append(s[i + 1])
                        i + 2
                    }

                    '`' -> code(i, to)

                    '*', '_', '~' -> marked(i, to)

                    '[' -> link(i, to)

                    'h' if s.startsWith("https://", i) -> bareLink(i, to)

                    else -> {
                        out.append(c)
                        i + 1
                    }
                }
            }
        }

        private fun code(i: Int, to: Int): Int {
            var n = 1
            while (i + n < to && s[i + n] == '`') n++
            val mark = "`".repeat(n)
            val end = s.indexOf(mark, i + n).takeIf { it in 0 until to } ?: if (writing) to else return plain(i, n)
            styled(SpanStyle(fontFamily = FontFamily.Monospace, color = CODE)) { out.append(s.substring(i + n, end)) }
            return (end + n).coerceAtMost(to)
        }

        private fun marked(i: Int, to: Int): Int {
            val c = s[i]
            var run = 1
            while (i + run < to && s[i + run] == c) run++
            val before = s.getOrNull(i - 1)
            val after = s.getOrNull(i + run)
            // "2 * 3" and snake_case are not marks; nor is a single ~.
            val opens = after != null && !after.isWhitespace() &&
                (run >= 2 || before == null || !before.isLetterOrDigit()) && (c != '~' || run >= 2)
            if (!opens) return plain(i, run)
            val n = run.coerceAtMost(3)
            val end = close(i + run, to, c, n) ?: if (writing) to else return plain(i, run)
            val style = when {
                c == '~' -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                n == 1 -> SpanStyle(fontStyle = FontStyle.Italic)
                n == 2 -> SpanStyle(fontWeight = FontWeight.SemiBold)
                else -> SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic)
            }
            styled(style) { read(i + run, end) }
            return (end + n).coerceAtMost(to)
        }

        /** Where a run of at least [n] of [c] closes what was opened, skipping code. */
        private fun close(from: Int, to: Int, c: Char, n: Int): Int? {
            var i = from
            while (i < to) {
                if (s[i] == '\\') {
                    i += 2
                    continue
                }
                if (s[i] == '`') {
                    i = s.indexOf('`', i + 1).takeIf { it in 0 until to }?.plus(1) ?: (i + 1)
                    continue
                }
                if (s[i] != c) {
                    i++
                    continue
                }
                var run = 1
                while (i + run < to && s[i + run] == c) run++
                val fits = if (n == 1) run != 2 else run >= n
                val ends = c != '_' || s.getOrNull(i + run)?.isLetterOrDigit() != true
                if (fits && ends && !s[i - 1].isWhitespace()) return i + run - n
                i += run
            }
            return null
        }

        private fun link(i: Int, to: Int): Int {
            val mid = s.indexOf("](", i)
            if (mid !in 0 until to) return plain(i, 1)
            // An address may hold brackets of its own.
            var depth = 1
            val end = (mid + 2 until to).firstOrNull {
                if (s[it] == '(') {
                    depth++
                } else if (s[it] == ')') {
                    depth--
                }
                depth == 0
            }
            if (end == null) {
                if (!writing) return plain(i, 1)
                read(i + 1, mid)
                return to
            }
            val label = s.substring(i + 1, mid)
            val address = s.substring(mid + 2, end).substringBefore(' ')
            // The site is always in sight, whatever the label says.
            val site = address.substringAfter("https://", "").substringBefore('/').removePrefix("www.")
            when {
                site.isEmpty() -> {
                    read(i + 1, mid)
                    if (address != label) out.append(" ($address)")
                }

                label.startsWith("https://") -> opening(address) { out.append(address) }

                else -> {
                    opening(address) { read(i + 1, mid) }
                    if (site !in label) out.append(" ($site)")
                }
            }
            return end + 1
        }

        private fun bareLink(i: Int, to: Int): Int {
            val end = (i until to).firstOrNull { s[it].isWhitespace() || s[it] in "<>\"|" } ?: to
            var address = s.substring(i, end).trimEnd('.', ',', ';', ':', '!', '?', '*', '_')
            if (address.endsWith(')') && '(' !in address) address = address.trimEnd(')')
            opening(address) { out.append(address) }
            return i + address.length
        }

        /** Text that opens [address] in the browser when tapped. */
        private inline fun opening(address: String, block: () -> Unit) {
            out.pushLink(
                LinkAnnotation.Url(address, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)))
            )
            block()
            out.pop()
        }

        private fun plain(i: Int, n: Int): Int {
            out.append(s.substring(i, i + n))
            return i + n
        }

        private inline fun styled(style: SpanStyle, block: () -> Unit) {
            out.pushStyle(style)
            block()
            out.pop()
        }
    }
}
