package com.kaaldhwani.antar

import com.kaaldhwani.antar.agent.Room
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.Loops
import com.kaaldhwani.antar.engine.MemoryGuard
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.RepeatGuard
import com.kaaldhwani.antar.engine.ReplyEnd
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.ui.chatLength
import com.kaaldhwani.antar.ui.endLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What 0.9 added after the first report of 0.8 from a Galaxy S26 Ultra. */
class NineTest {
    // The sentence that filled 2,800 tokens on the phone, 29 Dec 2026.
    private val passage = "**Counting.** Number of ways = (number of ways to choose odd-even transpositions) × " +
        "(number of involutions on remaining even numbers).\n\n"
    private val before = "Let me set up the count for N = 6 and check it against the small cases first.\n\n"

    @Test
    fun `an answer that says one passage again and again ends after its first time`() {
        val looped = before + passage.repeat(9)
        assertEquals((before + passage).trimEnd(), looped.take(Loops.cut(looped)!!).trimEnd())
        // Three times is not yet enough, and it is found again from the middle of the next round.
        assertNull(Loops.cut(before + passage.repeat(3)))
        val middle = before + passage.repeat(6) + passage.take(50)
        assertEquals((before + passage).trimEnd(), middle.take(Loops.cut(middle)!!).trimEnd())
        // A passage that holds its own last words twice.
        val twice = "so the answer is 42 and again the answer is 42 because the answer is 42, as shown in full.\n"
        val held = before + twice.repeat(8)
        assertEquals((before + twice).trimEnd(), held.take(Loops.cut(held)!!).trimEnd())
    }

    @Test
    fun `a chorus, a table, a numbered list and a ruled line are not taken for a loop`() {
        val chorus = "Jai jai Shiv Shankar, kaanta lage na kankar,\nki pyaala tere naam ka piya.\n" +
            "Gir jaaungi, main mar jaaungi, jo tune mujhe thaam na liya.\n\n"
        val song = "Verse one about the mountain and the river that carries the ash away.\n\n" + chorus.repeat(3) +
            "Verse two about the night.\n\n" + chorus.repeat(3)
        assertNull(Loops.cut(song))
        val table = "| Shot | Seconds | Name |\n|" + "---|".repeat(3) + "\n" +
            (1..60).joinToString("") { "| $it | 4 | The hero walks through the gate |\n" }
        assertNull(Loops.cut(table))
        assertNull(Loops.cut("Totals\n" + "=".repeat(900) + "\n"))
        assertNull(Loops.cut((1..80).joinToString("\n") { "$it. Check the render of shot $it for flashes." }))
        assertNull(Loops.cut("Om Namah Shivaya\n".repeat(60)))
        // A short line needs far more before it counts.
        assertEquals(17, Loops.cut("Om Namah Shivaya\n".repeat(80)))
    }

    @Test
    fun `thinking that repeats is ended once, an answer that repeats is stopped and shown without the repeat`() {
        var ended = 0
        var stopped = 0
        val guard = RepeatGuard({ ended++ }, { stopped++ })
        val thought = StringBuilder(before)
        repeat(12) {
            thought.append(passage)
            guard.keep(thought.toString(), "")
        }
        assertEquals(1, ended)
        assertTrue(guard.thinking)
        assertNull(guard.cutAt)
        val answer = StringBuilder(before)
        var shown = ""
        repeat(12) {
            answer.append(passage)
            shown = guard.keep(thought.toString(), answer.toString())
        }
        assertEquals(1, stopped)
        assertEquals((before + passage).trimEnd(), shown.trimEnd())
        assertEquals(shown.length, guard.cutAt)
        // A reply that never repeats is left alone.
        val calm = RepeatGuard({ ended++ }, { stopped++ })
        val text = (1..300).joinToString(" ") { "word$it" }
        assertEquals(text, calm.keep(null, text))
        assertEquals(1 to 1, ended to stopped)
    }

    @Test
    fun `a reply that reached its limit or the end of the chat is known as cut off`() {
        assertTrue(ReplyStats(tokens = 1536).cutOff(1536, 4096))
        assertFalse(ReplyStats(tokens = 400, promptTokens = 300).cutOff(1536, 4096))
        assertTrue(ReplyStats(tokens = 900, promptTokens = 200, reusedTokens = 2994).cutOff(1536, 4096))
        assertFalse(ReplyStats().cutOff(1536, 4096))
        assertEquals("Cut off: this answer reached its length limit.", endLine(ReplyEnd.LIMIT))
        assertTrue("repeat" in endLine(ReplyEnd.REPEATED))
        val m = ChatMessage(false, "half an answer", ended = ReplyEnd.LIMIT)
        assertEquals(ReplyEnd.LIMIT, m.copy().ended)
    }

    @Test
    fun `one calm reply earns the cache the phone showed room for`() {
        // 29 Dec 2026: 3,300 MB stayed free beside a cache of 1,024 MB. Android's low mark was not known.
        assertEquals(1024, MemoryGuard.spareMb(1024, 3300, 0))
        assertEquals(768, MemoryGuard.spareMb(2048, 2100, 0))
        assertEquals(0, MemoryGuard.spareMb(2048, 1200, 0))
        assertEquals(0, MemoryGuard.spareMb(1024, 900, 0))
        // With the careful plan at 1,024 MB the earned gigabyte gives the 2,048 MB that was 19% faster.
        val facts = DeviceFacts("SM-S948B", "SM8850", 11400, 3300, 0, false)
        assertEquals(1024, Profiles.build(qwen4, facts, qwen4.tuning, false).cacheMb)
        assertEquals(2048, Profiles.build(qwen4, facts, qwen4.tuning, false, extraMb = 1024).cacheMb)
    }

    @Test
    fun `the cache sizes of the test can be switched on, and never lower the cap`() {
        val ideas = qwen4.tests.first { it.id == "cache" }.ideas
        assertTrue(ideas.none { it.reportOnly })
        val tried = ideas[0].change(qwen4.tuning)
        assertEquals(2048 to 3072, tried.cacheMb to tried.cacheCapMb)
        assertEquals(2304, ideas[1].change(qwen4.tuning.copy(cacheCapMb = 2048)).cacheCapMb)
    }

    @Test
    fun `the Maximum level thinks with what the chat has left, in a usual and in a long chat`() {
        val max = qwen4.level("max")!!
        val p = Profiles.build(qwen4, DeviceFacts("SM-S948B", "SM8850", 11400, 6000, 0, false), qwen4.tuning, false)
        assertEquals("4096", p.env["TF_VK_MAX_CTX"])
        val env = qwen4.ways(p, max, null).env
        // Qwen knows the word "xhigh"; "max" is Antar's own name for the level.
        assertEquals("xhigh", env["TF_VK_THINK"])
        assertEquals("4096", env["TF_VK_THINK_BUDGET"])
        assertEquals("4096", env["TF_VK_CHAT_MAX_TOKENS"])
        assertEquals("max", qwen4.ways(p, max, null).firstWords)
        // Thinking never takes only the likeliest word; without thinking, Exact still does.
        assertEquals("1.0" to "0.95", env["TF_VK_TEMPERATURE"] to env["TF_VK_TOP_P"])
        assertEquals("0.7", qwen4.ways(p, max, qwen4.style("balanced")).env["TF_VK_TEMPERATURE"])
        // What the tests on the phone send: they compare texts, so nothing in it may draw or think.
        assertEquals(null, p.env["TF_VK_TEMPERATURE"])
        assertEquals(null, p.env["TF_VK_THINK"])
        assertEquals(null, qwen4.ways(p, null, qwen4.style("exact")).env["TF_VK_TEMPERATURE"])
        val longest = qwen4.ways(p, qwen4.level("xhigh")!!, null).env
        assertEquals("1792" to "2816", longest["TF_VK_THINK_BUDGET"] to longest["TF_VK_CHAT_MAX_TOKENS"])

        val long = Profiles.build(
            qwen4,
            DeviceFacts("SM-S948B", "SM8850", 11400, 6000, 0, false),
            qwen4.tuning.copy(context = 8192),
            false
        )
        assertEquals("8192", long.env["TF_VK_MAX_CTX"])
        assertEquals("8192", qwen4.ways(long, max, null).env["TF_VK_THINK_BUDGET"])
        // The longer chat's keys and values come off the cache's room.
        val tight = DeviceFacts("SM-S948B", "SM8850", 11400, 4400, 0, false)
        assertEquals(2176, Profiles.build(qwen4, tight, qwen4.tuning, false).cacheMb)
        assertEquals(2048, Profiles.build(qwen4, tight, qwen4.tuning.copy(context = 8192), false).cacheMb)
        assertEquals(listOf(4096, 8192), qwen4.contexts)

        assertEquals(3600, Room.tokens(4096))
        assertEquals(7696, Room.tokens(8192))
        assertEquals(2400, Room.most(max, 4096))
        assertEquals(5130, Room.most(max, 8192))
        assertEquals(512, Room.most(qwen4.level("low")!!, 4096))
        assertEquals(0, Room.thinking(null, 4096))
        assertEquals(700, Room.thinking(qwen4.level("high")!!, 4096))
        assertEquals(1200, Room.thinking(max, 4096))
        assertEquals("About 2,500 words, with the thinking.", chatLength(4096, false))
        assertTrue(chatLength(8192, true).startsWith("About 5,500 words"))
    }

    @Test
    fun `the faster ways of looking back reach the engine and are read back from it`() {
        val facts = DeviceFacts("SM-S948B", "SM8850", 11400, 6000, 0, false)
        fun env(t: Tuning): Map<String, String> = Profiles.build(qwen4, facts, t, false).env
        assertNull(env(qwen4.tuning)["TF_VK_QSA_WRITE"])
        val look = qwen4.tests.first { it.id == "look" }
        assertTrue(look.longChat)
        assertEquals(3, look.blocks)
        assertEquals(10, look.rounds)
        assertEquals(listOf("mb", "2p"), look.ideas.map { env(it.change(qwen4.tuning))["TF_VK_QSA_WRITE"] })
        assertTrue(look.ideas.all { it.sameText && !it.reportOnly })

        val log = EngineLog()
        log.add("VK_QSA_WRITE mode=2p")
        log.add("VK_ENGINE_READY layers=40 cache_mb=2048 rss_mb=3000 swap_mb=0 max_ctx=4096 mtp=1 pf=2 pf_hist=0")
        assertEquals("2p", log.loaded!!.lookBack)
        log.add("VK_QSA_WRITE mode=upstream")
        log.add("VK_ENGINE_READY layers=40 cache_mb=2048 rss_mb=3000 swap_mb=0 max_ctx=4096 mtp=1 pf=2 pf_hist=0")
        assertEquals("", log.loaded!!.lookBack)
    }
}
