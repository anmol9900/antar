package com.kaaldhwani.antar

import com.kaaldhwani.antar.agent.Briefing
import com.kaaldhwani.antar.agent.Room
import com.kaaldhwani.antar.agent.Told
import com.kaaldhwani.antar.agent.ToolStep
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.EngineHost
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.EngineProfile
import com.kaaldhwani.antar.engine.ThoughtMeter
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.ui.answerLine
import com.kaaldhwani.antar.ui.thinkingTime
import com.kaaldhwani.antar.ui.thoughtLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkTest {
    @Test
    fun `thinking is told apart from the answer`() {
        assertEquals(null to "a </think> b", Thoughts.split("a </think> b"))
        assertEquals("\nso" to "", Thoughts.split("<think>\nso"))
        assertEquals("\nso\n" to "\n\n4", Thoughts.split("<think>\nso\n</think>\n\n4"))
        var time = 1000L
        val meter = ThoughtMeter { time }
        meter.read("<think>\nso")
        time = 3500
        val (live, none) = meter.read("<think>\nso it")
        assertEquals(Thoughts("\nso it", 2, 2.5), live)
        assertEquals("", none)
        time = 9000
        assertEquals(2.5, meter.read("<think>\nso it</think>4").first!!.seconds, 0.0)
        val log = EngineLog()
        val done = "VK_CHAT_DONE generated=9 decode_ms=900 (9.00 tok/s) mtp_acc=0/0 hits=1 misses=1"
        log.add("VK_CHAT_THOUGHT tokens=7 budget=7 ended=budget")
        log.add(done)
        val (thought, answer) = meter.finish("<think>\nso it</think>4", log.lastReply)
        assertEquals(Thoughts("\nso it", 7, 2.5, Thoughts.Ended.BUDGET), thought)
        assertEquals("4", answer)
        assertEquals("Thought for 2 s, 7 tokens, up to its limit", thoughtLine(thought!!))
        // The next reply doesn't think, and must not seem to.
        log.add("VK_CHAT_PROFILE load_ms=1")
        log.add(done)
        assertEquals(0, log.lastReply!!.thoughtTokens)
        assertNull(log.lastReply!!.thoughtEnded)
    }

    @Test
    fun `the engine gets the level, its limit and the style, and nothing when all is off`() {
        val p = EngineProfile("p", 2048, mapOf("TF_VK_CHAT_MAX_TOKENS" to "1024", "X" to "1"))
        assertEquals(p, qwen4.ways(p, qwen4.level(null), qwen4.style(null)))
        val deep = qwen4.ways(p, qwen4.level("high"), qwen4.style("creative"))
        assertEquals("high", deep.env["TF_VK_THINK"])
        assertEquals("1024", deep.env["TF_VK_THINK_BUDGET"])
        assertEquals("2048", deep.env["TF_VK_CHAT_MAX_TOKENS"])
        assertEquals("1.0", deep.env["TF_VK_TEMPERATURE"])
        assertEquals("1", deep.env["X"])
        // Saved first words of a chat fit only chats that think as much.
        assertEquals("high", deep.firstWords)
        assertNull(qwen4.level("gone"))
        assertEquals("exact", qwen4.style("gone")!!.id)
        // The engine refuses to write more than its memory holds.
        assertTrue(qwen4.thinking.all { qwen4.ways(p, it, null).env.getValue("TF_VK_CHAT_MAX_TOKENS").toInt() <= 4096 })
        assertEquals("Up to 1.5 min.", thinkingTime(qwen4.thinking[0], null))
        assertEquals("Up to 2 min.", thinkingTime(qwen4.thinking[1], 9.0))
        val state = AnswerState("Qwen", qwen4.thinking, null, qwen4.styles, "balanced", "short")
        assertEquals("Thinking: long, Balanced, your wishes", answerLine(state, "high"))
        assertEquals("Thinking: off", answerLine(state.copy(style = "exact", wishes = ""), null))
        // A model that can neither think nor choose its words another way still gets the wishes.
        assertEquals("Your wishes", answerLine(AnswerState("LFM3"), null))
    }

    @Test
    fun `the model reads its own thinking again word for word, so that it can go on`() {
        val t = Thoughts("\nso \"4\"\n", 5)
        val step = ToolStep("\n\ncall", "s", "found", thoughts = t)
        val chat = listOf(
            ChatMessage(true, "q"),
            ChatMessage(false, "\n\n4", steps = listOf(step), thoughts = t),
            ChatMessage(true, "and?"),
            ChatMessage(false, "", thoughts = Thoughts("\nLet", ended = Thoughts.Ended.STOPPED)),
            ChatMessage(true, "go on")
        )
        val json = EngineHost.toJson(chat).decodeToString()
        val thought = """"reasoning_content":"\u000aso \"4\"\u000a","""
        assertEquals(
            """[{"role":"user","content":"q"},""" +
                """{"role":"assistant",$thought"content":"\u000a\u000acall"},{"role":"tool","content":"found"},""" +
                """{"role":"assistant",$thought"content":"\u000a\u000a4"},{"role":"user","content":"and?"},""" +
                """{"role":"assistant","reasoning_content":"\u000aLet","content":""},""" +
                """{"role":"user","content":"go on"}]""",
            json
        )
    }

    @Test
    fun `old thinking makes room before anything else is forgotten`() {
        val long = Thoughts("x ".repeat(3000))
        val chat = listOf(
            ChatMessage(true, "q"),
            ChatMessage(false, "a", steps = listOf(ToolStep("c", "s", "found", thoughts = long)), thoughts = long),
            ChatMessage(true, "q"),
            ChatMessage(false, "", steps = listOf(ToolStep("c", "s", "new", thoughts = Thoughts("now"))))
        )
        val fit = Room.fit(chat, Room.TOKENS - Room.THINKING)
        // Still there for the person, but the model gets none of it.
        assertEquals(long.copy(kept = false), fit[1].thoughts)
        assertNull(fit[1].steps[0].thoughts)
        assertEquals("a", fit[1].text)
        assertEquals("now", fit[3].steps[0].thoughts!!.text)
        assertEquals("new", fit[3].steps[0].result)
        val small = chat.map { m -> m.copy(steps = emptyList(), thoughts = m.thoughts?.copy(text = "short")) }
        assertEquals(small, Room.fit(small))
    }

    @Test
    fun `another level starts the chat afresh, wishes are told where they change`() {
        val off = Told()
        val asked = Chat(listOf(ChatMessage(true, "q"))).briefed(off)
        assertTrue(asked.messages[0].before.isEmpty())
        val more = asked.copy(messages = asked.messages + ChatMessage(false, "a") + ChatMessage(true, "r"))
        val wished = more.briefed(off.copy(wishes = "short"))
        assertTrue(wished.messages[0].before.isEmpty())
        assertTrue(wished.messages[2].before.single().endsWith("short"))
        // Told once, not with every question.
        assertNull(Briefing.change(wished.told!!, off.copy(wishes = "short")).first)
        assertTrue("no more wishes" in Briefing.change(wished.told, off).first!!)
        val deeper = wished.briefed(off.copy(wishes = "short", level = "high"))
        assertTrue(deeper.messages[0].before.single().endsWith("short"))
        assertTrue(deeper.messages[2].before.isEmpty())
        val online = Told(internet = true, day = "1 May 2026", wishes = "short")
        assertEquals(2, Briefing.start(online).size)
        assertFalse("short" in Briefing.start(online)[0])
        assertTrue("short" in Briefing.start(online)[1])
    }
}
