package com.kaaldhwani.antar.models

import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import com.kaaldhwani.antar.model.TensorFile
import com.kaaldhwani.antar.model.TensorSpan
import com.kaaldhwani.antar.model.readShardIndex
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Why the engine can't run a model, in words for the person. */
class NoFitException(message: String) : IOException(message)

/** A model that fits. [files]: what the engine needs, by the name it looks for, and where that is in the folder. */
class Checked(val fit: Fit, val files: Map<String, String>, val texts: Map<String, String>)

/**
 * Finds out before anything large is copied whether the engine can run a model, and how. Only the beginnings of the
 * weight files are read: they name every tensor with its type and shape. The engine was made for a few architectures.
 * Given something else it can stop, crash or write nonsense, so whatever isn't surely right is refused.
 *
 * For the three mixture-of-experts kinds, assets/models holds the tensors and numbers of the model Antar knows: a
 * model made from it has the same ones. Of the small kinds the engine takes any size within its limits.
 */
class FitCheck(
    /** The text of assets/models/<name>.txt. */
    private val table: (String) -> String,
    /** All the memory of this phone. */
    private val totalMb: Int
) {
    fun check(folder: ModelFolder, onStep: (String) -> Unit = {}): Checked {
        val names = folder.files.keys
        if ("config.json" !in names) no(whyNoConfig(names))
        val config = json(folder, "config.json")
        val kind = checkConfig(config)
        val (files, texts) = smallFiles(folder)
        onStep("Reading its list of words")
        folder.stream(files.getValue(WORDS)).use(::words)
        onStep("Reading which files it has")
        val shards = shards(folder, kind)
        val tensors = HashMap<String, TensorSpan>()
        shards.forEachIndexed { i, name ->
            onStep("Looking into file ${i + 1} of ${shards.size}")
            folder.header(name).tensors.associateByTo(tensors) { it.name }
        }
        onStep("Comparing its parts with what the engine needs")
        val fit = if (kind == Kind.DENSE) small(config, tensors) else known(kind, tensors)
        val index = INDEX.takeIf { it in names }
        return Checked(fit, files + (listOfNotNull(index) + shards).associateWith { it }, texts)
    }

    /** What config.json alone can tell: enough to leave most models that can't run out of a search. */
    fun checkConfig(config: JSONObject): Kind {
        val architecture = config.architecture
        val kind = kinds[architecture] ?: no(
            "Antar's engine can't run this kind of model (${architecture.ifEmpty { "it doesn't say which" }}). $KNOWS"
        )
        if (kind == Kind.DENSE) {
            val shape = Shape(config, architecture == LFM)
            limits(config, shape)?.let { no("The engine can't run this model: $it. $KNOWS") }
        } else {
            compareNumbers(kind, config)
        }
        return kind
    }

    private val JSONObject.architecture get() = optJSONArray("architectures")?.optString(0).orEmpty()

    private fun whyNoConfig(names: Set<String>) = if (names.any { it.endsWith(".gguf", ignoreCase = true) }) {
        "This is a GGUF model. Antar's engine reads only the original form, with .safetensors files and a config.json."
    } else {
        "There is no config.json here, so this isn't a whole model."
    }

    /** The files besides the weights. */
    private fun smallFiles(folder: ModelFolder): Pair<Map<String, String>, Map<String, String>> {
        val names = folder.files.keys
        val sub = if ("${COMPAT}tokenizer.json" in names) COMPAT else ""
        fun find(name: String) = "$sub$name".takeIf { it in names } ?: name.takeIf { it in names }
        val files = mutableMapOf("config.json" to "config.json")
        for (name in listOf(WORDS, TOKENIZER_CONFIG)) {
            files[name] = find(name) ?: no("Its $name is missing, and the engine needs it.")
        }
        for (name in listOf("generation_config.json", "LICENSE")) find(name)?.let { files[name] = it }
        val template = find(TEMPLATE)
        if (template != null) return files + (TEMPLATE to template) to emptyMap()
        val inside = when (val t = json(folder, files.getValue(TOKENIZER_CONFIG)).opt("chat_template")) {
            is String -> t

            is JSONArray -> List(t.length(), t::getJSONObject).let { all ->
                (all.find { it.optString("name") == "default" } ?: all.firstOrNull())?.optString("template")
            }

            else -> null
        }
        if (inside.isNullOrBlank()) no("It has no chat template, so it wasn't made for conversations.")
        return files to mapOf(TEMPLATE to inside)
    }

    /** Whether the engine knows every step of cutting a text into tokens. It would refuse the rest only at the start. */
    private fun words(input: InputStream) {
        fun JsonReader.types(known: Set<String>) {
            when (peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    beginObject()
                    while (hasNext()) {
                        if (nextName() == "type" && peek() == JsonToken.STRING) {
                            val step = nextString()
                            if (step !in known) no("Its text is cut up in a way the engine can't: $step.")
                        } else {
                            types(known)
                        }
                    }
                    endObject()
                }

                JsonToken.BEGIN_ARRAY -> {
                    beginArray()
                    while (hasNext()) types(known)
                    endArray()
                }

                else -> skipValue()
            }
        }
        try {
            JsonReader(input.reader()).use { r ->
                val left = (wordSteps.keys + "model").toMutableSet()
                r.beginObject()
                while (r.hasNext()) {
                    val name = r.nextName()
                    left -= name
                    val known = wordSteps[name]
                    if (known != null) {
                        r.types(known)
                    } else if (name == "model" && r.peek() == JsonToken.BEGIN_OBJECT) {
                        r.beginObject()
                        while (r.hasNext()) {
                            // Its vocabulary has a hundred thousand entries, so it is passed over.
                            if (r.nextName() != "type") {
                                r.skipValue()
                            } else if (r.nextString() !in wordModels) {
                                no(OTHER_WORDS)
                            } else if (left.isEmpty()) {
                                // The rest, up to 20 MB, is the vocabulary itself.
                                return
                            }
                        }
                        r.endObject()
                    } else {
                        r.skipValue()
                    }
                }
            }
        } catch (e: MalformedJsonException) {
            unread(WORDS, e)
        } catch (e: EOFException) {
            unread(WORDS, e)
        } catch (e: IllegalStateException) {
            unread(WORDS, e)
        }
    }

    private fun shards(folder: ModelFolder, kind: Kind): List<String> {
        val names = folder.files.keys
        val shards = if (INDEX in names) {
            buildSet { readShardIndex(folder.stream(INDEX)) { _, file -> add(file) } }
        } else if (kind == Kind.DENSE && WHOLE in names) {
            setOf(WHOLE)
        } else {
            no("Its $INDEX is missing, and the engine needs it.")
        }
        if (kind != Kind.DENSE && shards.size > MAX_SHARDS) {
            no(
                "It is ${listed(kind).name} in its full size. The engine needs the packed form, like the one in the " +
                    "list."
            )
        }
        if (shards.isEmpty() || shards.size > MAX_SHARDS || !shards.all(plainName::matches)) {
            no("Its weights are split in a way the engine can't read.")
        }
        shards.find { it !in names }?.let { no("$it is missing.") }
        return shards.sorted()
    }

    // --- Mixture-of-experts models, by comparison with the known one ---

    private fun listed(kind: Kind) = when (kind) {
        Kind.QWEN4 -> qwen4
        Kind.MINICPM5 -> miniCpm15
        else -> inklingMini
    }

    private fun rows(kind: Kind) =
        table(kind.name.lowercase()).lines().filter { it.isNotBlank() }.partition { it.startsWith("= ") }

    private fun compareNumbers(kind: Kind, config: JSONObject) {
        val numbers = config.optJSONObject("text_config") ?: config
        for (row in rows(kind).first) {
            val (_, key, value) = row.split(' ')
            val has = numbers.opt(key) ?: continue
            val same = value.toDoubleOrNull()?.let { it == "$has".toDoubleOrNull() } ?: ("$has" == value)
            if (!same) no("It is built like ${listed(kind).name}, but its $key is $has where the engine needs $value.")
        }
    }

    private fun known(kind: Kind, tensors: Map<String, TensorSpan>): Fit {
        val listed = listed(kind)
        val have = tensors.values.groupingBy { "${it.type} ${it.shape.joinToString("x").ifEmpty { "-" }} ${it.kind}" }
            .eachCount()
        val missing = rows(kind).second.filter { row ->
            val (count, what) = row.split(' ', limit = 2)
            have[what] != count.toInt()
        }
        val guesses = missing.none { " mtp." in it }
        missing.find { " mtp." !in it }?.let {
            no(
                "It is ${listed.name} in a form the engine can't read: its parts are packed in another way " +
                    "(${it.substringAfterLast(' ')})."
            )
        }
        val needs = listed.fixedMb + listed.minCacheMb
        if (needs > room) no(tooBig(needs))
        return Fit(kind, listed.name, listed.shortName, listed.fixedMb, guesses = kind == Kind.QWEN4 && guesses)
    }

    /** The name with every number in it left open, so that all layers and experts count as one. */
    private val TensorSpan.kind get() = name.replace(number, "N")

    // --- Small models, by the engine's own limits ---

    private class Shape(val c: JSONObject, val lfm: Boolean) {
        val hidden = c.whole("hidden_size")
        val heads = c.whole("num_attention_heads")
        val kv = c.whole("num_key_value_heads", heads)
        val layers = c.whole("num_hidden_layers")
        val inner = c.whole("intermediate_size")
        val vocab = c.whole("vocab_size")
        val head = c.whole("head_dim", hidden / heads)
        val conv = if (lfm) c.whole("conv_L_cache") else 0
        val types = c.optJSONArray("layer_types")?.let { a -> List(a.length(), a::optString) }.orEmpty()
        val sandwich = lfm && c.optBoolean("use_sandwich_norm")
        val tied = c.optBoolean("tie_word_embeddings", lfm)

        fun isConv(layer: Int) = lfm && types.getOrNull(layer) == "conv"

        private val sizes get() = listOf(hidden, heads, kv, layers, inner, vocab, conv)

        fun sameAs(o: Shape) = lfm == o.lfm && types == o.types && sizes == o.sizes

        private fun JSONObject.whole(key: String, default: Int? = null): Int =
            (opt(key) as? Int)?.takeIf { it > 0 } ?: default.takeIf { isNull(key) }
                ?: throw NoFitException("Its config.json has no usable $key.")
    }

    private fun small(c: JSONObject, tensors: Map<String, TensorSpan>): Fit {
        val s = Shape(c, c.architecture == LFM)
        for ((name, shape) in needed(s, "lm_head.weight" in tensors)) {
            val t = tensors[name] ?: no("The engine can't read this model: it has no $name.")
            val exact = t.shape == shape || (name.endsWith("conv.conv.weight") && t.size == s.hidden * s.conv)
            if (!exact) no("The engine can't read this model: its $name has another shape than its config.json says.")
            if (t.type !in floats || (name == EMBED && t.type != "BF16")) {
                no(
                    "Its weights are stored as ${t.type}. For a small model the engine needs the original BF16 form, " +
                        "not a shrunken one: it shrinks them itself."
                )
            }
        }
        val bits = listOf(8, 4).find { memoryMb(s, it) <= room } ?: no(tooBig(memoryMb(s, 4)))
        val like = listOf(miniCpm2 to CPM2_SHAPE, lfm3 to LFM3_SHAPE).find { (_, shape) ->
            s.sameAs(Shape(JSONObject(shape), "conv_L_cache" in shape))
        }?.first
        return Fit(
            Kind.DENSE,
            like?.name.takeIf { bits == 8 },
            like?.shortName ?: if (s.lfm) "LFM3" else "The model",
            memoryMb(s, bits),
            bits
        )
    }

    /** What is beyond the engine, or null. The same checks as in its own code, vk_dense.zig. */
    private fun limits(c: JSONObject, s: Shape): String? {
        val rope = c.optJSONObject("rope_parameters")
        val scaled = c.opt("rope_scaling").let { it != null && it != JSONObject.NULL } ||
            rope?.let { r ->
                r.keys().asSequence().mapNotNull(r::optJSONObject).plus(r)
                    .any { it.optString("rope_type", "default") != "default" }
            } == true
        val kinds = setOf("conv", "full_attention", "sliding_attention")
        val reach = c.optInt("max_position_embeddings", CONTEXT)
        return when {
            reach < CONTEXT -> "it can follow only $reach tokens at once"
            s.head != HEAD -> "its attention heads are ${s.head} wide, not $HEAD"
            s.hidden % HEAD != 0 || s.inner % HEAD != 0 -> "its width is not a multiple of $HEAD"
            s.heads % s.kv != 0 -> "its attention heads don't divide evenly"
            s.layers > MAX_LAYERS -> "it has ${s.layers} layers, more than $MAX_LAYERS"
            scaled -> "it stretches its positions (rope scaling)"
            listOf("attention_bias", "mlp_bias", "conv_bias").any { c.optBoolean(it) } -> "it has bias weights"
            c.optString("hidden_act", "silu") != "silu" -> "it uses ${c.optString("hidden_act")} instead of silu"
            s.lfm && s.conv !in 2..8 -> "its convolutions are ${s.conv} wide"
            s.lfm && (s.types.size != s.layers || s.types.any { it !in kinds }) -> "it has layers of an unknown kind"
            s.lfm && rope == null -> "its config.json has no rope_parameters"
            !s.lfm && rope != null && c.isNull("rope_theta") -> "its config.json gives its positions in a newer way"
            else -> null
        }
    }

    /** Every tensor the engine will ask for, with its shape. */
    private fun needed(s: Shape, ownOutput: Boolean) = buildMap {
        val h = s.hidden
        put(EMBED, listOf(s.vocab, h))
        put(if (s.lfm) "model.embedding_norm.weight" else "model.norm.weight", listOf(h))
        if (!s.tied && ownOutput) put("lm_head.weight", listOf(s.vocab, h))
        for (i in 0 until s.layers) {
            val at = "model.layers.$i."
            val (first, second) = if (s.lfm) "operator_norm" to "ffn_norm" else INPUT_NORM to "post_attention_layernorm"
            put("$at$first.weight", listOf(h))
            put("$at$second.weight", listOf(h))
            if (s.sandwich) {
                put("${at}post_operator_norm.weight", listOf(h))
                put("${at}post_ffn_norm.weight", listOf(h))
            }
            val (gate, up, down) = if (s.lfm) lfmNames else llamaNames
            put("$at$gate.weight", listOf(s.inner, h))
            put("$at$up.weight", listOf(s.inner, h))
            put("$at$down.weight", listOf(h, s.inner))
            if (s.isConv(i)) {
                put("${at}conv.in_proj.weight", listOf(3 * h, h))
                put("${at}conv.out_proj.weight", listOf(h, h))
                put("${at}conv.conv.weight", listOf(h, 1, s.conv))
                continue
            }
            put("${at}self_attn.q_proj.weight", listOf(s.heads * HEAD, h))
            put("${at}self_attn.k_proj.weight", listOf(s.kv * HEAD, h))
            put("${at}self_attn.v_proj.weight", listOf(s.kv * HEAD, h))
            put("${at}self_attn.o_proj.weight", listOf(h, s.heads * HEAD))
            if (s.lfm) {
                put("${at}self_attn.gate_proj.weight", listOf(s.heads, h))
                put("${at}self_attn.q_norm.weight", listOf(HEAD))
                put("${at}self_attn.k_norm.weight", listOf(HEAD))
            }
        }
    }

    /** The engine's own sum: the weights with their scales, what it remembers of the chat, and room to work. */
    private fun memoryMb(s: Shape, bits: Int): Int {
        val h = s.hidden.toLong()
        var weights = s.vocab * h
        var chat = 0L
        for (i in 0 until s.layers) {
            weights += 3 * s.inner * h
            if (s.isConv(i)) {
                weights += 4 * h * h
            } else {
                val rows = (s.heads + 2 * s.kv) * HEAD + if (s.lfm) s.heads else 0
                weights += rows * h + h * s.heads * HEAD
                chat += 4L * CONTEXT * s.kv * HEAD
            }
        }
        return ((weights * bits / 8 + weights / 16 + chat) shr 20).toInt() + WORK_MB
    }

    /** What a model may take for good, so that Android and the app keep theirs. */
    private val room get() = totalMb * ROOM_PERCENT / 100

    private fun tooBig(mb: Int) = "It is too big for this phone: while it runs it takes about %.1f GB of memory, and "
        .format(mb / 1024.0) + "a model can have about %.1f GB here.".format(room / 1024.0)

    private val TensorSpan.size get() = shape.fold(1) { a, b -> a * b }

    private fun json(folder: ModelFolder, name: String) = try {
        JSONObject(folder.text(name))
    } catch (e: JSONException) {
        unread(name, e)
    }

    private fun unread(name: String, e: Exception): Nothing =
        throw NoFitException("Its $name can't be read.").apply { initCause(e) }

    private fun no(why: String): Nothing = throw NoFitException(why)

    companion object {
        const val TEMPLATE = "chat_template.jinja"
        private const val INDEX = "model.safetensors.index.json"
        private const val WHOLE = "model.safetensors"
        private const val WORDS = "tokenizer.json"
        private const val TOKENIZER_CONFIG = "tokenizer_config.json"
        private const val OTHER_WORDS = "Its list of words is of a kind the engine can't read."

        /** What the engine's tokenizer knows (core/tokenizer/steps.zig and model.zig). */
        private val wordModels = setOf("BPE", "Unigram", "WordPiece", "WordLevel")
        private val wordSteps = mapOf(
            "normalizer" to
                setOf("Sequence", "NFC", "NFD", "NFKC", "NFKD", "Replace", "Prepend", "Precompiled", "Strip"),
            "pre_tokenizer" to setOf("Sequence", "Split", "ByteLevel", "Metaspace", "WhitespaceSplit", "Digits"),
            "decoder" to
                setOf("Sequence", "ByteLevel", "ByteFallback", "Fuse", "Replace", "Strip", "Metaspace", "WordPiece")
        )

        /** Where the engine's makers put a tokenizer that has another form in the model itself. */
        private const val COMPAT = "tokenizer-compat/"
        private const val EMBED = "model.embed_tokens.weight"
        private const val INPUT_NORM = "input_layernorm"
        private const val LFM = "Lfm3ForCausalLM"
        private const val HEAD = 128
        private const val MAX_LAYERS = 64
        private const val MAX_SHARDS = 32
        private const val WORK_MB = 64
        private const val ROOM_PERCENT = 40
        private const val KNOWS =
            "It runs Qwen 4 35B, MiniCPM5, Inkling 2 Mini, LFM3 and small models built like Llama."

        /** The architectures the engine knows, as config.json names them. */
        val kinds = mapOf(
            "Qwen4MoeForConditionalGeneration" to Kind.QWEN4,
            "MiniCPM5MoEForCausalLM" to Kind.MINICPM5,
            "Inkling2LoopForConditionalGeneration" to Kind.INKLING2,
            "LlamaForCausalLM" to Kind.DENSE,
            LFM to Kind.DENSE
        )
        private val number = Regex("""(?<=[._])\d+(?=[._]|$)""")
        private val floats = setOf("BF16", "F16", "F32")
        private val plainName = Regex("[A-Za-z0-9._-]+")
        private val llamaNames = Triple("mlp.gate_proj", "mlp.up_proj", "mlp.down_proj")
        private val lfmNames = Triple("feed_forward.w1", "feed_forward.w3", "feed_forward.w2")

        /** The shapes of the listed small models, to know a model made from them. */
        private const val CPM2_SHAPE = """{"hidden_size":2048,"num_attention_heads":16,"num_key_value_heads":2,
            "num_hidden_layers":42,"intermediate_size":6144,"vocab_size":130560,"head_dim":128}"""
        private const val LFM3_SHAPE = """{"hidden_size":2048,"num_attention_heads":16,"num_key_value_heads":4,
            "num_hidden_layers":24,"intermediate_size":7680,"vocab_size":128000,"head_dim":128,"conv_L_cache":7,
            "layer_types":["conv","conv","full_attention","conv","sliding_attention","conv","full_attention","conv",
            "sliding_attention","conv","full_attention","conv","sliding_attention","conv","full_attention","conv",
            "sliding_attention","conv","full_attention","conv","sliding_attention","conv","full_attention","conv"]}"""
    }
}
