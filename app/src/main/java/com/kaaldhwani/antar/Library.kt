package com.kaaldhwani.antar

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

data class SavedFile(val id: String, val name: String, val added: Long, val bytes: Long)

/** The files the person attached, kept as plain text so they can be attached again. They stay on the phone. */
class Library(private val dir: File) {
    fun list(): List<SavedFile> = dir.listFiles { f -> f.name.endsWith(END) }.orEmpty().map {
        SavedFile(it.name, it.name.removeSuffix(END), it.lastModified(), it.length())
    }.sortedByDescending { it.added }

    /** A file of the same name takes the old one's place: usually it is a newer version. */
    fun save(name: String, text: String): SavedFile {
        dir.mkdirs()
        val safe = name.replace(Regex("""[/\\\u0000-\u001f]"""), "_").trim().trimStart('.').take(NAME_CHARS).ifEmpty {
            "file"
        }
        val f = File(dir, safe + END)
        f.writeText(text)
        return SavedFile(f.name, safe, f.lastModified(), f.length())
    }

    fun read(id: String): Pair<String, String>? = find(id)?.let { it.name.removeSuffix(END) to it.readText() }

    fun delete(id: String) {
        find(id)?.delete()
    }

    private fun find(id: String) = dir.listFiles().orEmpty().find { it.name == id }

    private companion object {
        const val END = ".txt"
        const val NAME_CHARS = 80
    }
}

/** Gets the text out of a file the person picked. */
class TextReader(private val context: Context) {
    fun read(uri: Uri): String {
        val bytes = openPicked(context, uri).use { it.readUpTo(MAX_BYTES) }
        if (bytes.size > MAX_BYTES) throw IOException("This file is too big. Antar reads files up to 20 MB.")
        val text = if (bytes.startsWith("%PDF")) pdf(bytes) else plain(bytes)
        if (text.isBlank()) throw IOException("There is no text in this file.")
        return text.take(MAX_LETTERS)
    }

    private fun pdf(bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            throw IOException("Reading PDFs needs Android 15 or newer.")
        }
        // The PDF reader wants a real file to move around in.
        val tmp = File.createTempFile("read", ".pdf", context.cacheDir)
        return try {
            tmp.writeBytes(bytes)
            pdfText(tmp)
        } catch (e: SecurityException) {
            throw IOException("This PDF is locked with a password.", e)
        } finally {
            tmp.delete()
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun pdfText(file: File): String {
        val text = StringBuilder()
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            for (i in 0 until pdf.pageCount) {
                if (text.length > MAX_LETTERS) break
                pdf.openPage(i).use { page -> page.textContents.forEach { text.append(it.text).append('\n') } }
            }
        }
        if (text.isBlank()) throw IOException("This PDF holds pictures of pages, not text, so Antar can't read it.")
        return text.toString()
    }

    companion object {
        private const val MAX_BYTES = 20 shl 20
        private const val MAX_LETTERS = 500_000

        private fun ByteArray.startsWith(s: String) =
            size >= s.length && s.indices.all { this[it].toInt() == s[it].code }

        fun plain(bytes: ByteArray): String {
            val text = when {
                bytes.size >= 2 && bytes[0].toInt() == -1 && bytes[1].toInt() == -2 -> String(bytes, Charsets.UTF_16)
                bytes.size >= 2 && bytes[0].toInt() == -2 && bytes[1].toInt() == -1 -> String(bytes, Charsets.UTF_16)
                else -> bytes.decodeToString().removePrefix("\uFEFF")
            }
            val odd = text.count { it == '\uFFFD' || it == '\u0000' }
            if (odd * 100 > text.length) {
                throw IOException(
                    "Antar can read text, code and PDF files. Pictures, sound and office files don't work yet."
                )
            }
            return text.replace("\r\n", "\n")
        }
    }
}

internal fun InputStream.readUpTo(max: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(1 shl 16)
    while (out.size() <= max) {
        val n = read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

internal fun openPicked(context: Context, uri: Uri): InputStream = try {
    context.contentResolver.openInputStream(uri)
} catch (e: SecurityException) {
    throw IOException("Android did not let Antar read that file.", e)
} ?: throw IOException("That file could not be opened.")

internal fun pickedName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
