package com.kaaldhwani.antar

import com.kaaldhwani.antar.agent.Room
import com.kaaldhwani.antar.agent.ThinkOn
import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.EngineHost
import com.kaaldhwani.antar.engine.EngineHost.Companion.decodeWhole
import com.kaaldhwani.antar.engine.Loops
import com.kaaldhwani.antar.engine.ThoughtMeter
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.ui.Markdown
import com.kaaldhwani.antar.ui.Typist
import java.nio.file.Files
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An answer in parts, with more thinking in between. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ThinkOnTest {
    private val first = Thoughts("Four and five.", 512, 30.0, Thoughts.Ended.BUDGET)
    private val second = Thoughts("So nine.", 200, 12.0)
    private val answer =
        ChatMessage(
            false,
            "It is 9.\n",
            thoughts = second,
            parts = listOf(AnswerPart("Add them.\n", first, "Think on."))
        )

    private fun roles(vararg m: ChatMessage) = JSONArray(EngineHost.toJson(m.toList()).decodeToString()).let { a ->
        List(a.length()) { i ->
            a.getJSONObject(i).run { Triple(getString("role"), getString("content"), optString("reasoning_content")) }
        }
    }

    @Test
    fun `every level gets its rounds in a long chat, and never more than the chat holds`() {
        val context = 8192
        val ways = listOf(ThinkOn.Way.AT_LIMIT, ThinkOn.Way.EARLY)
        for ((level, way) in qwen4.thinking.flatMap { l -> ways.map { l to it } }) {
            for (asked in listOf(50, 1000, 3000, 5000, 7000)) {
                val most = Room.most(level, context)
                var used = asked
                var number = 0
                var thought = 0
                var round = ThinkOn.round(0, most, Room.tokens(context) - asked, way) ?: continue
                if (way == ThinkOn.Way.EARLY) assertTrue(round.budget <= ThinkOn.FIRST)
                assertFalse("the first is never the last", round.last)
                while (true) {
                    val env = round.env(1024, context)
                    assertEquals("${round.budget}", env["TF_VK_THINK_BUDGET"])
                    assertEquals(!round.last, "TF_VK_PART" in env)
                    used += round.budget + if (round.last) 512 else ThinkOn.PART * 3 / 2
                    assertTrue("${level.id} from $asked: $used", used <= context)
                    thought += round.budget
                    if (round.last) break
                    number++
                    round = ThinkOn.round(number, most, ThinkOn.left(context, used), way, thought)!!
                    used += ThinkOn.TELLING
                }
                assertTrue(number < ThinkOn.ROUNDS)
                assertTrue("${level.id} $way from $asked thinks $thought, not $most", thought >= most)
            }
        }
        assertNotNull(ThinkOn.round(0, 1792, Room.tokens(context) - 1000))
        // The longest level takes two thirds of the room at once, so there it stays one answer.
        assertNull(ThinkOn.round(0, Room.most(qwen4.level("max")!!, context), Room.tokens(context) - 3000))
        // Started early, it needs no more room than one long answer, and the first words come after 512 tokens.
        val longest = ThinkOn.round(
            0,
            Room.most(qwen4.level("max")!!, context),
            Room.tokens(context) - 1000,
            ThinkOn.Way.EARLY
        )
        assertEquals(512, longest!!.budget)
        assertNull(ThinkOn.round(0, 512, 1000))
        assertNull(ThinkOn.round(1, 512, 600))
    }

    @Test
    fun `the model reads the parts as it wrote them, and the person reads one answer`() {
        assertEquals("Add them.\n\nIt is 9.", answer.whole)
        assertEquals(712 to 42.0, answer.thinking!!.run { tokens to seconds })
        assertEquals(
            listOf(
                Triple("user", "4 + 5?", ""),
                Triple("assistant", "Add them.\n", "Four and five."),
                Triple("system", "Think on.", ""),
                Triple("assistant", "It is 9.\n", "So nine.")
            ),
            roles(ChatMessage(true, "4 + 5?"), answer)
        )
        // Between two rounds the last message has nothing of its own yet.
        assertEquals(3, roles(ChatMessage(true, "4 + 5?"), answer.copy(text = "", thoughts = null)).size)
        assertEquals("It is 9.\n", answer.copy(parts = emptyList()).whole)
    }

    @Test
    fun `to save room the model gets the answer alone, and the person keeps the thinking`() {
        val long = answer.copy(thoughts = second.copy(text = "So nine. ".repeat(1500)))
        val fit = Room.fit(listOf(ChatMessage(true, "4 + 5?"), long, ChatMessage(true, "And 6?")))
        assertEquals(Triple("assistant", "Add them.\n\nIt is 9.", ""), roles(*fit.toTypedArray())[1])
        assertTrue(Room.size(fit) < 40)
        assertTrue(fit[1].thinking!!.text.startsWith("Four and five."))
        assertEquals("nothing changes the second time", fit, Room.fit(fit, 0).toList())
    }

    @Test
    fun `parts survive being saved, and older chats still open`() {
        val dir = Files.createTempDirectory("parts").toFile()
        val store = ChatStore(dir)
        val saved = store.save(Chat(listOf(ChatMessage(true, "4 + 5?"), answer, answer.settled())))
        assertEquals(saved, store.load(saved.id))
        val f = dir.listFiles()!!.single()
        f.writeText(f.readText().replace(",\"kept\":true", "").replace("\"parts\"", "\"unknown\""))
        assertEquals(answer.copy(parts = emptyList()), store.load(saved.id)!!.messages[1])
        dir.deleteRecursively()
    }

    @Test
    fun `while it thinks on, the text comes at the speed of reading and then waits, all of it readable`() {
        val t = Typist()
        var seconds = 0.0
        while (!t.finished(600) && seconds < 60) {
            t.step(600, done = false, seconds = 0.03, steady = true, resting = true)
            seconds += 0.03
        }
        assertEquals((600 + Typist.FADE) / Typist.READING, seconds, 0.5)
        val there = t.shown
        repeat(100) { t.step(600, done = false, seconds = 0.03, steady = true, resting = true) }
        assertEquals(there, t.shown, 0.0)
        // More words: it goes on from there, and never back.
        t.step(900, done = false, seconds = 0.03)
        assertTrue(t.shown > there)
        // A part shorter than the usual head start is shown too.
        val short = Typist()
        repeat(100) { short.step(40, done = false, seconds = 0.03, steady = true, resting = true) }
        assertTrue(short.finished(40))
    }

    @Test
    fun `code checks the sums of a part, and the model hears of what is wrong before it thinks on`() {
        assertEquals(ThinkOn.AFTER, ThinkOn.after("First, 12 × 13 = 156. The rest follows."))
        val after = ThinkOn.after("So 12 × 13 = 146.\nAnd 7 + 8 = 15.")
        assertTrue(after, "12 × 13 is 156, not 146." in after && "7 + 8" !in after && after.endsWith(ThinkOn.AFTER))
        // Cut in the middle of a number: that is no mistake.
        assertEquals(ThinkOn.AFTER, ThinkOn.after("So 12 × 13 = 1"))
        assertEquals(ThinkOn.AFTER, ThinkOn.after("12×13=1"))
        // Never more than the room kept for it.
        val many = (11..40).joinToString("\n") { "$it × 9 = 5." } + "\n" + "1234567 + ".repeat(20) + "1 = 2."
        assertTrue(ChatFile.estimateTokens(ThinkOn.after(many)) <= ThinkOn.TELLING)
        assertEquals(1, ThinkOn.corrections("It is 146.\n\n**Correction:** it is 156."))
        assertEquals(0, ThinkOn.corrections("A correction may follow: no."))
    }

    @Test
    fun `an answer in parts is the same whether it comes at once or letter by letter`() {
        val first = "पहला भाग: नदी का पानी 🌊 साफ़ है।\n\n```kotlin\nfun a() {\n    b()"
        val rest = "<think>\nऔर सोचो\n</think>\n\n    c()\n}\n```\n\nदूसरा भाग, with **bold** words: \"ठीक है\"."
        fun shown(text: String) = ChatMessage(false, text, parts = listOf(AnswerPart(first, null, "on"))).whole
        fun letters(text: String, writing: Boolean) = Markdown.parse(text, writing).sumOf { it.length }
        val end = shown(ThoughtMeter().finish(rest, null).second)
        assertTrue(end, "    b()\n    c()\n}\n```" in end)
        val bytes = rest.toByteArray()
        val meter = ThoughtMeter()
        var before = 0
        // The engine gives the mark of a thought in one go.
        for (n in "<think>\n".length..bytes.size) {
            val now = shown(meter.read(bytes.copyOf(n).decodeWhole()).second)
            assertFalse("half a letter: $now", '\uFFFD' in now)
            assertTrue("$n: $now", end.startsWith(now.trimEnd()))
            before = letters(now, true).also { assertTrue("$n: $before to $it", it >= before - 3) }
        }
        assertEquals(end, shown(meter.finish(bytes.decodeWhole(), null).second))
        assertEquals(letters(end, false), before)
    }

    @Test
    fun `stopped while it thinks on, the chat goes on with what was there`() {
        val stopped = ChatMessage(
            false,
            "",
            thoughts = Thoughts("Then", 3, 1.0, Thoughts.Ended.STOPPED),
            parts = listOf(AnswerPart("Add them.", first, "Think on."))
        )
        assertEquals("Add them.", stopped.whole)
        val all = roles(ChatMessage(true, "4 + 5?"), stopped, ChatMessage(true, "And 6?"))
        assertEquals(listOf("user", "assistant", "system", "assistant", "user"), all.map { it.first })
        assertEquals("" to "Then", all[3].run { second.trim() to third.trim() })
    }

    @Test
    fun `the engine's own count keeps a chat from forgetting too early`() {
        assertNull(Room.density(300, 200))
        assertEquals(0.756, Room.density(2646, 1905)!!, 0.001)
        assertEquals(1.0, Room.density(2000, 2400)!!, 0.0)
        assertEquals(Room.DENSEST, Room.density(9000, 900)!!, 0.0)
        val dir = Files.createTempDirectory("dense").toFile()
        val saved = ChatStore(dir).save(Chat(listOf(ChatMessage(true, "a")), density = 0.8))
        assertEquals(0.8, ChatStore(dir).load(saved.id)!!.density, 0.0)
        dir.deleteRecursively()
    }

    @Test
    fun `a line that comes four times ends an answer, but not a chorus, a program or a list`() {
        val line = "The city never sleeps tonight.\n"
        val said = "Here is what I found about the town and its people.\n"
        assertNull(Loops.cut(said + line.repeat(3), patient = false))
        val at = Loops.cut(said + line.repeat(4), patient = false)
        assertEquals(said + line, (said + line.repeat(4)).take(at!!))
        assertNull(Loops.cut(said + line.repeat(4), patient = true))
        assertNull(Loops.cut("$said```html\n" + "  <div class=\"cell\"></div>\n".repeat(9), patient = false))
        assertNull(Loops.cut(said + "| --- | --- | --- | --- |\n".repeat(6), patient = false))
        assertNull(Loops.cut(said + (1..9).joinToString("") { "Shot $it lasts for three seconds.\n" }, patient = false))
        assertTrue(Loops.mayRepeat(listOf("hi", "Write a chant for Shiva")))
        assertTrue(Loops.mayRepeat(listOf("एक गीत लिखो")))
        assertFalse(Loops.mayRepeat(listOf("How do I plan a week of posts?")))
    }
}
