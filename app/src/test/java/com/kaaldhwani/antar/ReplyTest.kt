package com.kaaldhwani.antar

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.kaaldhwani.antar.ui.Block
import com.kaaldhwani.antar.ui.Markdown
import com.kaaldhwani.antar.ui.Typist
import com.kaaldhwani.antar.ui.arriving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyTest {
    private fun said(b: Block): String = when (b) {
        is Block.Paragraph -> "P " + b.text
        is Block.Heading -> "H${b.level} " + b.text
        is Block.Item -> "I${b.depth} ${b.mark} " + b.text
        is Block.Quote -> "Q " + b.text
        is Block.Code -> "C ${b.language} " + b.text
        is Block.Table -> "T " + b.rows.joinToString("/") { it.joinToString("|") }
        Block.Rule -> "R"
    }

    private fun read(text: String, writing: Boolean = false) = Markdown.parse(text, writing).map(::said)

    private fun styles(text: String) = (Markdown.parse(text).single() as Block.Paragraph).text.let { t ->
        t.spanStyles.map { t.text.substring(it.start, it.end) to it.item }
    }

    @Test
    fun `the phone's own replies come out without stars`() {
        val reply = """
            Here are some examples:

            **Common AI skills include:**
            - **Language understanding** – parsing text
            - **Text generation** – writing

            **1. General**
            *   **Reasoning:** I can solve problems
            1. **The actual code** – paste it
            2. Context
               - What type?
        """.trimIndent()
        val out = read(reply)
        assertEquals(
            listOf(
                "P Here are some examples:",
                "P Common AI skills include:",
                "I0 • Language understanding – parsing text",
                "I0 • Text generation – writing",
                "P 1. General",
                "I0 • Reasoning: I can solve problems",
                "I0 1. The actual code – paste it",
                "I0 2. Context",
                "I2 • What type?"
            ),
            out
        )
    }

    @Test
    fun `headings, code, tables, quotes and rules`() {
        assertEquals(listOf("H3 The jump", "P Text"), read("### **The jump** ##\nText"))
        assertEquals(
            listOf("C js if (a * b) {\n  **x**\n}", "P after"),
            read("```js\nif (a * b) {\n  **x**\n}\n```\nafter")
        )
        assertEquals(listOf("T A|B/1|2 | 3/4|"), read("| A | B |\n|---|:-:|\n| **1** | 2 \\| 3 |\n| 4 |"))
        assertEquals(listOf("Q one\ntwo", "R", "P end"), read("> one\n> two\n\n---\nend"))
        assertEquals(listOf("I0 • one\ngoes on"), read("- one\n  goes on"))
        assertEquals(listOf("P a | b"), read("a | b"))
    }

    @Test
    fun `marks inside a line`() {
        val (bold, italic, both) = styles("**bold** and *thin* and ***both***").map { it }
        assertEquals("bold" to FontWeight.SemiBold, bold.first to bold.second.fontWeight)
        assertEquals("thin" to FontStyle.Italic, italic.first to italic.second.fontStyle)
        assertEquals("both", both.first)
        assertEquals(listOf("bold *thin* x"), styles("**bold \\*thin\\* x**").map { it.first })
        assertEquals(listOf("P see docs (a.b) and [1]"), read("see [docs](https://a.b/c) and [1]"))
        assertEquals(
            listOf("P W (w.org), https://b.c/d_e_f."),
            read("[W](https://www.w.org/S_(x)), https://b.c/d_e_f.")
        )
        val links = (Markdown.parse("[W](https://w.org/S_(x)) https://b.c/d.").single() as Block.Paragraph).text
        assertEquals(
            listOf("https://w.org/S_(x)", "https://b.c/d"),
            links.getLinkAnnotations(0, links.length).map { (it.item as LinkAnnotation.Url).url }
        )
    }

    @Test
    fun `stars and underscores that mean something else stay`() {
        for (s in listOf(
            "2 * 3 * 4 = 24",
            "a*b*c",
            "snake_case_name",
            "5 ** 2",
            "**never closed",
            "#hashtag",
            "~5 to ~6"
        )) {
            assertEquals(listOf("P $s"), read(s))
        }
    }

    @Test
    fun `a half written reply never shows a mark that will go away`() {
        val whole =
            "Intro **bold words** and `code`\n\n### Head\n- **One:** *thin*\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n" +
                "```js\nx = 1\n```\n1. last **thing**"
        val end = Markdown.parse(whole).joinToString("") { said(it) }
        for (n in 1..whole.length) {
            val part = Markdown.parse(whole.take(n), writing = true).joinToString("") { said(it) }
            assertTrue("$n: $part", "**" !in part && "`" !in part && "###" !in part && "--" !in part)
            // Up to the last few letters it is already what it will be.
            assertTrue("$n: $part", end.replace("/", "").startsWith(part.replace("/", "").trimEnd().dropLast(3)))
        }
    }

    @Test
    fun `typing runs evenly two to three lines behind uneven bursts`() {
        val typist = Typist()
        var written = 0
        val speeds = mutableListOf<Double>()
        for (step in 0 until 600) { // 20 seconds of 30 steps
            if (step % 8 == 0) written += if (step % 16 == 0) 20 else 4 // 45 letters a second, in lumps
            val before = typist.shown
            typist.step(written, false, 1 / 30.0)
            if (step == 15) assertTrue("the first words can be read after half a second", typist.shown >= Typist.FADE)
            if (step > 300) {
                speeds += (typist.shown - before) * 30
                assertTrue("${written - typist.shown}", written - typist.shown in 70.0..130.0)
            }
        }
        assertTrue("${speeds.min()}..${speeds.max()}", speeds.max() / speeds.min() < 1.4)
        var steps = 0
        while (!typist.finished(written)) {
            typist.step(written, true, 1 / 30.0)
            steps++
        }
        assertTrue("$steps", steps < 40)
    }

    @Test
    fun `a short reply does not wait for more`() {
        val typist = Typist()
        repeat(12) { typist.step(20, true, 1 / 30.0) }
        assertTrue(typist.finished(20))
    }

    @Test
    fun `words arrive whole and faint`() {
        val t = arriving(AnnotatedString("one two three four"), 5.0, Color.White)
        assertEquals("one two ", t.text)
        val alphas = t.spanStyles.map { it.item.color.alpha }
        assertEquals(2, alphas.size)
        assertTrue("$alphas", alphas[0] > alphas[1] && alphas[1] > 0)
        assertEquals("", arriving(AnnotatedString("one"), 0.0, Color.White).text)
    }

    @Test
    fun `what a person typed keeps every letter`() {
        fun one(text: String) = (Markdown.typed(text).single() as Block.Paragraph).text.text
        for (t in listOf(
            "C:\\*.txt and \\d+\\.",
            "# not a heading *here*",
            "if x:\n    go()",
            "2 * 3 * 4",
            "```\nno end"
        )) {
            assertEquals(t, one(t))
        }
        val blocks = Markdown.typed("two things\n- a *b*\n2. c\n\n```js\n  x()\n```\nok?")
        assertEquals(
            listOf("two things", "a *b*", "c", "  x()", "ok?"),
            blocks.map {
                when (it) {
                    is Block.Paragraph -> it.text.text
                    is Block.Item -> it.text.text
                    is Block.Code -> it.text
                    else -> ""
                }
            }
        )
    }
}
