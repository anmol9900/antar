package com.kaaldhwani.antar.bench

import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The full test's diary: one line for each thing that happened, written at once. From it the test knows where to go on
 * after a pause, after Antar was closed, and after it died. The other files of the test lie beside it in [dir].
 */
class FullBook(val dir: File, private val now: () -> LocalDateTime = LocalDateTime::now) {
    class Entry(val what: String, val facts: Map<String, String>) {
        val task get() = facts["task"]

        fun number(key: String) = facts[key]?.toDoubleOrNull()
    }

    private val file = File(dir, "progress.txt")
    private var entries = load()

    @Synchronized
    fun all(): List<Entry> = entries

    fun of(task: String) = all().filter { it.task == task }

    val begun get() = all().any { it.what == START }
    val ended get() = all().any { it.what == END }

    /** What the start of the test noted under [key]. */
    fun atStart(key: String) = all().find { it.what == START }?.facts?.get(key)

    /** What the model answered to [task]; empty when it hasn't. */
    fun answer(task: String) = file("answer-$task.txt").takeIf { it.exists() }?.readText().orEmpty()

    fun done(task: String) = of(task).find { it.what == DONE }

    /** Nothing more is to be done for it, whether it went well or not. */
    fun finished(task: String) = of(task).any { it.what in FINISHED }

    /** It was stopped halfway, and what it had is kept. */
    fun held(task: String) = of(task).any { it.what == HELD }

    fun parts(task: String) = of(task).count { it.what == BEGIN }

    /** How often Antar died, or was killed, while it was at this. */
    fun deaths(task: String): Int {
        val own = of(task)
        return own.indices.count { own[it].what == BEGIN && (it == own.lastIndex || own[it + 1].what == BEGIN) }
    }

    @Synchronized
    fun add(what: String, facts: List<Pair<String, Any?>> = emptyList()) {
        val known = facts.filter { it.second != null }.map { (k, v) -> k to plain(v) }
        entries = entries + Entry(what, known.toMap())
        val line = known.joinToString("") { (k, v) -> if (' ' in v || v.isEmpty()) " $k=\"$v\"" else " $k=$v" }
        try {
            dir.mkdirs()
            file.appendText("${now().format(TIME)} $what$line\n")
        } catch (_: IOException) {
            // Full storage must not end the test. Only going on after the app was closed is lost.
        }
    }

    fun text(): String = if (file.exists()) file.readText() else ""

    fun file(name: String) = File(dir, name)

    /** Throws the test away, with everything it found. */
    @Synchronized
    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
        entries = emptyList()
    }

    private fun plain(v: Any?): String {
        val s = if (v is Double) "%.3f".format(java.util.Locale.ROOT, v).trimEnd('0').trimEnd('.') else v.toString()
        return s.trim().replace(Regex("\\s+"), " ").replace('"', '\'')
    }

    private fun load(): List<Entry> = try {
        file.readLines().mapNotNull { line ->
            // Day, time, what happened, and its facts. A line that was cut off when the app died has no end.
            val words = line.split(' ', limit = 4)
            if (words.size < 3) return@mapNotNull null
            val facts = FACT.findAll(words.getOrElse(3) { "" }).associate { m ->
                m.groupValues[1] to m.groupValues[2].removeSurrounding("\"")
            }
            Entry(words[2], facts)
        }
    } catch (_: IOException) {
        emptyList()
    }

    companion object {
        const val START = "start"
        const val BEGIN = "begin"
        const val HELD = "held"
        const val DONE = "done"
        const val FAILED = "failed"
        const val STUCK = "stuck"
        const val SKIPPED = "skipped"

        /** Not needed, after what the test had found by then. */
        const val SPARED = "spared"
        const val END = "end"
        private val FINISHED = setOf(DONE, FAILED, STUCK, SKIPPED, SPARED)
        private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        private val FACT = Regex("""(\w+)=("[^"]*"|\S*)""")
    }
}
