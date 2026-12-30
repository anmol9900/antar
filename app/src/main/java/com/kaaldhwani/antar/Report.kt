package com.kaaldhwani.antar

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import com.kaaldhwani.antar.bench.CacheReplay
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Thoughts
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The text file the person can download and send on. */
class Report(
    private val noticed: String,
    private val facts: List<Pair<String, Any?>>,
    private val exits: List<String>,
    private val log: String,
    /** Only when the person ticked the box. */
    private val conversation: List<ChatMessage>? = null,
    private val crashTrace: String = "",
    private val systemLog: String = "",
    private val tests: String = "",
    /** Which experts the engine used, as it wrote them down for a test. */
    private val recording: ByteArray? = null,
    /** The full test's diary and the answers it got. They are to Antar's own questions, never the person's. */
    private val fullTest: String = "",
    /** What the engine wrote down in the full test, word by word and step by step. */
    private val fullFiles: List<File> = emptyList()
) {
    private fun thought(t: Thoughts?) = t?.let { "[Thought: ${it.text.trim()}]\n" }.orEmpty()

    fun text() = buildString {
        section("What I noticed", noticed.trim().ifEmpty { "(nothing written)" })
        section("Phone and settings", facts.joinToString("\n") { (k, v) -> "$k: ${v ?: "unknown"}" })
        section("Times the app was closed", exits.joinToString("\n").ifEmpty { "None recorded" })
        conversation?.let { said ->
            section(
                "Conversation",
                said.joinToString("\n\n") {
                    val used = it.steps.joinToString("") { s -> "${thought(s.thoughts)}${s.text}\n[${s.shown}]\n" }
                    (if (it.fromUser) "Me: " else "Model: ") + used + thought(it.thoughts) + it.text
                }
            )
        }
        if (fullTest.isNotBlank()) section("Full test", fullTest.trimEnd())
        if (tests.isNotBlank()) section("Tests", tests.trimEnd())
        if (crashTrace.isNotBlank()) section("Last crash or freeze, from Android", crashTrace.trim())
        if (systemLog.isNotBlank()) section("Warnings and errors, from Android", systemLog.trim())
        section("Log", log.trimEnd().ifEmpty { "Empty" })
        // Last, so that everything a person reads comes before it.
        if (fullFiles.isNotEmpty()) section("Full test files", "A zip file in base64.\n" + zip(fullFiles))
        recording?.let {
            section(
                "Expert recording",
                "${it.size} bytes: layer * 256 + expert, two bytes each, low byte first, in the order of use. " +
                    "Deflated, then base64.\n" + CacheReplay.pack(it)
            )
        }
    }

    private fun zip(files: List<File>): String {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            files.forEach {
                z.putNextEntry(ZipEntry(it.name))
                it.inputStream().use { from -> from.copyTo(z) }
                z.closeEntry()
            }
        }
        return Base64.getMimeEncoder().encodeToString(out.toByteArray())
    }

    private fun StringBuilder.section(title: String, body: String) {
        append("== ").append(title).append(" ==\n").append(body).append("\n\n")
    }

    companion object {
        fun fileName(at: LocalDateTime = LocalDateTime.now()): String =
            "antar-report-${at.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}.txt"

        /** Puts the file in the phone's Downloads folder, where any app's file picker finds it. */
        fun saveToDownloads(context: Context, name: String, text: String) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Android gave no place for the file")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("The file would not open")).use {
                    it.write(text.toByteArray())
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: IOException) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }
}
