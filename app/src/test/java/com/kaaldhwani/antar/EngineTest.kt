package com.kaaldhwani.antar

import com.kaaldhwani.antar.engine.ChatKeeper
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.ChatStates
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.EngineApi
import com.kaaldhwani.antar.engine.EngineHost
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.HeatPacer
import com.kaaldhwani.antar.engine.KeptFile
import com.kaaldhwani.antar.engine.MemoryDecision
import com.kaaldhwani.antar.engine.MemoryGuard
import com.kaaldhwani.antar.engine.MemorySample
import com.kaaldhwani.antar.engine.Outcome
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Reading
import com.kaaldhwani.antar.engine.StateTrust
import com.kaaldhwani.antar.engine.TextSink
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.ModelProfile
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.Source
import com.kaaldhwani.antar.models.qwen4
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    private fun s26(available: Int, npu: Boolean = false, low: Int = 300) =
        DeviceFacts("SM-S948B", "SM8850", 11_200, available, low, npu)

    private fun plan(facts: DeviceFacts, slimmed: Boolean) = Profiles.build(qwen4, facts, qwen4.tuning, slimmed)

    @Test
    fun `s26 ultra profile leaves headroom and stops at the cap`() {
        assertEquals("Galaxy S26 Ultra", plan(s26(6000), false).phone)
        assertEquals(3072, plan(s26(6000), false).cacheMb)
        // 4500 - 2200 = 2300, in steps of 128.
        assertEquals(2176, plan(s26(4500), false).cacheMb)
        // Android's own low-memory line is high: hold back more.
        assertEquals(1792, plan(s26(4500, low = 1000), false).cacheMb)
        val tight = plan(s26(2300), false)
        assertEquals(512, tight.cacheMb)
    }

    @Test
    fun `the npu is used only with its library on a chip that has it`() {
        assertNull(plan(s26(6000), false).env["TF_VK_HMX_PREFILL"])
        val wanted = qwen4.tuning.copy(npu = true)
        fun npu(f: DeviceFacts) = Profiles.build(qwen4, f, wanted, false)
        assertNull("off unless chosen", plan(s26(6000, npu = true), false).env["TF_VK_HMX_PREFILL"])
        assertNull(npu(s26(6000)).env["TF_VK_HMX_PREFILL"])
        val on = npu(s26(6000, npu = true))
        assertEquals("1", on.env["TF_VK_HMX_PREFILL"])
        assertEquals("1024", on.env["TF_VK_PREFILL_CHUNK"])
        assertEquals(2816, on.cacheMb)
        assertNull(
            npu(s26(6000, npu = true).copy(soc = "s5e9965")).env["TF_VK_HMX_PREFILL"]
        )
    }

    @Test
    fun `a slimmed model forbids rebuilding the packed experts`() {
        assertEquals("1", plan(s26(6000), true).env["TF_VK_Q2_PACK_REQUIRED"])
        assertFalse("TF_VK_Q2_PACK_REQUIRED" in plan(s26(6000), false).env)
    }

    @Test
    fun `another model brings its own needs and settings`() = runBlocking {
        val from = Source("small", "Small", "http://x/", emptyList())
        val small = ModelProfile(from, fixedMb = 1500) { mapOf("SMALL" to "1") }
        val p = Profiles.build(small, s26(6000, npu = true), small.tuning, false)
        assertEquals(0, p.cacheMb)
        assertEquals(mapOf("SMALL" to "1"), p.env)
        assertEquals(MemoryDecision.Keep, MemoryGuard.decide(MemorySample(200, 900, 5000, true), 0, 0))

        // Changing models: nothing of the first model's settings may stay behind.
        val api = FakeApi(0, listOf("ok".toByteArray()))
        val host = EngineHost(api, EngineLog(), { 0 }, {})
        host.generate("/a", plan(s26(6000), true), emptyList()) {}
        host.generate("/b", p, emptyList()) {}
        assertEquals(mapOf("SMALL" to "1"), api.env.filterValues { it != null })
    }

    @Test
    fun `log lines become numbers and hits count per reply`() {
        val log = EngineLog()
        log.add(
            "VK_ENGINE_READY layers=40 cache_slots=3100 banks=2 cache_mb=3072 rss_mb=5100 swap_mb=12 max_ctx=4096 mtp=1 hmx_prefill=0"
        )
        log.add("[vk_q2_pack] active: /x/experts_q2.bin (41 layers, rec=987136B, odirect=true)")
        log.add("VK_CHAT_PROFILE load_ms=9000 prefill_tokens=30 prefix_reused=0 prefill_ms=700 prefill_tps=42.80 mtp=1")
        log.add(
            "VK_CHAT_DONE generated=100 decode_ms=11000 (9.00 tok/s) mtp_acc=40/60 hits=900 misses=100 logits_sha=off"
        )
        assertEquals(5100, log.loaded!!.residentMb)
        assertEquals(true, log.directReads)
        with(log.lastReply!!) {
            assertEquals(9.0, tokensPerSecond, 0.0)
            assertEquals(42.8, promptPerSecond, 0.0)
            assertEquals(90, cacheHitPercent)
            assertEquals(66, draftPercent)
        }
        log.add("VK_CHAT_DONE generated=10 decode_ms=1000 (9.00 tok/s) mtp_acc=0/0 hits=950 misses=150 logits_sha=off")
        assertEquals(50, log.lastReply!!.cacheHitPercent)
        assertEquals(2, log.replies)
    }

    @Test
    fun `memory pressure shrinks the cache in steps and never below the floor`() {
        assertEquals(MemoryDecision.Keep, MemoryGuard.decide(MemorySample(1500, 50, 5000, false), 3072, 512))
        assertEquals(
            2560,
            (MemoryGuard.decide(MemorySample(1500, 900, 5000, false), 3072, 512) as MemoryDecision.Shrink).capMb
        )
        assertEquals(
            512,
            (MemoryGuard.decide(MemorySample(200, 0, 5000, true), 768, 512) as MemoryDecision.Shrink).capMb
        )
        assertEquals(MemoryDecision.Keep, MemoryGuard.decide(MemorySample(200, 0, 5000, true), 512, 512))
        assertFalse(MemoryGuard.shouldRelease(visible = true, low = false, idleMs = 9_000_000))
        assertFalse(MemoryGuard.shouldRelease(visible = false, low = false, idleMs = 60_000))
        assertTrue(MemoryGuard.shouldRelease(visible = false, low = false, idleMs = 130_000))
        assertTrue(MemoryGuard.shouldRelease(visible = true, low = true, idleMs = 0))
    }

    @Test
    fun `memory to spare makes the cache larger, but only well clear of the limit`() {
        fun spare(free: Int, swapped: Int = 0, low: Boolean = false, line: Int = 300) =
            MemoryGuard.hasSpare(MemorySample(free, swapped, 5000, low), line)
        assertTrue(spare(1400))
        assertTrue("what the phone shows on a quiet day", spare(1700, swapped = 138))
        assertFalse(spare(1300))
        assertFalse("some of it is swapped out already", spare(2500, swapped = 250))
        assertFalse(spare(2500, low = true))
        assertFalse("Android's own line is high", spare(1500, line = 900))
        // What it earned goes on top of the plan, but not past the cap that was chosen.
        fun cache(free: Int, extra: Int) =
            Profiles.build(qwen4, s26(free), qwen4.tuning, false, extraMb = extra).cacheMb
        assertEquals(listOf(2176, 2432), listOf(cache(4500, 0), cache(4500, 256)))
        assertEquals(listOf(3072, 3072), listOf(cache(6000, 0), cache(6000, 256)))
        assertEquals(512, cache(2000, 256))
    }

    @Test
    fun `reading in groups reaches the engine`() {
        val t = qwen4.tuning.copy(promptChunk = 256, grouped = true)
        val env = Profiles.build(qwen4, s26(6000), t, false).env
        assertEquals("1", env["TF_VK_PREFILL_GPU_MB"])
        assertEquals("1", env["TF_VK_PREFILL_MB"])
        assertEquals("256", env["TF_VK_PREFILL_CHUNK"])
        // Without parts there are no groups either.
        val whole = Profiles.build(qwen4, s26(6000), t.copy(promptChunk = 0), false).env
        assertFalse("TF_VK_PREFILL_MB" in whole || "TF_VK_PREFILL_GPU_MB" in whole)
    }

    @Test
    fun `the log says who read the prompt and why the NPU did not`() {
        val ready = "VK_ENGINE_READY cache_mb=2048 mtp=1 prefill_chunk=1024 hmx_prefill="
        val done = "VK_CHAT_DONE generated=10 decode_ms=1000 (9.00 tok/s) mtp_acc=0/0 hits=1 misses=1"
        val log = EngineLog()
        log.add("VK_HMX: remote_handle_open(name) failed rc=0x80000406")
        log.add("VK_PREFILL_GPU_MB on=1: max_tok=1024 (grouped prompt reading on the GPU)")
        log.add(ready + "0")
        log.add(done)
        assertTrue("0x80000406" in log.npuProblem!!)
        assertEquals(false to true, log.lastReply!!.npu to log.lastReply!!.grouped)
        log.add("VK_HMX: the sums are wrong round=0 error=5.2636 worst=63,132 got=46.5 want=-2.8 ms=0.40")
        assertTrue("sums are wrong" in log.npuProblem!!)
        log.add("VK_HMX_CHECK_OK round=0 error=0.0017 worst=1,2 got=1.0 want=1.0 ms=0.40")
        log.add("VK_HMX_READY lock_api=1 (Hexagon v81 CDSP Q4->FP16 HMX active)")
        log.add(ready + "1")
        log.add(done)
        assertNull(log.npuProblem)
        assertEquals(true to false, log.lastReply!!.npu to log.lastReply!!.grouped)
        log.add("VK_HMX_FALLBACK_GPU chunk_toks=1024 rc=-1 (running prompt on GPU)")
        log.add(done)
        assertFalse(log.lastReply!!.npu)
    }

    @Test
    fun `uploaded profiles and an add-on reach the engine`() {
        val phone = PhoneProfile("P", keepFreeMb = 1500, pauseWarmMs = 0, awaySeconds = 30)
        val custom = ModelSettings("Q", Tuning(8, 1, 256, 4000), 1000, 512, mapOf("TF_VK_PF_MAX" to "4"))
        val p = Profiles.build(qwen4, s26(6000, npu = true), custom.tuning, false, phone, custom, "/m.safetensors")
        assertEquals(3456, p.cacheMb) // 6000 - 1000 - 1500, in steps of 128
        assertEquals("4", p.env["TF_VK_PF_MAX"])
        assertEquals("256", p.env["TF_VK_PREFILL_CHUNK"])
        assertEquals("/m.safetensors", p.env["TF_VK_OVERLAY"])
        assertNull("only when it is chosen", p.env["TF_VK_HMX_PREFILL"])
        val both = Profiles.build(
            qwen4,
            s26(6000, npu = true),
            custom.tuning.copy(npu = true),
            false,
            phone,
            custom,
            "/m.safetensors"
        )
        assertEquals("the NPU and an add-on go together", "1", both.env["TF_VK_HMX_PREFILL"])
        assertEquals("/m.safetensors", both.env["TF_VK_OVERLAY"])
        assertFalse("TF_VK_OVERLAY" in plan(s26(6000), false).env)
        assertEquals(0, HeatPacer.pauseMs(2, phone))
        assertEquals(30, HeatPacer.pauseMs(2))
        assertTrue(MemoryGuard.shouldRelease(visible = false, low = false, idleMs = 31_000, phone))
    }

    private class FakeApi(val rc: Int, val chunks: List<ByteArray>) : EngineApi {
        val env = mutableMapOf<String, String?>()
        var stops = 0
        var json = ""
        val chosen = mutableListOf<String>()
        var opens = true
        var stands = false

        override fun choose(file: String): Boolean {
            chosen += file
            return opens
        }

        override fun standStill(on: Boolean) {
            stands = on
        }

        override fun standing() = stands

        override fun setEnv(name: String, value: String?) {
            env[name] = value
        }

        override fun generate(modelDir: String, messagesJson: ByteArray, sink: TextSink): Int {
            json = messagesJson.decodeToString()
            chunks.forEach { if (stops == 0) sink.onText(it) }
            return rc
        }

        override fun stop() {
            stops++
        }

        var answersAsked = 0

        override fun answerNow() {
            answersAsked++
        }

        var unloads = 0

        override fun unload() {
            unloads++
        }

        val saved = mutableListOf<Pair<String, Boolean>>()
        var checked = 0

        override fun save(path: String, check: Boolean): Int {
            saved += File(path).name to check
            File(path).writeText("x")
            return if (check) checked else 0
        }

        override fun prepare(modelDir: String, state: String) = 0
    }

    @Test
    fun `a chat's file is used only after the check, and written when another chat comes`() = runBlocking {
        val dir = createTempDirectory().toFile()
        var note: String? = null
        val trust = StateTrust({ note }, { note = it })
        val states = ChatStates(dir)
        val keeper = ChatKeeper(states, trust, { "v1" }, { Long.MAX_VALUE }) { _, _ -> }
        val api = FakeApi(0, listOf("ok".toByteArray()))
        val host = EngineHost(api, EngineLog(), sleep = {}, keeper = keeper)
        suspend fun ask(chat: String?) = host.generate(
            "/m",
            plan(s26(6000), false),
            listOf(ChatMessage(true, "q", before = listOf("tools", "day"))),
            chat
        ) {}
        ask("a")
        ask("b")
        assertEquals(emptyList<Any>(), api.saved)
        assertNull(api.env["TF_VK_STATE_FILES"])
        host.check()
        assertEquals(listOf("chat-b.bin" to true), api.saved)
        assertFalse(keeper.needsCheck)
        ask("a")
        assertEquals("chat-b.bin" to false, api.saved.last())
        assertEquals(states.base("tools").path, api.env["TF_VK_STATE_BASE"])
        ask("b")
        assertEquals(states.chat("b").path, api.env["TF_VK_STATE_FILES"])
        host.keep()
        val n = api.saved.size
        host.keep()
        assertEquals("nothing new to write", n, api.saved.size)
        // Notes asked for in a chat don't belong to it: its file stays, and is there for the next question.
        assertTrue(host.keep())
        host.generate("/m", plan(s26(6000), false), listOf(ChatMessage(true, "notes")), "b", aside = true) {}
        // Nor may a late check write them there.
        host.check()
        assertTrue(host.keep())
        assertEquals(n, api.saved.size)
        assertEquals(states.chat("b").path, api.env["TF_VK_STATE_FILES"])
        ask(null)
        assertNull("a test question leaves the files alone", api.env["TF_VK_STATE_FILES"])
        assertNull(api.env["TF_VK_STATE_BASE"])
        host.unload()
        assertEquals(n, api.saved.size)
    }

    @Test
    fun `changing the engine writes the chat down and lets go of the model first`() = runBlocking {
        val trust = StateTrust({ null }, {})
        val states = ChatStates(createTempDirectory().toFile())
        val api = FakeApi(0, listOf("ok".toByteArray()))
        val keeper = ChatKeeper(states, trust, { "v1" }, { Long.MAX_VALUE }) { _, _ -> }
        val host = EngineHost(api, EngineLog(), sleep = {}, keeper = keeper)
        suspend fun ask(engine: Engine) = host.generate(
            "/m",
            plan(s26(6000), false).copy(engine = engine),
            listOf(ChatMessage(true, "q")),
            "a"
        ) {}
        ask(Engine.E2)
        ask(Engine.E2)
        assertEquals(listOf(Engine.E2.file) to 1, api.chosen to api.unloads)
        assertTrue(ask(Engine.E3) is Outcome.Done)
        assertEquals(listOf(Engine.E2.file, Engine.E3.file) to 2, api.chosen to api.unloads)
        // A phone that can't open an engine says so, and goes on with the other one.
        api.opens = false
        assertTrue(ask(Engine.E2) is Outcome.Failed)
        assertTrue(ask(Engine.E3) is Outcome.Done)
        assertEquals(Engine.entries.size, Engine.entries.map { it.file }.toSet().size)
    }

    @Test
    fun `files that failed the check, or took the app down twice, are never used`() {
        var note: String? = null
        val trust = StateTrust({ note }, { note = it })
        trust.trying("v1")
        assertFalse(trust.refused("v1"))
        trust.trying("v1")
        assertTrue(trust.refused("v1"))
        assertFalse("a new version tries again", trust.refused("v2"))
        trust.result("v2", false)
        assertTrue(trust.refused("v2") && !trust.proven("v2"))
        trust.result("v2", true)
        assertTrue(trust.proven("v2") && !trust.proven("v1"))
    }

    @Test
    fun `only the newest chat files stay`() {
        val dir = createTempDirectory().toFile()
        val states = ChatStates(dir)
        repeat(10) { states.chat("$it").apply { writeText("x") }.setLastModified(1000L * (it + 1)) }
        File(dir, "chat-1.bin.tmp").writeText("half")
        states.tidy()
        assertEquals((2..9).map { "chat-$it.bin" }, dir.list()!!.sorted())
    }

    @Test
    fun `between the engine's reports the reading moves on at the measured speed`() {
        var time = 0L
        val log = EngineLog(now = { time })
        log.add("VK_ENGINE_READY cache_mb=2048 prefill_chunk=256")
        log.add("VK_CHAT_READING done=500 total=1500 from=file")
        assertEquals("file", log.reading!!.from)
        time = 5000
        assertEquals("at the usual speed at first", 550, log.reading!!.estimate(time, 10.0))
        time = 10_000
        log.add("VK_CHAT_READING done=756 total=1500 from=file")
        assertEquals(25.6, log.reading!!.perSecond!!, 0.01)
        time = 12_000
        assertEquals(807, log.reading!!.estimate(time, 10.0))
        time = 90_000
        assertEquals("never past the part it is on", 999, log.reading!!.estimate(time, 10.0))
        log.add("VK_STATE_SAVED tokens=1500 mb=93 ms=410 check=off check_ms=0")
        assertEquals(KeptFile(1500, 93, 410), log.kept)
        log.add("VK_QUEUE priority=low")
        assertTrue(log.screenFirst!!)
    }

    @Test
    fun `without reports on the way the bar still moves, and stops short of done`() {
        val reading = Reading(done = 500, total = 1500, skipped = 500)
        assertEquals(900, reading.estimate(40_000, 10.0))
        assertEquals(1450, reading.estimate(900_000, 10.0))
    }

    @Test
    fun `two reports close together give no speed`() {
        var time = 0L
        val log = EngineLog(now = { time })
        log.add("VK_CHAT_READING done=555 total=1364 from=file")
        time = 28
        log.add("VK_CHAT_READING done=811 total=1364 from=file")
        assertNull(log.reading!!.perSecond)
    }

    @Test
    fun `reading is counted from where it started`() {
        val log = EngineLog()
        log.add("VK_CHAT_READING done=500 total=1500 from=memory")
        assertEquals(0, log.reading!!.percent)
        log.add("VK_CHAT_READING done=1000 total=1500 from=memory")
        assertEquals(50, log.reading!!.percent)
        log.add("VK_CHAT_READING done=0 total=1500 from=nothing")
        assertEquals(0, log.reading!!.percent)
    }

    private fun ask(
        api: FakeApi,
        heat: Int = 0,
        slept: MutableList<Long> = mutableListOf()
    ): Pair<Outcome, List<String>> {
        val seen = mutableListOf<String>()
        val host = EngineHost(api, EngineLog(), { heat }, { slept += it })
        val messages = listOf(ChatMessage(true, "say \"hi\"\n\\ नमस्ते"))
        val o = runBlocking { host.generate("/m", plan(s26(6000), false), messages, onText = seen::add) }
        return o to seen
    }

    @Test
    fun `half-written letters are held back and the text comes through`() {
        val whole = "नमस्ते 🙏".toByteArray()
        val api = FakeApi(0, listOf(whole.copyOf(4), whole))
        val (o, seen) = ask(api)
        assertEquals(listOf("न", "नमस्ते 🙏"), seen)
        assertEquals("नमस्ते 🙏", (o as Outcome.Done).text)
        assertEquals("""[{"role":"user","content":"say \"hi\"\u000a\\ नमस्ते"}]""", api.json)
        assertEquals("3072", api.env["TF_VK_CACHE_MB"])
    }

    @Test
    fun `error names are not shown as replies`() {
        val (o, seen) = ask(FakeApi(1, listOf("PromptTooLong".toByteArray())))
        assertEquals(Outcome.TooLong, o)
        assertTrue(seen.isEmpty())
        assertTrue(
            (
                ask(
                    FakeApi(1, listOf("NonfiniteLogit".toByteArray()))
                ).first as Outcome.Failed
                ).reason.contains("Nonfinite")
        )
        assertTrue(ask(FakeApi(-2, emptyList())).first is Outcome.Failed)
        // A real one-word reply still arrives.
        assertEquals("JavaScript", (ask(FakeApi(0, listOf("JavaScript".toByteArray()))).first as Outcome.Done).text)
    }

    @Test
    fun `heat slows the writing and then stops it`() {
        val slept = mutableListOf<Long>()
        ask(FakeApi(0, listOf("a".toByteArray(), "ab".toByteArray())), heat = 3, slept = slept)
        assertEquals(2, slept.count { it == HeatPacer.pauseMs(3) })
        val api = FakeApi(0, listOf("a".toByteArray(), "ab".toByteArray()))
        assertTrue(ask(api, heat = 4).first is Outcome.Failed)
        assertEquals(1, api.stops)
    }
}
