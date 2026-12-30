package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.model.AddOnSlot
import com.kaaldhwani.antar.model.TensorFile
import com.kaaldhwani.antar.model.TensorSpan
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.ProfileFile
import com.kaaldhwani.antar.models.qwen4
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class UploadTest {
    private fun refused(part: String, block: () -> Unit) {
        val why = assertThrows(IOException::class.java) { block() }.message!!
        assertTrue(why, part in why)
    }

    private fun qwen(rest: String) =
        ProfileFile.model("""{"antar_profile":"model","format":1,"for":"qwen4-35b-a3b","name":"T"$rest}""", qwen4)

    @Test
    fun `the profiles made from the phone reports are accepted`() {
        val m = ProfileFile.model(File("../profiles/qwen-profile-1.json").readText(), qwen4)
        // They are older than reading in groups, say nothing about it, and get it.
        assertEquals(Tuning(8, 1, 256, 3072, grouped = true), m.tuning)
        val second = ProfileFile.model(File("../profiles/qwen-profile-2.json").readText(), qwen4)
        assertEquals(Tuning(8, 1, 256, 2048, grouped = true), second.tuning)
        val compare = ProfileFile.model(File("../profiles/qwen-profile-2-compare.json").readText(), qwen4)
        assertEquals(second.tuning to mapOf("TF_VK_QUEUE_LOW" to "0"), compare.tuning to compare.engine)
        val p = ProfileFile.phone(File("../profiles/phone-profile-1.json").readText(), "SM-S948B")
        assertEquals(PhoneProfile("S26 Ultra 1", pauseWarmMs = 0), p)
        // On the phone it was made for, it no longer takes back what was measured there since.
        val now = ProfileFile.model(File("../profiles/qwen-profile-2.json").readText(), qwen4, "SM-S948B").tuning
        val measured = qwen4.tuningOn("SM-S948B")
        assertEquals(measured.copy(draftDepth = 1, promptChunk = 256), now)
        assertEquals(8192, now.context)
        // The third says in full what 1.0 found for this phone.
        val third = ProfileFile.model(File("../profiles/qwen-profile-3.json").readText(), qwen4)
        assertEquals(qwen4.tuningOn("SM-S948B") to emptyMap<String, String>(), third.tuning to third.engine)
        assertEquals(qwen4.fixedMb to qwen4.minCacheMb, third.fixedMb to third.minCacheMb)
        val phone = ProfileFile.phone(File("../profiles/phone-profile-2.json").readText(), "SM-S948B")
        assertEquals(PhoneProfile.builtIn("SM-S948B").copy(name = "S26 Ultra 2"), phone)
    }

    @Test
    fun `a profile keeps the faster way of looking back, and an older file without it still reads`() {
        val kept = ModelSettings("Speed test", qwen4.tuning.copy(lookBack = "2p"), qwen4.fixedMb, qwen4.minCacheMb)
        val file = ProfileFile.write(kept, qwen4)
        assertEquals("2p", ProfileFile.model(file, qwen4).tuning.lookBack)
        val old = file.replace(Regex(""",?\s*"look_back": \d"""), "")
        assertTrue("look_back" !in old)
        assertEquals("", ProfileFile.model(old, qwen4).tuning.lookBack)
    }

    @Test
    fun `a profile can set only known things within limits`() {
        assertEquals(qwen4.tuning.copy(draftDepth = 2), qwen(""","draft_depth":2""").tuning)
        assertEquals(qwen4.tuning.copy(grouped = false), qwen(""","grouped":0""").tuning)
        assertEquals(
            qwen4.tuning.copy(readAhead = 4, learnAhead = true),
            qwen(""","read_ahead":4,"learn_ahead":1""").tuning
        )
        assertEquals(mapOf("TF_VK_IO_CHUNKS" to "1"), qwen(""","engine":{"TF_VK_IO_CHUNKS":1}""").engine)
        refused("cache_cap_mb") { qwen(""","cache_cap_mb":90000""") }
        refused("whole number") { qwen(""","cache_cap_mb":"3072"""") }
        refused("Unknown settings: cache_mb") { qwen(""","cache_mb":3072""") }
        // Anything that could spoil the packed experts, change the maths or name a file stays out of reach.
        listOf("TF_VK_Q2_PACK", "TF_VK_Q2_PACK_REQUIRED", "TF_VK_EXP_BITS", "TF_VK_Q4", "TF_VK_OVERLAY", "LD_PRELOAD")
            .forEach { refused(it) { qwen(""","engine":{"$it":"1"}""") } }
        refused("TF_VK_IO_CHUNKS") { qwen(""","engine":{"TF_VK_IO_CHUNKS":99}""") }
        // It has a field of its own now: set in two places, a test could not change it.
        refused("TF_VK_PF_MAX") { qwen(""","engine":{"TF_VK_PF_MAX":4}""") }
        refused("read_ahead") { qwen(""","read_ahead":9""") }
    }

    @Test
    fun `the wrong file for a button is named as such`() {
        val phone = """{"antar_profile":"phone","format":1,"for":"SM-S948","name":"P"}"""
        refused("Use the button for the phone") { ProfileFile.model(phone, qwen4) }
        refused("this phone is a Pixel 10") { ProfileFile.phone(phone, "Pixel 10") }
        refused("not a profile file") { ProfileFile.phone("hello", "SM-S948B") }
        refused("not a profile file") { ProfileFile.phone("[1]", "SM-S948B") }
        refused("newer version") { ProfileFile.phone(phone.replace("1,", "2,"), "SM-S948B") }
        refused("not for Qwen 4 35B") {
            ProfileFile.model("""{"antar_profile":"model","format":1,"for":"other","name":"P"}""", qwen4)
        }
    }

    // --- Add-ons ---

    private val short = "model.layers.3.linear_attn.out_proj"
    private val full = "model.language_model.layers.3.linear_attn.out_proj.weight"
    private val base = TensorSpan(full, 100, 100 + 2L * 4 * 6, "BF16", listOf(4, 6))
    private val model = mapOf(full to (File("m") to base))

    private fun a(name: String = "$short.lora_A", rank: Int = 2, cols: Int = 6, type: String = "BF16") =
        TensorSpan(name, 8, 8 + (if (type == "F32") 4L else 2L) * rank * cols, type, listOf(rank, cols))

    private fun b(name: String = "$short.lora_B", rank: Int = 2, type: String = "BF16") =
        TensorSpan(name, 8, 8 + (if (type == "F32") 4L else 2L) * 4 * rank, type, listOf(4, rank))

    private fun match(vararg t: TensorSpan) =
        AddOnSlot.match(TensorFile(emptyMap(), t.toList()), model, qwen4.addOnTarget!!)

    @Test
    fun `both common ways to name an add-on's halves are understood`() {
        assertEquals(full, match(a(), b()).single().base.name)
        val peft = "base_model.model.model.language_model.layers.3.linear_attn.out_proj"
        assertEquals(
            full,
            match(a("$peft.lora_A.weight", type = "F32"), b("$peft.lora_B.weight", type = "F32")).single().base.name
        )
    }

    @Test
    fun `an add-on that doesn't fit is refused`() {
        refused("missing half") { match(a()) }
        refused("another size") { match(a(cols = 5), b()) }
        refused("another size") { match(a(rank = 3), b()) }
        refused("damaged") { match(a().copy(end = 20), b()) }
        refused("not an upgrade") { match(a(), b(), TensorSpan("lm_head.weight", 8, 10, "BF16", listOf(1))) }
        refused("another model") {
            match(a("model.layers.9.self_attn.q_proj.lora_A"), b("model.layers.9.self_attn.q_proj.lora_B"))
        }
        refused("keeps packed") {
            match(a("model.layers.3.mlp.experts.1.up_proj.lora_A"), b("model.layers.3.mlp.experts.1.up_proj.lora_B"))
        }
        assertNull(qwen4.addOnTarget!!("lm_head"))
    }

    @Test
    fun `the strength comes from the file and is never guessed`() {
        val parts = match(a(), b())
        fun scale(vararg f: Pair<String, String>) = AddOnSlot.scaleOf(TensorFile(mapOf(*f), emptyList()), parts)
        assertEquals(2f, scale("alpha" to "4", "rank" to "2"))
        refused("alpha") { scale("format" to "pt") }
        refused("makes no sense") { scale("alpha" to "-4") }
    }

    @Test
    fun `the merged file's header is one the engine reads`() {
        val h = AddOnSlot.header(match(a(), b()))
        assertEquals(0, h.size % 8)
        val json = h.drop(8).toByteArray().decodeToString()
        assertEquals("""{"$full":{"dtype":"BF16","shape":[4,6],"data_offsets":[0,48]}}""", json.trimEnd())
    }
}
