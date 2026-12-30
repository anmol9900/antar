package com.kaaldhwani.antar

import com.kaaldhwani.antar.bench.Answer
import com.kaaldhwani.antar.bench.CacheReplay
import com.kaaldhwani.antar.bench.Climate
import com.kaaldhwani.antar.bench.TestResult
import com.kaaldhwani.antar.bench.TestRig
import com.kaaldhwani.antar.bench.TestRuns
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.HeatPacer
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.qwen4
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.zip.InflaterInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The ten-minute test, the early rest and the recording of which experts are used. */
class LongRunTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** A phone that warms up: each reply takes half a minute, and from the sixth minute on it is slower. */
    private inner class WarmingRig(val trace: File? = null) : TestRig {
        var now = 0L
        var eased = false
        val easedAsks = mutableListOf<Boolean>()
        val limits = mutableSetOf<String?>()

        private fun minute() = (now / 60_000).toInt()

        override suspend fun <T : Any> fresh(work: suspend () -> T?): T? = work()

        override suspend fun ask(tuning: Tuning, messages: List<ChatMessage>, more: Map<String, String>): Answer {
            easedAsks += eased
            limits += more["TF_VK_CHAT_MAX_TOKENS"]
            more["TF_VK_EXPERT_TRACE"]?.let { path ->
                // Eight experts in each of 40 layers, mostly the same ones.
                val keys = (0 until 40).flatMap { layer -> (0 until 8).map { layer * 256 + (it + messages.size) % 16 } }
                File(path).appendBytes(ByteArray(keys.size * 2) { i -> (keys[i / 2] shr (i % 2 * 8)).toByte() })
            }
            val speed = if (minute() >= 5) 6.0 else 9.0
            now += 30_000
            return Answer("the same", ReplyStats(tokens = 180, tokensPerSecond = speed))
        }

        override fun notInUse(tuning: Tuning): String? = null

        override fun obstacle(tuning: Tuning, now: Tuning, stats: ReplyStats): String? = null

        override fun heat() = 0

        override fun climate() = Climate(
            heat = if (minute() >= 5) 2 else 0,
            headroom = 0.5f + minute() * 0.05f,
            batteryPercent = 80 - minute(),
            batteryC = 30.0 + minute(),
            gpuMhz = 900,
            cpuMhz = 3500
        )

        override fun easeEarly(on: Boolean) {
            eased = on
        }

        override fun traceFile() = trace

        override fun cacheSlots() = 160 to 1024

        override suspend fun pause(ms: Long) = Unit
    }

    private fun run(rig: WarmingRig, id: String): Pair<TestResult, List<String>> {
        val written = mutableListOf<String>()
        val bar = mutableListOf<Float>()
        val runs =
            TestRuns(qwen4, qwen4.tests, { "long ".repeat(1500) }, rig, { what, _ -> written += what }, { _, f, _ ->
                bar += f
            }, clock = { rig.now })
        assertTrue(runs.choices.any { it.id == id })
        var result: TestResult? = null
        runBlocking { runs.run(setOf(id), qwen4.tuning) { r, kept -> result = r.also { assertEquals(null, kept) } } }
        assertEquals("never backwards", bar.sorted(), bar)
        return result!! to written
    }

    @Test
    fun `ten minutes of writing compare the first minute with the last`() {
        val rig = WarmingRig()
        val (r, written) = run(rig, TestRuns.STAMINA)
        val rows = r.rows.toMap()
        assertEquals("9.0 tokens a second", rows["First minute"])
        assertEquals("6.0, 33% slower", rows["Last minute"])
        assertEquals("6.0, in minute 6", rows["Slowest reply"])
        assertEquals("level 0 at the start, 2 at the end; level 2 from minute 6", rows["Heat"])
        assertEquals("from 80% to 70%, 40.0 °C at the end", rows["Battery"])
        assertEquals("graphics 900 MHz, fastest core 3500 MHz", rows["Chip clocks at the end"])
        assertEquals("20, the same text every time", rows["Replies"])
        assertTrue(rows.getValue("Heat forecast").startsWith("0.50 at the start, 1.00 at the end"))
        assertEquals(20, written.count { it == "minute" })
        assertEquals(setOf<String?>("192"), rig.limits)
        // It ran as the phone's profile says, and left it so.
        assertTrue(rig.easedAsks.none { it })
        assertFalse(rig.eased)
    }

    @Test
    fun `the second ten minutes rest early, and only they`() {
        val rig = WarmingRig()
        val (r, _) = run(rig, TestRuns.STAMINA_EASED)
        assertEquals("Ten minutes, resting early", r.title)
        assertTrue(rig.easedAsks.all { it })
        assertFalse(rig.eased)
        assertTrue("rested" in r.note)

        val profile = PhoneProfile(easeEarly = true)
        assertEquals(0, HeatPacer.pauseMs(0, profile) { 0.8f })
        assertEquals(15, HeatPacer.pauseMs(0, profile) { 0.95f })
        assertEquals(15, HeatPacer.pauseMs(1, profile) { 1.2f })
        // Once the phone is warm the usual rest counts, and without the wish nothing is asked.
        assertEquals(30, HeatPacer.pauseMs(2, profile) { 1.2f })
        assertEquals(0, HeatPacer.pauseMs(0, PhoneProfile()) { error("not to be asked") })
    }

    @Test
    fun `which experts are used is recorded, replayed for other cache sizes and packed into the report`() {
        val file = File(folder.root, "expert-trace.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val (r, _) = run(WarmingRig(file), TestRuns.RECORD)
        val rows = r.rows.toMap()
        // Three replies of 320 uses; what was in the file before is gone.
        assertEquals("960 uses of 320 different experts", rows["Recorded"])
        assertEquals(960 * 2L, file.length())
        assertTrue(rows.keys.containsAll(listOf("Cache of 1,024 MB (now)", "Cache of 2,048 MB", "Cache of 3,072 MB")))
        // 160 experts fit in 1,024 MB: too few for the 320 that come round each time. In 3,072 MB all fit.
        assertEquals("about 0% at hand", rows["Cache of 1,024 MB (now)"])
        assertEquals("about 67% at hand", rows["Cache of 3,072 MB"])
        // A phone without the recording is not offered the test.
        val plain = TestRuns(qwen4, qwen4.tests, { "" }, WarmingRig(), { _, _ -> }, { _, _, _ -> })
        assertTrue(plain.choices.none { it.id == TestRuns.RECORD })

        val keys = intArrayOf(1, 2, 1, 2, 3, 1, 2, 3)
        assertEquals(0.0, CacheReplay.found(keys, 1), 0.0)
        assertEquals(2.0 / 8, CacheReplay.found(keys, 2), 1e-9)
        assertEquals(5.0 / 8, CacheReplay.found(keys, 3), 1e-9)
        assertEquals(listOf(513, 65535), CacheReplay.keys(byteArrayOf(1, 2, -1, -1, 9)).toList())

        val bytes = file.readBytes()
        val report = Report("", emptyList(), emptyList(), "log", recording = bytes).text()
        val packed = report.substringAfter("== Expert recording ==\n").substringAfter("\n").trim()
        assertTrue(report.contains("${bytes.size} bytes: layer * 256 + expert"))
        val back = InflaterInputStream(ByteArrayInputStream(Base64.getMimeDecoder().decode(packed))).readBytes()
        assertTrue(bytes.contentEquals(back))
        assertFalse("Expert recording" in Report("", emptyList(), emptyList(), "log").text())
    }
}
