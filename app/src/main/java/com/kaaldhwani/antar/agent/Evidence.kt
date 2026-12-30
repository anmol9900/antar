package com.kaaldhwani.antar.agent

/** What Qwen says of its own reply, out of ten: how sure it is, and how much rests on the sources, not its memory. */
data class Rating(val sure: Int, val sources: Int) {
    companion object {
        /** The model is asked to end with this line. */
        const val FORM = "Confidence: N/10, from sources: N/10"
        private val line =
            Regex("""(?i)^\W*confidence\W+(\d{1,2})\s*/\s*10\W+(?:from )?sources?\W+(\d{1,2})\s*/\s*10\W*$""")
        private val begun = Regex("""(?i)^\W*confidence\b.*""")

        /** The reply without the rating at its end, and the rating. Half a line counts while [writing]. */
        fun split(text: String, writing: Boolean = false): Pair<String, Rating?> {
            val end = text.trimEnd()
            val last = end.substringAfterLast('\n')
            val rest = end.dropLast(last.length).trimEnd()
            val m = line.find(last) ?: return (if (writing && begun.matches(last)) rest else text) to null
            val (sure, sources) = m.destructured
            return rest to Rating(sure.toInt().coerceAtMost(10), sources.toInt().coerceAtMost(10))
        }
    }
}

/** What Antar itself counted and compared for a reply that used the internet. None of it is the model's word. */
data class Evidence(
    val searches: Int,
    val pages: Int,
    val sites: List<String>,
    /** The newest date among the sources, like 2026-12-21. */
    val newest: String?,
    val onlineSeconds: Double,
    val letters: Int,
    /** Links in the reply, and how many of them were really among what was found. */
    val links: Int,
    val realLinks: Int,
    /** Names and numbers in the reply, and how many of them stand in what was read. */
    val facts: Int,
    val foundFacts: Int
) {
    /** What the reader should watch out for, the most important first. */
    val warning: String?
        get() = when {
            letters == 0 || sites.isEmpty() -> "Nothing useful came back, so this is from Qwen's memory."

            realLinks < links -> "${links - realLinks} of its links ${if (links - realLinks == 1) "was" else "were"} " +
                "not among what it found. Don't trust ${if (links - realLinks == 1) "it" else "them"} unopened."

            facts >= 3 && foundFacts * 2 < facts -> "Most names and numbers here are not in the sources it read."

            sites.size < 2 -> "Only one site stands behind this."

            else -> null
        }

    companion object {
        private val link = Regex("""https://[^\s<>"|)\]]+""")
        private val sources = Regex("""(?mi)^\W*sources?\b""")
        private val number = Regex("""\d[\d.,]*\d|\d""")
        private val word = Regex("""(?<=[\p{L}\d,;:)] )\p{Lu}[\p{L}'-]{2,}""")

        fun of(trail: Trail, reply: String): Evidence {
            val text = Rating.split(reply).first
            val links = link.findAll(text).map { plain(it.value) }.toSet()
            val known = trail.links.map(::plain).toSet()
            // The list of sources would count its own site names.
            val said = link.replace(text.split(sources).first(), " ")
            val read = trail.text.toString().replace(",", "").lowercase()
            val facts = (
                number.findAll(said).map { it.value.replace(",", "").trimEnd('.') } +
                    word.findAll(said).map { it.value }
                )
                .map { it.lowercase() }.toSet()
            return Evidence(
                searches = trail.searches,
                pages = trail.pages,
                sites = trail.sites.toList(),
                newest = trail.newest,
                onlineSeconds = trail.millis / 1000.0,
                letters = trail.text.length,
                links = links.size,
                realLinks = links.count { it in known },
                facts = facts.size,
                foundFacts = facts.count {
                    Regex("(?<![\\p{L}\\d])${Regex.escape(it)}(?![\\p{L}\\d])").containsMatchIn(read)
                }
            )
        }

        private fun plain(link: String) = link.trimEnd('.', ',', ';', ':', '*', '_', '/').removePrefix("https://www.")
            .removePrefix("https://")
    }
}

/** Everything the internet brought back for one question. */
class Trail {
    var searches = 0
    var pages = 0
    var millis = 0L
    val sites = linkedSetOf<String>()
    val links = linkedSetOf<String>()
    val text = StringBuilder()
    var newest: String? = null
        private set
    val used get() = searches + pages > 0

    /** Passages from a search: each result names its address, and most their date. */
    fun search(result: String, site: (String) -> String) {
        text.append(result).append('\n')
        for (m in row.findAll(result)) {
            links += m.groupValues[1]
            sites += site(m.groupValues[1].removePrefix("https://").substringBefore('/'))
            m.groupValues[2].takeIf { it > newest.orEmpty() }?.let { newest = it }
        }
    }

    fun page(address: String, site: String, content: String) {
        links += address
        sites += site
        text.append(content).append('\n')
    }

    private companion object {
        val row = Regex("""(?m)^- .*?\((https://\S+?)(?:, (\d{4}-\d\d-\d\d)(?:, [\w ]+)?)?\)(?::.*)?$""")
    }
}
