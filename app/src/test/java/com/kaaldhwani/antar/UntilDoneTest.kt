package com.kaaldhwani.antar

import android.app.ActivityManager
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.agent.GoOn
import com.kaaldhwani.antar.agent.ThinkOn
import com.kaaldhwani.antar.controls.Controls
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.EngineApi
import com.kaaldhwani.antar.engine.EngineHost
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.ReplyEnd
import com.kaaldhwani.antar.engine.TextSink
import com.kaaldhwani.antar.engine.Thoughts
import java.io.File
import kotlin.random.Random
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/** Runs the app's real reply loop on an engine that keeps the real one's limits, and counts what comes out. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = Application::class)
class UntilDoneTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun phone() {
        ShadowBuild.setModel("SM-S948B")
        shadowOf(context.getSystemService(ActivityManager::class.java)).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 11_200L shl 20
                availMem = 6_000L shl 20
                threshold = 400L shl 20
            }
        )
    }

    /** The answer is numbered sentences, so that a gap, a repeat or an early end shows. It thinks [thinks] tokens. */
    private class Engine(val log: EngineLog, val sentences: Int, val thinks: Int, val letters: Int) : EngineApi {
        val env = mutableMapOf<String, String?>()
        val problems = mutableListOf<String>()
        var thought = 0
        var rounds = 0
        var notes = 0
        var tooLong = 0
        var fullest = 0
        var onRound: (Int) -> Unit = {}
        var onThought: (Int) -> Unit = {}

        @Volatile
        var hurry = false

        @Volatile
        var stopped = false

        private val all = (1..sentences).map(::sentence) + "That is all."

        fun sentence(n: Int): String {
            val r = Random(n)
            val words = List(18) { "${('a'..'z').random(r)}${('a'..'z').random(r)}${('a'..'z').random(r)}" }
            return "Step $n: ${words.joinToString(" ")}."
        }

        val whole = all.joinToString(" ")

        private fun int(key: String) = env[key]?.toIntOrNull()

        private fun tokens(text: String) = text.length / letters + 1

        /** What comes after the words that the model reads. */
        private fun rest(said: String): List<String> {
            val last = Regex("""Step (\d+):""").findAll(said).lastOrNull() ?: return all
            val n = last.groupValues[1].toInt()
            val begun = said.substring(last.range.first).trim()
            val own = all[n - 1]
            val more = own.removePrefix(begun.take(own.length)).trim()
            return listOf(more).filter { it.isNotEmpty() } + all.drop(n)
        }

        override fun generate(modelDir: String, messagesJson: ByteArray, sink: TextSink): Int {
            stopped = false
            hurry = false
            val a = JSONArray(messagesJson.decodeToString())
            val read = List(a.length()) { a.getJSONObject(it) }
            val room = int("TF_VK_MAX_CTX")!!
            val prompt = read.sumOf { tokens(it.getString("content")) + tokens(it.optString("reasoning_content")) + 5 }
            if (prompt >= room - 16) {
                tooLong++
                sink.onText("PromptTooLong".toByteArray())
                return 1
            }
            if (env["TF_VK_READ_AHEAD"] == "1") return 0
            log.add(
                "VK_ENGINE_READY layers=40 cache_slots=3100 cache_mb=2048 rss_mb=5100 swap_mb=12 max_ctx=$room mtp=1"
            )
            val most = minOf(int("TF_VK_CHAT_MAX_TOKENS")!!, room - prompt)
            val order = read.last().getString("content")
            var used = 0
            var text = ""

            /** False: the limit is reached. */
            fun write(more: String): Boolean {
                for (word in more.split(Regex("(?<= )"))) {
                    if (used >= most || stopped) return false
                    text += word
                    used = tokens(text)
                }
                return true
            }

            fun done(ended: String?) {
                sink.onText(text.toByteArray())
                fullest = maxOf(fullest, prompt + used)
                val count = minOf(used, most)
                log.add(
                    "VK_CHAT_PROFILE load_ms=0 prefill_tokens=$prompt prefix_reused=0 prefill_ms=9 prefill_tps=50.0"
                )
                if (ended != null) log.add("VK_CHAT_THOUGHT tokens=${used / 2} budget=1 ended=$ended")
                log.add("VK_CHAT_DONE generated=$count decode_ms=9 (12.00 tok/s) mtp_acc=1/2 hits=9 misses=1")
            }
            val said = read.filter { it.getString("role") == "assistant" }.joinToString(" ") { it.getString("content") }
            if ("Write the notes now" in order || "Write those notes now" in order) {
                notes++
                // The notes of this stand-in are short. A model's are not.
                if (most < 500) problems += "only $most left for the notes after $prompt of $room"
                val at = Regex("""Step (\d+):""").findAll(said).lastOrNull()?.groupValues?.get(1)
                if (!write("- The person wants every step in order.\n- The answer has come to step $at so far.")) {
                    problems += "no room for the notes: $most of $room after $prompt"
                }
                done(null)
                return 0
            }
            rounds++
            onRound(rounds)
            var ended: String? = null
            if (env["TF_VK_THINK"] != null) {
                val budget = int("TF_VK_THINK_BUDGET")!!
                if (budget > most * 2 / 3 + 1) problems += "may think $budget of $most"
                text = "<think>"
                val r = Random(rounds)
                while (thought < thinks && used < budget && !hurry && !stopped) {
                    if (!write("${r.nextInt(100_000, 999_999)} ")) break
                    if (text.length % 40 == 0) sink.onText(text.toByteArray())
                    thought += 2
                    onThought(thought)
                }
                ended = when {
                    stopped -> "stopped"
                    hurry -> "asked"
                    thought >= thinks -> "itself"
                    else -> "budget"
                }
                if (ended == "budget" && int("TF_VK_PART") != null) text += env["TF_VK_PART_WORDS"]
                text += "</think>"
            }
            val part = int("TF_VK_PART").takeIf { ended == "budget" }
            val from = tokens(text)
            for (s in rest(said)) {
                if (!write("$s ") || (part != null && tokens(text) - from >= part)) break
                sink.onText(text.toByteArray())
            }
            done(ended)
            return 0
        }

        override fun choose(file: String) = true

        override fun setEnv(name: String, value: String?) {
            env[name] = value
        }

        override fun stop() {
            stopped = true
        }

        override fun answerNow() {
            hurry = true
        }

        override fun unload() = Unit

        override fun standStill(on: Boolean) = Unit

        override fun standing() = false

        override fun save(path: String, check: Boolean) = 1

        override fun prepare(modelDir: String, state: String) = 0
    }

    private fun wait(what: String, until: () -> Boolean) {
        val end = System.nanoTime() + 8_000_000_000
        while (!until()) {
            if (System.nanoTime() > end) {
                error("still waiting: $what\n" + File(context.filesDir, "test-log.txt").readText().takeLast(1500))
            }
            Thread.sleep(5)
        }
    }

    private class Asked(val core: Core, val engine: Engine) {
        val reply get() = core.chat.value.chat.messages.last()
    }

    private fun ask(
        sentences: Int,
        thinks: Int,
        level: String?,
        question: String = "Say all the steps.",
        letters: Int = 4,
        before: List<ChatMessage> = emptyList(),
        prepare: (Core, Engine) -> Unit = { _, _ -> }
    ): Asked {
        File(context.filesDir, "chats").deleteRecursively()
        if (before.isNotEmpty()) ChatStore(File(context.filesDir, "chats")).save(Chat(messages = before))
        val log = EngineLog()
        val engine = Engine(log, sentences, thinks, letters)
        val core = Core(context, engine, log)
        // The first thing that it shows on its own.
        Thread.sleep(300)
        core.setThinking(level)
        prepare(core, engine)
        core.send(question)
        wait("the reply") {
            core.chat.value.run { !writing && chat.messages.size == before.size + 2 } || core.chat.value.error != null
        }
        assertNull(core.chat.value.error)
        assertEquals(emptyList<String>(), engine.problems)
        return Asked(core, engine)
    }

    private fun words(m: ChatMessage) = m.whole.trim().split(Regex("\\s+")).joinToString(" ")

    /** Every sentence is there once, in its place. */
    private fun finished(a: Asked) {
        val said = words(a.reply)
        val at = said.commonPrefixWith(a.engine.whole).length
        val log = File(context.filesDir, "test-log.txt").readLines()
            .filter { " settings " !in it }.takeLast(14)
        val where = "said ...${said.drop(maxOf(0, at - 60)).take(200)}\nnot ...${a.engine.whole.drop(at).take(80)}"
        assertTrue("$where\n${log.joinToString("\n") { it.take(200) }}", said == a.engine.whole)
        assertNull(a.reply.ended)
    }

    @Test
    fun `a long thought and a long answer come to their end in one reply, in every length of chat`() {
        for (length in listOf("8192", "4096")) {
            val a = ask(sentences = 150, thinks = 9000, level = "high") { core, _ ->
                core.setControl(Controls.CONTEXT, length)
            }
            assertEquals(length, a.engine.env["TF_VK_MAX_CTX"])
            finished(a)
            assertNull(a.reply.ended)
            assertTrue("made room ${a.engine.notes} times", a.engine.notes in 1..GoOn.MOST)
            // The person has something to read after the level's time, long before the thinking is over.
            val first = a.reply.parts.first()
            assertEquals(Thoughts.Ended.BUDGET, first.thoughts!!.ended)
            assertTrue(first.text.startsWith("Step 1:"))
            assertEquals("the notes always had room", 0, a.engine.tooLong)
            assertTrue(a.engine.fullest <= length.toInt())
            // Saved as it is shown.
            val saved = ChatStore(File(context.filesDir, "chats")).latest()!!
            assertEquals(a.engine.whole, words(saved.messages.last()))
        }
    }

    @Test
    fun `an answer without thinking has no fixed end either`() {
        val a = ask(sentences = 400, thinks = 0, level = null)
        finished(a)
        assertNull(a.reply.ended)
        assertTrue(a.engine.notes > 0)
        // The next question finds the chat in order.
        wait("the second reply") {
            // It takes a question only once the last one is all done with.
            a.core.chat.value.run { if (chat.messages.size == 2) a.core.send("And now?") }
            a.core.chat.value.run { !writing && chat.messages.size == 4 }
        }
        assertNull(a.core.chat.value.error)
        assertEquals(emptyList<String>(), a.engine.problems)
        // The person never sees what Antar and the model told each other.
        assertTrue(a.core.chat.value.chat.messages.none { "Antar" in it.whole || "notes" in it.whole })
    }

    @Test
    fun `where the guess of what a chat takes was too high, it goes on as it is before it makes room`() {
        val a = ask(sentences = 700, thinks = 0, level = null, question = "abc def ".repeat(1100), letters = 6)
        finished(a)
        val log = File(context.filesDir, "test-log.txt").readLines()
        val first = log.indexOfFirst { "part_of_answer" in it }
        assertTrue("cut=true" in log[first])
        assertTrue(log[first + 1], "made_room" !in log[first + 1])
        assertTrue(a.engine.notes > 0)
    }

    @Test
    fun `an answer that Android closes in the middle can be read and gone on with`() {
        val found = mutableListOf<ChatMessage>()
        val read = mutableListOf<String>()
        val noted = mutableListOf<String>()
        val a = ask(sentences = 400, thinks = 6000, level = "high") { _, engine ->
            engine.onRound = {
                if (it > 1) {
                    val chat = ChatStore(File(context.filesDir, "chats")).latest()!!
                    found += chat.messages.last()
                    noted += chat.notes
                    read += EngineHost.toJson(chat.visibleToModel).decodeToString()
                }
            }
        }
        finished(a)
        assertEquals(a.engine.rounds - 1, found.size)
        found.forEach {
            assertEquals(ReplyEnd.LIMIT, it.ended)
            val said = words(it).dropLast(30)
            assertEquals(a.engine.whole.take(said.length), said)
        }
        assertTrue(read.none { "Write the notes now" in it })
        // After making room the file has the notes too.
        assertTrue(noted.count { it.isNotEmpty() } >= a.engine.notes)
    }

    @Test
    fun `after Answer now it thinks no more, and still finishes`() {
        val a = ask(sentences = 300, thinks = 50_000, level = "high") { core, engine ->
            engine.onThought = { if (it >= 200 && core.chat.value.parts.isEmpty()) core.answerNow() }
        }
        finished(a)
        assertNull(a.reply.ended)
        assertTrue("it thought ${a.engine.thought}", a.engine.thought < 1000)
    }

    @Test
    fun `switched off, it stops at the longest answer and says so`() {
        val a = ask(sentences = 300, thinks = 0, level = null) { core, _ ->
            core.setControl(Controls.UNTIL_DONE, Controls.OFF)
        }
        assertEquals(ReplyEnd.LIMIT, a.reply.ended)
        assertEquals(1, a.engine.rounds)
        assertTrue(a.engine.env["TF_VK_CHAT_MAX_TOKENS"]!!.toInt() <= 1024)
    }

    @Test
    fun `a question that fills most of the chat gets what is left, and ends openly`() {
        val a = ask(sentences = 400, thinks = 0, level = null, question = "Look at this: " + "abc def ".repeat(2300))
        assertEquals(ReplyEnd.LIMIT, a.reply.ended)
        assertEquals("there was no room to make", 0, a.engine.notes)
        assertTrue("${a.engine.fullest}", a.engine.fullest in 7000..8192 - GoOn.RESERVE + 256)
        assertTrue(a.engine.whole.startsWith(words(a.reply).dropLast(20)))
    }

    @Test
    fun `in a chat that is nearly full there is always room for the notes, and the answer is whole`() {
        // So many tokens in four questions and answers, and in the next question.
        for ((had, asks) in listOf(5600 to 1200, 6000 to 1600, 6900 to 700, 7200 to 440, 7500 to 100)) {
            val before = List(8) { ChatMessage(it % 2 == 0, "abc def ".repeat(had * 3 / 64)) }
            val question = "Say all the steps. " + "abc def ".repeat(asks * 3 / 8)
            val a = ask(200, 0, null, question, letters = 3, before = before) { core, _ ->
                core.setControl(Controls.COMPACT, Controls.OFF)
            }
            finished(a)
            assertEquals("$had and $asks", 0, a.engine.tooLong)
        }
    }

    @Test
    fun `Stop ends it for good`() {
        val a = ask(sentences = 400, thinks = 0, level = null) { core, engine ->
            engine.onRound = { if (it == 2) core.stopReply() }
        }
        assertEquals(File(context.filesDir, "test-log.txt").readText().takeLast(1500), 2, a.engine.rounds)
        assertTrue(a.reply.whole.startsWith("Step 1:"))
        assertTrue("That is all" !in a.reply.whole)
    }

    @Test
    fun `the first part comes after the level's time, and only then does it think as long as it needs`() {
        val first = GoOn.round(0, 1024, 7000, ThinkOn.Way.AT_LIMIT)!!
        assertEquals(1024, first.budget)
        assertEquals(ThinkOn.FIRST, GoOn.round(0, 1024, 7000, ThinkOn.Way.EARLY)!!.budget)
        assertEquals(4000, GoOn.round(1, 1024, 6000, ThinkOn.Way.AT_LIMIT)!!.budget)
        assertNull(GoOn.round(1, 1024, 900, ThinkOn.Way.AT_LIMIT))
        assertEquals("One.", GoOn.whole("One. Two is"))
        assertEquals("One.\n", GoOn.whole("One.\n2. if"))
        assertEquals("the year", GoOn.whole("the year 20"))
        val long = "x".repeat(900)
        assertEquals(long, GoOn.whole(long))
    }
}
