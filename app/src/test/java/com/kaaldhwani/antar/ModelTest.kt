package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.model.Downloader
import com.kaaldhwani.antar.model.ModelFile
import com.kaaldhwani.antar.model.Safetensors
import com.kaaldhwani.antar.model.SlimPlan
import com.kaaldhwani.antar.model.StoppedException
import com.kaaldhwani.antar.model.TensorSpan
import com.kaaldhwani.antar.models.Models
import com.kaaldhwani.antar.models.qwen4
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class ModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val isUnread = qwen4.isUnread!!
    private val body = Random(1).nextBytes(5_000_000)
    private val ranges = mutableListOf<String?>()
    private var cutAfter = 0
    private var damage = 0
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")
            ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val part = body.copyOfRange(from, body.size)
            if (damage > 0) {
                damage--
                part[10] = (part[10] + 1).toByte()
            }
            x.sendResponseHeaders(if (range != null) 206 else 200, part.size.toLong())
            try {
                if (cutAfter > 0) {
                    x.responseBody.write(part, 0, cutAfter)
                    x.responseBody.flush()
                    cutAfter = 0
                    x.close()
                } else {
                    x.responseBody.use { it.write(part) }
                }
            } catch (_: IOException) {
                x.close()
            }
        }
        start()
    }
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private val file = ModelFile("a.bin", body.size.toLong(), sha256 = sha)

    private fun downloader(tries: Int = 4) =
        Downloader("http://127.0.0.1:${server.address.port}/", tmp.root, sleep = {}, maxTries = tries)

    @After
    fun stopServer() = server.stop(0)

    @Test
    fun `downloads, and a finished file is not fetched again`() {
        val d = downloader()
        d.fetch(file, {}, {}, { true })
        assertArrayEquals(body, File(tmp.root, "a.bin").readBytes())
        d.fetch(file, {}, {}, { true })
        assertEquals(1, ranges.size)
    }

    @Test
    fun `carries on after a broken connection`() {
        cutAfter = 2_000_000
        downloader().fetch(file, {}, {}, { true })
        assertArrayEquals(body, File(tmp.root, "a.bin").readBytes())
        assertEquals(2, ranges.size)
        assertTrue(ranges[1]!!.removePrefix("bytes=").removeSuffix("-").toInt() > 0)
    }

    @Test
    fun `pausing keeps what arrived`() {
        var have = 0L
        val d = downloader()
        assertThrows(StoppedException::class.java) { d.fetch(file, { have = it }, {}, { have < 1_000_000 }) }
        assertFalse(d.isDone(file))
        assertEquals(have, d.bytesPresent(listOf(file)))
        d.fetch(file, {}, {}, { true })
        assertTrue(d.isDone(file))
    }

    @Test
    fun `a damaged file is thrown away and fetched again`() {
        damage = 1
        downloader().fetch(file, {}, {}, { true })
        assertArrayEquals(body, File(tmp.root, "a.bin").readBytes())
        assertEquals(listOf<String?>(null, null), ranges)
    }

    @Test
    fun `a file that is always wrong gives up and never gets its name`() {
        damage = 99
        val d = downloader(tries = 3)
        assertThrows(IOException::class.java) { d.fetch(file, {}, {}, { true }) }
        assertFalse(d.isDone(file))
        assertEquals(0, d.bytesPresent(listOf(file)))
    }

    @Test
    fun `small files are checked with git's hash`() {
        val git = MessageDigest.getInstance("SHA-1").apply { update("blob ${body.size}\u0000".toByteArray()) }
            .digest(body).joinToString("") { "%02x".format(it) }
        downloader().fetch(ModelFile("b.bin", body.size.toLong(), gitSha1 = git), {}, {}, { true })
        assertTrue(File(tmp.root, "b.bin").exists())
    }

    @Test
    fun `every model has its own folder name, and an unknown one falls back`() {
        val all = Models.listed
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertEquals(qwen4, all.first())
        for (m in all) {
            // A folder's name, so it may never clash with one that the person added.
            assertTrue(m.id, m.id.matches(Regex("[a-z0-9.-]+")) && !m.id.startsWith("own-"))
            assertEquals(m.files.size, m.files.map { it.name }.distinct().size)
            assertTrue(m.id, m.files.all { (it.sha256?.length ?: 0) == 64 || (it.gitSha1?.length ?: 0) == 40 })
            assertTrue(m.id, m.files.map { it.name }.containsAll(listOf("config.json", "tokenizer.json")))
            assertTrue(m.id, m.source.baseUrl.matches(Regex("https://huggingface.co/.+/resolve/[0-9a-f]{40}/")))
        }
    }

    @Test
    fun `the qwen file list is complete`() {
        assertEquals(11, qwen4.files.count { it.name.endsWith(".safetensors") })
        assertEquals(18, qwen4.files.map { it.name }.distinct().size)
        assertTrue(qwen4.files.all { (it.sha256?.length ?: 64) == 64 && (it.gitSha1?.length ?: 40) == 40 })
        assertTrue(qwen4.files.all { (it.sha256 == null) != (it.gitSha1 == null) })
        assertEquals(46.9, qwen4.downloadBytes / 1e9, 0.05)
    }

    @Test
    fun `holes cover only unread tensors and miss every sample`() {
        val size = 100_000_000L
        val spans = listOf(
            TensorSpan("model.language_model.layers.0.mlp.experts.0.gate_proj.weight_scale_2", 1000, 1004),
            TensorSpan("model.language_model.layers.0.mlp.experts.0.gate_proj.weight", 1004, 30_000_001),
            TensorSpan("model.language_model.layers.0.mlp.experts.0.gate_proj.weight_scale", 30_000_001, 40_000_000),
            TensorSpan("model.language_model.layers.0.mlp.shared_expert.gate_proj.weight", 40_000_000, 60_000_000),
            TensorSpan("model.visual.blocks.0.attn.proj.weight", 60_000_000, 99_000_000)
        )
        val holes = SlimPlan.holes(size, spans, isUnread)
        val unread = spans.filter { isUnread(it.name) }
        assertEquals(3, unread.size)
        assertTrue(holes.isNotEmpty())
        for (h in holes) {
            assertEquals(0, h.offset % 4096)
            assertEquals(0, h.length % 4096)
            val end = h.offset + h.length
            val inExperts = h.offset >= 1004 && end <= 40_000_000
            val inVision = h.offset >= 60_000_000 && end <= 99_000_000
            assertTrue(inExperts || inVision)
            for (s in SlimPlan.samples(size)) assertTrue(end <= s.offset || h.offset >= s.offset + s.length)
        }
        assertTrue(holes.sumOf { it.length } > 78_000_000)
    }

    @Test
    fun `only the parts the engine never reads count as unread`() {
        listOf(
            "model.language_model.layers.3.mlp.experts.9.down_proj.weight_scale_2",
            "model.language_model.layers.3.mlp.experts.9.down_proj.input_scale",
            "model.language_model.layers.3.mlp.shared_expert.down_proj.weight",
            "model.language_model.layers.1.ple.ple_embedding.ngram_embedding.shard_0.weight",
            "model.language_model.embed_tokens.weight",
            "mtp.layers.0.mlp.shared_expert.down_proj.weight",
            "mtp.layers.0.mlp.gate.weight",
            "lm_head.weight"
        ).forEach { assertFalse(it, isUnread(it)) }
        assertTrue(isUnread("mtp.layers.0.mlp.experts.gate_up_proj"))
    }

    @Test
    fun `reads tensor places from a header`() {
        val json = """{"__metadata__":{"format":"pt"},"x":{"dtype":"U8","shape":[4],"data_offsets":[0,4]}}"""
        val f = tmp.newFile("h.safetensors")
        val head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.length.toLong()).array()
        f.writeBytes(head + json.toByteArray() + ByteArray(4))
        val base = 8L + json.length
        assertEquals(listOf(TensorSpan("x", base, base + 4, "U8", listOf(4))), Safetensors.spans(f))
    }

    @Test
    fun `a full conversation forgets its older half, from a question on`() {
        val chat = Chat(List(9) { ChatMessage(it % 2 == 0, "$it") })
        val next = chat.forgetOlderHalf()!!
        assertEquals("4", next.visibleToModel.first().text)
        assertEquals(9, next.messages.size)
        assertTrue(next.forgetOlderHalf()!!.visibleToModel.first().fromUser)
        assertNull(Chat(listOf(ChatMessage(true, "long"))).forgetOlderHalf())
    }
}
