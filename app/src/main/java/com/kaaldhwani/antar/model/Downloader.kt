package com.kaaldhwani.antar.model

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class WrongFileException(message: String) : IOException(message)

class StoppedException : IOException("Stopped")

/**
 * Downloads one file at a time into `<name>.part`, carries on where it left off, and gives the file its real name
 * only after its checksum matches. So a file with its real name is always whole.
 */
class Downloader(
    private val baseUrl: String,
    private val dir: File,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val maxTries: Int = 12,
    /** Opens a file the person picked on this phone, for a [ModelFile.remote] that begins with [PICKED]. */
    private val openPicked: (String) -> InputStream = { throw IOException(it) }
) {
    fun isDone(f: ModelFile) = File(dir, f.name).length() == f.size

    fun bytesPresent(files: List<ModelFile>) =
        files.sumOf { if (isDone(it)) it.size else part(it).length().coerceAtMost(it.size) }

    private fun part(f: ModelFile) = File(dir, "${f.name}.part")

    /** [keepGoing] is asked every few hundred KB; false stops with [StoppedException] and keeps what has arrived. */
    fun fetch(f: ModelFile, onBytes: (Long) -> Unit, onChecking: () -> Unit, keepGoing: () -> Boolean) {
        if (isDone(f)) return
        dir.mkdirs()
        val part = part(f)
        var tries = 0
        while (true) {
            val before = part.length()
            try {
                if (part.length() > f.size) part.delete()
                if (part.length() < f.size) transfer(f, part, onBytes, keepGoing)
                onChecking()
                check(f, part, keepGoing)
                if (!part.renameTo(File(dir, f.name))) throw IOException("Could not name ${f.name}")
                return
            } catch (e: StoppedException) {
                throw e
            } catch (e: IOException) {
                if (e is WrongFileException) part.delete()
                if (!keepGoing()) throw StoppedException()
                // Bytes that arrived mean the line works: start counting again.
                tries = if (part.length() > before) 1 else tries + 1
                if (tries >= if (f.isPicked) PICKED_TRIES else maxTries) throw e
                sleep((1000L shl tries.coerceAtMost(5)))
            }
        }
    }

    private fun transfer(f: ModelFile, part: File, onBytes: (Long) -> Unit, keepGoing: () -> Boolean) {
        val from = part.length()
        if (f.isPicked) {
            openPicked(f.remote).use { input ->
                skip(input, from)
                RandomAccessFile(part, "rw").use { out ->
                    out.seek(from)
                    copy(input, out, from, f, onBytes, keepGoing)
                }
            }
            return
        }
        val conn = URL(baseUrl + f.remote).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("Accept-Encoding", "identity")
        if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
        try {
            val code = conn.responseCode
            val start = when (code) {
                HttpURLConnection.HTTP_PARTIAL -> from
                HttpURLConnection.HTTP_OK -> 0L
                else -> throw IOException("The server answered $code for ${f.name}")
            }
            RandomAccessFile(part, "rw").use { out ->
                out.setLength(start)
                out.seek(start)
                conn.inputStream.use { copy(it, out, start, f, onBytes, keepGoing) }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun skip(input: InputStream, bytes: Long) {
        var left = bytes
        while (left > 0) {
            val n = input.skip(left)
            if (n > 0) {
                left -= n
            } else {
                if (input.read() < 0) throw IOException("The file is shorter than before")
                left--
            }
        }
    }

    private fun copy(
        input: InputStream,
        out: RandomAccessFile,
        start: Long,
        f: ModelFile,
        onBytes: (Long) -> Unit,
        keepGoing: () -> Boolean
    ) {
        val buf = ByteArray(BUFFER)
        var at = start
        while (true) {
            if (!keepGoing()) throw StoppedException()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            at += n
            if (at > f.size) throw WrongFileException("${f.name} is longer than expected")
            onBytes(at)
        }
        if (at < f.size) throw IOException(if (f.isPicked) "${f.name} ended early" else "The connection ended early")
    }

    private fun check(f: ModelFile, part: File, keepGoing: () -> Boolean) {
        val want = f.sha256 ?: f.gitSha1 ?: return
        val digest = if (f.sha256 != null) {
            MessageDigest.getInstance("SHA-256")
        } else {
            MessageDigest.getInstance("SHA-1").apply { update("blob ${f.size}\u0000".toByteArray()) }
        }
        val buf = ByteArray(BUFFER)
        part.inputStream().use { s ->
            while (true) {
                if (!keepGoing()) throw StoppedException()
                val n = s.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (got != want) throw WrongFileException("${f.name} arrived damaged and will be downloaded again")
    }

    private val ModelFile.isPicked get() = remote.startsWith(PICKED)

    companion object {
        /** How Android's addresses for picked files begin. */
        const val PICKED = "content:"
        private const val PICKED_TRIES = 2
        private const val BUFFER = 1 shl 20
        private const val TIMEOUT_MS = 30_000
    }
}
