package com.kaaldhwani.antar

import com.kaaldhwani.antar.agent.Checks
import com.kaaldhwani.antar.agent.Json
import com.kaaldhwani.antar.agent.JsonFault
import com.kaaldhwani.antar.agent.Kind
import com.kaaldhwani.antar.agent.Kinds
import com.kaaldhwani.antar.agent.Sums
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.models.qwen4
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Antar does by code instead of leaving it to a model of words. */
class CodeTest {
    private val today = LocalDate.of(2026, 12, 29)

    private fun worked(text: String, files: List<ChatFile> = emptyList(), dayTold: Boolean = false) =
        Sums.forQuestion(text, files, today, dayTold)

    @Test
    fun `sums are worked out exactly, as a person writes them`() {
        fun work(s: String) = Sums.work(s)?.let(Sums::show)
        assertEquals("69,104", work("1,234 × 56"))
        assertEquals("14", work("2 + 3 * 4"))
        assertEquals("20", work("(2 + 3) x 4"))
        assertEquals("360", work("15% of 2400"))
        assertEquals("0.3333333333", work("1 / 3"))
        assertEquals("-4", work("-2^2"))
        assertEquals("1,024", work("2^10"))
        assertEquals("2.5", work("10 ÷ 4"))
        assertEquals("0.3", work("0.1 + 0.2"))
        assertEquals("1,23,456".replace(",", "").toInt() + 1, Sums.work("1,23,456 + 1")!!.toInt())
        assertEquals("-7", work("3 − 10"))
        assertNull(work("1 / 0"))
        assertNull(work("2 ^ 0.5"))
        assertNull(work("2 +"))
        assertNull(work("9 ^ 999"))
    }

    @Test
    fun `the sums in a question are worked out before the model reads it, and nothing else is taken for one`() {
        assertEquals(listOf("1,234 × 56 = 69,104"), worked("What is 1,234 × 56?"))
        assertEquals(listOf("48000 * 12 + 15000 = 591,000"), worked("Rent is 48000 * 12 + 15000 in all, right"))
        assertEquals(listOf("18% of 2,499 = 449.82"), worked("how much GST is 18% of 2,499 rupees"))
        assertEquals(listOf("100 - 37 = 63"), worked("what is 100 - 37"))
        // A size, a ratio, a range, a date, a version and a phone number are no sums.
        assertEquals(emptyList<String>(), worked("Make it 1920x1080 at 16/9, 3-4 shots, version 0.8 - 0.9."))
        assertEquals(emptyList<String>(), worked("It takes 5 - 10 minutes. Call +91 98765 43210."))
        assertEquals(emptyList<String>(), worked("Write a caption for the reel about Shiva."))
        val m = ChatMessage(true, "What is 12 × 12?", worked = worked("What is 12 × 12?"))
        assertEquals("What is 12 × 12?\n\n[${ChatMessage.WORKED}\n- 12 × 12 = 144]", m.prompt)
        assertEquals("plain", ChatMessage(true, "plain").prompt)
    }

    @Test
    fun `durations are added, dates get their weekday and distance, files their counts`() {
        assertEquals(
            listOf("The 3 durations, read as minutes:seconds, add up to 10:55 (655 seconds)."),
            worked("Tracks are 3:45, 4:12 and 2:58. What is the total length?")
        )
        assertEquals(
            listOf("The 2 durations add up to 1:02:03 (3,723 seconds)."),
            worked("add 0:58:03 and 0:04:00")
        )
        assertEquals(emptyList<String>(), worked("We meet at 3:45 pm and again at 4:15 pm, how long is that in all?"))
        assertEquals(emptyList<String>(), worked("The song is 3:45 long."))

        assertEquals(
            listOf(
                "Today is Tuesday, 29 December 2026.",
                "14 January 2027 is a Thursday, 16 days (2 weeks and 2) after today."
            ),
            worked("How many days until 14 January?")
        )
        assertEquals(
            listOf(
                "Today is Tuesday, 29 December 2026.",
                "1 March 2027 is a Monday, 62 days (8 weeks and 6) after today.",
                "25 December 2026 was a Friday, 4 days before today.",
                "From 25 December 2026 to 1 March 2027 it is 66 days (9 weeks and 3)."
            ),
            worked("The release is on March 1st, 2027 and the teaser went out 2026-12-25.")
        )
        assertEquals(listOf("Today is Tuesday, 29 December 2026."), worked("what day is it tomorrow"))
        // With the internet on the model knows the day already.
        assertEquals(emptyList<String>(), worked("what day is it tomorrow", dayTold = true))
        assertEquals(emptyList<String>(), worked("Only 5 may come, and 30 February is no day."))

        val file = ChatFile("lyrics.txt", "Om namah shivaya\nHar har mahadev\n")
        assertEquals(
            listOf("\"lyrics.txt\" has 6 words, 2 lines and 33 letters with spaces."),
            worked("How many words are in this?", listOf(file))
        )
        assertEquals(emptyList<String>(), worked("Make this better", listOf(file)))
    }

    @Test
    fun `the sums in a reply are checked, rounding is no mistake`() {
        val right = Sums.check("So 12 × 34 = 408, and 1/3 ≈ 0.33. Also \$15\\% \\times 2400 = 360\$ and 10 / 4 = 2.5.")
        assertEquals(4, right.checked)
        assertEquals(emptyList<String>(), right.wrong)
        val wrong = Sums.check("First **12 × 34 = 418**. Then ₹1,200 × 3 = ₹3,600 and 2 + 2 = 5.")
        assertEquals(3, wrong.checked)
        assertEquals(listOf("12 × 34 is 408, not 418.", "2 + 2 is 4, not 5."), wrong.wrong)
        assertEquals(0, Sums.check("1/3 = 0.333 and 2/3 = 0.67 and 30/120 = 25%").wrong.size)
        assertEquals(1, Sums.check("1/3 = 0.4").wrong.size)
        // A chain, algebra and code are left alone.
        assertEquals(0, Sums.check("12 × 34 = 400 + 8 = 408; x + 2 × 3 = 7; 3 + 4 = 7x").checked)
        assertEquals(0, Sums.check("```\nassert 1 + 2 == 4\ny = 2 * 3 = 7\n```").checked)
    }

    @Test
    fun `JSON is read as a strict program reads it`() {
        val v = Json.parse("""{"shots": [{"n": 1, "seconds": 4.5, "name": "Gate \"A\"\n"}], "ok": true, "x": null}""")
        val shot = ((v as Map<*, *>)["shots"] as List<*>)[0] as Map<*, *>
        assertEquals(BigDecimal("4.5"), shot["seconds"])
        assertEquals("Gate \"A\"\n", shot["name"])
        assertEquals(emptyList<Any?>(), Json.parse(" [ ] "))
        fun fault(s: String) = assertThrows(JsonFault::class.java) { Json.parse(s) }.message
        assertEquals("a comma too many", fault("""[1, 2,]"""))
        assertEquals("a comma too many", fault("""{"a": 1,}"""))
        assertEquals("a name without double quotes", fault("""{a: 1}"""))
        assertEquals("a name without double quotes", fault("""{'a': 1}"""))
        assertEquals("a comma is missing", fault("""[1 2]"""))
        assertEquals("a comma is missing", fault("{\"a\": 1\n\"b\": 2}"))
        assertEquals("it ends too early", fault("""{"a": """))
        assertEquals("a quote is not closed", fault("""["abc"""))
        assertEquals("there is more after its end", fault("""{} {}"""))
        assertEquals("a number is written wrongly", fault("""[-]"""))
        assertEquals("a word without quotes", fault("""[yes]""".replace("yes", "nope")))
    }

    @Test
    fun `a shot list is checked for its count, its seconds and its JSON`() {
        val ask = "Give me a shot list as JSON: 4 shots, 20 seconds in all."
        val good = "Here it is:\n```json\n[{\"shot\":1,\"seconds\":5},{\"shot\":2,\"seconds\":5}," +
            "{\"shot\":3,\"seconds\":4},{\"shot\":4,\"seconds\":6}]\n```\nDone."
        assertEquals("Checked by code: JSON well-formed, 4 shots, 20 seconds in all.", Checks.of(ask, good).line)
        val short = good.replace(",{\"shot\":4,\"seconds\":6}", "")
        val c = Checks.of(ask, short)
        assertEquals(
            listOf("You were asked for 4 shots; the answer has 3.", "The seconds add up to 14, not 20."),
            c.faults
        )
        assertTrue(c.line!!.startsWith("Checked by code: You were asked for 4 shots"))
        assertTrue("The seconds add up to 14, not 20." in Checks.fix(c))
        val broken = Checks.of(ask, "```json\n[{\"shot\":1,\"seconds\":5},\n{\"shot\":2,\"seconds\":5},]\n```")
        assertEquals(listOf("The JSON can't be read by a program: a comma too many in its line 2."), broken.faults)

        val table = "| Shot | Seconds | What |\n|---|---|---|\n" +
            "| 1 | 5s | Gate |\n| 2 | 5 | Hall |\n| 3 | 4 sec | Fire |\n"
        assertEquals(
            listOf("You were asked for 4 shots; the answer has 3.", "The seconds add up to 14, not 20."),
            Checks.of("A table of 4 shots for a 20-second reel", table).faults
        )
        // The length of each one is not the length of all.
        assertEquals(emptyList<String>(), Checks.of("3 shots of 5 seconds each", table.replace("4 sec", "5")).faults)
        val headed = "### Shot 1\nGate\n\n### Shot 2\nHall\n\n**Shot 3:** Fire"
        assertEquals("Checked by code: 3 shots.", Checks.of("Write three shots", headed).line)
        val listed = "1. One\n2. Two\n3. Three\n4. Four\n5. Five"
        val hooks = Checks.of("give me 6 strong hooks", listed)
        assertEquals(listOf("You were asked for 6 hooks; the answer has 5."), hooks.faults)
        assertEquals("Checked by code: 5 titles.", Checks.of("5 titles please", listed).line)
        // Nothing to check, nothing said.
        assertNull(Checks.of("Tell me about Kedarnath", "It is a temple town in Uttarakhand.").line)
        assertNull(Checks.of("3 scenes with 4 shots each", listed).line)
        assertEquals("Checked by code: 2 + 2 is 4, not 5.", Checks.of("?", "2 + 2 = 5").line)
        assertEquals("Checked by code: 1 sum right.", Checks.of("?", "2 + 2 = 4").line)
    }

    @Test
    fun `the question that begins a chat says how long to think`() {
        assertEquals(Kind.QUICK, Kinds.of("hi"))
        assertEquals(Kind.QUICK, Kinds.of("Translate \"har har mahadev\" to English"))
        assertEquals(Kind.QUICK, Kinds.of("What is a raga?"))
        assertEquals(Kind.USUAL, Kinds.of("Write a caption for a reel about the Ganga aarti at dusk, in Hinglish."))
        assertEquals(Kind.USUAL, Kinds.of("What is in this file?", files = true))
        assertEquals(Kind.HARD, Kinds.of("How many ways can 6 people sit at a round table?"))
        assertEquals(Kind.HARD, Kinds.of("what is 48000 * 12"))
        assertEquals(Kind.HARD, Kinds.of("Plan the release week for the new song."))
        assertEquals(Kind.HARD, Kinds.of("Why does this crash?\n```\nfoo()\n```"))
        assertEquals(Kind.HARD, Kinds.of("word ".repeat(150)))
        assertNull(Kinds.level(Kind.QUICK, qwen4.thinking))
        assertEquals("low", Kinds.level(Kind.USUAL, qwen4.thinking))
        assertEquals("high", Kinds.level(Kind.HARD, qwen4.thinking))
        assertNull(Kinds.level(Kind.HARD, emptyList()))
        // The word is no level of the model's: until a chat begins it thinks as if off.
        assertNull(qwen4.level(Kinds.AUTO))
    }
}
