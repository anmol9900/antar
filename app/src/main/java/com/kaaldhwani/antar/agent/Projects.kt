package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.model.StoppedException
import com.kaaldhwani.antar.web.RepoLink
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONException
import org.json.JSONObject

data class Project(val id: String, val name: String, val files: Int, val bytes: Long, val added: Long)

/** "1 text file", "2 text files". */
fun textFiles(n: Int) = if (n == 1) "1 text file" else "$n text files"

/** GitHub projects kept on the phone as plain text files. Nothing in them is ever run. */
class Projects(private val dir: File) {
    fun list(): List<Project> = dir.listFiles().orEmpty().mapNotNull(::read).sortedByDescending { it.added }

    fun find(id: String?): Project? = id?.let { i -> list().find { it.id == i } }

    fun find(link: RepoLink): Project? = find(idOf(link))

    fun code(p: Project) = Code(File(dir, "${p.id}/files"))

    fun delete(id: String) {
        find(id)?.let { File(dir, it.id).deleteRecursively() }
    }

    /** Unpacks GitHub's zip. The project appears only once it is whole. */
    fun add(link: RepoLink, zip: File, keepGoing: () -> Boolean): Project {
        val id = idOf(link)
        val tmp = File(dir, ".$id")
        tmp.deleteRecursively()
        try {
            val (files, bytes) = unpack(zip, File(tmp, "files"), keepGoing)
            if (files == 0) throw IOException("There are no text files in ${link.name}.")
            val p = Project(id, link.name, files, bytes, System.currentTimeMillis())
            File(tmp, INFO).writeText(
                JSONObject().put(
                    "name",
                    p.name
                ).put("files", files).put("bytes", bytes).put("added", p.added).toString()
            )
            val to = File(dir, id)
            to.deleteRecursively()
            if (!tmp.renameTo(to)) throw IOException("The project could not be saved.")
            return p
        } catch (e: ZipException) {
            throw IOException("GitHub's file for ${link.name} came damaged. Try again.", e)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun unpack(zip: File, to: File, keepGoing: () -> Boolean): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        val root = to.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!keepGoing()) throw StoppedException()
                // GitHub puts everything in one folder, named after the commit.
                val path = e.name.substringAfter('/', "")
                if (e.isDirectory || path.isEmpty() || !wanted(path)) continue
                val f = File(root, path).canonicalFile
                if (!f.path.startsWith(
                        root.path + File.separator
                    )
                ) {
                    throw IOException("This project has a file that points outside it.")
                }
                val data = z.readUpTo(MAX_FILE) ?: continue
                if (data.any { it == 0.toByte() }) continue
                bytes += data.size
                files++
                if (bytes > MAX_BYTES || files > MAX_FILES) throw IOException("This project is too big for the phone.")
                f.parentFile!!.mkdirs()
                f.writeBytes(data)
            }
        }
        return files to bytes
    }

    /** Null for a file over [max]. */
    private fun ZipInputStream.readUpTo(max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 14)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > max) return null
        }
    }

    /** The project with the changes made here, for another program to open. */
    fun export(id: String, out: OutputStream) {
        val p = find(id) ?: throw IOException("That project is gone.")
        val root = File(dir, "${p.id}/files")
        ZipOutputStream(out.buffered()).use { z ->
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry("${p.name.substringAfter('/')}/${f.relativeTo(root).invariantSeparatorsPath}"))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    private fun read(d: File): Project? = try {
        val o = JSONObject(File(d, INFO).readText())
        Project(d.name, o.getString("name"), o.getInt("files"), o.getLong("bytes"), o.getLong("added"))
            .takeIf { !d.name.startsWith(".") }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    private companion object {
        const val INFO = "project.json"
        const val MAX_FILE = 400_000
        const val MAX_BYTES = 60_000_000L
        const val MAX_FILES = 15_000
        val skipped = setOf("node_modules", ".git", "dist", "build", "vendor", "__pycache__")
        val noise = setOf("package-lock.json", "yarn.lock", "pnpm-lock.yaml", "cargo.lock", "poetry.lock")

        fun idOf(link: RepoLink) = "${link.owner}--${link.repo}".lowercase()

        fun wanted(path: String): Boolean {
            val parts = path.split('/')
            return parts.dropLast(1).none { it in skipped } && parts.last().lowercase() !in noise &&
                !path.endsWith(".min.js")
        }
    }
}

/** Looking through one project's files, in portions small enough for the model, and changing them. */
class Code(private val root: File) {
    private val base = root.canonicalFile

    private fun all() = root.walkTopDown().onEnter { it.name != ".git" }.filter { it.isFile }
        .map { it.relativeTo(root).invariantSeparatorsPath }.sorted()

    /** Finds the file, also when only the end of its path was given. It never leaves the project. */
    private fun find(path: String): Pair<String, File> {
        val clean = path.trim().trim('/').removePrefix("./")
        inside(clean)?.takeIf { it.isFile }?.let { return clean to it }
        val close = all().filter {
            it.endsWith("/$clean") || it.substringAfterLast('/') == clean.substringAfterLast('/')
        }.take(5).toList()
        if (close.size == 1) return close[0] to File(root, close[0])
        throw IOException(
            "There is no file $clean." + if (close.isEmpty()) "" else " Did you mean ${close.joinToString()}?"
        )
    }

    private fun inside(path: String): File? =
        File(base, path).canonicalFile.takeIf { path.isNotEmpty() && it.path.startsWith(base.path + File.separator) }

    fun list(folder: String?): String {
        val clean = folder.orEmpty().trim().trim('/').removePrefix(".").trim('/')
        val at = if (clean.isEmpty()) {
            base
        } else {
            inside(clean)?.takeIf { it.isDirectory }
                ?: throw IOException("There is no folder $clean.")
        }
        val rows = at.listFiles().orEmpty().sortedWith(compareBy({ it.isFile }, { it.name })).map { f ->
            if (f.isDirectory) {
                "${f.name}/ (${textFiles(
                    f.walkTopDown().count {
                        it.isFile
                    }
                ).replace("text ", "")})"
            } else {
                f.name
            }
        }
        return fit(rows, "${clean.ifEmpty { "Top folder" }}:")
    }

    fun search(text: String): String {
        val want = text.trim()
        if (want.length < 2) throw IOException("Give at least two letters to search for.")
        val rows = mutableListOf<String>()
        for (path in all()) {
            var here = 0
            if (path.contains(want, ignoreCase = true)) rows += "$path (file name)"
            File(root, path).useLines { lines ->
                for ((i, line) in lines.withIndex()) {
                    if (!line.contains(want, ignoreCase = true)) continue
                    rows += "$path:${i + 1}: ${line.trim().take(LINE)}"
                    if (++here == PER_FILE) break
                }
            }
            if (rows.size >= HITS) break
        }
        return if (rows.isEmpty()) "Nothing has \"$want\" in it." else fit(rows, "Found:")
    }

    fun read(path: String, from: Int): String {
        val (name, f) = find(path)
        val lines = f.readText().lines()
        val start = from.coerceIn(1, lines.size)
        var end = start - 1
        var size = 0
        while (end < lines.size &&
            (size + lines[end].length < PORTION || end == start - 1)
        ) {
            size += lines[end++].length + 1
        }
        return "$name, lines $start-$end of ${lines.size}:\n" +
            lines.subList(start - 1, end).joinToString("\n").take(PORTION)
    }

    /** Checks a change without making it: [old] must be there exactly once, so there is no doubt what is meant. */
    fun check(path: String, old: String, new: String): Change {
        if (old == new) throw IOException("The old and the new text are the same.")
        if (old.isBlank()) {
            val clean = path.trim().trim('/')
            val f = inside(clean) ?: throw IOException("That path won't do.")
            if (f.exists()) throw IOException("$clean exists. Give the old text that should change.")
            return Change(clean, "", new)
        }
        val (name, f) = find(path)
        val text = f.readText()
        val at = text.indexOf(old)
        if (at <
            0
        ) {
            throw IOException("The old text is not in $name exactly like that. Read the file again and copy it.")
        }
        if (text.indexOf(old, at + 1) >=
            0
        ) {
            throw IOException("The old text is in $name more than once. Give more of the lines around it.")
        }
        return Change(name, old, new)
    }

    fun apply(c: Change) {
        check(c.path, c.old, c.new)
        val f = File(base, c.path)
        f.parentFile!!.mkdirs()
        f.writeText(if (c.old.isBlank()) c.new else f.readText().replaceFirst(c.old, c.new))
    }

    fun undo(c: Change) {
        if (c.old.isBlank()) {
            val f = inside(c.path)
            if (f?.takeIf { it.isFile }?.readText() != c.new) throw IOException("${c.path} has changed since.")
            f.delete()
        } else if (c.new.isBlank()) {
            throw IOException("Text that was taken out can't be put back by itself.")
        } else {
            apply(Change(c.path, c.new, c.old))
        }
    }

    private fun fit(rows: List<String>, title: String): String {
        val out = StringBuilder(title)
        for ((i, r) in rows.withIndex()) {
            if (out.length + r.length > PORTION) return out.append("\n(${rows.size - i} more)").toString()
            out.append('\n').append(r)
        }
        return out.toString()
    }

    companion object {
        /** Letters in one answer to the model, which takes it about half a minute to read. */
        const val PORTION = 1800
        private const val HITS = 14
        private const val PER_FILE = 3
        private const val LINE = 140
    }
}
