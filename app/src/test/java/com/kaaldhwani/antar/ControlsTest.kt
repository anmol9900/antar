package com.kaaldhwani.antar

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.controls.Control
import com.kaaldhwani.antar.controls.ControlRow
import com.kaaldhwani.antar.controls.ControlValues
import com.kaaldhwani.antar.controls.Controls
import com.kaaldhwani.antar.controls.Means
import com.kaaldhwani.antar.controls.Owner
import com.kaaldhwani.antar.controls.Section
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.EngineProfile
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.Models
import com.kaaldhwani.antar.models.ProfileFile
import com.kaaldhwani.antar.models.miniCpm15
import com.kaaldhwani.antar.models.miniCpm2
import com.kaaldhwani.antar.models.qwen4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class ControlsTest {
    private val qwen = Controls(qwen4)
    private val able = Means(npu = true)
    private val base = ControlValues(qwen4.tuning, engine = Engine.E3)
    private val draws = listOf("TF_VK_TEMPERATURE", "TF_VK_TOP_P", "TF_VK_TOP_K", "TF_VK_PRESENCE")

    private fun rows(own: Map<String, String> = emptyMap(), from: ControlValues = base, means: Means = able) =
        qwen.rows(from, own, means) {
            when (it.owner) {
                Owner.MODEL -> "Qwen profile"
                Owner.PHONE -> "Phone profile"
                Owner.APP -> "Antar"
            }
        }

    private fun List<ControlRow>.row(id: String) = first { it.id == id }

    /** The engine's settings for a chat, as the app makes them. */
    private fun plan(own: Map<String, String>, from: ControlValues = base, means: Means = able): EngineProfile {
        val v = qwen.apply(from, own, means)
        val facts = DeviceFacts("SM-S948B", "SM8850", 11_214, 5000, 300, npuLibrary = means.npu)
        return Profiles.build(
            qwen4,
            facts,
            v.tuning,
            means.slimmed,
            v.phone,
            engine = v.engine,
            changes = v.changes,
            takesMb = v.extraMb
        )
    }

    @Test
    fun `every option can be chosen, shows as chosen, and says that the person chose it`() {
        for (c in qwen.all) {
            for (o in c.options) {
                val row = rows(mapOf(c.id to o.id)).row(c.id)
                assertEquals("${c.id} ${o.id}", listOf(o.id), row.options.filter { it.chosen }.map { it.id })
                assertEquals("${c.id} ${o.id}", o.label, row.value)
                assertEquals(Controls.YOU, row.by)
                assertTrue(row.yours)
                // What is written is what is read back: the engine gets the option and not something near it.
                assertEquals("${c.id} ${o.id}", o.id, c.read(c.set(base, o.id)))
            }
        }
    }

    @Test
    fun `a choice changes its own control and no other`() {
        val usual = rows().associate { it.id to it.value }
        // These are made of others, or rule others out.
        val wide = setOf("engine", "body", "experts", "style", "reading")
        for (c in qwen.all.filter { it.id !in wide }) {
            for (o in c.options) {
                val changed = rows(mapOf(c.id to o.id)).filter { it.value != usual[it.id] }.map { it.id } - c.id
                assertEquals("${c.id} ${o.id}", emptyList<String>(), changed)
            }
        }
    }

    @Test
    fun `without a choice every control names the profile it comes from, and that profile's value`() {
        val rows =
            rows(from = base.copy(tuning = qwen4.tuning.copy(cacheMb = 2048), phone = PhoneProfile(keepFreeMb = 1234)))
        assertTrue(rows.none { it.yours })
        assertEquals("2,048 MB" to "Qwen profile", rows.row("cache").run { value to by })
        assertEquals("1,000 MB" to "Phone profile", rows().row("keep_free").run { value to by })
        assertEquals("Off" to "Antar", rows.row("internet").run { value to by })
        // A value between the ones on offer is shown too, or there would be no way back to it.
        val free = rows.row("keep_free")
        assertEquals("1,234 MB", free.value)
        assertEquals(listOf("1,234 MB", "Phone profile"), free.options.first().run { listOf(label, of) })
        val mine = rows(
            mapOf("keep_free" to "2000"),
            base.copy(phone = PhoneProfile(keepFreeMb = 1234))
        ).row("keep_free")
        assertEquals("2,000 MB" to "Phone profile: 1,234 MB", mine.value to mine.instead)
        assertEquals("1,234 MB", mine.options.first { it.of != null }.label)
    }

    @Test
    fun `the plan for the cache is put in words until a size was measured or chosen`() {
        assertEquals("Planned from free memory, at most 3,072 MB", rows().row("cache").value)
        val p = plan(mapOf("cache" to "2304"))
        assertEquals(2304, p.cacheMb)
        assertEquals(1024, plan(mapOf("cache" to "1024")).cacheMb)
        // More than fits is not taken: 3,600 MB are free, 1,200 go to the model and 1,000 stay free.
        val tight = DeviceFacts("SM-S948B", "SM8850", 11_214, 3600, 300, npuLibrary = false)
        val v = qwen.apply(base, mapOf("cache" to "3584"), able)
        assertTrue(Profiles.build(qwen4, tight, v.tuning, false, v.phone).cacheMb <= 1400 + 1024)
    }

    @Test
    fun `finer experts get the room they need even while the phone is low on memory`() {
        fun cache(experts: String): Int {
            val low = DeviceFacts("SM-S948B", "SM8850", 11_214, 1500, 300, npuLibrary = false)
            val v = qwen.apply(base, mapOf("experts" to experts), able)
            return Profiles.build(qwen4, low, v.tuning, false, v.phone, engine = v.engine, changes = v.changes).cacheMb
        }
        assertEquals(listOf(Profiles.FINE_CACHE_MB, Profiles.FINE_CACHE_MB), listOf(cache("3"), cache("4")))
        assertEquals(qwen4.minCacheMb, cache("2"))
    }

    @Test
    fun `the engine gets the settings that stand for a choice`() {
        fun env(vararg own: Pair<String, String>) = plan(mapOf(*own)).env
        assertEquals("plain", env("body" to "plain")["TF_VK_BODY"])
        fun switches(vararg own: Pair<String, String>) = Switch.of(env(*own).getValue("TF_VK_SWITCHES").toInt(16))
        assertEquals(emptyList<Switch>(), switches())
        assertEquals(listOf(Switch.SPIN, Switch.BIG_CORES), switches("spin" to Controls.ON, "cores" to Controls.ON))
        assertEquals(listOf(Switch.FOUR_AHEAD, Switch.LEARNS), switches("ahead" to "4", "learns" to Controls.ON))
        // Tied to its cores while it loads, the engine would keep its storage readers there as well.
        assertTrue(listOf("TF_VK_SPIN", "TF_VK_PIN").none { it in env("spin" to Controls.ON, "cores" to Controls.ON) })
        assertEquals("2", env("light" to Controls.ON)["TF_VK_HEAD1B"])
        assertNull(env()["TF_VK_HEAD1B"])
        assertEquals("0", env("screen" to Controls.OFF)["TF_VK_QUEUE_LOW"])
        assertEquals("0", env("look_back" to Controls.OFF)["TF_VK_LOOKBACK"])
        assertEquals("0", env("guesses" to "0")["TF_VK_MTP"])
        assertEquals("3" to "1", env("guesses" to "auto").run { get("TF_VK_MTP_DEPTH") to get("TF_VK_MTP_ADAPT") })
        assertEquals("8" to "8", env("ahead" to "8").run { get("TF_VK_PF_MAX") to get("TF_VK_PF_PAIR") })
        assertNull(env("ahead" to "2")["TF_VK_PF_PAIR"])
        assertEquals("256", env("reply" to "256")["TF_VK_CHAT_MAX_TOKENS"])
        assertEquals("8192", env(Controls.CONTEXT to "8192")["TF_VK_MAX_CTX"])
        assertEquals("1", env("reading" to "npu")["TF_VK_HMX_PREFILL"])
        assertNull(env("reading" to "plain")["TF_VK_PREFILL_GPU_MB"])
        assertEquals("0", env("reading" to "plain")["TF_VK_PREFILL_CHUNK"])
    }

    @Test
    fun `finer weights leave out what is only made for the usual ones, and the packed experts stay untouched`() {
        val grouped = listOf("TF_VK_PREFILL_MB", "TF_VK_PREFILL_GPU_MB", "TF_VK_PREFILL_MOE_MB", "TF_VK_HMX_PREFILL")
        val body = plan(mapOf("body" to "8", "reading" to "npu"))
        assertEquals("0" to "0", body.env["TF_VK_Q4"] to body.env["TF_VK_Q4_LM"])
        assertTrue(grouped.none { it in body.env })
        // The cache gives up what the body takes.
        assertTrue(plan(emptyMap()).cacheMb - body.cacheMb >= 1024)
        for (bits in listOf("3", "4")) {
            val fine = plan(mapOf("experts" to bits)).env
            assertEquals(bits, fine["TF_VK_EXP_BITS"])
            // Only Engine 3.0 packs them at 3 bits. The others would look for the 2-bit file, or write it anew.
            assertEquals(null to if (bits == "3") "1" else "0", fine["TF_VK_EXP_Q2"] to fine["TF_VK_Q2_PACK"])
            assertTrue(grouped.none { it in fine })
        }
        val before = plan(mapOf("experts" to "3"), base.copy(engine = Engine.E2)).env
        assertEquals("3" to "0", before["TF_VK_EXP_BITS"] to before["TF_VK_Q2_PACK"])
        // The layer for guessed words is packed too, as in the file at 2 bits.
        assertEquals(4096L + 41 * 256 * 1_380_352L, qwen4.finer!!.bytes)
        // The packed file needs the originals and room, but only until it is there.
        fun careful(means: Means) = plan(mapOf("experts" to "3"), means = means).env["TF_VK_EXP_BITS"]
        assertNull(careful(Means(room = false)))
        assertNull(careful(Means(slimmed = true)))
        assertEquals("3", careful(Means(slimmed = true, room = false, finer = true)))
        val both = rows(mapOf("body" to "8", "experts" to "4", "reading" to "npu"))
        assertTrue(both.row("reading").why != null)
        assertTrue(!both.row("reading").yours)
    }

    @Test
    fun `on the S26 Ultra a chat gets what the full test found, and other phones what is known to be safe`() {
        val s26 = plan(emptyMap(), base.copy(tuning = qwen4.tuningOn("SM-S948B"))).env
        val on = Switch.of(s26.getValue("TF_VK_SWITCHES").toInt(16)).toSet()
        assertEquals(setOf(Switch.SPIN, Switch.BIG_CORES, Switch.LIGHT_GUESS), on)
        assertEquals("3" to "1", s26["TF_VK_MTP_DEPTH"] to s26["TF_VK_MTP_ADAPT"])
        assertEquals("8192" to "2", s26["TF_VK_MAX_CTX"] to s26["TF_VK_HEAD1B"])
        assertEquals("plain", s26["TF_VK_BODY"])
        assertEquals(qwen4.tuning, qwen4.tuningOn("SM-S938B"))
        val file = ProfileFile.write(ModelSettings("x", qwen4.tuningOn("SM-S948B"), 1200, 512), qwen4)
        assertEquals(qwen4.tuningOn("SM-S948B"), ProfileFile.model(file, qwen4).tuning)
    }

    @Test
    fun `1_0 puts uploaded profiles aside once, and nothing else`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = context.getSharedPreferences("antar", 0)
        prefs.edit().clear().putString(
            "profile.phone",
            "S26 Ultra 1"
        ).putInt("extra_cache", 512).putString("style", "exact")
            .putString("own/${qwen4.id}/engine", "E2").putString("own/${qwen4.id}/readers", "12")
            // As the speed test of 0.3 left them. Nothing may listen to them any more.
            .putInt("${qwen4.id}.draft", 1).putInt("${qwen4.id}.cache", 3072).putInt("${qwen4.id}.readers", 4)
            .putInt("${qwen4.id}.chunk", 128).commit()
        val settings = Settings(context)
        assertEquals(listOf("S26 Ultra 1"), settings.startWithBuiltIn())
        assertEquals("exact" to false, settings.style to ("extra_cache" in prefs.all))
        assertEquals(mapOf("readers" to "12"), settings.own(qwen4))
        // No profile in use: so the phone gets what is built in for it.
        assertNull(settings.profile(qwen4))
        assertEquals(3 to 8192, qwen4.tuningOn("SM-S948B").let { it.draftDepth to it.context })
        prefs.edit().putString("profile.phone", "Mine").commit()
        assertEquals(emptyList<String>(), settings.startWithBuiltIn())
        assertEquals("Mine", prefs.getString("profile.phone", null))
    }

    @Test
    fun `a choice that can't be used now waits, and says why`() {
        val old = base.copy(engine = Engine.E2)
        val mine = mapOf("think_on" to Controls.OFF, "cache" to "2048")
        assertTrue(rows(mine, old).row("think_on").run { !yours && why!!.contains("Engine 3.0") })
        assertTrue(rows(mine, old).row("cache").yours)
        // It comes into force with the engine it needs.
        assertTrue(rows(mine + ("engine" to "E3"), old).row("think_on").yours)
        // Deleted to free storage: they can't come back by a setting.
        val slim = Means(slimmed = true, npu = false)
        assertNull(plan(mapOf("experts" to "4"), means = slim).env["TF_VK_EXP_BITS"])
        assertTrue(rows(means = slim).row("experts").options.count { it.why != null } == 2)
        assertTrue(rows(means = slim).row("reading").options.single { it.why != null }.id == "npu")
        // One that no longer exists is passed over.
        assertEquals(plan(emptyMap()), plan(mapOf("gone" to "1", "cache" to "99999", "readers" to "")))
    }

    @Test
    fun `choosing words by hand comes on top of the style, and thinking never takes the likeliest word`() {
        val v = qwen.apply(base, mapOf(Controls.STYLE to "creative", "top_p" to "0.8"), able)
        val p = plan(emptyMap())
        val env = qwen4.ways(p, null, v.drawing(false)).env
        assertEquals("1.0" to "0.8", env["TF_VK_TEMPERATURE"] to env["TF_VK_TOP_P"])
        val exact = qwen.apply(base, mapOf(Controls.STYLE to "creative", "temperature" to "0"), able)
        assertEquals("0", qwen4.ways(p, null, exact.drawing(false)).env["TF_VK_TEMPERATURE"])
        val thinks = qwen4.ways(p, qwen4.level("high"), exact.drawing(true)).env
        assertEquals("1.0", thinks["TF_VK_TEMPERATURE"])
        val cool = qwen.apply(base, mapOf("temperature" to "0.5"), able)
        assertEquals("0.5", qwen4.ways(p, qwen4.level("high"), cool.drawing(true)).env["TF_VK_TEMPERATURE"])
        // What Qwen's makers advise for plain answers isn't what they advise for thinking.
        val makers = qwen.apply(base, mapOf(Controls.STYLE to "makers"), able)
        val plain = qwen4.ways(p, null, makers.drawing(false)).env
        assertEquals(listOf("0.7", "0.8", "20", "1.5"), draws.map(plain::get))
        val thought = qwen4.ways(p, qwen4.level("high"), makers.drawing(true)).env
        assertEquals(listOf("1.0", "0.95", "20", null), draws.map(thought::get))
        // The style's own temperature shows on the page, and is the profile's.
        val row = rows(mapOf(Controls.STYLE to "balanced")).row("temperature")
        assertEquals("0.7" to false, row.value to row.yours)
        assertEquals("None", rows().row("warm").options.first().label)
    }

    @Test
    fun `the engine loads again only for what it reads while loading`() {
        fun loads(id: String): Boolean {
            val c = qwen.all.first { it.id == id }
            return c.options.any { qwen.apply(base, mapOf(id to it.id), able).loading != base.loading }
        }
        val live = listOf("thinking", "style", "temperature", "top_p", "top_k", "repeats", "swap", "least_free", "away")
        assertTrue((live + listOf("warm", "hot", "early", "internet", "mobile_data", "numbers")).none(::loads))
        assertTrue(listOf("engine", "body", "experts", "cache", "guesses", "spin", "keep_free", "reading").all(::loads))
    }

    @Test
    fun `a chat's file made with other numbers is not used`() {
        fun precision(vararg own: Pair<String, String>) = qwen.apply(base, mapOf(*own), able).precision
        assertEquals("", precision("cache" to "2048", "spin" to Controls.ON, "temperature" to "1.0"))
        val all = listOf(precision("body" to "8"), precision("body" to "plain"), precision("experts" to "4"))
        assertEquals(3, (all - "").toSet().size)
    }

    @Test
    fun `every choice is one that a profile file may hold too`() {
        val inFile = mapOf(
            "cache" to "cache_measured_mb",
            "readers" to "reader_threads",
            "ahead" to "read_ahead",
            "part_size" to "prompt_chunk"
        )
        for ((id, field) in inFile) {
            for (o in qwen.all.first { it.id == id }.options) {
                val v = qwen.apply(base, mapOf(id to o.id), able)
                val file = ProfileFile.write(ModelSettings("T", v.tuning, 1200, 512), qwen4)
                assertEquals("$id ${o.id}", v.tuning, ProfileFile.model(file, qwen4).tuning)
                assertEquals("$id ${o.id}", o.id.toInt(), JSONObject(file).getInt(field))
            }
        }
        val phone = mapOf(
            "keep_free" to "keep_free_mb",
            "headroom" to "headroom_mb",
            "swap" to "swap_limit_mb",
            "least_free" to "free_limit_mb",
            "away" to "away_seconds",
            "warm" to "pause_warm_ms",
            "hot" to "pause_hot_ms"
        )
        for ((id, field) in phone) {
            for (o in qwen.all.first { it.id == id }.options) {
                val text = """{"antar_profile":"phone","format":1,"for":"SM-S948","name":"T","$field":${o.id}}"""
                val v = qwen.apply(base.copy(phone = PhoneProfile("T")), mapOf(id to o.id), able)
                assertEquals("$id ${o.id}", ProfileFile.phone(text, "SM-S948B"), v.phone)
            }
        }
    }

    @Test
    fun `other models show only what they know`() {
        for (m in Models.listed + miniCpm15) {
            val ids = Controls(m).all.map { it.id }
            assertEquals(m.id, ids.toSet().size, ids.size)
            assertTrue(m.id, "keep_free" in ids && "numbers" in ids)
        }
        val small = Controls(miniCpm2).all.map(Control::section).toSet()
        assertEquals(setOf(Section.PHONE, Section.APP), small)
        assertTrue(Controls(miniCpm15).all.any { it.id == "cache" })
        assertTrue(Controls(miniCpm15).all.none { it.id == "engine" || it.id == "body" })
    }

    @Test
    fun `own choices are kept for the model they were made for, and those for the phone for all`() {
        val s = Settings(ApplicationProvider.getApplicationContext())
        assertEquals(emptyMap<String, String>(), s.own(qwen4))
        s.setOwn(qwen4, "cache", "2048")
        s.setOwn(null, "warm", "0")
        s.setOwn(qwen4, "screen", Controls.OFF)
        assertEquals(mapOf("cache" to "2048", "warm" to "0", "screen" to ""), s.own(qwen4))
        assertEquals(mapOf("warm" to "0"), s.own(miniCpm15))
        s.setOwn(qwen4, "cache", null)
        assertEquals(setOf("warm", "screen"), s.own(qwen4).keys)
    }
}
