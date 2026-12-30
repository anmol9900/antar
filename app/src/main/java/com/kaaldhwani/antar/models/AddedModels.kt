package com.kaaldhwani.antar.models

import com.kaaldhwani.antar.model.ModelFile
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The kinds of models the engine can open. */
enum class Kind { QWEN4, MINICPM5, INKLING2, DENSE }

/** How the engine runs a model that the person added, as [FitCheck] found it. */
data class Fit(
    val kind: Kind,
    /** The listed model whose settings it shares, by name. Null: basic settings. */
    val settingsOf: String?,
    val shortName: String,
    val fixedMb: Int,
    val bits: Int = 8,
    val guesses: Boolean = false
) {
    fun profile(source: Source) = when (kind) {
        Kind.QWEN4 -> qwen4(source, guesses)
        Kind.MINICPM5 -> miniCpm5(source)
        Kind.INKLING2 -> inkling2(source)
        Kind.DENSE -> dense(source, shortName, fixedMb, bits)
    }
}

/** The models the person added, one small file each. Their weights lie with those of all other models. */
class AddedModels(private val dir: File) {
    fun all(): List<ModelProfile> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .sortedBy { it.lastModified() }.mapNotNull {
            try {
                read(JSONObject(it.readText()))
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }

    fun add(source: Source, fit: Fit): ModelProfile {
        dir.mkdirs()
        val file = File(dir, "${source.id}.json")
        val tmp = File(dir, "${source.id}.tmp")
        tmp.writeText(write(source, fit).toString())
        if (!tmp.renameTo(file)) throw IOException("The model could not be added to the list.")
        return fit.profile(source)
    }

    fun remove(id: String) {
        File(dir, "$id.json").delete()
    }

    private fun write(s: Source, f: Fit) = JSONObject()
        .put("id", s.id).put("name", s.name).put("base", s.baseUrl).put("page", s.page).put("licence", s.licence)
        .put("about", s.about).put("texts", JSONObject(s.texts))
        .put(
            "files",
            JSONArray(
                s.files.map {
                    JSONObject().put("name", it.name).put("size", it.size).put("sha256", it.sha256)
                        .put("git", it.gitSha1).put("remote", it.remote)
                }
            )
        )
        .put("kind", f.kind.name).put("like", f.settingsOf).put("short", f.shortName).put("fixed_mb", f.fixedMb)
        .put("bits", f.bits).put("guesses", f.guesses)

    private fun read(o: JSONObject): ModelProfile {
        fun text(of: JSONObject, key: String) = if (of.has(key)) of.getString(key) else null
        val files = o.getJSONArray("files")
        val texts = o.getJSONObject("texts")
        val fit = Fit(
            Kind.valueOf(o.getString("kind")),
            text(o, "like"),
            o.getString("short"),
            o.getInt("fixed_mb"),
            o.getInt("bits"),
            o.getBoolean("guesses")
        )
        return fit.profile(
            Source(
                o.getString("id"),
                o.getString("name"),
                o.getString("base"),
                List(files.length()) { i ->
                    files.getJSONObject(i).let {
                        ModelFile(
                            it.getString("name"),
                            it.getLong("size"),
                            text(it, "sha256"),
                            text(it, "git"),
                            it.getString("remote")
                        )
                    }
                },
                text(o, "page"),
                o.getString("licence"),
                o.getString("about"),
                texts.keys().asSequence().associateWith(texts::getString),
                added = true,
                settingsOf = fit.settingsOf
            )
        )
    }

    companion object {
        private const val ID_CHARS = 48

        /**
         * A folder name made from [name]. [from], where the model comes from, tells two of the same name apart, and
         * keeps them all apart from the listed ones.
         */
        fun idFor(name: String, from: String): String {
            val plain = name.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("")
            val short = plain.replace(Regex("-+"), "-").trim('-').take(ID_CHARS).ifEmpty { "model" }
            return "own-$short-%08x".format(from.hashCode())
        }
    }
}
