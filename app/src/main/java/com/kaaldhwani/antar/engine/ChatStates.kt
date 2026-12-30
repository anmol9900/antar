package com.kaaldhwani.antar.engine

import java.io.File

/**
 * What the engine remembers of each chat, as files: about 60 MB and 20 KB more for each word read. With them the model
 * goes on in a second where it would read the whole chat again. A file is only a copy: without it, or when it doesn't
 * fit any more, the model reads.
 */
class ChatStates(private val dir: File) {
    fun chat(id: String): File = File(dir, "chat-$id.bin")

    /** The file for a chat's first words, [text], which many chats share. */
    fun base(text: String): File = File(dir, "base-${Integer.toHexString(text.hashCode())}.bin")

    /** The settings that let the engine find and keep these files for one question. */
    fun settings(id: String, first: String?): Map<String, String> = buildMap {
        val base = first?.let(::base)
        put("TF_VK_STATE_FILES", listOfNotNull(chat(id), base).filter { it.exists() }.joinToString("\n") { it.path })
        base?.let { put("TF_VK_STATE_BASE", it.path) }
    }

    fun ready() = dir.isDirectory || dir.mkdirs()

    /** Keeps the newest files of each kind, and none that was half written. */
    fun tidy() {
        val all = dir.listFiles().orEmpty()
        all.filter { it.extension == "tmp" }.forEach { it.delete() }
        for ((kind, keep) in listOf("chat-" to CHATS, "base-" to BASES)) {
            all.filter { it.extension == "bin" && it.name.startsWith(kind) }.sortedByDescending { it.lastModified() }
                .drop(keep).forEach { it.delete() }
        }
    }

    fun delete(id: String) {
        chat(id).delete()
    }

    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    fun chats() = dir.list().orEmpty().count { it.startsWith("chat-") && it.endsWith(".bin") }

    fun bytes() = dir.listFiles().orEmpty().sumOf { it.length() }

    companion object {
        const val CHATS = 8
        const val BASES = 3
    }
}

/**
 * Whether the files above may be used. The engine proves it once for each [tag] (the app's version and the add-on):
 * it goes on once from memory and once from the file, and both must come out the same to the last bit. A check that
 * took the app down with it twice counts as failed.
 */
class StateTrust(private val read: () -> String?, private val write: (String) -> Unit) {
    fun proven(tag: String) = read() == "$tag|same"

    fun refused(tag: String) = read() == "$tag|different" || read() == "$tag|tried$TRIES"

    fun trying(tag: String) {
        val n = read()?.takeIf { it.startsWith("$tag|tried") }?.substringAfterLast("tried")?.toIntOrNull() ?: 0
        write("$tag|tried${n + 1}")
    }

    fun forget(tag: String) = write("$tag|unknown")

    fun result(tag: String, same: Boolean) = write("$tag|${if (same) "same" else "different"}")

    private companion object {
        const val TRIES = 2
    }
}

/** Decides when the engine's memory of a chat is written to its file, and which files a question may start from. */
class ChatKeeper(
    private val states: ChatStates,
    private val trust: StateTrust,
    /** Changes whenever the app, the model or its add-on does: files made before are of no use then. */
    private val tag: () -> String,
    private val freeBytes: () -> Long,
    /** Whether the engine can write such files of the model in use. */
    private val able: () -> Boolean = { true },
    private val report: (String, Int) -> Unit
) {
    /** For one question in chat [id], whose first words are [first]. */
    fun settings(id: String, first: String?): Map<String, String> {
        if (!able()) return emptyMap()
        val t = tag()
        if (!trust.proven(t) || !states.ready()) return mapOf("TF_VK_STATE_TAG" to t)
        return states.settings(id, first) + ("TF_VK_STATE_TAG" to t)
    }

    /** The chat's file, if it may be loaded ahead of the question. */
    fun file(id: String): String =
        states.chat(id).takeIf { able() && trust.proven(tag()) && it.exists() }?.path.orEmpty()

    val needsCheck get() = able() && tag().let { !trust.proven(it) && !trust.refused(it) }

    /** Writes the file. [save] is the engine's own; called on the engine's thread. False: there is no such file now. */
    fun keep(id: String, save: (String, Boolean) -> Int): Boolean {
        if (!able() || !trust.proven(tag()) || !states.ready() || freeBytes() < MIN_FREE) return false
        val rc = save(states.chat(id).path, false)
        report("chat_kept", rc)
        states.tidy()
        return rc == 0
    }

    /** The one-time proof. The note that it was tried comes first, so that a crash in it is remembered. */
    fun check(id: String, save: (String, Boolean) -> Int) {
        val t = tag()
        if (!needsCheck || !states.ready() || freeBytes() < MIN_FREE) return
        states.clear()
        trust.trying(t)
        val rc = save(states.chat(id).path, true)
        report("chat_file_check", rc)
        when (rc) {
            0 -> trust.result(t, true)

            2 -> trust.result(t, false)

            // Nothing to save, or no room: that says nothing about the files.
            else -> trust.forget(t)
        }
    }

    private companion object {
        const val MIN_FREE = 3L shl 30
    }
}
