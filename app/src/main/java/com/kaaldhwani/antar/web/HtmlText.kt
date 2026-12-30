package com.kaaldhwani.antar.web

/** The readable text of a web page: no scripts, menus or styling. */
object HtmlText {
    private const val I = "(?is)"
    private val dropped =
        Regex("$I<!--.*?-->|<(script|style|noscript|svg|nav|footer|form|template|iframe|head)\\b.*?</\\1\\s*>")
    private val title = Regex("$I<title[^>]*>(.*?)</title>")
    private val body = listOf("main", "article").map { Regex("$I<$it\\b[^>]*>(.*)</$it\\s*>") }
    private val item = Regex("$I<li\\b[^>]*>")
    private val head = Regex("$I<h([1-6])\\b[^>]*>")
    private val breaks =
        Regex("$I</?(p|div|br|li|ul|ol|tr|table|h[1-6]|section|article|blockquote|pre|dt|dd|hr)\\b[^>]*>")
    private val cell = Regex("$I</t[dh]\\s*>")
    private val tag = Regex("<[a-zA-Z/!?][^>]*>")
    private val entity = Regex("&(#x?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
    private val names = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "mdash" to "—",
        "ndash" to "–", "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
        "copy" to "©", "times" to "×", "middot" to "·", "bull" to "•", "deg" to "°"
    )

    fun of(html: String): String {
        val name = title.find(html)?.let { plain(it.groupValues[1]) }.orEmpty()
        val clean = html.replace(dropped, " ")
        // The main part when the page marks one that holds something; else everything.
        val main =
            body.firstNotNullOfOrNull { r -> r.find(clean)?.groupValues?.get(1)?.takeIf { plain(it).length > 200 } }
                ?: clean
        val text = plain(main)
        return if (name.isEmpty() || text.startsWith(name)) text else "$name\n\n$text"
    }

    fun plain(html: String): String = decode(
        html.replace(head) { "\n\n" + "#".repeat(it.groupValues[1].toInt()) + " " }
            .replace(item, "\n- ").replace(cell, " | ").replace(breaks, "\n").replace(tag, "")
    ).lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }
        .fold(StringBuilder()) { out, line ->
            if (line.isNotEmpty() || !out.endsWith("\n\n")) out.append(line).append('\n')
            out
        }.toString().replace(Regex("\n+- "), "\n- ").trim()

    private fun decode(s: String) = s.replace(entity) { m ->
        val e = m.groupValues[1]
        val code = when {
            e.startsWith("#x", ignoreCase = true) -> e.drop(2).toIntOrNull(16)
            e.startsWith("#") -> e.drop(1).toIntOrNull()
            else -> return@replace names[e] ?: m.value
        }
        if (code != null && code >= 32 && Character.isValidCodePoint(code)) String(Character.toChars(code)) else " "
    }
}
