package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.agent.ToolStep
import com.kaaldhwani.antar.engine.ChatKeeper
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.ChatStates
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.StateTrust
import com.kaaldhwani.antar.engine.onlyWords
import com.kaaldhwani.antar.model.Downloader
import com.kaaldhwani.antar.model.ModelFile
import com.kaaldhwani.antar.model.ModelStore
import com.kaaldhwani.antar.model.Safetensors
import com.kaaldhwani.antar.model.StoppedException
import com.kaaldhwani.antar.model.TensorFile
import com.kaaldhwani.antar.model.TensorSpan
import com.kaaldhwani.antar.models.AddedModels
import com.kaaldhwani.antar.models.Candidate
import com.kaaldhwani.antar.models.Fit
import com.kaaldhwani.antar.models.FitCheck
import com.kaaldhwani.antar.models.Kind
import com.kaaldhwani.antar.models.ModelFolder
import com.kaaldhwani.antar.models.Models
import com.kaaldhwani.antar.models.NoFitException
import com.kaaldhwani.antar.models.ProfileFile
import com.kaaldhwani.antar.models.Source
import com.kaaldhwani.antar.models.lfm3
import com.kaaldhwani.antar.models.miniCpm2
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.web.Hit
import com.kaaldhwani.antar.web.HubRef
import com.kaaldhwani.antar.web.HuggingFace
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Choosing between models, and adding ones that Antar doesn't come with. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class SelectorTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val pages = mutableMapOf<String, ByteArray>()
    private val asked = mutableListOf<Pair<String, String?>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            asked += x.requestURI.toString() to x.requestHeaders.getFirst("Range")
            val page = pages[x.requestURI.path]
            x.sendResponseHeaders(if (page == null) 404 else 200, page?.size?.toLong() ?: -1)
            page?.let { p -> x.responseBody.use { it.write(p) } }
            x.close()
        }
        start()
    }
    private val site = "http://127.0.0.1:${server.address.port}"

    @After
    fun stop() = server.stop(0)

    private fun table(name: String) = File("src/main/assets/models/$name.txt").readText()

    private fun check(totalMb: Int = 11_214) = FitCheck(::table, totalMb)

    private class Folder(val texts: Map<String, String>, val shards: Map<String, List<TensorSpan>>) : ModelFolder {
        override val files = texts.mapValues { it.value.length.toLong() } + shards.mapValues { 1000L }

        override fun text(name: String) = texts.getValue(name)

        override fun header(name: String) = TensorFile(emptyMap(), shards.getValue(name))
    }

    private val small = mapOf("tokenizer.json" to "{}", "tokenizer_config.json" to "{}", "chat_template.jinja" to "x")

    private fun why(work: () -> Unit) = assertThrows(NoFitException::class.java, work).message!!

    // --- Small models ---

    private fun llama(more: String = "", hidden: Int = 2048, layers: Int = 2) =
        """{"architectures":["LlamaForCausalLM"],"hidden_size":$hidden,"num_attention_heads":${hidden / 128},
        "num_key_value_heads":2,"num_hidden_layers":$layers,"intermediate_size":6144,"vocab_size":1000,
        "rope_theta":5000000,"rope_scaling":null,"tie_word_embeddings":false$more}"""

    private fun llamaTensors(hidden: Int = 2048, layers: Int = 2, type: String = "BF16") = buildList {
        fun add(name: String, vararg shape: Int) = add(TensorSpan(name, 0, 1, type, shape.toList()))
        add("model.embed_tokens.weight", 1000, hidden)
        add("model.norm.weight", hidden)
        add("lm_head.weight", 1000, hidden)
        repeat(layers) { i ->
            val at = "model.layers.$i"
            add("$at.input_layernorm.weight", hidden)
            add("$at.post_attention_layernorm.weight", hidden)
            add("$at.mlp.gate_proj.weight", 6144, hidden)
            add("$at.mlp.up_proj.weight", 6144, hidden)
            add("$at.mlp.down_proj.weight", hidden, 6144)
            add("$at.self_attn.q_proj.weight", hidden, hidden)
            add("$at.self_attn.k_proj.weight", 256, hidden)
            add("$at.self_attn.v_proj.weight", 256, hidden)
            add("$at.self_attn.o_proj.weight", hidden, hidden)
        }
    }

    private fun folder(config: String, tensors: List<TensorSpan>, more: Map<String, String> = small) =
        Folder(more + ("config.json" to config), mapOf("model.safetensors" to tensors))

    @Test
    fun `an unknown small model runs on basic settings`() {
        val c = check().check(folder(llama(), llamaTensors()))
        assertEquals(Kind.DENSE, c.fit.kind)
        assertNull(c.fit.settingsOf)
        assertEquals(8, c.fit.bits)
        assertEquals("model.safetensors", c.files["model.safetensors"])
        assertEquals("chat_template.jinja", c.files["chat_template.jinja"])
        val env = c.fit.profile(Source("x", "X", "", emptyList())).engineSettings(plan())
        assertEquals("8", env["TF_VK_DENSE_BITS"])
        assertEquals("4096", env["TF_VK_MAX_CTX"])
    }

    private fun plan() = com.kaaldhwani.antar.models.RunPlan(1024, qwen4.tuning, npu = false, slimmed = false)

    @Test
    fun `a model that is large for the phone is kept at 4 bits, and a larger one refused`() {
        val f = folder(llama(layers = 40), llamaTensors(layers = 40))
        assertEquals(8, check().check(f).fit.bits)
        assertEquals(4, check(4000).check(f).fit.bits)
        assertTrue("too big" in why { check(2000).check(f) })
    }

    @Test
    fun `the engine's limits are told before anything is downloaded`() {
        fun refused(more: String) = why { check().check(folder(llama(more), llamaTensors())) }
        assertTrue("rope scaling" in refused(""","rope_scaling":{"rope_type":"llama3"}"""))
        assertTrue("bias" in refused(""","attention_bias":true"""))
        assertTrue("64 wide" in refused(""","head_dim":64"""))
        assertTrue("gelu" in refused(""","hidden_act":"gelu""""))
        assertTrue("2048 tokens" in refused(""","max_position_embeddings":2048"""))
        // The engine reads the positions only in the older place, and would quietly take wrong ones.
        val older = """"rope_theta":5000000,"rope_scaling":null"""
        val newer = llama().replace(older, """"rope_parameters":{"rope_theta":5}""")
        assertTrue("newer way" in why { check().check(folder(newer, llamaTensors())) })
        val gemma = folder("""{"architectures":["Gemma4ForCausalLM"]}""", emptyList())
        assertTrue("Gemma4ForCausalLM" in why { check().check(gemma) })
    }

    @Test
    fun `missing, shrunken or misshapen weights are refused`() {
        val t = llamaTensors()
        val without = t.filter { it.name != "model.norm.weight" }
        assertTrue("no model.norm.weight" in why { check().check(folder(llama(), without)) })
        assertTrue("BF16" in why { check().check(folder(llama(), llamaTensors(type = "I8"))) })
        assertTrue("another shape" in why { check().check(folder(llama(), llamaTensors(hidden = 1024))) })
        // Without an output of its own the engine takes the input's, and so may the check.
        check().check(folder(llama(), t.filter { it.name != "lm_head.weight" }))
    }

    @Test
    fun `other forms of a model are named`() {
        val gguf = Folder(emptyMap(), mapOf("model-Q4.gguf" to emptyList()))
        assertTrue("GGUF" in why { check().check(gguf) })
        assertTrue("whole model" in why { check().check(Folder(emptyMap(), emptyMap())) })
        for ((file, said) in listOf("tokenizer.json" to "tokenizer.json", "chat_template.jinja" to "chat template")) {
            assertTrue(said in why { check().check(folder(llama(), llamaTensors(), small - file)) })
        }
        val broken = Folder(small + ("config.json" to "<html>"), emptyMap())
        assertTrue("can't be read" in why { check().check(broken) })
    }

    @Test
    fun `a chat template inside the tokenizer's settings is written out`() {
        val inside = small - "chat_template.jinja" + ("tokenizer_config.json" to """{"chat_template":"{{ hi }}"}""")
        val found = check().check(folder(llama(), llamaTensors(), inside)).texts
        assertEquals(mapOf("chat_template.jinja" to "{{ hi }}"), found)
        val several = """{"chat_template":[{"name":"tool","template":"t"},{"name":"default","template":"d"}]}"""
        val more = small - "chat_template.jinja" + ("tokenizer_config.json" to several)
        assertEquals("d", check().check(folder(llama(), llamaTensors(), more)).texts["chat_template.jinja"])
    }

    @Test
    fun `the shards are those of the index, and all must be there`() {
        val index = """{"weight_map":{"a":"m-1.safetensors","b": "m-2.safetensors"}}"""
        val texts = small + mapOf("config.json" to llama(), "model.safetensors.index.json" to index)
        val t = llamaTensors()
        val both = mapOf("m-1.safetensors" to t.take(5), "m-2.safetensors" to t.drop(5), "old.safetensors" to t)
        val c = check().check(Folder(texts, both))
        assertEquals(setOf("m-1.safetensors", "m-2.safetensors"), c.files.keys.filter { it.startsWith("m-") }.toSet())
        assertFalse("old.safetensors" in c.files)
        assertTrue("m-2.safetensors is missing" in why { check().check(Folder(texts, both - "m-2.safetensors")) })
        val broken = Folder(texts + ("model.safetensors.index.json" to "<html>"), both)
        val said = assertThrows(IOException::class.java) { check().check(broken) }.message!!
        assertTrue(said, "index can't be read" in said)
        val outside = index.replace("m-2", "../m-2")
        assertTrue("split" in why { check().check(Folder(texts + ("model.safetensors.index.json" to outside), both)) })
    }

    @Test
    fun `a tokenizer the engine can't read is told before the download`() {
        fun words(json: String) = folder(llama(), llamaTensors(), small + ("tokenizer.json" to json))
        val steps = """"normalizer":{"type":"Sequence","normalizers":[{"type":"Prepend","prepend":"_"}]},""" +
            """"pre_tokenizer":{"type":"Split","pattern":{"Regex":"a"},"behavior":"Isolated"},"decoder":null"""
        // The word "type" may be in the vocabulary, and what follows a text is not used by the engine.
        val model = """"model":{"type":"BPE","vocab":{"type":0},"merges":[["a","b"]]}"""
        check().check(words("""{$steps,"post_processor":{"type":"Other"},$model}"""))
        val digits = steps.replace("\"Split\"", "\"Whitespace\"")
        assertTrue("Whitespace" in why { check().check(words("{$digits,$model}")) })
        assertTrue("list of words" in why { check().check(words("""{"model":{"type":"Other"}}""")) })
        for (t in listOf("<html>", "[]", "{\"model\":{\"type\":")) {
            assertTrue(t, "can't be read" in why { check().check(words(t)) })
        }
    }

    // --- Mixture-of-experts models: what the tables say, made into a model again ---

    private fun known(name: String, architecture: String, change: (String) -> String? = { it }): Folder {
        val (numbers, rows) = table(name).lines().filter { it.isNotBlank() }.partition { it.startsWith("= ") }
        val named = mutableMapOf<String, Int>()
        val tensors = rows.mapNotNull(change).flatMap { row ->
            val (count, type, shape, pattern) = row.split(' ')
            val dims = if (shape == "-") emptyList() else shape.split('x').map { it.toInt() }
            List(count.toInt()) {
                // The first number counts on, also over rows of one name, so that no two names are the same.
                val i = named.merge(pattern, 1, Int::plus)
                TensorSpan(pattern.replaceFirst("N", "$i").replace("N", "0"), 0, 1, type, dims)
            }
        }
        val config = numbers.joinToString(",", """{"architectures":["$architecture"],"text_config":{""", "}}") {
            it.split(' ').let { (_, k, v) -> """"$k":$v""" }
        }
        val index = """{"weight_map":{"a":"a.safetensors"}}"""
        return Folder(
            small + mapOf("config.json" to config, "model.safetensors.index.json" to index),
            mapOf("a.safetensors" to tensors)
        )
    }

    @Test
    fun `a model made from a listed one gets that one's settings`() {
        val q = check().check(known("qwen4", "Qwen4MoeForConditionalGeneration")).fit
        assertEquals(Fit(Kind.QWEN4, "Qwen 4 35B", "Qwen", qwen4.fixedMb, guesses = true), q)
        val p = q.profile(Source("own-x", "X", "", emptyList(), added = true))
        assertEquals(qwen4.madeFiles.map { it.name }, p.madeFiles.map { it.name })
        assertTrue(p.tools && p.keepsChats)
        assertEquals(qwen4.engineSettings(plan()), p.engineSettings(plan()))
        val m = check().check(known("minicpm5", "MiniCPM5MoEForCausalLM")).fit
        assertEquals("MiniCPM5 15B", m.settingsOf)
        val i = check().check(known("inkling2", "Inkling2LoopForConditionalGeneration")).fit
        val env = i.profile(Source("x", "X", "", emptyList())).engineSettings(plan())
        assertEquals("1024", env["TF_VK_EXPERT_CACHE_MB"])
    }

    @Test
    fun `Qwen without its guessing part runs without guessing`() {
        val f = known("qwen4", "Qwen4MoeForConditionalGeneration") { row -> row.takeIf { " mtp." !in it } }
        val fit = check().check(f).fit
        assertFalse(fit.guesses)
        val p = fit.profile(Source("own-x", "X", "", emptyList()))
        assertEquals("0", p.engineSettings(plan())["TF_VK_MTP"])
        assertEquals(listOf("experts_q2.bin"), p.madeFiles.map { it.name })
        assertTrue(p.withoutGuessing.isEmpty())
    }

    @Test
    fun `another form or size of a listed model is refused`() {
        val packed = known("minicpm5", "MiniCPM5MoEForCausalLM") { it.replace(" U8 ", " BF16 ") }
        assertTrue("packed in another way" in why { check().check(packed) })
        val other = known("inkling2", "Inkling2LoopForConditionalGeneration") { row -> row.takeIf { ".mul1" !in it } }
        assertTrue(".mul1" in why { check().check(other) })
        val f = known("qwen4", "Qwen4MoeForConditionalGeneration")
        val bigger = f.texts.getValue("config.json").replace("\"num_hidden_layers\":40", "\"num_hidden_layers\":48")
        val texts = f.texts + ("config.json" to bigger)
        assertTrue("num_hidden_layers is 48" in why { check().check(Folder(texts, f.shards)) })
    }

    @Test
    fun `a tokenizer in another form is taken from its own folder`() {
        val f = known("qwen4", "Qwen4MoeForConditionalGeneration")
        val compat = mapOf("tokenizer-compat/tokenizer.json" to "{}", "tokenizer-compat/tokenizer_config.json" to "{}")
        val c = check().check(Folder(f.texts + compat, f.shards))
        assertEquals("tokenizer-compat/tokenizer.json", c.files["tokenizer.json"])
        assertEquals("tokenizer-compat/tokenizer_config.json", c.files["tokenizer_config.json"])
        assertEquals("chat_template.jinja", c.files["chat_template.jinja"])
    }

    // --- The list of added models ---

    @Test
    fun `an added model comes back after a restart`() {
        val dir = File(tmp.root, "added")
        val files = listOf(
            ModelFile("config.json", 10, gitSha1 = "ab"),
            ModelFile("tokenizer.json", 20, sha256 = "cd", remote = "tokenizer-compat/tokenizer.json")
        )
        val texts = mapOf("chat_template.jinja" to "{{ \"नमस्ते\" }}")
        val page = "huggingface.co/a/a"
        val from = Source("own-a", "A", "http://x/", files, page, "MIT", "About", texts, true, "LFM3 1.7B")
        AddedModels(dir).add(from, Fit(Kind.DENSE, "LFM3 1.7B", "LFM3", 1900))
        val plain = Source("own-b", "B", "", emptyList(), added = true)
        AddedModels(dir).add(plain, Fit(Kind.DENSE, null, "The model", 700, 4))
        File(dir, "broken.json").writeText("{")
        val all = AddedModels(dir).all().associateBy { it.id }
        assertEquals(setOf("own-a", "own-b"), all.keys)
        with(all.getValue("own-a")) {
            assertEquals(files, this.files)
            assertEquals(texts, source.texts)
            assertEquals("LFM3 1.7B", source.settingsOf)
            assertEquals("huggingface.co/a/a", source.page)
            assertTrue(source.added)
            assertEquals(lfm3.engineSettings(plan()), engineSettings(plan()))
        }
        with(all.getValue("own-b")) {
            assertNull(source.settingsOf)
            assertNull(source.page)
            assertEquals("4", engineSettings(plan())["TF_VK_DENSE_BITS"])
        }
        AddedModels(dir).remove("own-a")
        assertEquals(listOf("own-b"), AddedModels(dir).all().map { it.id })
    }

    @Test
    fun `the name of an added model's folder is safe and its own`() {
        val a = AddedModels.idFor("Qwen4-35B (हिन्दी)/..", "someone/x")
        assertTrue(a, a.matches(Regex("own-[a-z0-9-]+")))
        assertNotEquals(a, AddedModels.idFor("Qwen4-35B (हिन्दी)/..", "another/x"))
        assertEquals(a, AddedModels.idFor("Qwen4-35B (हिन्दी)/..", "someone/x"))
    }

    // --- Hugging Face ---

    @Test
    fun `addresses are told from search words`() {
        assertEquals(HubRef("a/b"), HubRef.parse(" a/b "))
        assertEquals(HubRef("a/b", "v2"), HubRef.parse("a/b@v2"))
        assertEquals(HubRef("a/b"), HubRef.parse("https://huggingface.co/a/b?library=x"))
        assertEquals(HubRef("a/b", "sc_3.10bpw"), HubRef.parse("https://huggingface.co/a/b/tree/sc_3.10bpw"))
        assertEquals(HubRef("a/b"), HubRef.parse("hf.co/a/b/blob/main/config.json"))
        val others = listOf("https://example.com/a/b", "https://huggingface.co/datasets/a")
        for (t in others + listOf("lfm3 hindi", "lfm3", "", "a/b/c", "a b/c")) assertNull(t, HubRef.parse(t))
    }

    @Test
    fun `a search lists only what may fit`() {
        fun hit(id: String, architecture: String, tags: String = "", gated: String = "false") =
            """{"id":"$id","downloads":5,"gated":$gated,"tags":[$tags],"config":{"architectures":["$architecture"]}}"""
        pages["/api/models"] = listOf(
            hit("a/fits", "LlamaForCausalLM"),
            hit("a/scaled", "LlamaForCausalLM"),
            hit("a/packed", "LlamaForCausalLM", """"4-bit""""),
            hit("a/closed", "LlamaForCausalLM", gated = "\"manual\""),
            hit("a/other", "GemmaForCausalLM"),
            hit("a/Qwen4-MLX", "Qwen4MoeForConditionalGeneration")
        ).joinToString(",", "[", "]").toByteArray()
        pages["/a/fits/resolve/main/config.json"] = llama().toByteArray()
        pages["/a/scaled/resolve/main/config.json"] = llama(""","rope_scaling":{"factor":8}""").toByteArray()
        val (hits, others) = HuggingFace(site).search("small & fast", check())
        assertEquals(listOf(Hit("a/fits", 5)), hits)
        assertEquals(5, others)
        assertTrue(asked.first().first.contains("search=small+%26+fast&"))
        assertTrue(asked.none { "packed" in it.first || "closed" in it.first })
    }

    private fun safetensors(tensors: List<TensorSpan>): ByteArray {
        val header = tensors.joinToString(",", "{", "}") {
            """"${it.name}":{"dtype":"${it.type}","shape":${it.shape},"data_offsets":[0,1]}"""
        }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(header.size.toLong()).array())
        out.write(header)
        out.write(ByteArray(3_000_000))
        return out.toByteArray()
    }

    private fun repo(gated: String = "false") {
        fun file(name: String, size: Int, more: String = "") =
            """{"rfilename":"$name","size":$size,"blobId":"git-$name"$more}"""
        val weights = file("model.safetensors", 3_000_500, ""","lfs":{"sha256":"sha-model.safetensors"}""")
        val names = small.keys.map { file(it, 9) } + file("config.json", 300) + weights +
            file("a/b/c.json", 5) + file("bad name.json", 5)
        pages["/api/models/a/fits/revision/main"] =
            """{"sha":"abc123","gated":$gated,"cardData":{"license":"apache-2.0"},"siblings":$names}""".toByteArray()
        small.forEach { (k, v) -> pages["/a/fits/resolve/abc123/$k"] = v.toByteArray() }
        pages["/a/fits/resolve/abc123/config.json"] = llama().toByteArray()
        pages["/a/fits/resolve/abc123/model.safetensors"] = safetensors(llamaTensors())
    }

    @Test
    fun `a model on Hugging Face becomes one that can be added`() {
        repo()
        val c = Candidate.of(HuggingFace(site).open(HubRef("a/fits")), check()) {}
        assertEquals("fits", c.source.name)
        assertEquals("huggingface.co/a/fits", c.source.page)
        assertEquals("apache-2.0", c.source.licence)
        // Pinned to the state that was looked at.
        assertEquals("$site/a/fits/resolve/abc123/", c.source.baseUrl)
        val files = c.source.files.associateBy { it.name }
        assertEquals("sha-model.safetensors", files.getValue("model.safetensors").sha256)
        assertEquals("git-config.json", files.getValue("config.json").gitSha1)
        assertNull(files.getValue("model.safetensors").gitSha1)
        assertEquals("model.safetensors", c.source.files.last().name)
        assertTrue("basic settings" in c.source.about)
        assertTrue(asked.last { "model.safetensors" in it.first }.second!!.startsWith("bytes=0-"))
    }

    @Test
    fun `a model kept in branches names them`() {
        pages["/api/models/a/sizes/revision/main"] = """{"sha":"1","siblings":[{"rfilename":"README.md","size":1}]}"""
            .toByteArray()
        pages["/api/models/a/sizes/refs"] = """{"branches":[{"name":"3bpw"},{"name":"main"}]}""".toByteArray()
        assertTrue("a/sizes@3bpw." in why { HuggingFace(site).open(HubRef("a/sizes")) })
    }

    @Test
    fun `closed and unknown models are refused in words`() {
        repo(gated = "\"auto\"")
        assertTrue("agree to their terms" in why { HuggingFace(site).open(HubRef("a/fits")) })
        assertTrue("no public model" in why { HuggingFace(site).open(HubRef("a/gone")) })
        val away = assertThrows(IOException::class.java) { HuggingFace("http://127.0.0.1:1").open(HubRef("a/b")) }
        assertTrue("online" in away.message!!)
    }

    // --- Files that are already on the phone ---

    @Test
    fun `picked files are copied, and a stopped copy goes on where it was`() {
        val body = ByteArray(3_000_000) { (it * 31).toByte() }
        val f = ModelFile("model.safetensors", body.size.toLong(), remote = "content://x/1")
        val from = Downloader("", tmp.root, sleep = {}) { address ->
            assertEquals("content://x/1", address)
            body.inputStream()
        }
        var rounds = 0
        assertThrows(StoppedException::class.java) { from.fetch(f, {}, {}) { ++rounds < 3 } }
        val had = from.bytesPresent(listOf(f))
        assertTrue(had in 1 until f.size)
        val seen = mutableListOf<Long>()
        from.fetch(f, { seen += it }, {}) { true }
        assertTrue(seen.first() > had)
        assertArrayEquals(body, File(tmp.root, "model.safetensors").readBytes())
    }

    @Test
    fun `a picked file that is gone is given up soon`() {
        var opened = 0
        val from = Downloader("", tmp.root, sleep = {}) {
            opened++
            throw IOException("gone")
        }
        val f = ModelFile("a", 5, remote = "content://x/1")
        assertThrows(IOException::class.java) { from.fetch(f, {}, {}) { true } }
        assertEquals(2, opened)
    }

    @Test
    fun `a model counts as here only with its written files, and can be deleted whole`() {
        val source = Source("own-a", "A", "", listOf(ModelFile("a", 3)), texts = mapOf("chat_template.jinja" to "x"))
        val store = ModelStore(Fit(Kind.DENSE, null, "A", 500).profile(source), tmp.root)
        store.dir.mkdirs()
        File(store.dir, "a").writeText("abc")
        assertFalse(store.downloaded)
        store.writeTexts()
        assertTrue(store.downloaded)
        assertFalse(store.ready)
        store.checked = true
        assertTrue(store.ready)
        assertEquals("a", store.speedTestFile?.name)
        store.delete()
        assertFalse(store.dir.exists())
    }

    // --- What Qwen can do and the others can't ---

    @Test
    fun `a model without tools is told only what was said, in turns`() {
        val step = ToolStep("<tool_call>", "Searched", "result")
        val chat = listOf(
            ChatMessage(true, "Hello", before = listOf("tools", "wishes")),
            ChatMessage(false, "", steps = listOf(step)),
            ChatMessage(true, "Again?", before = listOf("Today is Monday.")),
            ChatMessage(false, "Yes.", steps = listOf(step)),
            ChatMessage(true, "Thanks")
        )
        val said = chat.onlyWords()
        assertEquals(listOf(true, false, true), said.map { it.fromUser })
        assertEquals("Hello\n\nToday is Monday.\n\nAgain?", said[0].text)
        assertEquals(listOf("tools\n\nwishes"), said[0].before)
        assertTrue(said.all { it.steps.isEmpty() && it.thoughts == null })
        // What was read stays the same when the chat goes on, so the engine need not read it again.
        val later = (chat + ChatMessage(false, "Welcome") + ChatMessage(true, "Bye")).onlyWords()
        assertEquals(said, later.take(said.size))
    }

    @Test
    fun `another model has read nothing of the chat yet`() {
        val store = ChatStore(File(tmp.root, "chats"))
        val q = agentTold(qwen4.id)
        val first = Chat(listOf(ChatMessage(true, "Hi"))).briefed(q)
        val chat = first.copy(messages = first.messages + ChatMessage(false, "Hello") + ChatMessage(true, "More"))
        val again = store.load(store.save(chat).id)!!
        assertEquals(q, again.told)
        assertEquals(qwen4.id, again.told!!.model)
        val now = agentTold(lfm3.id).copy(internet = false, knowsInternet = false, day = "")
        val other = again.briefed(now)
        assertFalse(other.told!!.hasTools)
        assertEquals(emptyList<String>(), other.messages.first().before)
    }

    @Test
    fun `a chat from before models were noted goes on as Qwen's`() {
        // As Antar 0.7 wrote it.
        val dir = File(tmp.root, "chats").apply { mkdirs() }
        File(dir, "1798455351828.json").writeText(
            """{"messages":[{"user":true,"text":"Hi","before":["The tools."]},{"user":false,"text":"Hello."}],
            "start":0,"updated":1798462837486,"toldFrom":0,
            "told":{"internet":true,"day":"28 December 2026","knowsInternet":true,"knowsCode":false}}"""
        )
        val old = ChatStore(dir).load("1798455351828")!!
        assertEquals(qwen4.id, old.told!!.model)
        // Nothing is said anew, so what Qwen has read of it, and the file with that, can still be used.
        val on = old.copy(messages = old.messages + ChatMessage(true, "More")).briefed(agentTold(qwen4.id))
        assertEquals(old.messages, on.messages.take(2))
        assertEquals(emptyList<String>(), on.messages.last().before)
    }

    private fun agentTold(model: String) =
        com.kaaldhwani.antar.agent.Told(internet = true, day = "28 December 2026", model = model)

    @Test
    fun `the log of the other engines counts each reply by itself`() {
        val log = EngineLog()
        log.add("VK_PREFILL_GPU_MB on=1")
        log.add("VK_ENGINE_READY cache_mb=3072 hmx_prefill=0")
        log.add("VK_CHAT_DONE generated=9 decode_ms=1000 (9.00 tok/s) mtp_acc=1/2 hits=900 misses=100 logits_sha=off")
        log.forget()
        assertNull(log.loaded)
        assertNull(log.lastReply)
        log.add("VK_CHAT_PROFILE engine=minicpm5-15b load_ms=9 prefill_tokens=40 prefill_ms=1000 prefill_tps=40.00")
        val done = "VK_CHAT_DONE engine=minicpm5-15b generated=20 decode_ms=2000 (10.00 tok/s) hits=300 misses=100"
        repeat(2) {
            log.add(done)
            with(log.lastReply!!) {
                assertEquals(75, cacheHitPercent)
                assertEquals(10.0, tokensPerSecond, 0.0)
                assertEquals(40, promptTokens)
                assertFalse(grouped)
            }
        }
        log.add("VK_CHAT_DONE engine=dense-lfm3 generated=20 decode_ms=1000 (20.00 tok/s) logits_sha=0")
        assertEquals(20.0, log.lastReply!!.tokensPerSecond, 0.0)
    }

    @Test
    fun `chat files are left alone by a model that can't write them`() {
        var able = false
        val states = ChatStates(File(tmp.root, "states"))
        val trust = StateTrust({ "v1|same" }, {})
        val keeper = ChatKeeper(states, trust, { "v1" }, { Long.MAX_VALUE }, { able }) { _, _ -> }
        assertTrue(keeper.settings("1", null).isEmpty())
        assertFalse(keeper.needsCheck)
        keeper.keep("1") { _, _ -> throw AssertionError("nothing may be written") }
        able = true
        assertEquals("v1", keeper.settings("1", null)["TF_VK_STATE_TAG"])
    }

    @Test
    fun `a small model's own numbers pass in a profile file`() {
        val s = com.kaaldhwani.antar.models.ModelSettings("Mine", miniCpm2.tuning, miniCpm2.fixedMb, 0)
        assertEquals(s, ProfileFile.model(ProfileFile.write(s, miniCpm2), miniCpm2))
        assertTrue(Models.listed.all { it.source.about.isNotEmpty() && it.source.licence.isNotEmpty() })
    }

    @Test
    fun `reading a header stops where it ends`() {
        val t = Safetensors.read(safetensors(llamaTensors()).inputStream(), "x")
        assertEquals(llamaTensors().map { it.name to it.shape }, t.tensors.map { it.name to it.shape })
        assertThrows(IOException::class.java) { Safetensors.read("<!doctype html><html>".byteInputStream(), "x") }
    }
}
