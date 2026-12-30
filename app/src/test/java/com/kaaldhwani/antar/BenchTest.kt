package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.bench.Answer
import com.kaaldhwani.antar.bench.Prompts
import com.kaaldhwani.antar.bench.Question
import com.kaaldhwani.antar.bench.Questions
import com.kaaldhwani.antar.bench.TestResult
import com.kaaldhwani.antar.bench.TestRig
import com.kaaldhwani.antar.bench.TestRuns
import com.kaaldhwani.antar.engine.Change
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.MemoryGuard
import com.kaaldhwani.antar.engine.PartResult
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.ReplyTimes
import com.kaaldhwani.antar.engine.Spent
import com.kaaldhwani.antar.engine.TestPart
import com.kaaldhwani.antar.engine.Trial
import com.kaaldhwani.antar.engine.Tuner
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.ProfileFile
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.ui.statRows
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The tests that run on the phone, tried here with an engine that is only made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class BenchTest {
    private val now = qwen4.tuning
    private val longText = File("src/main/assets/long-text.txt").readText()

    private fun part(id: String) = qwen4.tests.first { it.id == id }

    private fun s26(available: Int, npu: Boolean = false) =
        DeviceFacts("SM-S948B", "SM8850", 11_200, available, 300, npu)

    private fun run(
        id: String,
        obstacle: (Tuning) -> String? = { null },
        part: TestPart = part(id),
        measure: (Tuning, Int) -> Trial?
    ): PartResult? {
        var round = 0
        return runBlocking { Tuner({ t, _, _ -> obstacle(t) }) { t, _, _ -> measure(t, round++) }.run(part, now) }
    }

    @Test
    fun `everyone gets the same places in two blocks`() {
        for (n in 1..4) {
            val ideas = (1..n).toList()
            for (pair in 0..2) {
                val a = Tuner.order(2 * pair, ideas)
                val b = Tuner.order(2 * pair + 1, ideas)
                assertEquals((listOf(null) + ideas).toSet(), a.toSet())
                a.forEach { assertEquals(n, a.indexOf(it) + b.indexOf(it)) }
            }
        }
    }

    @Test
    fun `a phone that slows down makes no idea look better or worse`() {
        // It loses a fifth of its speed on the way. Fetching 4 ahead brings 8%, the rest nothing.
        val r = run("ahead") { t, round ->
            Trial(
                (
                    if (t.readAhead ==
                        4
                    ) {
                        10.8
                    } else {
                        10.0
                    }
                    ) * (1 - 0.008 * round),
                text = "a"
            )
        }!!
        assertEquals("Fetch 4 ahead", r.kept)
        assertEquals(now.copy(readAhead = 4), r.tuning)
        assertEquals(listOf("no clear difference", "faster", "no clear difference"), r.scores.map { it.verdict })
        assertEquals(8.0, r.scores[1].change!!.percent, 0.7)
        assertEquals(0.0, r.scores[0].change!!.percent, 0.7)
        assertEquals(6, r.scores[1].rounds)
        assertTrue("${r.drift}", r.drift < -10)
    }

    @Test
    fun `chance alone is not taken for a gain`() {
        val wild = listOf(1.0, 0.86, 1.1, 0.95, 1.08, 0.9, 1.04, 0.88, 1.12, 0.97)
        val r = run("ahead") { _, round -> Trial(10 * wild[round * 7 % 10], text = "a") }!!
        assertNull(r.kept)
        assertEquals(now, r.tuning)
        val c = Change.of(listOf(11.0 to 10.0, 9.0 to 10.0))!!
        assertTrue("$c", c.wobble > 5)
        assertFalse(c.surely(0.0))
        assertNull(Change.of(listOf(0.0 to 10.0)))
    }

    @Test
    fun `what is clearly slower is left after two rounds`() {
        var rounds = 0
        val r = run("ahead") { t, _ ->
            if (t.readAhead == 8) rounds++
            Trial(if (t.readAhead == 8) 8.0 else 10.0, text = "a")
        }!!
        assertEquals(2, rounds)
        assertEquals("slower in the first 2 rounds, so left at that", r.scores[2].verdict)
        assertEquals(-20.0, r.scores[2].change!!.percent, 0.1)
    }

    @Test
    fun `another text rules an idea out, unless the phone does not repeat itself`() {
        val other = run("ahead") { t, _ ->
            Trial(
                if (t.readAhead ==
                    4
                ) {
                    13.0
                } else {
                    10.0
                },
                text = if (t.readAhead == 4) "ab" else "a"
            )
        }!!
        assertNull(other.kept)
        assertTrue("another text" in other.scores[1].verdict)
        val copied = run("ahead") { t, _ ->
            Trial(
                if (t.readAhead ==
                    4
                ) {
                    13.0
                } else {
                    10.0
                },
                text = "a",
                copied = "${t.readAhead == 4}"
            )
        }!!
        assertNull(copied.kept)
        val start = "The sitar makes its sound when the plucked string grazes the sloping bridge. "
        val unsteady = run("ahead") { t, round -> Trial(if (t.readAhead == 4) 13.0 else 10.0, text = start + round) }!!
        assertEquals("Fetch 4 ahead", unsteady.kept)
    }

    @Test
    fun `an idea that could not run says why`() {
        val r = run("ahead", obstacle = { "no room".takeIf { _ -> it.readAhead == 4 } }) { t, _ ->
            when {
                t.readAhead == 8 -> null
                t.learnAhead -> Trial(20.0, text = "a", invalid = "it was not in use")
                else -> Trial(10.0, text = "a")
            }
        }!!
        assertEquals(listOf("it was not in use", "no room", "the engine failed with it"), r.scores.map { it.verdict })
        assertNull(r.kept)
        assertNull("the settings in use fail", run("ahead") { _, _ -> null })
    }

    @Test
    fun `a larger cache that is clearly faster is switched on`() {
        val r = run("cache") { t, _ -> Trial(if (t.cacheMb == 2304) 12.0 else 10.0, text = "a") }!!
        assertEquals("faster", r.scores[1].verdict)
        assertEquals("Cache of 2,304 MB", r.kept)
        assertEquals(now.copy(cacheMb = 2304, cacheCapMb = maxOf(now.cacheCapMb, 2304)), r.tuning)
    }

    @Test
    fun `reading ideas are judged by reading, and must not slow the writing`() {
        val s26 = s26(6000, npu = true)
        val reading = Profiles.tests(qwen4, s26).last()
        assertEquals("Read prompts on the NPU", reading.ideas.last().label)
        assertEquals(part("reading").ideas.size, Profiles.tests(qwen4, s26(6000)).last().ideas.size)
        assertEquals(part("ahead"), Profiles.tests(qwen4, s26).first())
        fun npu(speed: Double, writing: Double = 8.0, text: String = "a") =
            run("reading", { "as now".takeIf { _ -> it == now } }, reading) { t, _ ->
                if (t.npu) Trial(writing, speed, text = text) else Trial(8.0, 45.0, text = "a")
            }!!
        assertTrue(npu(65.0).tuning.npu)
        assertFalse("no faster", npu(48.0).tuning.npu)
        assertEquals("slows the writing", npu(65.0, writing = 6.0).scores.last().verdict)
        assertFalse("another reply", npu(65.0, text = "The the").tuning.npu)
        assertEquals("as now", npu(65.0).scores.first().verdict)
    }

    @Test
    fun `a measured cache size counts although the plan is careful, but the cap and the reserve hold`() {
        fun cache(free: Int, t: Tuning, extra: Int = 0) =
            Profiles.build(qwen4, s26(free), t, false, extraMb = extra).cacheMb
        assertEquals(1408, cache(3626, now))
        val wanted = now.copy(cacheMb = 2048, cacheCapMb = 2048)
        assertEquals(2048, cache(3626, wanted))
        assertEquals("a tight day", 1280, cache(2500, wanted))
        assertEquals("tried on purpose", 2048, cache(2500, wanted, extra = 2048))
        assertEquals("after low memory", 1024, cache(3626, wanted.copy(cacheCapMb = 1024)))
        assertEquals("room to spare changes nothing", 2048, cache(6000, wanted))
        // 1,408 MB in use and 2,200 free at the worst moment: 1,000 of that must stay.
        assertEquals(2608, MemoryGuard.largestCache(1408, 2200, 300))
    }

    @Test
    fun `the new settings reach the engine and survive a profile file`() {
        val t = now.copy(readAhead = 8, learnAhead = true, cacheMb = 2304)
        val env = Profiles.build(qwen4, s26(6000), t, false).env
        assertEquals("8", env["TF_VK_PF_MAX"])
        assertEquals("1", env["TF_VK_PF_HIST"])
        assertEquals("1", env["TF_VK_DECODE_SUM"])
        val plain = Profiles.build(qwen4, s26(6000), now, false).env
        assertEquals("2", plain["TF_VK_PF_MAX"])
        assertNull(plain["TF_VK_PF_HIST"])
        val file = ProfileFile.write(ModelSettings("x", t, 1200, 512), qwen4)
        assertEquals(t, ProfileFile.model(file, qwen4).tuning)
    }

    @Test
    fun `each question knows a right answer from a wrong one`() {
        assertEquals(30, Questions.all.size)
        assertEquals(30, Questions.all.map { it.id }.toSet().size)
        assertEquals(emptyList<String>(), QuestionSamples.mistakes())
        // With the notes on top, the long chat has to fit beside the reply.
        assertTrue(ChatFile.fitting("a", longText + Prompts.NOTES, 4000).tokens in 1800..3300)
    }

    /** Writes faster when it learns; [away]: the round in which the person leaves. */
    private inner class FakeRig(
        val away: Int = -1,
        val warm: Int = 0,
        val room: Int = 2200,
        val mistake: Boolean = false
    ) : TestRig {
        val asked = mutableListOf<Triple<Tuning, List<ChatMessage>, Map<String, String>>>()
        var loads = 0
        var paused = 0L

        override suspend fun <T : Any> fresh(work: suspend () -> T?): T? {
            loads++
            val r = work()
            return if (loads == away) fresh(work) else r
        }

        override suspend fun ask(tuning: Tuning, messages: List<ChatMessage>, more: Map<String, String>): Answer {
            asked += Triple(tuning, messages, more)
            check(!mistake || tuning == now) { "made up" }
            val speed = if (tuning.learnAhead) 11.0 else 10.0
            val long = messages.first().text.length > 5000
            val look = if (long) 40.0 else 10.0
            val spent = Spent(
                100, if (long) 2500 else 40, 200, 9000 + look * 100, 3000.0, 5000 + look * 100, 1500.0,
                look * 100, 2000.0, 9, 1, 200, 120
            )
            val text = if (messages.size == 1 && "17 times 23" in messages[0].text) "391" else "a"
            return Answer(text, ReplyStats(160, speed, 2500, 50.0, spent = spent, cacheMb = 1408, leastFreeMb = 2000))
        }

        override fun notInUse(tuning: Tuning): String? = null

        override fun obstacle(tuning: Tuning, now: Tuning, stats: ReplyStats) =
            if (tuning.cacheMb > room) "not tried, there is room for $room MB" else null

        override fun heat() = if (paused < 20_000) warm else 0

        override suspend fun pause(ms: Long) {
            paused += ms
        }
    }

    private fun runs(rig: FakeRig, chosen: Set<String>): Triple<List<TestResult>, List<Tuning>, List<Float>> {
        val results = mutableListOf<TestResult>()
        val kept = mutableListOf<Tuning>()
        val bar = mutableListOf<Float>()
        val written = mutableListOf<String>()
        val t = TestRuns(qwen4, qwen4.tests, { longText }, rig, { what, _ -> written += what }, { _, f, _ -> bar += f })
        runBlocking {
            t.run(chosen, now) { r, k ->
                results += r
                k?.let { kept += it }
            }
        }
        assertTrue(written.isNotEmpty())
        if (rig.away < 0) assertEquals("never backwards", bar.sorted(), bar)
        return Triple(results, kept, bar)
    }

    @Test
    fun `tests run one after the other, and a win is kept for the next one`() {
        val rig = FakeRig()
        val (results, kept) = runs(rig, setOf("ahead", "cache"))
        assertEquals(listOf(now.copy(learnAhead = true)), kept)
        assertEquals("+10% ±0, faster", results[0].rows[1].second)
        assertTrue(results[0].note, "learn from wrong guesses" in results[0].note)
        assertEquals("Not tried, there is room for 2200 MB", results[1].rows[2].second)
        assertTrue(rig.asked.last().first.learnAhead)
        // Prose and copying in each round, on one load.
        assertEquals(2 * rig.loads, rig.asked.size)
        assertEquals(1 + 4 * 6 + 1 + 2 * 6, rig.loads)
    }

    @Test
    fun `without room for any cache size nothing is shown as measured`() {
        val rig = FakeRig(room = 358)
        val r = runs(rig, setOf("cache")).first.single()
        assertEquals(List(2) { "Not tried, there is room for 358 MB" }, r.rows.map { it.second })
        assertEquals("only the round that finds the room", 1, rig.loads)
    }

    @Test
    fun `a mistake in one test leaves the others alone`() {
        val rig = FakeRig(mistake = true)
        val r = runs(rig, setOf(TestRuns.TIMES, "ahead", TestRuns.QUESTIONS)).first
        assertEquals(3, r.size)
        assertTrue(r[1].note, "mistake in the app" in r[1].note)
        assertEquals("1 of 30", r[2].rows.first().second)
    }

    @Test
    fun `where the time goes, in a short chat and a long one`() {
        val rig = FakeRig()
        val r = runs(rig, setOf(TestRuns.TIMES)).first.single()
        val rows = r.rows.toMap()
        assertEquals("30 and 30 ms", rows["Waiting for storage"])
        assertEquals("10 and 40 ms", rows["Layers that look back"])
        assertEquals("115 and 145 ms", rows["One step of writing"])
        assertEquals("60% and 60%", rows["Fetched ahead and used"])
        assertEquals("10.0 tokens a second", rows["Without guessed words"])
        assertTrue(r.note, "did not change the reply" in r.note)
        assertEquals("0", rig.asked.first().third["TF_VK_DECODE_SUM"])
        assertEquals("0", rig.asked.last().third["TF_VK_MTP"])
        assertEquals(2, rig.loads)
    }

    @Test
    fun `all questions are asked, the long chat as one, and again when the person left`() {
        val rig = FakeRig(away = 1, warm = 1)
        val r = runs(rig, setOf(TestRuns.QUESTIONS)).first.single()
        assertEquals("1 of 30", r.rows.first().second)
        assertEquals(60, rig.asked.size)
        assertEquals(20_000L, rig.paused)
        val long = rig.asked.takeLast(4).map { it.second }
        assertEquals(listOf(1, 3, 5, 7), long.map { it.size })
        assertTrue(long.all { it.first().text.startsWith(longText.take(40)) })
        assertEquals(Question.Kind.entries.size + 1, r.rows.size)
    }

    @Test
    fun `the engine's own timing is read and shown`() {
        val log = EngineLog()
        log.add(
            "VK_ENGINE_READY layers=40 cache_slots=1 banks=2 cache_mb=2048 rss_mb=1 swap_mb=0 mtp=1 " +
                "pf=4 prefill_chunk=512 hmx_prefill=0 pf_hist=1"
        )
        assertEquals(4, log.loaded!!.readAhead)
        assertTrue(log.loaded!!.learnAhead)
        log.add(
            "VK_CHAT_PROFILE load_ms=7000 prefill_tokens=40 prefix_reused=0 prefill_ms=900 " +
                "prefill_tps=44.4 mtp=1"
        )
        // Its names as they stand in the engine's own code.
        log.add(
            "VK_CHAT_TIMES steps=100 from=40 to=200 total_us=9000000 words_us=100000 missing_us=3000000 " +
                "orders_us=400000 ahead_us=2000000 wait_us=3400000 delta_us=4000000 attention_us=1000000 " +
                "output_us=200000 draft_us=1500000 w_hits=900 w_misses=60 guesses=80 guesses_used=50"
        )
        log.add("VK_CHAT_DONE generated=161 decode_ms=16000 (10.00 tok/s) mtp_acc=60/100 hits=900 misses=100")
        val s = log.lastReply!!
        assertEquals(900L, s.readMs)
        assertEquals(16_000L, s.writeMs)
        val spent = s.spent!!
        assertEquals(5500.0, spent.chip, 0.01)
        assertEquals(500.0, spent.rest, 0.01)
        val rounds = ReplyTimes(searching = 4.0, waiting = 2.0).with(s).with(s.copy(loadMs = 0))
        val times = rounds.copy(total = 50.0, showing = 1.5)
        assertEquals(50 - 7 - 4 - 2 - 1.8 - 32, times.other, 0.001)
        val rows = statRows(s.copy(times = times)).toMap()
        assertEquals("50.0 s", rows["Whole reply took"])
        assertEquals("4.0 s", rows["Searching"])
        assertEquals("32.0 s", rows["Writing"])
        assertEquals("1.5 s more", rows["Showing the last lines"])
        assertEquals("105 ms", rows["One step of writing"])
        assertEquals("50 of 80 experts", rows["Fetched ahead and used"])
        // The next reply has no such line: nothing old may be shown for it.
        log.add("VK_CHAT_PROFILE load_ms=0 prefill_tokens=4 prefix_reused=0 prefill_ms=100 prefill_tps=40 mtp=1")
        log.add("VK_CHAT_DONE generated=2 decode_ms=100 (10.00 tok/s) mtp_acc=0/0 hits=900 misses=100 logits_sha=off")
        assertNull(log.lastReply!!.spent)
    }
}
