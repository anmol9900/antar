package com.kaaldhwani.antar

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kaaldhwani.antar.engine.NativeEngine
import com.kaaldhwani.antar.engine.TextSink
import com.kaaldhwani.antar.model.AddOnSlot
import com.kaaldhwani.antar.model.Hole
import com.kaaldhwani.antar.model.Safetensors
import com.kaaldhwani.antar.model.SlimPlan
import com.kaaldhwani.antar.model.StoppedException
import com.kaaldhwani.antar.models.qwen4
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The native layer on a real Android file system. Uninstalls the app when it ends: never run it on the phone. */
@RunWith(AndroidJUnit4::class)
class NativeTest {
    private val dir = InstrumentationRegistry.getInstrumentation().targetContext.filesDir

    @Test
    fun punchingFreesStorageAndLeavesTheRestAlone() {
        val f = File(dir, "punch.bin")
        val bytes = Random(3).nextBytes(8 shl 20)
        f.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        val before = Os.stat(f.path).st_blocks * 512
        val holes = listOf(Hole(4096, 3 shl 20), Hole(5 shl 20, 1 shl 20))
        val rc = NativeEngine.punch(
            f.path,
            holes.map { it.offset }.toLongArray(),
            holes.map { it.length }.toLongArray()
        )
        assertEquals(0, rc)
        val after = f.readBytes()
        assertEquals(bytes.size, after.size)
        holes.forEach { h -> (h.offset until h.offset + h.length).forEach { bytes[it.toInt()] = 0 } }
        assertArrayEquals(bytes, after)
        assertTrue(before - Os.stat(f.path).st_blocks * 512 >= 3 shl 20)
        assertEquals(16, SlimPlan.samples(f.length()).size)
        f.delete()
    }

    @Test
    fun measuresStorageAndRefusesNonsense() {
        val f = File(dir, "speed.bin")
        f.writeBytes(Random(5).nextBytes(8 shl 20))
        val speed = NativeEngine.readSpeed(f.path, 4, 1 shl 20, 32L shl 20)
        assertTrue("$speed", speed > 0)
        assertTrue(NativeEngine.readSpeed(f.path, 4, 1000, 1L shl 20) < 0)
        assertTrue(NativeEngine.readSpeed(File(dir, "none").path, 1, 4096, 4096) < 0)
        f.delete()
    }

    /** A model file and an add-on for it, with random but repeatable weights. */
    private class Lora(val dir: File, val rows: Int, val cols: Int, val rank: Int, alpha: Int) {
        private val r = Random(11)
        val base = FloatArray(rows * cols) { round(r.nextFloat() - 0.5f) }
        val a = FloatArray(rank * cols) { round((r.nextFloat() - 0.5f) / 8) }
        val b = FloatArray(rows * rank) { round((r.nextFloat() - 0.5f) / 8) }
        val model = File(dir, "model").apply { mkdirs() }
        val slot = AddOnSlot(File(dir, "slot")).apply { prepare() }
        val name = "model.language_model.layers.0.self_attn.q_proj.weight"

        init {
            val tail = "\"lm_head.weight\":{\"dtype\":\"BF16\",\"shape\":[1,2],\"data_offsets\":[0,4]},"
            val n = 2 * base.size
            write(
                File(model, "model-00001-of-00011.safetensors"),
                """{$tail"$name":{"dtype":"BF16","shape":[$rows,$cols],"data_offsets":[4,${n + 4}]}}""",
                ByteArray(4) + bytes(base)
            )
            val at = 2 * a.size
            val short = "model.layers.0.self_attn.q_proj"
            write(
                slot.incoming,
                """{"__metadata__":{"alpha":"$alpha","rank":"$rank"},""" +
                    """"$short.lora_A":{"dtype":"BF16","shape":[$rank,$cols],"data_offsets":[0,$at]},""" +
                    """"$short.lora_B":{"dtype":"BF16","shape":[$rows,$rank],"data_offsets":[$at,${at + 2 * b.size}]}}""",
                bytes(a) + bytes(b)
            )
        }

        fun merge() = slot.build("test", model, qwen4.addOnTarget!!) { _, _ -> true }

        /** The merged weights, found through the header the engine would read. */
        fun merged(): FloatArray {
            val f = File(slot.activePath!!)
            val t = Safetensors.spans(f).single()
            assertEquals(name, t.name)
            assertEquals(f.length(), t.end)
            val raw = f.readBytes()
            return FloatArray(rows * cols) { half(raw, t.start.toInt() + 2 * it) }
        }

        companion object {
            fun round(v: Float): Float {
                val u = v.toRawBits()
                val odd = u ushr 16 and 1
                return Float.fromBits((u + 0x7fff + odd) and 0xffff.inv())
            }

            fun half(b: ByteArray, at: Int) =
                Float.fromBits(((b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8)) shl 16)

            fun bytes(v: FloatArray) = ByteArray(v.size * 2) { i ->
                (v[i / 2].toRawBits() ushr (16 + 8 * (i % 2))).toByte()
            }

            fun write(f: File, json: String, data: ByteArray) {
                val head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.length.toLong()).array()
                f.outputStream().use {
                    it.write(head + json.toByteArray())
                    it.write(data)
                }
            }
        }
    }

    private fun scratch() = File(dir, "lora").apply {
        deleteRecursively()
        mkdirs()
    }

    @Test
    fun addOnIsWorkedInExactly() {
        // 130 rows: not a multiple of the threads or of the rows each reads at once.
        val l = Lora(scratch(), rows = 130, cols = 192, rank = 5, alpha = 10)
        val before = File(l.model, "model-00001-of-00011.safetensors").readBytes()
        l.merge()
        val got = l.merged()
        for (i in 0 until l.rows) {
            for (j in 0 until l.cols) {
                val change = (0 until l.rank).sumOf { l.b[i * l.rank + it].toDouble() * l.a[it * l.cols + j] } * 2
                val want = l.base[i * l.cols + j] + change
                // Half a step of bf16 at this size, and a hair for float sums.
                assertEquals("$i,$j", want, got[i * l.cols + j].toDouble(), Math.ulp(want.toFloat()) * 32769.0 + 1e-7)
            }
        }
        val info = l.slot.info()!!
        assertTrue("$info", info.on && info.parts == 1 && info.strengthPercent > 0 && info.changedPercent in 0.1..99.9)
        assertArrayEquals(before, File(l.model, "model-00001-of-00011.safetensors").readBytes())
        assertFalse(l.slot.incoming.exists())
        l.slot.turn(false)
        assertNull(l.slot.activePath)
        l.slot.remove()
        assertNull(l.slot.info())
        l.dir.deleteRecursively()
    }

    @Test
    fun aDamagedOrStoppedAddOnLeavesNothingBehind() {
        val l = Lora(scratch(), rows = 64, cols = 64, rank = 4, alpha = 4)
        val good = l.slot.incoming.readBytes()
        l.slot.incoming.writeBytes(
            good.copyOf().also {
                it[it.size - 1] = 0x7f
                it[it.size - 2] = 0xc0.toByte()
            }
        )
        assertThrows(IOException::class.java) { l.merge() }
        assertNull(l.slot.info())
        l.slot.incoming.writeBytes(good)
        assertThrows(StoppedException::class.java) { l.slot.build("t", l.model, qwen4.addOnTarget!!) { _, _ -> false } }
        l.slot.cleanUp()
        assertEquals(0, File(l.dir, "slot").listFiles()!!.size)
        l.dir.deleteRecursively()
    }

    @Test
    fun theBiggestRealMatrixIsQuick() {
        val l = Lora(scratch(), rows = 8192, cols = 2048, rank = 32, alpha = 32)
        val start = System.nanoTime()
        l.merge()
        val ms = (System.nanoTime() - start) / 1_000_000
        android.util.Log.i("AntarTest", "merge 8192x2048 rank 32: $ms ms, ${l.slot.info()}")
        assertTrue("$ms ms", ms < 20_000)
        l.dir.deleteRecursively()
    }

    @Test
    fun textCrossesTheBridgeWhole() {
        val seen = mutableListOf<String>()
        val rc = NativeEngine.generate(
            "/none",
            "[]".toByteArray(),
            object : TextSink {
                override fun onText(utf8: ByteArray) {
                    seen += utf8.decodeToString()
                }
            }
        )
        assertEquals(0, rc)
        assertTrue(seen.last().contains("नमस्ते") && seen.last().contains("🙏"))
        NativeEngine.unload()
    }
}
