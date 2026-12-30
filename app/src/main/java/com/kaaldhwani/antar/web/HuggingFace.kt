package com.kaaldhwani.antar.web

import com.kaaldhwani.antar.model.ModelFile
import com.kaaldhwani.antar.model.Safetensors
import com.kaaldhwani.antar.models.FitCheck
import com.kaaldhwani.antar.models.Kind
import com.kaaldhwani.antar.models.ModelOrigin
import com.kaaldhwani.antar.models.NoFitException
import com.kaaldhwani.antar.readUpTo
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A model's address on Hugging Face. [revision]: a branch or commit. */
data class HubRef(val repo: String, val revision: String = "main") {
    companion object {
        private val address = Regex("""(?:https?://)?(?:www\.)?(?:huggingface\.co|hf\.co)/(.+)""")
        private val repo = Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+")
        private val branch = Regex("[A-Za-z0-9._-]+")

        /** Reads "maker/model", "maker/model@branch" or a link; null for anything else, such as words to search. */
        fun parse(text: String): HubRef? {
            val t = text.trim()
            val link = address.matchEntire(t)?.groupValues?.get(1)?.substringBefore('?')?.substringBefore('#')
            val parts = (link ?: t).trimEnd('/').split('/')
            val at = when {
                link != null && parts.size >= 4 && parts[2] in setOf("tree", "blob", "resolve") -> parts[3]
                link == null && parts.size == 2 -> parts[1].substringAfter('@', "main")
                parts.size >= 2 -> "main"
                else -> return null
            }
            if (link == null && parts.size != 2) return null
            val name = "${parts[0]}/${parts[1].substringBefore('@')}"
            return HubRef(name, at).takeIf {
                repo.matches(name) && branch.matches(at) && parts[0] !in setOf("datasets", "spaces", "models")
            }
        }
    }
}

/** A model that a search found. */
data class Hit(val repo: String, val downloads: Int)

/**
 * Finds models on Hugging Face and looks into them. It works only on what the person typed in the list of models, so
 * the switch that lets the model itself online has no say here. Nothing about the person, the phone or the chats is
 * sent, and no account is used.
 */
class HuggingFace(private val site: String = "https://huggingface.co") {
    /** The models for [words] that this engine could run, and how many others there were. The most used come first. */
    fun search(words: String, check: FitCheck): Pair<List<Hit>, Int> {
        val wanted = listOf("config", "downloads", "gated", "tags").joinToString("") { "&expand%5B%5D=$it" }
        val query = "search=${encode(words)}&filter=safetensors&sort=downloads&direction=-1&limit=$LOOKED_AT$wanted"
        val all = json("$site/api/models?$query") { JSONArray(it) }
        val likely = List(all.length(), all::getJSONObject).filter(::mayFit).take(MAX_CHECKED)
        val pool = Executors.newFixedThreadPool(CHECKS_AT_ONCE)
        try {
            val fits = pool.invokeAll(likely.map { m -> Callable { fits(m.getString("id"), check) } }).map { it.get() }
            val hits = likely.filterIndexed { i, _ -> fits[i] }.map { Hit(it.getString("id"), it.optInt("downloads")) }
            return hits to all.length() - hits.size
        } finally {
            pool.shutdownNow()
        }
    }

    /** What the search result itself says: the kind of model, and whether it is packed in a way the engine reads. */
    private fun mayFit(m: JSONObject): Boolean {
        val architecture = m.optJSONObject("config")?.optJSONArray("architectures")?.optString(0)
        val tags = m.optJSONArray("tags")?.let { a -> List(a.length(), a::optString) }.orEmpty()
        val words = (tags + m.getString("id")).joinToString(" ").lowercase()
        if (m.opt("gated") != false) return false
        return when (FitCheck.kinds[architecture]) {
            null -> false
            Kind.DENSE -> packed.none { it in words }
            Kind.INKLING2 -> "exl3" in words
            else -> "nvfp4" in words
        }
    }

    private fun fits(repo: String, check: FitCheck) = try {
        check.checkConfig(json("$site/$repo/resolve/main/config.json") { JSONObject(it) })
        true
    } catch (_: IOException) {
        false
    }

    /** Some makers keep each size of a model on a branch of its own, and nothing on the main one. */
    private fun versions(repo: String) {
        val branches = json("$site/api/models/$repo/refs") { JSONObject(it).getJSONArray("branches") }
        val names = List(branches.length()) { branches.getJSONObject(it).getString("name") } - "main"
        if (names.isEmpty()) return
        val all = names.take(MAX_NAMED).joinToString(", ") { "$repo@$it" }
        throw NoFitException("It comes in several versions. Search for one of these names instead: $all.")
    }

    fun open(ref: HubRef): ModelOrigin {
        val o = try {
            json("$site/api/models/${ref.repo}/revision/${ref.revision}?blobs=true") { JSONObject(it) }
        } catch (e: StatusException) {
            throw if (e.status == HttpURLConnection.HTTP_UNAUTHORIZED || e.status == HttpURLConnection.HTTP_NOT_FOUND) {
                NoFitException("There is no public model \"${ref.repo}\" on Hugging Face.")
            } else {
                e
            }
        }
        if (o.opt("gated").let { it != null && it != false }) {
            throw NoFitException(
                "Its makers want you to sign in and agree to their terms first. You can do that in a browser, " +
                    "download the model there, and then pick its folder here."
            )
        }
        val repo = Repo(site, ref.repo, o)
        if ("config.json" !in repo.files && ref.revision == HubRef(ref.repo).revision) versions(ref.repo)
        return repo
    }

    private inner class Repo(site: String, override val place: String, o: JSONObject) : ModelOrigin {
        private val entries = o.getJSONArray("siblings").let { a -> List(a.length(), a::getJSONObject) }
            .filter { path.matches(it.getString("rfilename")) }.associateBy { it.getString("rfilename") }

        // The exact state that was looked at: what the makers change later can't slip into a download.
        override val baseUrl = "$site/$place/resolve/${o.getString("sha")}/"
        override val name = place.substringAfter('/')
        override val page = "huggingface.co/$place"
        override val licence = o.optJSONObject("cardData").let { c ->
            c?.optString("license_name")?.ifEmpty { null } ?: c?.opt("license")?.toString() ?: "not given"
        }
        override val files = entries.mapValues { it.value.optLong("size") }

        override fun text(name: String) = get(baseUrl + name).use { it.readUpTo(MAX_TEXT).decodeToString() }

        override fun stream(name: String) = get(baseUrl + name)

        override fun header(name: String) = Safetensors.read(get(baseUrl + name, HEADER), name)

        override fun file(name: String, path: String): ModelFile {
            val e = entries.getValue(path)
            val sha256 = e.optJSONObject("lfs")?.optString("sha256")?.ifEmpty { null }
            return ModelFile(name, files.getValue(path), sha256, e.optString("blobId").takeIf { sha256 == null }, path)
        }
    }

    private class StatusException(val status: Int) : IOException("Hugging Face answered with error $status.")

    private fun <T> json(url: String, read: (String) -> T): T = try {
        read(get(url).use { it.readUpTo(MAX_TEXT).decodeToString() })
    } catch (e: JSONException) {
        throw IOException("Hugging Face answered in a way Antar can't read.", e)
    }

    /** [range]: only this part, for a file of many gigabytes. */
    private fun get(url: String, range: String? = null): InputStream {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("Accept-Encoding", "identity")
        range?.let { conn.setRequestProperty("Range", it) }
        val status = try {
            conn.responseCode
        } catch (e: IOException) {
            conn.disconnect()
            throw IOException("Hugging Face can't be reached. Is the phone online?", e)
        }
        if (status !in 200..299) {
            conn.disconnect()
            throw StatusException(status)
        }
        // Closing alone would first read on to the end.
        return object : FilterInputStream(conn.inputStream) {
            override fun close() = conn.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000
        const val LOOKED_AT = 100
        const val MAX_CHECKED = 24
        const val CHECKS_AT_ONCE = 6
        const val MAX_TEXT = 64_000_000

        /** How many versions of a model are named to choose from. */
        const val MAX_NAMED = 8
        const val HEADER = "bytes=0-67108871"
        val path = Regex("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)?")

        /** Forms of a small model that the engine can't read, as makers mark them. */
        val packed =
            listOf("mlx", "-bit", "4bit", "6bit", "8bit", "bnb", "gptq", "awq", "fp8", "nvfp4", "int4", "int8", "exl3")

        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}
