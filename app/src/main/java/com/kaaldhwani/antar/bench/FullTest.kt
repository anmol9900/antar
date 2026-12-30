package com.kaaldhwani.antar.bench

import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.EngineProfile
import com.kaaldhwani.antar.engine.Outcome
import com.kaaldhwani.antar.engine.Thoughts
import java.io.File
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** What the screen shows of the full test. */
data class FullState(
    val phase: Phase = Phase.NEW,
    /** The piece it is at, such as "3 of 10: Antar Engine 2.0". */
    val label: String = "",
    /** What the engine does right now. */
    val doing: String = "",
    val fraction: Float = 0f,
    val secondsLeft: Int = 0,
    val results: List<TestResult> = emptyList(),
    /** Why it stands still although nobody asked for that, or what the person should know. */
    val note: String? = null,
    /** The engine belongs to the test, also while it stands still. */
    val running: Boolean = false
) {
    enum class Phase {
        NEW,
        RUNNING,

        /** The pause was asked for; the engine is on its way to the next word. */
        PAUSING,
        PAUSED,

        /** It waits until the phone is cool again. */
        COOLING,

        /** The engine hangs. Only closing the app helps. */
        HUNG,
        DONE
    }
}

/** What the full test needs from the app. */
interface FullRig {
    /** The 4-bit experts are gone. */
    val slimmed: Boolean

    /** The file with the experts at 3 bits is there. */
    val finer: Boolean

    /** The add-on that is on, by name. Chats keep it, but the test is about the model itself and leaves it out. */
    val addOn: String?

    /** The size of the expert cache that every piece gets, decided once, at the start of the test. */
    fun cacheMb(): Int

    /** The settings for [piece], with an expert cache of [cacheMb]. */
    fun profile(piece: FullPiece, cacheMb: Int): EngineProfile

    /** Lets go of the engine and waits until the phone has its memory back. */
    suspend fun fresh()

    /**
     * Asks the engine. While that works, [tend] is called about ten times a second. When [tend] throws, the engine is
     * left alone with what it is doing.
     */
    suspend fun ask(p: EngineProfile, messages: List<ChatMessage>, tend: () -> Unit): Outcome

    fun standStill(on: Boolean)

    fun standing(): Boolean

    fun stop()

    /** Writes what the engine knows now to this file. */
    suspend fun save(to: File): Boolean

    suspend fun release()

    /** Grows with everything the engine says or writes. */
    fun signs(): Long

    /** What the engine is doing, in a few words. */
    fun doing(): String

    fun climate(): Climate

    /** Memory, heat, battery and chips, for the diary. */
    fun sample(): List<Pair<String, Any?>>

    fun clock(): Long

    suspend fun rest(ms: Long)
}

/** The engine did not come back. Only closing the app helps. */
class StuckException : IOException("The engine stopped answering.")

/**
 * One test for speed, answers and heat together. It can be paused at any word: the engine then stands still, and after
 * a minute, or when the person leaves Antar, everything is written to files and the memory given back. The diary
 * says where to go on.
 */
class FullTest(
    private val book: FullBook,
    private val rig: FullRig,
    private val pieces: List<FullPiece>,
    /** The builds it runs. A test must not go on with another engine than it began with. */
    private val engines: String = Engine.entries.joinToString("+") { it.build.code },
    /** Called once, when all is done, with whether engine 2 did well. */
    private val onEnd: (Boolean) -> Unit = {}
) {
    private val flow = MutableStateFlow(FullState())
    val state: StateFlow<FullState> = flow.asStateFlow()

    private enum class Hold { NONE, STAND, LEAVE }

    @Volatile
    private var hold = Hold.NONE
    private var running = false

    /** Asked to go on while it was still on its way out. */
    private var again = false
    private var hung = false

    /** Why it stopped by itself. */
    private var why: Why? = null

    private enum class Why(val note: String) {
        HOT("The phone got hot. The test goes on by itself when it has cooled down."),
        EMPTY("The battery is nearly empty. Charge the phone, take it off the charger and go on.")
    }

    private var stoodSince = 0L
    private var lastSigns = 0L
    private var lastAt = 0L
    private var stopAskedAt = 0L
    private var taskBegun = 0L
    private var shownAt = 0L
    private var current: Pair<FullPiece, FullTask>? = null

    /** Shows what the files say, as after a start of the app. */
    fun refresh() = show()

    /** Stands still at the next word. */
    fun pause() {
        synchronized(this) { if (running && hold == Hold.NONE) hold = Hold.STAND }
        show()
    }

    /** The person left Antar, which Android slows down then: stops, keeps everything and gives the memory back. */
    fun leave() {
        synchronized(this) { if (running) hold = Hold.LEAVE }
        show()
    }

    /** Goes on from a pause. False: the engine is gone already, so [run] has to be called. */
    fun goOn(): Boolean {
        val going = synchronized(this) {
            if (running && hold == Hold.LEAVE) again = true
            if (running && hold == Hold.STAND) hold = Hold.NONE
            running
        }
        show()
        return going
    }

    /** Throws everything away. Not while it runs. */
    fun startOver() {
        if (synchronized(this) { running }) return
        book.clear()
        flow.value = FullState()
        show()
    }

    /** Does what is left of the test, until its end or a pause that takes longer. False: the engine hangs. */
    suspend fun run(): Boolean {
        synchronized(this) {
            running = true
            hold = Hold.NONE
            again = false
            why = null
        }
        flow.update { it.copy(note = null) }
        try {
            do {
                walk()
                current = null
                val cooled = synchronized(this) { why == Why.HOT && !again }.let { if (it) coolDown() else false }
                val more = synchronized(this) {
                    val more = again || cooled
                    if (more) {
                        hold = Hold.NONE
                        why = null
                    } else {
                        running = false
                    }
                    again = false
                    more
                }
            } while (more)
            return true
        } catch (_: StuckException) {
            hung = true
            return false
        } catch (e: IOException) {
            // Its own files, not the engine's: the storage is full.
            flow.update { it.copy(note = "The test can't write its files: ${e.message}. Free some storage and go on.") }
            return true
        } finally {
            synchronized(this) { running = false }
            current = null
            show()
        }
    }

    /** What the files hold was found with the engines that Antar has now. */
    private val ownResults
        get() = book.begun && book.atStart("engines") == engines && book.atStart("plan") == FullPieces.VERSION

    private suspend fun walk() {
        if (!ownResults) {
            // With a chat's model still loaded, too little would be free to plan with.
            rig.fresh()
            book.clear()
            val plan = listOf(
                "plan" to FullPieces.VERSION,
                "engines" to engines,
                "left_out" to rig.addOn,
                "cache_mb" to rig.cacheMb()
            )
            book.add(FullBook.START, plan + rig.sample())
        }
        val cache = book.atStart("cache_mb")?.toIntOrNull() ?: rig.cacheMb()
        for (piece in pieces) {
            val todo = piece.tasks.filterNot { book.finished(it.id) }
            if (todo.isEmpty()) continue
            if (piece.originals && rig.slimmed && !(piece.packs && rig.finer)) {
                todo.forEach { skip(it, "the finer experts were deleted to free storage") }
                continue
            }
            current = piece to todo.first()
            taskBegun = 0
            // What another piece left there would spare this one the work it is here for.
            if (piece.tasks.none { book.parts(it.id) > 0 }) memory(piece).delete()
            show()
            rig.fresh()
            var failures = 0
            var asked = false
            for (task in todo) {
                current = piece to task
                taskBegun = 0
                show()
                if (!stay()) {
                    // The next task may be the next question of the same chat.
                    if (asked) rig.save(memory(piece))
                    return
                }
                if (book.deaths(task.id) >= MOST_DEATHS) {
                    skip(task, "Antar was closed in the middle of it twice")
                    continue
                }
                if (failures >= MOST_FAILURES) {
                    skip(task, "the engine failed before it")
                    continue
                }
                val spare = task.spare(book)
                if (spare != null) {
                    book.add(FullBook.SPARED, listOf("task" to task.id, "why" to spare))
                    continue
                }
                if (task is ReplyTask && task.reload && asked) {
                    rig.save(memory(piece))
                    rig.fresh()
                }
                asked = true
                when (attempt(piece, task, cache)) {
                    End.DONE -> failures = 0
                    End.FAILED -> failures++
                    End.HELD -> return
                }
            }
            memory(piece).delete()
            show(results = true)
        }
        if (!book.ended) {
            val well = FullResults.newEngineDidWell(book)
            book.add(FullBook.END, listOf("new_engine_did_well" to well) + rig.sample())
            onEnd(well)
        }
    }

    private fun skip(task: FullTask, why: String) = book.add(FullBook.SKIPPED, listOf("task" to task.id, "why" to why))

    /** Between two tasks: waits as long as the engine would stand still. False: the pause goes on without the engine. */
    private suspend fun stay(): Boolean {
        val since = rig.clock()
        while (hold == Hold.STAND && rig.clock() - since < STAND_MS) rig.rest(TEND_MS)
        if (hold == Hold.NONE) return true
        synchronized(this) { hold = Hold.LEAVE }
        return false
    }

    private enum class End { DONE, HELD, FAILED }

    private suspend fun attempt(piece: FullPiece, task: FullTask, cacheMb: Int): End {
        val goesOn = book.held(task.id)
        val part = book.parts(task.id) + 1
        val p = rig.profile(piece, cacheMb).with(piece.changes).with(settings(piece, task, part, goesOn))
        if (!goesOn) reply(task).delete()
        val messages = when (task) {
            is ReplyTask -> task.asked { answer(it) }
            is ScoreTask -> task.text
        }
        val about = listOf("task" to task.id, "part" to part, "cache_mb" to p.cacheMb, "goes_on" to goesOn) +
            if (piece.packs) listOf("packed" to rig.finer) else emptyList()
        book.add(FullBook.BEGIN, about + rig.sample())
        taskBegun = rig.clock()
        lastAt = taskBegun
        stopAskedAt = 0
        val outcome = try {
            rig.ask(p, messages) { tend(piece) }
        } catch (e: StuckException) {
            book.add(FullBook.STUCK, listOf("task" to task.id) + rig.sample())
            throw e
        }
        return withContext(NonCancellable) { note(piece, task, part, outcome) }
    }

    private suspend fun note(piece: FullPiece, task: FullTask, part: Int, o: Outcome): End {
        val head = listOf<Pair<String, Any?>>("task" to task.id, "part" to part)
        val left = hold == Hold.LEAVE
        if (o !is Outcome.Done) {
            // The heat that ended this reply is the reason for the pause as well.
            if (left && why == Why.HOT) {
                book.add(FullBook.HELD, head + rig.sample())
                return End.HELD
            }
            val why = (o as? Outcome.Failed)?.reason ?: "the chat was too long"
            book.add(FullBook.FAILED, head + ("why" to why) + rig.sample())
            return End.FAILED
        }
        val s = o.stats
        val whole = when {
            task is ScoreTask -> " whole=1" in o.text
            !left -> true
            else -> s != null && !reply(task).exists()
        }
        if (stopAskedAt != 0L && !left) {
            book.add(FullBook.FAILED, head + ("why" to "the engine fell silent") + rig.sample())
            return End.FAILED
        }
        if (!whole && !left) {
            book.add(FullBook.FAILED, head + ("why" to "it ended early: ${o.text.take(80)}") + rig.sample())
            return End.FAILED
        }
        if (!whole) {
            val saved = if (task is ReplyTask) rig.save(memory(piece)) else null
            val words = listOf("saved" to saved, "words" to s?.tokens, "ms" to s?.writeMs)
            book.add(FullBook.HELD, head + words + rig.sample())
            return End.HELD
        }
        val found = when (task) {
            is ScoreTask -> pairs(o.text)

            is ReplyTask -> {
                val cut = task.wholeLines && (s?.tokens ?: 0) >= task.tokens
                val text = if (cut) o.text.trimEnd().substringBeforeLast('\n') else o.text
                book.file("answer-${task.id}.txt").writeText(text)
                listOf(
                    // Only the answer counts, not what was thought on the way.
                    "right" to task.right?.invoke(
                        (task.after.map(::answer) + o.text).joinToString("\n") {
                            Thoughts.split(it).second.trim()
                        }.trim()
                    ),
                    "words" to s?.tokens,
                    "a_second" to s?.tokensPerSecond,
                    "write_ms" to s?.writeMs,
                    "load_ms" to s?.loadMs,
                    "read" to s?.promptTokens,
                    "read_a_second" to s?.promptPerSecond,
                    "known" to s?.reusedTokens,
                    "npu" to s?.npu,
                    "steps" to s?.spent?.steps,
                    "step_ms" to s?.spent?.let { it.total / it.steps },
                    "missing_ms" to s?.spent?.let { it.storage / it.steps },
                    "look_back_ms" to s?.spent?.let { it.attention / it.steps },
                    "guess_ms" to s?.spent?.let { it.guessing / it.steps },
                    "guesses_kept" to s?.draftPercent,
                    "thought" to s?.thoughtTokens?.takeIf { it > 0 },
                    "thought_ended" to s?.thoughtEnded,
                    "least_free_mb" to s?.leastFreeMb,
                    "most_swapped_mb" to s?.swappedMb,
                    "letters" to o.text.length,
                    "same_as" to "%08x".format(o.text.hashCode())
                )
            }
        }
        book.add(FullBook.DONE, head + found + rig.sample())
        return End.DONE
    }

    /** The engine's settings for this task. A reply or a text that was stopped goes on from its files. */
    private fun settings(piece: FullPiece, task: FullTask, part: Int, goesOn: Boolean): Map<String, String?> =
        buildMap {
            if (!piece.asInChats) put("TF_VK_SWITCHES", "0")
            if (piece.packs && rig.finer) put("TF_VK_Q2_PACK", "1")
            put("TF_VK_STEPS_OUT", book.file("steps-${task.id}-$part.bin").path)
            when (task) {
                is ReplyTask -> {
                    put("TF_VK_CHAT_MAX_TOKENS", "${task.tokens}")
                    putAll(task.more)
                    put("TF_VK_REPLY", reply(task).path)
                    // Also for the next question of a chat, after a pause between the two.
                    if (memory(piece).exists()) put("TF_VK_STATE_FILES", memory(piece).path)
                }

                is ScoreTask -> {
                    put("TF_VK_SCORE", "${FullPieces.READ}")
                    put("TF_VK_SCORE_DRAFT", "1")
                    put("TF_VK_SCORE_OUT", book.file("rows-${task.id}.bin").path)
                    // Its rows are written word by word, so it can go on even if Antar died.
                    if (goesOn || part > 1) put("TF_VK_SCORE_MORE", "1")
                    if (task.plan.isNotEmpty()) {
                        put("TF_VK_SCORE_PLAN", task.plan.joinToString(",") { it.toString(16) })
                        put("TF_VK_SCORE_BLOCK", "${FullPieces.BLOCK}")
                    }
                    when (task.against) {
                        ScoreTask.Against.ITSELF -> put("TF_VK_SCORE_TOPS", book.file(TOPS).path)

                        ScoreTask.Against.REFERENCE ->
                            if (book.file(TOPS).exists()) put("TF_VK_SCORE_REF", book.file(TOPS).path)

                        ScoreTask.Against.NOTHING -> Unit
                    }
                }
            }
        }

    /** What the engine knew when it was let go, and the reply it was writing. */
    private fun memory(piece: FullPiece) = book.file("memory-${piece.id}.bin")

    private fun reply(task: FullTask) = book.file("reply-${task.id}.bin")

    private fun answer(task: String) = book.answer(task)

    /** Looks after the engine while it works: the pause button, the heat, the battery, and whether it still lives. */
    private fun tend(piece: FullPiece) {
        val now = rig.clock()
        val standing = rig.standing()
        val signs = rig.signs()
        if (signs != lastSigns || standing) {
            lastSigns = signs
            lastAt = now
        }
        val climate = rig.climate()
        when {
            climate.heat >= HOT -> give(Why.HOT)
            climate.batteryPercent?.let { it <= EMPTY } == true -> give(Why.EMPTY)
        }
        if (now - lastAt > SILENT_MS && stopAskedAt == 0L) {
            book.add("silent", listOf("task" to current?.second?.id, "doing" to rig.doing()))
            stopAskedAt = now
            rig.stop()
        }
        when (hold) {
            Hold.NONE -> if (standing) rig.standStill(false)

            Hold.STAND -> when {
                // Asked again and again, as the engine forgets it when a question begins.
                !standing -> {
                    rig.standStill(true)
                    stoodSince = now
                }

                now - stoodSince > STAND_MS -> synchronized(this) { if (hold == Hold.STAND) hold = Hold.LEAVE }
            }

            Hold.LEAVE -> {
                if (stopAskedAt == 0L) stopAskedAt = now
                rig.stop()
            }
        }
        if (stopAskedAt != 0L && now - maxOf(stopAskedAt, lastAt) > STUCK_MS) throw StuckException()
        if (now - shownAt >= SHOW_MS) show()
    }

    private fun give(reason: Why) = synchronized(this) {
        if (hold != Hold.LEAVE) {
            hold = Hold.LEAVE
            why = reason
            book.add("by_itself", listOf("why" to reason))
        }
    }

    /** False: the person said something in the meantime, and that counts. */
    private suspend fun coolDown(): Boolean {
        rig.release()
        synchronized(this) { hold = Hold.NONE }
        val since = rig.clock()
        while (rig.climate().heat >= WARM || rig.clock() - since < COOL_MS) {
            if (hold != Hold.NONE) return false
            show()
            rig.rest(COOL_LOOK_MS)
        }
        return true
    }

    private fun show(results: Boolean = false) {
        shownAt = rig.clock()
        val (piece, task) = current ?: (null to null)
        val own = ownResults
        val total = seconds(pieces) { true }.coerceAtLeast(1)
        var left = seconds(pieces) { !own || !book.finished(it.id) }
        if (task != null && taskBegun > 0) {
            left -= ((rig.clock() - taskBegun) / 1000).toInt().coerceIn(0, (task.seconds * 0.95).toInt())
        }
        val phase = synchronized(this) {
            when {
                hung -> FullState.Phase.HUNG
                running && why == Why.HOT -> FullState.Phase.COOLING
                running && hold == Hold.NONE -> FullState.Phase.RUNNING
                running -> if (hold == Hold.STAND && standsNow()) FullState.Phase.PAUSED else FullState.Phase.PAUSING
                !own -> FullState.Phase.NEW
                book.ended -> FullState.Phase.DONE
                else -> FullState.Phase.PAUSED
            }
        }
        val label = piece?.let { "${pieces.indexOf(it) + 1} of ${pieces.size}: ${it.label}" }
        val found = if (!results && running) {
            null
        } else if (own) {
            FullResults.of(book, pieces)
        } else {
            emptyList()
        }
        val outdated = OTHER_ENGINE.takeIf { phase == FullState.Phase.NEW && book.begun && !book.ended }
        flow.update {
            it.copy(
                phase = phase,
                label = label ?: it.label.takeIf { phase != FullState.Phase.NEW }.orEmpty(),
                doing = if (phase == FullState.Phase.RUNNING && task != null) rig.doing() else "",
                fraction = if (phase ==
                    FullState.Phase.DONE
                ) {
                    1f
                } else {
                    ((total - left).toFloat() / total).coerceIn(0f, 1f)
                },
                secondsLeft = left,
                results = found ?: it.results,
                note = why?.note ?: it.note ?: outdated,
                running = running
            )
        }
    }

    private fun standsNow() = current == null || taskBegun == 0L || rig.standing()

    /** What the tasks that count take, with a load of the engine for every piece that still has one. */
    private fun seconds(pieces: List<FullPiece>, counts: (FullTask) -> Boolean) = pieces.sumOf { piece ->
        val todo = piece.tasks.filter(counts)
        if (todo.isEmpty()) 0 else todo.sumOf { it.seconds } + FullPieces.LOAD_S
    }

    val minutes get() = (seconds(pieces) { true } + 59) / 60

    companion object {
        const val TOPS = "tops.bin"
        private const val OTHER_ENGINE =
            "Antar has another engine or another test since you paused, so it starts from the beginning."

        /** From this much battery on it may start. */
        const val CHARGED = 35
        private const val EMPTY = 8

        /** Android's own scale: severe, and light. */
        private const val HOT = 3
        private const val WARM = 2
        private const val COOL_MS = 30_000L
        private const val COOL_LOOK_MS = 1000L

        /** How long the engine stands still with all its memory before it is let go. */
        private const val STAND_MS = 60_000L
        private const val TEND_MS = 100L
        private const val SHOW_MS = 300L

        /** Longer than anything takes that says nothing in the meantime, such as loading with every program built anew. */
        private const val SILENT_MS = 150_000L
        private const val STUCK_MS = 45_000L
        private const val MOST_DEATHS = 2
        private const val MOST_FAILURES = 2

        /** The engine's "name=value name=value". */
        fun pairs(line: String): List<Pair<String, String>> = line.trim().split(' ').mapNotNull {
            val at = it.indexOf('=')
            if (at > 0) it.substring(0, at) to it.substring(at + 1) else null
        }
    }
}
