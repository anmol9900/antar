package com.kaaldhwani.antar.web

import com.kaaldhwani.antar.model.StoppedException
import java.io.IOException
import java.net.URI
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** No search service answered. [offline] when none could even be found, so the phone itself has no connection. */
class NoSearchException(val offline: Boolean, cause: Throwable?) : IOException("No web search answered.", cause)

/**
 * Search over the whole web, through services made for AI models that answer without an account. Each has its limits,
 * so there is always a next one. They answer with passages from the pages, not only their names.
 */
object WebSearch {
    // A phone reads about 13 to 20 tokens a second: each result here costs some six seconds.
    private const val KEEP = 3
    private const val LETTERS = 320
    private const val REST_MS = 10 * 60_000L
    private const val GOAL = "Reliable, official and recent sources first, from different publishers. " +
        "Pull out the exact facts, figures and dates."

    enum class Service(val title: String, address: String) {
        PARALLEL("Parallel", "https://search.parallel.ai/mcp"),
        EXA("Exa", "https://mcp.exa.ai/mcp");

        internal val address = Address(URI(address))
    }

    /** One service's go: what happened is "ok", "limit", "refused 403" or the kind of failure. */
    data class Go(val service: Service, val seconds: Double, val what: String)

    private data class Result(val title: String, val url: String, val date: String?, val text: String)

    private class LimitException : IOException("limit")

    /** Services that said "too often", and until when they are asked last. */
    private val resting = ConcurrentHashMap<Service, Long>()

    /** Parallel wants one random number for searches that belong together. It says nothing about the person. */
    private val session = UUID.randomUUID().toString()

    fun search(web: Web, words: String, key: String?, keepGoing: () -> Boolean, onGo: (Go) -> Unit = {}): String {
        val now = System.currentTimeMillis()
        val order = Service.entries.sortedBy {
            when {
                it == Service.EXA && key != null -> 0
                (resting[it] ?: 0) > now -> 2
                else -> 1
            }
        }
        var offline = true
        var problem: IOException? = null
        for (s in order) {
            val start = System.nanoTime()
            fun went(what: String) = onGo(Go(s, (System.nanoTime() - start) / 1e9, what))
            try {
                val found = ask(web, s, words, key.takeIf { s == Service.EXA }, keepGoing)
                went("ok")
                resting.remove(s)
                return found
            } catch (e: StoppedException) {
                throw e
            } catch (e: IOException) {
                val limit = e is LimitException || (e as? RefusedException)?.code == 429
                if (limit) resting[s] = now + REST_MS
                if (e.cause !is UnknownHostException) offline = false
                went(
                    when {
                        limit -> "limit"
                        e is RefusedException -> "refused ${e.code}"
                        else -> (e.cause ?: e).javaClass.simpleName
                    }
                )
                problem = e
            }
        }
        throw NoSearchException(offline, problem)
    }

    internal fun forgetRests() = resting.clear()

    private fun ask(web: Web, s: Service, words: String, key: String?, keepGoing: () -> Boolean): String {
        val (tool, args) = when (s) {
            Service.PARALLEL ->
                "web_search" to JSONObject().put("objective", "$words. $GOAL")
                    .put("search_queries", JSONArray(listOf(words))).put("session_id", session)

            Service.EXA ->
                "web_search_exa" to JSONObject().put("query", words).put("numResults", KEEP + 1).put("objective", GOAL)
        }
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
            .put("params", JSONObject().put("name", tool).put("arguments", args))
        val answer = web.post(s.address, body.toString(), key?.let { "x-api-key" to it }, keepGoing)
        val results = try {
            val text = unpack(answer)
            if (s == Service.PARALLEL) parallel(text) else exa(text)
        } catch (e: JSONException) {
            throw IOException("${s.title} gave an answer Antar can't read.", e)
        }
        return results.take(KEEP).joinToString("\n\n") { r ->
            val date = r.date?.let { ", $it" + age(it) }.orEmpty()
            "- ${r.title.take(100)} (${r.url}$date)\n${best(r.text, words, LETTERS)}"
        }
    }

    /** How old something is, in words: the model is bad at counting days, and calls last week's news today's. */
    internal fun age(date: String): String = try {
        when (val days = ChronoUnit.DAYS.between(LocalDate.parse(date), today())) {
            in Long.MIN_VALUE..-1 -> ""
            0L -> ", today"
            1L -> ", 1 day old"
            in 2..60 -> ", $days days old"
            in 61..729 -> ", ${days / 30} months old"
            else -> ", ${days / 365} years old"
        }
    } catch (_: DateTimeParseException) {
        ""
    }

    internal var today: () -> LocalDate = LocalDate::now

    /** The answer comes as a stream of events or as plain JSON, with the service's own text inside. */
    private fun unpack(answer: String): String {
        val json = answer.lines().lastOrNull { it.startsWith("data:") }?.removePrefix("data:") ?: answer
        val o = JSONObject(json)
        // Services put their limits into an ordinary answer, each in its own words.
        val limit = Regex("(?i)rate.?limit|too many requests|quota")
        if (o.has("error")) {
            throw if (limit.containsMatchIn(o.get("error").toString())) LimitException() else IOException("error")
        }
        val result = o.getJSONObject("result")
        val text = result.getJSONArray("content").getJSONObject(0).getString("text")
        if (result.optJSONObject("_meta")?.optBoolean("ai.exa/rateLimited") == true) throw LimitException()
        if (result.optBoolean("isError")) {
            throw if (limit.containsMatchIn(text)) LimitException() else IOException("error")
        }
        return text
    }

    private fun parallel(text: String): List<Result> {
        val a = JSONObject(text).getJSONArray("results")
        return List(a.length()) { a.getJSONObject(it) }.map { r ->
            fun line(name: String) = if (r.isNull(name)) null else r.getString(name)
            val parts = r.optJSONArray("excerpts") ?: JSONArray()
            Result(
                plain(line("title").orEmpty()),
                r.getString("url"),
                line("publish_date")?.take(10),
                List(parts.length()) { plain(parts.getString(it)) }.joinToString(" ... ")
            )
        }
    }

    private fun exa(text: String) = text.split(Regex("""\n+---\n+(?=Title: )""")).mapNotNull { r ->
        fun line(name: String) = Regex("(?m)^$name: (.+)$").find(r)?.groupValues?.get(1)?.trim()?.takeIf { it != "N/A" }
        val url = line("URL") ?: return@mapNotNull null
        val said = plain(r.substringAfter("Highlights:", ""))
        Result(line("Title").orEmpty(), url, line("Published")?.take(10), said)
    }

    private val head = Regex("""\A\s*---\n.*?\n---\n""", RegexOption.DOT_MATCHES_ALL)
    private val link = Regex("""!?\[([^\]\[]*)]\([^)\s]*\)""")
    private val marks = Regex("""<[^>]{1,40}>|\*\*|\\(?=\W)""")
    private val lines = Regex("""(?m)^\s*#+\s|\||-{3,}""")

    /** Words without the page's own markup. */
    private fun plain(text: String) = text.replace(
        head,
        ""
    ).replace(link, "$1").replace(marks, "").replace(lines, " ").replace(Regex("""\s+"""), " ").trim()

    /** The stretch of [text] that says most about [words]: the answer is often not at the start. */
    internal fun best(text: String, words: String, room: Int): String {
        if (text.length <= room) return text
        val wanted = Regex("""[\p{L}\d]{3,}""").findAll(words.lowercase()).map { it.value }.toSet()
        val low = text.lowercase()
        val starts = listOf(0) + Regex("""(?<=[.!?:] )\S""").findAll(text).map { it.range.first }
            .filter { it < text.length - room / 2 }
        val scores = starts.map { s ->
            val part = low.substring(s, minOf(s + room, low.length))
            wanted.count { it in part }
        }
        // From the first good stretch, on to where it begins: what follows the words matters more than what leads up.
        var i = scores.indexOf(scores.max())
        while (i < scores.lastIndex && scores[i + 1] == scores[i] && scores[i] > 0) i++
        val at = starts[i]
        return (if (at > 0) "... " else "") + text.substring(at, minOf(at + room, text.length))
    }
}
