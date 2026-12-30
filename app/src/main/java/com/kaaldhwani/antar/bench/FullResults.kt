package com.kaaldhwani.antar.bench

import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.engine.Thoughts
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/** One step of writing, as the engine writes it down (TF_VK_STEPS_OUT). Times in microseconds. */
class Step(
    val us: Long,
    val missingUs: Long,
    val waitUs: Long,
    val guessUs: Long,
    val misses: Int,
    val loads: Int,
    val switches: Int,
    val words: Int,
    /** Whether the guess before this step was right. */
    val guessed: Boolean
) {
    companion object {
        private const val BYTES = 24

        fun read(bytes: ByteArray): List<Step> {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun u32() = b.int.toLong() and 0xFFFFFFFF
            fun u16() = b.short.toInt() and 0xFFFF
            fun u8() = b.get().toInt() and 0xFF
            return List(bytes.size / BYTES) {
                Step(u32(), u32(), u32(), u32(), u16(), u16(), u16(), u8(), u8() != 0)
            }
        }
    }
}

/** What one switch does to the time of a step, in percent: below zero it is faster. [error]: one standard error. */
class Effect(val switch: Switch, val percent: Double, val error: Double) {
    /** Clear of chance, and enough to be worth it. */
    val helps get() = percent < -LEAST && abs(percent) > 2 * error

    private companion object {
        const val LEAST = 2.0
    }
}

/** Reads the full test's files and says what they mean. */
object FullResults {
    /** Steps after a load that still wait for an empty cache to fill. */
    private const val COLD = 12

    fun steps(book: FullBook, task: String): List<List<Step>> = (1..book.parts(task)).map { part ->
        val f = book.file("steps-$task-$part.bin")
        if (f.exists()) Step.read(f.readBytes()) else emptyList()
    }

    /**
     * What each switch does, from steps during which they took turns. All are worked out together, by least squares, so
     * that turns cut short by a pause don't count one switch's effect as another's.
     */
    fun effects(parts: List<List<Step>>): List<Effect> {
        val kept = parts.flatMapIndexed { p, steps ->
            // The first step after a change still carries what came before.
            steps.filterIndexed { i, s -> i >= COLD && s.switches == steps[i - 1].switches }.map { p to it }
        }
        // Every part has a speed of its own: the phone may have been cooler the next day.
        val used = kept.map { it.first }.distinct()
        val columns = Switch.entries.size + used.size
        if (kept.size < 3 * columns) return emptyList()
        val middle = kept.map { it.second.us }.sorted()[kept.size / 2]
        val x = kept.map { (p, s) ->
            DoubleArray(columns) { c ->
                val switch = Switch.entries.getOrNull(c)
                val on = if (switch != null) s.switches and switch.bit != 0 else used[c - Switch.entries.size] == p
                if (on) 1.0 else 0.0
            }
        }
        // One step that waited for something else in the phone must not decide.
        val y = kept.map { minOf(it.second.us, middle * 2).toDouble() }
        val inverse = inverse(columns) { a, b -> x.sumOf { it[a] * it[b] } } ?: return emptyList()
        val right = DoubleArray(columns) { c -> x.indices.sumOf { x[it][c] * y[it] } }
        val b = DoubleArray(columns) { r -> (0 until columns).sumOf { inverse[r][it] * right[it] } }
        val rest = x.indices.sumOf { i -> (y[i] - (0 until columns).sumOf { x[i][it] * b[it] }).let { it * it } }
        val spread = rest / (kept.size - columns)
        val base = (Switch.entries.size until columns).map { b[it] }.average()
        return Switch.entries.mapIndexed { i, s ->
            Effect(s, 100 * b[i] / base, 100 * sqrt(spread * inverse[i][i]) / base)
        }
    }

    fun effects(book: FullBook): List<Effect> = if (book.done("new.pot") == null || book.done("new.roof") == null) {
        emptyList()
    } else {
        effects(steps(book, "new.pot") + steps(book, "new.roof"))
    }

    /**
     * Whether chats may use the newest engine on this phone: with the settings that chats give it, it is no slower than
     * the one before as the test runs that, without any, but for chance; and its short answers are sound. The longer work isn't counted here: how
     * well that goes depends on the model, whichever engine runs it.
     */
    fun newEngineDidWell(book: FullBook): Boolean {
        val speed = speed(book, "best.explain") ?: speed(book, "new.explain") ?: return false
        val before = speed(book, "old.explain")
        val same = same(book, "new.pot")
        val longer = Work.all.map { "best.${it.id}" }
        val asked = book.all().filter {
            val task = it.task.orEmpty()
            it.what == FullBook.DONE && "right" in it.facts &&
                task.startsWith("best.") && !task.startsWith("best.long-") &&
                !task.startsWith("best.noted-") && task !in longer
        }
        return (before == null || speed >= before * 0.95) && (same == null || same >= 0.55) &&
            asked.size >= 10 && asked.count { it.facts["right"] == "true" } >= asked.size * 0.7
    }

    /** Words a second. For a reply that was paused for longer, without the steps that waited for a cold cache. */
    fun speed(book: FullBook, task: String): Double? {
        val done = book.done(task) ?: return null
        if (inOneGo(book, task)) return done.number("a_second")?.takeIf { it > 0 }
        val warm = steps(book, task).flatMap { it.drop(COLD) }
        val us = warm.sumOf { it.us }
        return if (us > 0) warm.sumOf { it.words } * 1e6 / us else null
    }

    /** The last part did all of it, and didn't go on from another. */
    private fun inOneGo(book: FullBook, task: String) =
        book.of(task).last { it.what == FullBook.BEGIN }.facts["goes_on"] != "true"

    /** The share of words that were also the likeliest for the reference. */
    private fun same(book: FullBook, task: String): Double? {
        val own = tops(book, task) ?: return null
        val ref = tops(book, "full.pot") ?: return null
        val n = minOf(own.size, ref.size)
        return if (n == 0) null else (0 until n).count { own[it] == ref[it] }.toDouble() / n
    }

    /** The likeliest word at each place, from the engine's rows: id, likeliest, its own share, lead and distance. */
    private fun tops(book: FullBook, task: String): List<Int>? {
        if (book.done(task) == null) return null
        val f = book.file("rows-$task.bin")
        if (!f.exists()) return null
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return List(b.capacity() / ROW) { b.getInt(it * ROW + 4) }
    }

    fun of(book: FullBook, pieces: List<FullPiece>): List<TestResult> = listOfNotNull(
        speeds(book),
        precision(book, pieces),
        switches(book),
        answers(book, pieces),
        longChat(book),
        noted(book),
        thinking(book),
        phone(book),
        chosen(book),
        undone(book, pieces)
    )

    private fun chosen(book: FullBook): TestResult? {
        val well = book.all().find { it.what == FullBook.END }?.facts?.get("new_engine_did_well") ?: return null
        val engine = if (well == "true") Engine.E3 else Engine.E2
        return TestResult(
            "Engine for your chats",
            listOf("The test chose" to engine.build.name),
            (if (engine == Engine.E2) "It can't think on while the answer types. " else "") +
                "An engine you chose yourself under Controls stays."
        )
    }

    private fun speeds(book: FullBook): TestResult? {
        val rows = listOf(
            "old" to Engine.E2.short,
            "new" to Engine.E3.short,
            "guess0" to "As in your chats, but without guessing",
            "guess1" to "The same, guessing one word",
            "best" to "${Engine.E3.short} as in your chats",
            "end" to "The same at the end of the test",
            "careful" to "The same with experts at 3 bits${if (packed(book)) "" else ", not packed"}"
        )
            .mapNotNull { (id, label) ->
                val a = speed(book, "$id.explain") ?: return@mapNotNull null
                val b = speed(book, "$id.copy")
                label to number(a) + b?.let { ", copying ${number(it)}" }.orEmpty()
            }
        return if (rows.isEmpty()) null else TestResult("Words a second", rows)
    }

    /** Whether the experts at 3 bits came from their own file, as in chats, or were worked out anew each time. */
    private fun packed(book: FullBook) =
        book.of("careful.explain").lastOrNull { it.what == FullBook.BEGIN }?.facts?.get("packed") == "true"

    /** How near each precision comes to the most precise one. */
    private fun precision(book: FullBook, pieces: List<FullPiece>): TestResult? {
        val rows = listOf("new", "careful").mapNotNull { id ->
            val same = same(book, "$id.pot") ?: return@mapNotNull null
            (if (id == "new") "Experts at 2 bits" else pieces.first { it.id == id }.label) to
                "${percent(100 * same)} the same word"
        }
        return if (rows.isEmpty()) {
            null
        } else {
            TestResult(
                "Held against the model at its most precise",
                rows,
                "How often it would write the same next word."
            )
        }
    }

    private fun switches(book: FullBook): TestResult? {
        val found = effects(book)
        if (found.isEmpty()) return null
        return TestResult(
            "Settings of ${Engine.E3.short}",
            found.map {
                val verdict = if (it.helps) {
                    "helps"
                } else if (it.percent >
                    2 * it.error
                ) {
                    "slower"
                } else {
                    "no clear difference"
                }
                it.switch.label to "%+.0f%% ±%.0f, %s".format(Locale.ENGLISH, -it.percent, it.error, verdict)
            },
            "Switched on and off in turn during the same text. None of them makes an answer worse."
        )
    }

    private fun answers(book: FullBook, pieces: List<FullPiece>): TestResult? {
        val rows = listOf("best" to "Experts at 2 bits", "careful" to "Experts at 3 bits").flatMap { (id, label) ->
            val asked = Questions.all.mapNotNull { q ->
                book.done("$id.${q.id}")?.let { q.id to (it.facts["right"] == "true") }
            }
            if (asked.isEmpty()) return@flatMap emptyList()
            val wrong = asked.filterNot { it.second }.map { it.first }
            listOfNotNull(
                label to "${asked.count { it.second }} of ${asked.size} right",
                if (wrong.isEmpty()) null else "Wrong there" to wrong.joinToString(", ")
            )
        }
        val done = Work.all.mapNotNull { w -> book.done("best.${w.id}")?.let { w.id to (it.facts["right"] == "true") } }
        val faulty = done.filterNot { it.second }.map { it.first }
        val work = "Lists, lyrics and tables as asked" to "${done.count { it.second }} of ${done.size}" +
            if (faulty.isEmpty()) "" else ", not ${faulty.joinToString(", ")}"
        val all = rows + listOfNotNull(work.takeIf { done.isNotEmpty() })
        return if (all.isEmpty()) null else TestResult("Answers that code can judge", all)
    }

    /** The long chat after it was made short again. */
    private fun noted(book: FullBook): TestResult? {
        val notes = book.done("best.notes") ?: return null
        val asked = (1..4).mapNotNull { book.done("best.noted-$it") }
        // The same questions, asked of the whole chat before. What it had wrong there is not the notes' fault.
        val both = listOf("long-7" to "noted-1", "long-2" to "noted-2", "long-6" to "noted-3").mapNotNull { (a, b) ->
            val before = book.done("best.$a")?.facts?.get("right") ?: return@mapNotNull null
            before to (book.done("best.$b")?.facts?.get("right") ?: return@mapNotNull null)
        }
        val last = asked.lastOrNull()
        val rows = listOfNotNull(
            notes.number("words")?.let { w ->
                "Writing the notes" to "%.0f tokens in %.0f s".format(
                    Locale.ENGLISH,
                    w,
                    (notes.number("write_ms") ?: 0.0) / 1000
                )
            },
            asked.firstOrNull()?.let {
                "Reading them" to "%.0f tokens at %s a second".format(
                    Locale.ENGLISH,
                    it.number("read") ?: 0.0,
                    number(it.number("read_a_second") ?: 0.0)
                )
            },
            both.takeIf { it.isNotEmpty() }?.let { b ->
                val (whole, short) = b.count { it.first == "true" } to b.count { it.second == "true" }
                "Right answers" to "$short of ${b.size}, with the whole chat $whole"
            },
            speed(book, "best.noted-4")?.takeIf { last != null }?.let {
                "Writes after it" to
                    "${number(it)} words a second"
            }
        )
        return TestResult("The long chat, gone on from notes", rows, "The answers show what the notes kept.")
    }

    private fun longChat(book: FullBook): TestResult? {
        val first = book.done("best.long-1") ?: return null
        val right = (1..9).mapNotNull { book.done("best.long-$it")?.facts?.get("right") }
        val speed = first.number("read_a_second")?.takeIf { inOneGo(book, "best.long-1") }
        val look = book.done("best.long-5")?.number("look_back_ms")
        val rows = listOfNotNull(
            speed?.let { "Reads" to "${number(it)} tokens a second" },
            "Right answers" to "${right.count { it == "true" }} of ${right.size}",
            speed(book, "best.long-5")?.let { "Writes after 3,000 tokens" to "${number(it)} words a second" },
            speed(book, "best.long-8")?.let { "Writes after 6,000 tokens" to "${number(it)} words a second" },
            look?.let { "Looking back" to "${number(it)} ms a step" },
            book.done("best.long-9")?.let { d ->
                "After loading it anew" to "%.0f tokens known, %.0f read again".format(
                    Locale.ENGLISH,
                    d.number("known") ?: 0.0,
                    d.number("read") ?: 0.0
                )
            }
        )
        return TestResult("One long chat", rows)
    }

    /** What came of one puzzle, thought about in one way: all its parts together. */
    private class Thought(val right: Boolean, val firstWords: Double, val whole: Double)

    private fun thought(book: FullBook, first: String, more: List<String> = emptyList()): Thought? {
        val parts = listOf(first) + more
        val done = parts.mapNotNull { book.done(it) }
        // One that failed or is still to come leaves the answer without its end.
        if (book.done(first) == null || parts.any { !book.finished(it) } || parts.any { lost(book, it) }) return null
        fun seconds(d: FullBook.Entry) = (d.number("write_ms") ?: 0.0) / 1000
        val pace = done.first().number("a_second")?.takeIf { it > 0 } ?: return null
        return Thought(
            done.last().facts["right"] == "true",
            (done.first().number("thought") ?: 0.0) / pace,
            done.sumOf(::seconds)
        )
    }

    private fun lost(book: FullBook, task: String) =
        book.done(task) == null && book.of(task).none { it.what == FullBook.SPARED }

    /** The puzzles in one piece and with the first part early, held against each other puzzle by puzzle. */
    private fun thinking(book: FullBook): TestResult? {
        fun early(id: String) = "think.$id-early"
        val both = Puzzles.all.mapNotNull { p ->
            val one = thought(book, "think.${p.id}") ?: return@mapNotNull null
            val first = early(p.id) + "0"
            val spared = book.of(first).any { it.what == FullBook.SPARED }
            val parts = (if (spared) one else thought(book, first, listOf(early(p.id) + "1", early(p.id) + "2")))
                ?: return@mapNotNull null
            Triple(p.id, one, parts)
        }
        if (both.isEmpty()) return null
        fun middle(x: List<Double>) = x.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
        fun row(all: List<Thought>) = "${all.count { it.right }} of ${all.size} right, " +
            "first words after %.0f s, all after %.0f s".format(
                Locale.ENGLISH,
                middle(all.map { it.firstWords }),
                middle(all.map { it.whole })
            )
        val wrong = both.filterNot { it.second.right && it.third.right }.map { (id, one, parts) ->
            id + if (one.right) {
                " (only early)"
            } else if (parts.right) {
                " (only in one piece)"
            } else {
                ""
            }
        }
        val past = Puzzles.all.mapNotNull { p ->
            val one = book.done("think.${p.id}") ?: return@mapNotNull null
            thought(book, "think.${p.id}-limit0", listOf("think.${p.id}-limit1"))?.let {
                (one.facts["right"] == "true") to
                    it
            }
        }
        return TestResult(
            "Puzzles to think about",
            listOfNotNull(
                "In one piece" to row(both.map { it.second }),
                "First part early" to row(both.map { it.third }),
                ("Wrong" to wrong.joinToString(", ")).takeIf { wrong.isNotEmpty() },
                past.takeIf { it.isNotEmpty() }?.let { all ->
                    "Thought on past the limit" to "${all.count { it.second.right }} of ${all.size} right, " +
                        "before that ${all.count { it.first }}"
                }
            ),
            "The times are the middle ones. A puzzle that was quickly solved counts the same for both."
        )
    }

    private fun phone(book: FullBook): TestResult? {
        val all = book.all()
        val free = all.mapNotNull { it.number("least_free_mb") }.filter { it > 0 }.minOrNull() ?: return null
        val heat = all.mapNotNull { it.number("heat") }.maxOrNull()
        val warm = all.mapNotNull { it.number("battery_c") }.maxOrNull()
        return TestResult(
            "Phone",
            listOfNotNull(
                "Least free memory" to "%,.0f MB".format(Locale.ENGLISH, free),
                heat?.let {
                    "Warmest" to
                        HEAT.getOrElse(it.toInt()) { "too hot" } + warm?.let { c -> ", battery $c °C" }.orEmpty()
                }
            )
        )
    }

    private val HEAT = listOf("cool", "slightly warm", "warm", "hot")

    private fun undone(book: FullBook, pieces: List<FullPiece>): TestResult? {
        val rows = pieces.flatMap { piece ->
            piece.tasks.mapNotNull { t ->
                val e = book.of(t.id).lastOrNull { it.what in setOf(FullBook.FAILED, FullBook.STUCK, FullBook.SKIPPED) }
                e?.let { t.id to (it.facts["why"] ?: "the engine hung") }
            }.groupBy({ it.second }, { it.first }).map { (why, ids) ->
                (if (ids.size == 1) ids[0] else "${piece.label}, ${ids.size} parts") to why
            }
        }
        return if (rows.isEmpty()) null else TestResult("Not done", rows)
    }

    private fun number(x: Double) = "%.1f".format(Locale.ENGLISH, x)

    private fun percent(x: Double) = "%.0f%%".format(Locale.ENGLISH, x)

    /** Solves for the inverse by turning the matrix into 1; null when two columns say the same. */
    private fun inverse(n: Int, at: (Int, Int) -> Double): Array<DoubleArray>? {
        val m = Array(n) { r ->
            DoubleArray(2 * n) { c ->
                if (c < n) {
                    at(r, c)
                } else if (c - n == r) {
                    1.0
                } else {
                    0.0
                }
            }
        }
        for (i in 0 until n) {
            val p = (i until n).maxBy { abs(m[it][i]) }
            if (abs(m[p][i]) < 1e-9) return null
            m[i] = m[p].also { m[p] = m[i] }
            val d = m[i][i]
            for (c in 0 until 2 * n) m[i][c] /= d
            for (r in 0 until n) {
                val f = m[r][i]
                if (r != i && f != 0.0) for (c in 0 until 2 * n) m[r][c] -= f * m[i][c]
            }
        }
        return Array(n) { r -> m[r].copyOfRange(n, 2 * n) }
    }

    /** All the numbers the engine wrote down, for the report file. */
    fun files(book: FullBook): List<File> = book.dir.listFiles().orEmpty()
        .filter { it.name.startsWith("rows-") || it.name.startsWith("steps-") }.sortedBy { it.name }

    private const val ROW = 20
}
