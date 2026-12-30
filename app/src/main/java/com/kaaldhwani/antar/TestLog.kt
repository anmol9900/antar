package com.kaaldhwani.antar

import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * What happened while the app was used, one line per event, for tuning it later. It is written as it happens, so it
 * survives a crash or Android closing the app. It holds numbers, settings and errors, never what was said in a chat.
 *
 * Two files of [maxBytes] each: when one is full, the older one goes.
 */
class TestLog(
    private val file: File,
    private val maxBytes: Long = 256L shl 10,
    private val now: () -> LocalDateTime = LocalDateTime::now
) {
    private val older = File(file.path + ".old")

    fun add(event: String, vararg facts: Pair<String, Any?>) = add(event, facts.asList())

    @Synchronized
    fun add(event: String, facts: List<Pair<String, Any?>>) {
        val line = facts.filter { it.second != null }.joinToString("") { (k, v) -> " $k=${plain(v)}" }
        try {
            if (file.length() > maxBytes) {
                older.delete()
                file.renameTo(older)
            }
            file.appendText("${now().format(time)} $event$line\n")
        } catch (_: IOException) {
            // Full storage must not take the app down with its log.
        }
    }

    @Synchronized
    fun text() = listOf(older, file).filter { it.exists() }.joinToString("") { it.readText() }

    private fun plain(v: Any?): String {
        val s = if (v is Double) "%.1f".format(v) else v.toString()
        val oneLine = s.trim().replace(Regex("\\s*\\n\\s*"), " | ")
        return if (' ' in oneLine) "\"$oneLine\"" else oneLine
    }

    private companion object {
        val time: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    }
}
