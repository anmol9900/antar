package com.kaaldhwani.antar.bench

import com.kaaldhwani.antar.Chat
import com.kaaldhwani.antar.agent.Compaction
import com.kaaldhwani.antar.agent.ThinkOn
import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.engine.Thoughts

/** One thing the full test has the model do. [seconds]: about how long that takes on a Galaxy S26 Ultra. */
sealed class FullTask(val id: String, val seconds: Int) {
    /** Why the test can do without it, from what it has found so far; null when it is needed. */
    open val spare: (FullBook) -> String? = { null }
}

/** A reply. [asked] makes the chat from the answers that came before, which it finds by their task's id. */
class ReplyTask(
    id: String,
    seconds: Int,
    val tokens: Int,
    /** Judges it, where only one answer is right. */
    val right: ((String) -> Boolean)? = null,
    val more: Map<String, String> = emptyMap(),
    /** The replies that hold the beginning of the same answer. [right] judges all of it. */
    val after: List<String> = emptyList(),
    /** The engine is let go before it, so that the chat has to come back from its file. */
    val reload: Boolean = false,
    /** A last line that its limit cut short doesn't count. */
    val wholeLines: Boolean = false,
    override val spare: (FullBook) -> String? = { null },
    val asked: (answer: (String) -> String) -> List<ChatMessage>
) : FullTask(id, seconds)

/**
 * A text of Antar's own whose words are given to the model one after another. It notes how likely the model found each,
 * and how long each step took. As the words are always the same, so is the work.
 */
class ScoreTask(
    id: String,
    seconds: Int,
    val text: List<ChatMessage>,
    /** The switches, as [Switch] numbers them, that take turns. */
    val plan: List<Int> = emptyList(),
    val against: Against = Against.REFERENCE
) : FullTask(id, seconds) {
    enum class Against {
        /** Its odds are held against those of the reference. */
        REFERENCE,

        /** This is the reference. */
        ITSELF,
        NOTHING
    }
}

/** Tasks that share one load of the engine. */
class FullPiece(
    val id: String,
    val label: String,
    val tasks: List<FullTask>,
    val engine: Engine = Engine.E3,
    /** Memory it takes on top of the usual, which its expert cache has to give up. */
    val extraMb: Int = 0,
    /** It needs the 4-bit experts. "Free storage" deletes them. */
    val originals: Boolean = false,
    /** Chats can have these experts packed. If that file is there, the test uses it and needs no others. */
    val packs: Boolean = false,
    /** It runs with all that Antar's own profile for this phone gives a chat. */
    val asInChats: Boolean = false,
    /** Engine settings on top of the usual ones; null takes one away. */
    val changes: Map<String, String?> = emptyMap()
)

/**
 * What the full test does, in order. Every answer counts for as much as possible: a text that is scored says how good
 * the model is at that setting and how fast, the same questions are asked where only the experts differ, and a round
 * of thinking that could not come out differently is left out. The speed at the very end shows what the heat costs.
 */
object FullPieces {
    /**
     * The long chat and its last reply need more room than a chat has on most phones. All that is compared with it gets
     * the same, as the room takes memory.
     */
    private val ROOM = mapOf("TF_VK_MAX_CTX" to "8192")

    /** Another set of tasks gets another number, or an old test would go on with a new one's. */
    const val VERSION = "3"

    private const val LONG_FACTS = 4
    private const val LAMPS = "How many lamps are in box 58? Answer with the number only."

    /** Tokens of a text that are only read, before the first word counts. */
    const val READ = 160

    /** Steps before the next switches take their turn. */
    const val BLOCK = 5

    /** What loading the engine takes, with the wait for free memory before it. */
    const val LOAD_S = 14

    /** The body at 8 bits instead of 4. */
    private const val BODY_MB = 1152

    private const val SHORT_REPLY = 320

    /**
     * Sixteen turns: each switch is on in half of them, and with every other one in a quarter of them, so that the
     * effect of each can be told apart. The second half of every pair is the opposite of the first.
     */
    val PLAN: List<Int> = listOf(0, 3, 5, 6, 1, 2, 4, 7).flatMap { turn ->
        val on = Switch.entries.indices.filter { (turn and (it + 1)).countOneBits() % 2 == 1 }
            .sumOf { Switch.entries[it].bit }
        listOf(on, on xor Switch.entries.sumOf { it.bit })
    }

    private val WHOLE_BODY = mapOf("TF_VK_Q4" to "0", "TF_VK_Q4_LM" to "0") + readingPlainly()

    fun all(longText: () -> String): List<FullPiece> = listOf(
        FullPiece("old", Engine.E2.build.name, writing("old"), engine = Engine.E2),
        FullPiece(
            "full",
            "The model at its most precise",
            listOf(ScoreTask("full.pot", 80, FullTexts.pot, against = ScoreTask.Against.ITSELF)),
            extraMb = BODY_MB,
            originals = true,
            changes = WHOLE_BODY + experts(4)
        ),
        FullPiece(
            "new",
            "${Engine.E3.build.name} and its switches",
            writing("new") + ScoreTask("new.pot", 30, FullTexts.pot, PLAN) +
                ScoreTask("new.roof", 30, FullTexts.roof, PLAN.reversed(), ScoreTask.Against.NOTHING),
            changes = mapOf("TF_VK_HEAD1B" to "2")
        ),
        FullPiece(
            "guess0",
            "Without guessing words ahead",
            writing("guess0"),
            asInChats = true,
            changes = ROOM + mapOf("TF_VK_MTP" to "0", "TF_VK_MTP_DEPTH" to null, "TF_VK_MTP_ADAPT" to null)
        ),
        FullPiece(
            "guess1",
            "Guessing one word ahead",
            writing("guess1"),
            asInChats = true,
            changes = ROOM + mapOf("TF_VK_MTP_DEPTH" to "1", "TF_VK_MTP_ADAPT" to null)
        ),
        FullPiece(
            "careful",
            "Experts at 3 bits",
            writing("careful") + ScoreTask("careful.pot", 45, FullTexts.pot) + questions("careful", 6),
            originals = true,
            packs = true,
            asInChats = true,
            changes = ROOM + experts(3)
        ),
        FullPiece(
            "best",
            "${Engine.E3.build.name} as in your chats",
            writing("best") + questions("best", 4) + work("best") + longChat("best", longText, 68) +
                noted("best", longText),
            asInChats = true,
            changes = ROOM
        ),
        FullPiece(
            "think",
            "Thinking, in one piece and in parts",
            Puzzles.all.flatMap(::thinking),
            asInChats = true,
            changes = ROOM
        ),
        FullPiece("end", "The first speed test once more", writing("end"), asInChats = true, changes = ROOM)
    )

    /** Experts at so many bits, made from the original ones: the usual packed file holds them at 2 bits only. */
    private fun experts(bits: Int) =
        mapOf("TF_VK_EXP_BITS" to "$bits", "TF_VK_EXP_Q2" to null, "TF_VK_Q2_PACK" to "0") +
            readingPlainly()

    /** Reading in groups is made for the usual precision only. */
    private fun readingPlainly() =
        mapOf("TF_VK_PREFILL_MB" to null, "TF_VK_PREFILL_GPU_MB" to null, "TF_VK_PREFILL_MOE_MB" to null)

    private fun writing(piece: String) = listOf(
        ReplyTask("$piece.explain", 12, SHORT_REPLY) { listOf(ChatMessage(true, Prompts.EXPLAIN)) },
        ReplyTask("$piece.copy", 12, SHORT_REPLY) { listOf(ChatMessage(true, Prompts.COPY)) }
    )

    /** All with one right answer, each in a chat of its own. */
    private fun questions(piece: String, seconds: Int) =
        Questions.all.filter { it.kind != Question.Kind.LONG }.map { q ->
            ReplyTask("$piece.${q.id}", seconds, 120, q.right) { listOf(ChatMessage(true, q.text)) }
        }

    /** What the person really asks for, as far as code can judge it. */
    private fun work(piece: String) = Work.all.map { w ->
        ReplyTask("$piece.${w.id}", 20, SHORT_REPLY, w.right) { listOf(ChatMessage(true, w.text)) }
    }

    /**
     * One chat: the two texts and then the long one, about 3,000 tokens, before the first question about it. Later a long
     * list fills most of what a chat holds. In the end the engine is loaded anew and has to know all of it.
     */
    private fun longChat(piece: String, longText: () -> String, firstSeconds: Int): List<ReplyTask> {
        val questions = longQuestions()
        return questions.mapIndexed { n, (_, right) ->
            val (seconds, tokens) = when {
                n == 0 -> firstSeconds to 60
                n == LONG_FACTS + 1 -> 60 to 60
                right == null -> 18 to 180
                n == questions.lastIndex -> 20 to 60
                else -> 4 to 60
            }
            ReplyTask("$piece.long-${n + 1}", seconds, tokens, right, reload = n == questions.lastIndex) { answer ->
                FullTexts.pot + FullTexts.roof + longTalk(piece, longText, answer).take(2 * n + 1)
            }
        }
    }

    private fun longTalk(piece: String, longText: () -> String, answer: (String) -> String) =
        longQuestions().flatMapIndexed { i, (text, _) ->
            listOf(
                ChatMessage(true, (if (i == 0) longText().trim() + "\n\n" else "") + text),
                ChatMessage(false, answer("$piece.long-${i + 1}").ifEmpty { "I don't know." })
            )
        }

    /** The questions about the long text come first, [LONG_FACTS] of them. */
    private fun longQuestions(): List<Pair<String, ((String) -> Boolean)?>> {
        val asked = Questions.all.filter { it.kind == Question.Kind.LONG }.map { it.text to it.right }
        return asked + ("Now sum up the notes about the town in about 80 words." to null) +
            (Boxes.list + "\n\n$LAMPS" to Boxes.right(58)) +
            asked[0] +
            ("Now write about 100 words on what the boxes hold and how they are ordered." to null) + asked[3]
    }

    /**
     * What chats do once they are long: the model writes notes on that same chat, and then only has these and the last
     * question. Is it as fast again as in a short chat, and does it still know what was asked before?
     */
    private fun noted(piece: String, longText: () -> String): List<ReplyTask> {
        fun talk(answer: (String) -> String) = FullTexts.pot + FullTexts.roof + longTalk(piece, longText, answer)
        val notes = ReplyTask(
            "$piece.notes",
            35,
            Compaction.limit(thinks = false),
            more = Compaction.env(thinks = false),
            wholeLines = true,
            spare = { book -> "the long chat before it is missing".takeIf { book.done("$piece.long-9") == null } }
        ) { answer -> talk(answer) + ChatMessage(true, Compaction.REQUEST) }
        val facts = longQuestions()
        val asked = listOf(
            facts[0],
            facts[1],
            LAMPS to Boxes.right(58),
            "Now write about 100 words on what we have talked about so far." to null
        )
        return listOf(notes) + asked.mapIndexed { n, (_, right) ->
            ReplyTask(
                "$piece.noted-${n + 1}",
                if (n == 0) {
                    25
                } else if (right == null) {
                    15
                } else {
                    4
                },
                if (right == null) 180 else 60,
                right,
                spare = { book -> "the notes were no use".takeIf { useful(book, piece, talk(book::answer)) == null } }
            ) { answer ->
                val old = talk(answer)
                val short = Compaction.clean(answer("$piece.notes"), old).orEmpty()
                val chat = Compaction.apply(Chat(old), old.size - 2, short)
                val last = chat.visibleToModel
                listOf(last.first().copy(earlier = short)) + last.drop(1) + asked.take(n + 1).flatMapIndexed { i, q ->
                    val said = ChatMessage(false, answer("$piece.noted-${i + 1}").ifEmpty { "I don't know." })
                    listOfNotNull(ChatMessage(true, q.first), said.takeIf { i < n })
                }
            }
        }
    }

    private fun useful(book: FullBook, piece: String, chat: List<ChatMessage>) =
        Compaction.clean(book.answer("$piece.notes"), chat)

    /**
     * A puzzle in one piece, and then the ways chats have to think on while the person reads. All draw with the same dice,
     * so a thought that ends early is the same in each, and is not thought twice.
     */
    private fun thinking(p: Puzzle): List<ReplyTask> {
        val question = ChatMessage(true, p.text)
        val one = "think.${p.id}"

        fun part(way: String, n: Int, round: ThinkOn.Round, often: Double, spare: (FullBook) -> String?): ReplyTask {
            val before = (0 until n).map { "$one-$way$it" }
            return ReplyTask(
                "$one-$way$n",
                ((round.budget + ThinkOn.PART) / PACE * often).toInt(),
                round.budget + ANSWER,
                p.right,
                dice(round.budget) + round.env(ANSWER, ROOMY),
                after = before,
                spare = spare
            ) { answer ->
                val parts = before.map { id ->
                    val (thoughts, part) = Thoughts.split(answer(id))
                    AnswerPart(part, thoughts?.let { Thoughts(it) }, ThinkOn.after(part))
                }
                listOfNotNull(question, ChatMessage(false, "", parts = parts).takeIf { n > 0 })
            }
        }

        fun rest(before: String) = { book: FullBook ->
            val d = book.done(before)
            when {
                d == null -> "the part before it is missing"
                !d.atLimit() -> "the answer was complete"
                else -> null
            }
        }

        val early = (0 until ThinkOn.ROUNDS).map { n ->
            val thought = if (n == 0) 0 else n * ThinkOn.FIRST
            val left = ROOMY - 1000 - n * (ThinkOn.FIRST + LONGEST_ROUND)
            part("early", n, ThinkOn.round(n, LEVEL, left, ThinkOn.Way.EARLY, thought)!!, EARLY_OFTEN[n]) { book ->
                if (n > 0) {
                    rest("$one-early${n - 1}")(book)
                } else {
                    val d = book.done(one)
                    val short =
                        d != null && !d.atLimit() && (d.number("thought") ?: 0.0) in 1.0..ThinkOn.FIRST.toDouble()
                    "it is the same as in one piece".takeIf { short }
                }
            }
        }
        // Thinking past the limit costs most, so only where it was reached, and not for every puzzle.
        val others = Puzzles.all.takeWhile { it.id != p.id }.map { "think.${it.id}-limit0" }
        val limit = listOf(
            part("limit", 0, ThinkOn.Round(LEVEL, last = false), PAST_OFTEN) { book ->
                when {
                    book.done(one)?.atLimit() != true -> "it is the same as in one piece"
                    others.count { book.done(it) != null } >= MOST_PAST_LIMIT -> "two others have shown it"
                    else -> null
                }
            },
            part("limit", 1, ThinkOn.Round(LEVEL, last = true), PAST_OFTEN, rest("$one-limit0"))
        )
        val whole = ReplyTask(one, LEVEL * 2 / 3 / PACE, LEVEL + ANSWER, p.right, dice(LEVEL)) { listOf(question) }
        return listOf(whole) + early + limit
    }

    private fun FullBook.Entry.atLimit() = facts["thought_ended"] == Thoughts.Ended.BUDGET.name

    /** Drawn as Qwen's makers set it for thinking, but always with the same dice. */
    private fun dice(budget: Int) = mapOf(
        "TF_VK_THINK" to "high",
        "TF_VK_THINK_BUDGET" to "$budget",
        "TF_VK_TEMPERATURE" to "1.0",
        "TF_VK_TOP_P" to "0.95",
        "TF_VK_TOP_K" to "20",
        "TF_VK_SEED" to "11"
    )

    /** What the level "Long" thinks. */
    private const val LEVEL = 1024

    /** Tokens a second, for how long it will take. */
    private const val PACE = 14
    private const val MOST_PAST_LIMIT = 2

    /** How often these rounds will be needed, for how long the test will take. */
    private val EARLY_OFTEN = listOf(1.0, 0.7, 0.3)
    private const val PAST_OFTEN = 0.25

    /** A part and what the model is told after it, on the safe side. */
    private const val LONGEST_ROUND = 500

    /** The engine gives thinking two thirds of a reply at most, so the rest has to be this large. */
    private const val ANSWER = 512
    private const val ROOMY = 8192
}
