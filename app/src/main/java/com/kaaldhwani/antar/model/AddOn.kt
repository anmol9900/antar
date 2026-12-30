package com.kaaldhwani.antar.model

import com.kaaldhwani.antar.engine.NativeEngine
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class AddOnInfo(
    val name: String,
    val on: Boolean,
    val parts: Int,
    /** Size of the change next to the weights it changes, in percent. */
    val strengthPercent: Double,
    /** How many of the changed parts' weights come out different in the 4 bits the engine keeps. */
    val changedPercent: Double
)

/** One matrix of the model, and the two small ones that change it. */
class AddOnPart(val file: File, val base: TensorSpan, val a: TensorSpan, val b: TensorSpan)

/**
 * A model's add-on slot. An add-on (a LoRA) is a small file that changes how the model answers. It is worked into
 * copies of the weights it changes, once, and the engine loads those copies in place of the model's own. The model's
 * files are never touched, so switching it off gives the plain model back.
 */
class AddOnSlot(private val dir: File) {
    private val note = File(dir, "add-on.json")
    private val merged = File(dir, "merged.safetensors")

    /** The file the person picked, while it is being worked in. */
    val incoming = File(dir, "incoming.safetensors")

    /** What the engine should load, or null when the slot is empty or switched off. */
    val activePath get() = info()?.takeIf { it.on }?.let { merged.path }

    val usedBytes get() = merged.length()

    fun info(): AddOnInfo? {
        if (!merged.exists()) return null
        return try {
            JSONObject(note.readText()).run {
                AddOnInfo(
                    getString("name"),
                    getBoolean("on"),
                    getInt("parts"),
                    getDouble("strength"),
                    getDouble("changed")
                )
            }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    fun turn(on: Boolean) = info()?.let { save(it.copy(on = on)) }

    fun remove() {
        empty()
        cleanUp()
    }

    private fun empty() {
        note.delete()
        merged.delete()
    }

    /** Leftovers of an upload that failed or was cut off. */
    fun cleanUp() {
        incoming.delete()
        File(dir, PART).delete()
    }

    /** Works [incoming] into the model in [modelDir] and replaces what was in the slot. It starts switched on. */
    fun build(name: String, modelDir: File, target: (String) -> String?, onProgress: (Int, Int) -> Boolean) {
        val file = Safetensors.read(incoming)
        val parts = match(file, tensorsOf(modelDir), target)
        val scale = scaleOf(file, parts)
        val header = header(parts)
        val size = header.size + parts.sumOf { it.base.end - it.base.start }
        if (dir.usableSpace < size + SPARE_BYTES) {
            throw IOException("This upgrade needs ${"%.1f".format((size + SPARE_BYTES) / 1e9)} GB of free storage.")
        }
        val out = File(dir, PART)
        out.writeBytes(header)
        RandomAccessFile(out, "rw").use { it.setLength(size) }
        val stats = DoubleArray(4)
        var at = header.size.toLong()
        parts.forEachIndexed { i, p ->
            if (!onProgress(i, parts.size)) throw StoppedException()
            val (rows, cols) = p.base.shape
            val rc = NativeEngine.mergeAddOn(
                p.file.path,
                incoming.path,
                out.path,
                longArrayOf(p.base.start, p.a.start, p.b.start, at),
                intArrayOf(rows, cols, p.a.shape[0], if (p.a.type == "F32") 1 else 0),
                scale,
                stats
            )
            if (rc == NOT_A_NUMBER) throw IOException("The upgrade file is damaged: ${p.a.name} holds invalid numbers.")
            if (rc != 0) throw IOException("Working in ${p.base.name} failed (${-rc})")
            at += p.base.end - p.base.start
        }
        RandomAccessFile(out, "rw").use { it.fd.sync() }
        empty()
        if (!out.renameTo(merged)) throw IOException("The upgrade could not be saved.")
        save(
            AddOnInfo(
                name,
                on = true,
                parts = parts.size,
                strengthPercent = if (stats[0] > 0) 100 * sqrt(stats[1] / stats[0]) else 0.0,
                changedPercent = if (stats[3] > 0) 100 * stats[2] / stats[3] else 0.0
            )
        )
        incoming.delete()
    }

    private fun save(i: AddOnInfo) {
        val json = JSONObject().put("name", i.name).put("on", i.on).put("parts", i.parts)
            .put("strength", i.strengthPercent).put("changed", i.changedPercent)
        val tmp = File(dir, "add-on.tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(note)) throw IOException("The upgrade's switch could not be saved.")
    }

    fun prepare() {
        dir.mkdirs()
        cleanUp()
    }

    companion object {
        private const val PART = "merged.part"
        private const val SPARE_BYTES = 1_000_000_000L
        private const val NOT_A_NUMBER = -33 // -EDOM
        private const val MAX_RANK = 512
        private val half = Regex("""^(?:base_model\.model\.)?(.+)\.lora_([AB])(?:\.default)?(?:\.weight)?$""")

        private fun tensorsOf(modelDir: File): Map<String, Pair<File, TensorSpan>> =
            modelDir.listFiles().orEmpty().filter { it.name.startsWith("model") && it.extension == "safetensors" }
                .flatMap { f -> Safetensors.spans(f).map { it.name to (f to it) } }.toMap()

        /** Pairs each A with its B and finds the matrix they change. All must fit, or the file is for another model. */
        fun match(
            file: TensorFile,
            model: Map<String, Pair<File, TensorSpan>>,
            target: (String) -> String?
        ): List<AddOnPart> {
            val halves = file.tensors.groupBy { half.matchEntire(it.name)?.groupValues?.get(1) }
            halves[null]?.first()?.let {
                throw IOException("This is not an upgrade Antar can use: it holds ${it.name}.")
            }
            if (halves.isEmpty()) throw IOException("This upgrade file is empty.")
            return halves.map { (stem, pair) ->
                val a = pair.singleOrNull { half.matchEntire(it.name)!!.groupValues[2] == "A" }
                val b = pair.singleOrNull { half.matchEntire(it.name)!!.groupValues[2] == "B" }
                if (a == null || b == null) throw IOException("The upgrade file is missing half of $stem.")
                val name = target(stem!!) ?: throw IOException("This upgrade changes $stem, which Antar keeps packed.")
                val (where, base) = model[name]
                    ?: throw IOException("This upgrade is for another model: no $name here.")
                val fits = base.type == "BF16" && base.shape.size == 2 && a.shape.size == 2 && b.shape.size == 2 &&
                    a.shape[1] == base.shape[1] && b.shape[0] == base.shape[0] && a.shape[0] == b.shape[1] &&
                    a.shape[0] in 1..MAX_RANK && base.shape.all { it > 0 }
                if (!fits) throw IOException("This upgrade doesn't fit this model: $stem has another size.")
                val bytes = mapOf("BF16" to 2L, "F32" to 4L)[a.type]
                if (bytes == null ||
                    b.type != a.type
                ) {
                    throw IOException("The upgrade's numbers are ${a.type}; Antar reads BF16 and F32.")
                }
                val whole = listOf(a to bytes, b to bytes, base to 2L).all { (t, n) ->
                    t.start >= 8 && t.end - t.start == n * t.shape[0] * t.shape[1]
                }
                if (!whole) throw IOException("The upgrade file is damaged at $stem.")
                AddOnPart(where, base, a, b)
            }
        }

        /** The strength its makers chose: alpha over rank. Guessing it would quietly spoil the model. */
        fun scaleOf(file: TensorFile, parts: List<AddOnPart>): Float {
            val alpha = (file.facts["alpha"] ?: file.facts["lora_alpha"])?.toFloatOrNull()
                ?: throw IOException("The upgrade file doesn't say how strongly to apply it (alpha).")
            val rank = parts.map { it.a.shape[0] }.distinct().singleOrNull()
                ?: throw IOException("The upgrade file mixes different ranks, which Antar can't use yet.")
            val scale = alpha / rank
            if (!(scale > 0 && scale <= 16)) {
                throw IOException(
                    "The upgrade's strength ($alpha over $rank) makes no sense."
                )
            }
            return scale
        }

        /** The merged file's beginning: the model's own names, types and shapes. */
        fun header(parts: List<AddOnPart>): ByteArray {
            val json = JSONObject()
            var at = 0L
            for (p in parts) {
                val end = at + p.base.end - p.base.start
                json.put(
                    p.base.name,
                    JSONObject().put("dtype", p.base.type).put("shape", JSONArray(p.base.shape))
                        .put("data_offsets", JSONArray(listOf(at, end)))
                )
                at = end
            }
            val text = json.toString().replace("\\/", "/").toByteArray()
            val padded = text + ByteArray((8 - text.size % 8) % 8) { ' '.code.toByte() }
            return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(padded.size.toLong()).array() + padded
        }
    }
}
