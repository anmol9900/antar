package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.agent.Compaction
import com.kaaldhwani.antar.bench.Boxes
import com.kaaldhwani.antar.bench.Climate
import com.kaaldhwani.antar.bench.FullBook
import com.kaaldhwani.antar.bench.FullPiece
import com.kaaldhwani.antar.bench.FullPieces
import com.kaaldhwani.antar.bench.FullResults
import com.kaaldhwani.antar.bench.FullRig
import com.kaaldhwani.antar.bench.FullState.Phase
import com.kaaldhwani.antar.bench.FullTest
import com.kaaldhwani.antar.bench.Puzzles
import com.kaaldhwani.antar.bench.ReplyTask
import com.kaaldhwani.antar.bench.ScoreTask
import com.kaaldhwani.antar.bench.Step
import com.kaaldhwani.antar.bench.StuckException
import com.kaaldhwani.antar.bench.Work
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.EngineProfile
import com.kaaldhwani.antar.engine.Outcome
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.ui.fullTestObstacle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The full test with an engine that is only made up: above all that a pause loses nothing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class FullTestTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val pieces = FullPieces.all { File("src/main/assets/long-text.txt").readText() }
    private val tasks = pieces.flatMap { it.tasks }

    /** Writes one word each tenth of a second, stops and goes on as the real engine does, and keeps the same files. */
    private inner class Rig(val dir: File = tmp.root, engines: String = "1.0+2.0") : FullRig {
        val book = FullBook(dir)
        var ended: Boolean? = null
        val test = FullTest(book, this, pieces, engines) { ended = it }
        val asked = mutableListOf<Pair<String, EngineProfile>>()
        val chats = mutableMapOf<String, List<ChatMessage>>()

        /** How long it thinks about a task, and whether that is all it may. */
        var thinks: (String) -> Pair<Int, Boolean> = { 600 to true }
        var now = 0L
        var climate = Climate(0, null, 80)

        /** What the person or the phone does when the engine has written so many words of a task. */
        var at: (task: String, words: Int) -> Unit = { _, _ -> }
        var failing: (String) -> Outcome? = { null }
        var silent: String? = null

        /** What it answers to a task instead of counting. */
        var says: (String) -> String? = { null }
        var saves = 0
        var releases = 0
        private var standAsked = false
        private var stands = false
        private var stopAsked = false

        override var slimmed = false

        override var finer = false

        override var addOn: String? = null

        override fun cacheMb() = 2048

        override fun profile(piece: FullPiece, cacheMb: Int) = Profiles.build(
            qwen4,
            DeviceFacts("SM-S948B", "SM8850", 11_200, 5000, 300, true),
            qwen4.tuningOn(if (piece.asInChats) "SM-S948B" else "")
                .copy(cacheMb = cacheMb - piece.extraMb, cacheCapMb = cacheMb - piece.extraMb),
            slimmed = false,
            extraMb = 1 shl 16,
            engine = piece.engine,
            programs = "/p"
        )

        override suspend fun fresh() {
            now += 3000
        }

        override suspend fun ask(p: EngineProfile, messages: List<ChatMessage>, tend: () -> Unit): Outcome {
            val task = book.all().last().task!!
            asked += task to p
            chats[task] = messages
            standAsked = false
            stopAsked = false
            val reply = p.env["TF_VK_REPLY"]?.let(::File)
            val rows = p.env["TF_VK_SCORE_OUT"]?.let(::File)
            if (rows != null && p.env["TF_VK_SCORE_MORE"] == null) rows.delete()
            var words = rows?.takeIf { it.exists() }?.let { it.length().toInt() / 20 }
                ?: reply?.takeIf { it.exists() }?.readText()?.toInt() ?: 0
            p.env["TF_VK_STEPS_OUT"]?.let { File(it).writeBytes(ByteArray(0)) }
            while (words < WORDS || task == silent) {
                at(task, words)
                now += 100
                check(now < 3_600_000) { "This never ends: $task" }
                tend()
                failing(task)?.let { return it }
                stands = standAsked && !stopAsked
                if (stopAsked && task != silent) {
                    reply?.writeText("$words")
                    return if (rows !=
                        null
                    ) {
                        Outcome.Done("words=$words whole=0", null)
                    } else {
                        Outcome.Done(said(words), null)
                    }
                }
                if (stands || task == silent) continue
                words++
                rows?.appendBytes(ByteArray(20))
                p.env["TF_VK_STEPS_OUT"]?.let { File(it).appendBytes(step(140_000, 0)) }
            }
            reply?.delete()
            if (rows != null) return Outcome.Done("words=$words share=0.5 whole=1", null)
            val (thought, atLimit) = if (p.env["TF_VK_THINK"] == null) 0 to false else thinks(task)
            val stats = ReplyStats(
                tokens = words,
                tokensPerSecond = 9.0,
                promptPerSecond = 50.0,
                thoughtTokens = thought,
                thoughtEnded = (if (atLimit) Thoughts.Ended.BUDGET else Thoughts.Ended.ITSELF).takeIf { thought > 0 }
            )
            return Outcome.Done(says(task) ?: said(words), stats)
        }

        private fun said(words: Int) = (1..words).joinToString(" ") { "w$it" }

        override fun standStill(on: Boolean) {
            standAsked = on
        }

        override fun standing() = stands

        override fun stop() {
            stopAsked = true
        }

        override suspend fun save(to: File): Boolean {
            saves++
            to.writeText("memory")
            return true
        }

        override suspend fun release() {
            releases++
        }

        override fun signs() = if (silent == null) now else 0

        override fun doing() = "Writing"

        override fun climate() = climate

        override fun sample() = listOf("free_mb" to 2500, "heat" to climate.heat, "battery_c" to 34.5)

        override fun clock() = now

        override suspend fun rest(ms: Long) {
            now += ms
            check(now < 3_600_000) { "This never ends" }
            at("", 0)
        }

        fun run() = runBlocking { test.run() }

        fun spared() = tasks.map { it.id }.filter { id -> book.of(id).any { it.what == FullBook.SPARED } }

        fun answers() = tasks.filter { it is ReplyTask && it.id !in spared() }.associate {
            it.id to File(dir, "answer-${it.id}.txt").readText()
        }
    }

    private companion object {
        const val WORDS = 20

        fun step(us: Int, switches: Int, words: Int = 2): ByteArray = ByteBuffer.allocate(24)
            .order(
                ByteOrder.LITTLE_ENDIAN
            ).putInt(us).putInt(20_000).putInt(9000).putInt(6000).putShort(12).putShort(40).putShort(switches.toShort())
            .put(words.toByte()).put(1).array()
    }

    private fun last(r: Rig, task: String) = r.asked.last { it.first == task }.second.env

    // --- The way through ---

    @Test
    fun `without a pause every task is done once, and the results are there`() {
        val r = Rig()
        assertEquals(Phase.NEW, r.test.state.value.phase)
        assertTrue(r.run())
        // Every thought runs into its limit here, so all is needed but for a third puzzle past it.
        val spared = r.spared()
        assertEquals(Puzzles.all.drop(2).flatMap { p -> listOf(0, 1).map { "think.${p.id}-limit$it" } }, spared)
        assertEquals(tasks.map { it.id } - spared.toSet(), r.asked.map { it.first })
        assertTrue(tasks.all { r.book.done(it.id) != null || it.id in spared })
        val s = r.test.state.value
        assertEquals(Phase.DONE, s.phase)
        assertEquals(1f, s.fraction)
        assertEquals(0, s.secondsLeft)
        assertFalse(s.running)
        assertTrue(s.results.any { it.title == "Words a second" })
        // The answers of this engine are nonsense, so chats stay with the engine they have.
        assertEquals(false, r.ended)
        // A second start has nothing left to do.
        r.run()
        assertEquals(tasks.size - spared.size, r.asked.size)
    }

    @Test
    fun `it takes forty minutes to an hour, and thinks nothing twice`() {
        val r = Rig()
        assertTrue("${r.test.minutes}", r.test.minutes in 40..60)
        // Two puzzles are solved quickly, one runs into its limit only in one piece, the others take a while.
        r.thinks = { task ->
            when {
                "shots" in task || "date" in task -> 300 to false
                "code" in task -> 900 to ("-early1" !in task)
                task.endsWith("early0") -> 512 to true
                else -> 700 to false
            }
        }
        r.run()
        val asked = r.asked.map { it.first }.filter { it.startsWith("think.") }
        assertTrue(asked.none { "shots-" in it || "date-" in it })
        assertEquals(
            listOf("", "-early0", "-early1"),
            asked.filter {
                "price" in it
            }.map { it.removePrefix("think.price") }
        )
        assertEquals(
            listOf("", "-early0", "-early1", "-limit0", "-limit1"),
            asked.filter { "code" in it }.map { it.removePrefix("think.code") }
        )
        assertEquals(Phase.DONE, r.test.state.value.phase)
        val found = r.test.state.value.results.first { it.title == "Puzzles to think about" }.rows.toMap()
        assertTrue(
            "$found",
            "of 8 right" in found.getValue("In one piece") && "of 8 right" in found.getValue("First part early")
        )
        assertTrue("$found", "of 1 right" in found.getValue("Thought on past the limit"))
        assertTrue(r.test.state.value.results.none { it.title == "Not done" })
    }

    @Test
    fun `an answer in parts is judged as a whole, and gets back what it thought`() {
        val r = Rig()
        r.run()
        val chat = r.chats.getValue("think.code-early2")
        assertEquals(2, chat.size)
        assertEquals(listOf("w1 w2", "w1 w2"), chat.last().parts.map { it.text.take(5) })
        val t = tasks.filterIsInstance<ReplyTask>().first { it.id == "think.code-early2" }
        assertEquals(listOf("think.code-early0", "think.code-early1"), t.after)
        // The number may stand in the part before.
        assertTrue(t.right!!("The program prints 94.\nThat is all."))
        assertEquals("512", last(r, "think.code-early0")["TF_VK_THINK_BUDGET"])
        assertEquals("1024", last(r, "think.code")["TF_VK_THINK_BUDGET"])
        assertNull(last(r, "think.code")["TF_VK_PART"])
    }

    @Test
    fun `puzzles and work are judged by what counts`() {
        val price = Puzzles.all.first { it.id == "price" }
        assertTrue(price.right("So it was ₹25,000."))
        assertFalse(price.right("Not 25,000 but 23,600."))
        fun work(id: String, said: String) = Work.all.first { it.id == id }.right(said)
        fun shots(last: Int) = "[" +
            (1..6).joinToString {
                "{\"shot\": $it, \"what\": \"rain\", \"seconds\": ${if (it == 6) last else 5}}"
            } +
            "]"
        assertTrue(work("shot-list", shots(5)))
        assertFalse(work("shot-list", shots(6)))
        assertTrue(work("titles", (1..7).joinToString("\n") { "$it. River" }))
        assertFalse(work("titles", (1..6).joinToString("\n") { "$it. River" }))
        assertTrue(work("lyrics", "रात आई\nबारिश लाई\n\nमन भीगा\nदीप जला"))
        assertFalse(work("lyrics", "Here you go\nबारिश\nरात\nमन"))
        assertTrue(work("costs", "| Clip | Total |\n|---|---|\n| a | 4 × 35 = 140 |\n\nSum: 470"))
        assertFalse(work("costs", "| Clip | Total |\n|---|---|\n| a | 4 × 35 = 150 |\n\nSum: 470"))
        assertTrue(
            Boxes.list.lines().any { it.startsWith("Box 58:") } &&
                Boxes.right(58)(
                    Boxes.list.lines().first {
                        "Box 58:" in it
                    }.substringBefore(" lamps").substringAfter(": ")
                )
        )
    }

    @Test
    fun `each piece gets the settings it is about, and the others stay as they are`() {
        val r = Rig()
        r.run()
        val usual = last(r, "new.explain")
        assertEquals("plain", usual["TF_VK_BODY"])
        assertEquals("2048", usual["TF_VK_CACHE_MB"])
        assertEquals("1", usual["TF_VK_Q2_PACK"])
        assertEquals("1", usual["TF_VK_PREFILL_GPU_MB"])
        assertEquals(Engine.E2, r.asked.first { it.first == "old.explain" }.second.engine)
        assertEquals("/p", usual["TF_VK_PROGRAMS"])

        val full = last(r, "full.pot")
        assertEquals("4", full["TF_VK_EXP_BITS"])
        assertEquals("0", full["TF_VK_Q2_PACK"])
        assertNull(full["TF_VK_EXP_Q2"])
        assertEquals("0", full["TF_VK_Q4"])
        assertEquals("0", full["TF_VK_Q4_LM"])
        assertNull(full["TF_VK_PREFILL_MB"])
        assertEquals("896", full["TF_VK_CACHE_MB"])
        assertNotNull(full["TF_VK_SCORE_TOPS"])
        assertNull(full["TF_VK_SCORE_REF"])

        val careful = last(r, "careful.pot")
        assertEquals(listOf("3", "0", null), listOf("EXP_BITS", "Q2_PACK", "EXP_Q2").map { careful["TF_VK_$it"] })
        // Nothing but the switches in the first, and all that a chat has in the last.
        assertEquals("0", usual["TF_VK_SWITCHES"])
        assertEquals("1", usual["TF_VK_MTP_DEPTH"])
        val chat = last(r, "best.copy")
        assertEquals("23", chat["TF_VK_SWITCHES"])
        assertEquals("3", chat["TF_VK_MTP_DEPTH"])
        assertEquals("2", chat["TF_VK_HEAD1B"])
        assertEquals("8192", chat["TF_VK_MAX_CTX"])
        // The engine gives thinking two thirds of a reply at most.
        for (t in listOf("think.shots", "think.shots-early0", "think.shots-early1", "think.shots-limit1").map {
            last(r, it)
        }) {
            assertEquals("high", t["TF_VK_THINK"])
            assertTrue(t["TF_VK_THINK_BUDGET"]!!.toInt() <= t["TF_VK_CHAT_MAX_TOKENS"]!!.toInt() * 2 / 3)
        }
        assertNotNull(last(r, "think.shots-early1")["TF_VK_PART"])
        assertNull(last(r, "think.shots-early2")["TF_VK_PART"])
        assertEquals(2, r.chats["think.shots-early2"]!!.last().parts.size)
        assertEquals("0" to null, last(r, "guess0.copy").run { get("TF_VK_MTP") to get("TF_VK_MTP_DEPTH") })
        assertEquals("1" to null, last(r, "guess1.copy").run { get("TF_VK_MTP_DEPTH") to get("TF_VK_MTP_ADAPT") })
        assertNull(last(r, "best.long-5")["TF_VK_THINK"])
        assertEquals(16, last(r, "new.pot")["TF_VK_SCORE_PLAN"]!!.split(',').size)
        // One set of files for all: the cache is as large in the last piece as in the first.
        assertEquals("2048", last(r, "best.explain")["TF_VK_CACHE_MB"])
    }

    @Test
    fun `the long chat carries its own answers along, and has room`() {
        val r = Rig()
        r.run()
        val chat = r.chats["best.long-5"]!!
        assertEquals(listOf(true, false), chat.takeLast(3).take(2).map { it.fromUser }.reversed().reversed())
        assertEquals(4, chat.count { it.text.startsWith("w1 ") })
        assertTrue(chat.zipWithNext().all { (a, b) -> a.fromUser != b.fromUser })
        // Hindi takes more tokens a letter than English does. This is on the safe side.
        val all = r.chats["best.long-9"]!!
        assertEquals(8, all.count { it.text.startsWith("w1 ") })
        val tokens =
            all.sumOf { m ->
                m.text.sumOf {
                    if (it.isDigit()) {
                        1.0
                    } else if (it.code <
                        128
                    ) {
                        0.3
                    } else {
                        1.2
                    }
                } + 6
            } + 2 * 180 +
                7 * 60
        assertTrue("$tokens", tokens in 5500.0..8192.0 - 256)
        // The last question is asked of an engine that knows the chat only from its file.
        assertEquals(1, r.saves)
        assertNotNull(last(r, "best.long-9")["TF_VK_STATE_FILES"])
    }

    @Test
    fun `the long chat goes on from its own notes, and those know only what the model wrote`() {
        val r = Rig()
        r.run()
        val whole = r.chats["best.notes"]!!
        assertEquals(Compaction.REQUEST, whole.last().text)
        assertEquals(r.chats["best.long-9"]!!, whole.dropLast(2))
        assertEquals(
            "420" to "0",
            last(r, "best.notes").run {
                get("TF_VK_CHAT_MAX_TOKENS") to get("TF_VK_TEMPERATURE")
            }
        )
        val short = r.chats["best.noted-3"]!!
        assertTrue(short.first().earlier.startsWith("w1 "))
        // The last question and its answer, then three new questions with two answers.
        assertEquals(7, short.size)
        assertTrue(short.zipWithNext().all { (a, b) -> a.fromUser != b.fromUser })
        assertTrue(short.sumOf { it.prompt.length } < whole.sumOf { it.prompt.length } / 5)
        val shown = r.test.state.value.results.single { "notes" in it.title }.rows.toMap()
        assertEquals("0 of 3, with the whole chat 0", shown["Right answers"])
        assertTrue("Reading them" in shown && "Writes after it" in shown)

        // Notes that are no use spare the questions about them.
        val bad = Rig(tmp.newFolder())
        bad.says = { task -> "No.".takeIf { task == "best.notes" } }
        bad.run()
        assertTrue((1..4).all { "best.noted-$it" in bad.spared() })
    }

    // --- Pauses ---

    @Test
    fun `a short pause stands still in the middle of a word's work and goes on without a new start`() {
        val r = Rig()
        var stood = 0L
        r.at = { task, words ->
            if (task == "new.copy" && words == 7) {
                if (stood == 0L) {
                    r.test.pause()
                    assertEquals(Phase.PAUSING, r.test.state.value.phase)
                    stood = r.now
                } else if (r.now - stood > 5000) {
                    assertEquals(Phase.PAUSED, r.test.state.value.phase)
                    assertTrue(r.test.state.value.running)
                    assertTrue(r.test.goOn())
                }
            }
        }
        r.run()
        assertEquals(1, r.asked.count { it.first == "new.copy" })
        // Only where the long chat has to come back from its file.
        assertEquals(1, r.saves)
        assertTrue(r.now - stood > 5000)
        assertEquals(Phase.DONE, r.test.state.value.phase)
    }

    @Test
    fun `a long pause is kept in files, and Antar goes on at that word after it was closed`() {
        val whole = Rig(tmp.newFolder()).also { it.run() }
        for (task in listOf(
            "new.copy",
            "full.pot",
            "new.roof",
            "best.long-3",
            "best.long-9",
            "think.shots",
            "think.shots-early1",
            "end.copy"
        )) {
            val dir = tmp.newFolder()
            val first = Rig(dir)
            first.at = { t, words -> if (t == task && words == 7) first.test.pause() }
            assertTrue(first.run())
            val held = first.test.state.value
            assertEquals(task, Phase.PAUSED, held.phase)
            assertFalse(held.running)
            assertTrue(first.book.held(task))
            assertEquals(task, first.asked.last().first)

            val second = Rig(dir)
            second.test.refresh()
            assertEquals(Phase.PAUSED, second.test.state.value.phase)
            assertTrue(second.test.state.value.secondsLeft in 1..held.secondsLeft + 100)
            assertFalse(second.test.goOn())
            second.run()
            assertEquals(Phase.DONE, second.test.state.value.phase)
            // Nothing that was done is done again.
            assertEquals(
                tasks.map {
                    it.id
                }.dropWhile { it != task } - second.spared().toSet(),
                second.asked.map { it.first }
            )
            val env = second.asked.first().second.env
            if (tasks.first { it.id == task } is ScoreTask) {
                assertEquals("1", env["TF_VK_SCORE_MORE"])
            } else {
                assertEquals(first.asked.last().second.env["TF_VK_REPLY"], env["TF_VK_REPLY"])
                assertTrue(File(env["TF_VK_STATE_FILES"]!!).name.startsWith("memory-"))
            }
            assertTrue(env["TF_VK_STEPS_OUT"]!!.endsWith("$task-2.bin"))
            assertEquals(whole.answers(), second.answers())
        }
    }

    @Test
    fun `leaving Antar keeps everything at once, also with the engine before`() {
        val r = Rig()
        var left = false
        r.at = { task, words ->
            if (!left && task == "old.copy" && words == 9) {
                left = true
                r.test.leave()
            }
        }
        r.run()
        assertEquals(Phase.PAUSED, r.test.state.value.phase)
        assertEquals(1, r.saves)
        r.run()
        assertEquals(2, r.asked.count { it.first == "old.copy" })
        assertEquals(Phase.DONE, r.test.state.value.phase)
    }

    @Test
    fun `asked to go on while it is still putting things away, it goes on by itself`() {
        val r = Rig()
        var done = false
        r.at = { task, words ->
            if (!done && task == "best.english-4" && words == 5) {
                done = true
                r.test.leave()
                assertTrue(r.test.goOn())
            }
        }
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        // Once for the pause, once for the end of the long chat.
        assertEquals(2, r.saves)
        assertEquals(2, r.asked.count { it.first == "best.english-4" })
    }

    @Test
    fun `a pause between two answers of the long chat keeps what was read`() {
        val r = Rig()
        r.at = { task, words -> if (task == "best.long-2" && words == WORDS - 1) r.test.pause() }
        r.run()
        assertEquals(Phase.PAUSED, r.test.state.value.phase)
        r.at = { _, _ -> }
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        val next = r.asked.first { it.first == "best.long-3" }.second.env
        assertNotNull(next["TF_VK_STATE_FILES"])
    }

    // --- When something goes wrong ---

    @Test
    fun `a task during which Antar died twice is left out`() {
        val dir = tmp.newFolder()
        repeat(2) {
            val r = Rig(dir)
            r.failing = { if (it == "full.pot") error("Android killed it") else null }
            assertTrue(runCatching { r.run() }.isFailure)
        }
        val r = Rig(dir)
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        assertFalse(r.asked.any { it.first == "full.pot" })
        assertTrue(r.test.state.value.results.last().rows.any { it.first == "full.pot" && "twice" in it.second })
        // Without the reference there is nothing to hold the others against.
        assertNull(last(r, "new.pot")["TF_VK_SCORE_REF"])
    }

    @Test
    fun `a cut-off line in the diary is no harm`() {
        val dir = tmp.newFolder()
        val r = Rig(dir)
        r.at = { task, words -> if (task == "new.explain" && words == 3) r.test.leave() }
        r.run()
        val file = File(dir, "progress.txt")
        file.appendText("12-29 11:20:")
        val again = FullBook(dir)
        assertTrue(again.held("new.explain"))
        assertEquals("2048", again.atStart("cache_mb"))
        file.appendText("\n")
        Rig(dir).also { it.run() }.let { assertEquals(Phase.DONE, it.test.state.value.phase) }
    }

    @Test
    fun `an engine that can't do something loses that piece only`() {
        val r = Rig()
        r.failing = { if (it.startsWith("careful") || it.startsWith("old")) Outcome.Failed("no memory") else null }
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        // After two failures in a row the rest of that piece is not even tried.
        assertEquals(2, r.asked.count { it.first.startsWith("careful") })
        val undone = r.test.state.value.results.last()
        assertEquals("Not done", undone.title)
        assertEquals(
            listOf(Engine.E2.build.name, "Experts at 3 bits", "Experts at 3 bits"),
            undone.rows.map { it.first.substringBefore(",") }
        )
    }

    @Test
    fun `without the finer experts two pieces are left out, or one if they are packed`() {
        val r = Rig()
        r.slimmed = true
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        assertFalse(r.asked.any { it.first == "full.pot" || it.first.startsWith("careful") })
        assertEquals(2, r.test.state.value.results.last().rows.size)
        val packed = Rig(tmp.newFolder())
        packed.slimmed = true
        packed.finer = true
        packed.run()
        assertEquals("1", last(packed, "careful.explain")["TF_VK_Q2_PACK"])
        assertEquals(1, packed.test.state.value.results.last().rows.size)
    }

    @Test
    fun `an engine that hangs is noticed, and left out after a new start`() {
        val dir = tmp.newFolder()
        val r = Rig(dir)
        r.silent = "new.pot"
        assertFalse(r.run())
        assertEquals(Phase.HUNG, r.test.state.value.phase)
        assertTrue(r.now < 400_000)
        val again = Rig(dir)
        again.run()
        assertEquals("new.roof", again.asked.first().first)
        assertEquals(Phase.DONE, again.test.state.value.phase)
    }

    @Test
    fun `heat makes it rest and go on by itself, an empty battery makes it wait`() {
        val r = Rig()
        var hot = 0
        r.at = { task, words ->
            if (task == "new.roof" && words == 4 && hot++ == 0) r.climate = Climate(3, null, 80)
            if (task == "") {
                if (r.climate.heat > 0) assertEquals(Phase.COOLING, r.test.state.value.phase)
                if (r.releases > 0) r.climate = Climate(1, null, 80)
            }
            if (task == "best.copy" && words == 2) r.climate = Climate(0, null, 5)
        }
        r.run()
        assertEquals(2, r.asked.count { it.first == "new.roof" })
        assertEquals(Phase.PAUSED, r.test.state.value.phase)
        assertTrue("battery" in r.test.state.value.note!!)
        r.climate = Climate(0, null, 60)
        r.at = { _, _ -> }
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        assertNull(r.test.state.value.note)
    }

    @Test
    fun `starting over forgets everything, but not while it runs`() {
        val r = Rig()
        r.at = { task, _ -> if (task == "new.copy") r.test.startOver() }
        r.run()
        assertEquals(Phase.DONE, r.test.state.value.phase)
        r.test.startOver()
        assertEquals(Phase.NEW, r.test.state.value.phase)
        assertEquals(0, tmp.root.listFiles()!!.count { it.isFile })
        assertTrue(r.test.state.value.results.isEmpty())
    }

    @Test
    fun `with another engine it starts from the beginning, and the old one stays for the report until then`() {
        val dir = tmp.newFolder()
        val old = Rig(dir)
        old.at = { task, words -> if (task == "new.roof" && words == 3) old.test.leave() }
        old.run()
        val new = Rig(dir, "1.0+2.1")
        new.test.refresh()
        val s = new.test.state.value
        assertEquals(Phase.NEW, s.phase)
        assertEquals(0f, s.fraction)
        assertTrue("another engine" in s.note!!)
        assertTrue(s.results.isEmpty())
        assertTrue(new.book.held("new.roof"))
        new.run()
        assertEquals(tasks.map { it.id } - new.spared().toSet(), new.asked.map { it.first })
        assertEquals(Phase.DONE, new.test.state.value.phase)
        assertNull(new.test.state.value.note)
        // One that was finished before says nothing about it.
        val next = Rig(dir, "1.0+2.2")
        next.test.refresh()
        assertEquals(Phase.NEW, next.test.state.value.phase)
        assertNull(next.test.state.value.note)
        assertTrue(next.book.ended)
    }

    @Test
    fun `its first line says which add-on it leaves out`() {
        val rig = Rig(tmp.newFolder())
        rig.addOn = "adapter bf16"
        rig.run()
        assertEquals("adapter bf16", rig.book.atStart("left_out"))
        assertTrue("left_out=\"adapter bf16\"" in rig.book.text())
        val plain = Rig(tmp.newFolder())
        plain.run()
        assertNull(plain.book.atStart("left_out"))
    }

    @Test
    fun `it says why it can't start`() {
        assertNull(fullTestObstacle(false, 60, false))
        assertNull(fullTestObstacle(false, null, false))
        assertTrue("12%" in fullTestObstacle(false, 12, false)!!)
        assertTrue("saver" in fullTestObstacle(false, 60, true)!!)
        assertTrue("busy" in fullTestObstacle(true, 60, false)!!)
    }

    // --- What the numbers mean ---

    @Test
    fun `every switch is on in half of the turns, whatever the others do`() {
        val plan = FullPieces.PLAN
        assertEquals(16, plan.toSet().size)
        for (a in Switch.entries) {
            assertEquals(8, plan.count { it and a.bit != 0 })
            for (b in Switch.entries - a) assertEquals(4, plan.count { it and a.bit != 0 && it and b.bit != 0 })
        }
    }

    /** Steps as the engine would write them, with switches that do what [effects] says, and a phone that wobbles. */
    private fun steps(n: Int, random: Random, effects: Map<Switch, Double>, base: Double = 140_000.0): List<Step> {
        val bytes = (0 until n).map { i ->
            val on = FullPieces.PLAN[i / FullPieces.BLOCK % 16]
            val change = effects.filterKeys { on and it.bit != 0 }.values.sum() / 100
            val cold = if (i < 12) 2.0 else 1.0
            val odd = if (random.nextInt(60) == 0) 6.0 else 1.0
            step((base * (1 + change) * (1 + 0.15 * random.nextGaussian()) * cold * odd).toInt().coerceAtLeast(1), on)
        }
        return Step.read(bytes.reduce(ByteArray::plus))
    }

    @Test
    fun `the switches' effects are told apart, also when pauses cut the turns short`() {
        val real = mapOf(Switch.PARTS to -9.0, Switch.SPIN to 8.0, Switch.LEARNS to -1.0)
        val random = Random(5)
        for (parts in listOf(listOf(240, 240), listOf(90, 33, 5, 140, 90, 130))) {
            var helped = 0
            repeat(20) {
                val found = FullResults.effects(
                    parts.mapIndexed { i, n ->
                        steps(n, random, real, 140_000.0 + 15_000 * i)
                    }
                )
                assertEquals(Switch.entries, found.map { it.switch })
                for (f in found) assertEquals(f.switch.name, real[f.switch] ?: 0.0, f.percent, 5 * f.error + 1)
                assertFalse(found.first { it.switch == Switch.SPIN }.helps)
                if (found.first { it.switch == Switch.PARTS }.helps) helped++
            }
            assertTrue("$helped of 20", helped >= 18)
        }
    }

    @Test
    fun `chance is seldom taken for help, and too few steps say nothing`() {
        val random = Random(6)
        val taken = (1..60).sumOf {
            FullResults.effects(listOf(steps(240, random, emptyMap()), steps(240, random, emptyMap()))).count {
                it.helps
            }
        }
        // 420 chances to be wrong. One in forty would be fair.
        assertTrue("$taken", taken <= 16)
        assertTrue(FullResults.effects(listOf(steps(20, random, emptyMap()))).isEmpty())
        assertTrue(FullResults.effects(emptyList()).isEmpty())
    }

    private fun book(vararg done: Pair<String, List<Pair<String, Any?>>>) = FullBook(tmp.newFolder()).apply {
        for ((task, facts) in done) {
            add(FullBook.BEGIN, listOf("task" to task, "part" to 1, "goes_on" to false))
            add(FullBook.DONE, listOf("task" to task) + facts)
        }
    }

    private fun questions(right: Int, of: Int = 14) =
        (1..of).map { "best.english-$it" to listOf("right" to (it <= right)) }.toTypedArray()

    @Test
    fun `chats get Engine 2_0 only if it is as fast and as good`() {
        fun speeds(old: Double, new: Double) =
            arrayOf("old.explain" to listOf("a_second" to old), "new.explain" to listOf("a_second" to new))
        assertTrue(FullResults.newEngineDidWell(book(*speeds(8.7, 9.4), *questions(13))))
        assertTrue(FullResults.newEngineDidWell(book(*speeds(8.7, 8.5), *questions(10))))
        assertFalse(FullResults.newEngineDidWell(book(*speeds(8.7, 7.9), *questions(13))))
        assertFalse(FullResults.newEngineDidWell(book(*speeds(8.7, 9.4), *questions(8))))
        assertFalse(FullResults.newEngineDidWell(book(*speeds(8.7, 9.4), *questions(5, of = 5))))
        assertFalse(FullResults.newEngineDidWell(book("old.explain" to listOf("a_second" to 8.7), *questions(14))))

        // What counts is how fast it is with the settings of chats.
        val inChats = "best.explain" to listOf("a_second" to 9.1)
        assertTrue(FullResults.newEngineDidWell(book(*speeds(8.7, 7.9), inChats, *questions(13))))
        val slowInChats = "best.explain" to listOf("a_second" to 7.9)
        assertFalse(FullResults.newEngineDidWell(book(*speeds(8.7, 9.4), slowInChats, *questions(13))))
        // A long chat and longer work say more about the model than about the engine.
        val hard = (1..8).map { "best.long-$it" to listOf("right" to false) } +
            Work.all.map { "best.${it.id}" to listOf("right" to false) }
        assertTrue(FullResults.newEngineDidWell(book(*speeds(8.7, 9.4), *questions(13), *hard.toTypedArray())))

        // Fast and full of good answers, but it writes other words than the most precise model.
        val b = book(*speeds(8.7, 9.4), *questions(13), "full.pot" to emptyList(), "new.pot" to emptyList())
        fun rows(same: (Int) -> Boolean) = (0 until 100).map { i ->
            ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(i).putInt(if (same(i)) i else -1).array()
        }.reduce(ByteArray::plus)
        b.file("rows-full.pot.bin").writeBytes(rows { true })
        b.file("rows-new.pot.bin").writeBytes(rows { it % 4 != 0 })
        assertTrue(FullResults.newEngineDidWell(b))
        b.file("rows-new.pot.bin").writeBytes(rows { it % 4 == 0 })
        assertFalse(FullResults.newEngineDidWell(b))
    }

    @Test
    fun `the results say which engine the test chose`() {
        fun chosen(well: Boolean) = FullResults.of(
            book().apply { add(FullBook.END, listOf("new_engine_did_well" to well)) },
            emptyList()
        ).single { it.title == "Engine for your chats" }
        assertEquals(Engine.E3.build.name, chosen(true).rows.single().second)
        assertEquals(Engine.E2.build.name, chosen(false).rows.single().second)
        assertTrue("can't think on" in chosen(false).note && "can't think on" !in chosen(true).note)
        assertTrue(FullResults.of(book(), emptyList()).none { it.title == "Engine for your chats" })
        // The screen gets it too, not only the report.
        val r = Rig()
        r.run()
        assertTrue(r.test.state.value.results.any { it.title == "Engine for your chats" })
    }

    @Test
    fun `the report file takes the diary, the answers and the engine's own notes along`() {
        val r = Rig()
        r.run()
        val text = Report(
            "",
            emptyList(),
            emptyList(),
            "log",
            fullTest = r.book.text(),
            fullFiles = FullResults.files(r.book)
        ).text()
        assertTrue("done task=think.shots" in text)
        assertTrue("Full test files" in text)
        val zip = text.substringAfter("A zip file in base64.\n").lines().takeWhile {
            it.isNotBlank()
        }.joinToString("\n")
        val names = java.util.zip.ZipInputStream(java.util.Base64.getMimeDecoder().decode(zip).inputStream()).use { z ->
            generateSequence { z.nextEntry }.map { it.name }.toList()
        }
        assertTrue("rows-new.pot.bin" in names && "steps-best.copy-1.bin" in names)
    }
}
