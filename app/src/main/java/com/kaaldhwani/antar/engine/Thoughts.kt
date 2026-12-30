package com.kaaldhwani.antar.engine

/** What the model thought before it answered. */
data class Thoughts(
    /** Exactly as the model wrote it: it has to read the same again with the next question. */
    val text: String,
    val tokens: Int = 0,
    val seconds: Double = 0.0,
    val ended: Ended = Ended.ITSELF,
    /** The model reads it again with the next question. Left out to save room, it is only there for the person. */
    val kept: Boolean = true
) {
    enum class Ended {
        ITSELF,

        /** It used all the tokens it was given. */
        BUDGET,

        /** The person wanted the answer. */
        ASKED,

        /** The whole reply was stopped. There is no answer. */
        STOPPED,

        /** It wrote the same passage again and again, so Antar asked for the answer. */
        REPEATED
    }

    companion object {
        private const val OPEN = "<think>"
        private const val CLOSE = "</think>"

        /** The thinking in a reply, if it has any, and the answer after it. */
        fun split(reply: String): Pair<String?, String> {
            if (!reply.startsWith(OPEN)) return null to reply
            val at = reply.indexOf(CLOSE)
            if (at < 0) return reply.substring(OPEN.length) to ""
            return reply.substring(OPEN.length, at) to reply.substring(at + CLOSE.length)
        }
    }
}

/** Counts a reply's thinking while it is written. */
class ThoughtMeter(private val now: () -> Long = EngineLog::clock) {
    private var since = 0L
    private var count = 0
    private var seconds = 0.0

    /** Call with each longer version of the reply; the engine sends one for every token. */
    fun read(reply: String): Pair<Thoughts?, String> {
        val (thought, answer) = Thoughts.split(reply)
        if (thought == null) return null to answer
        if (since == 0L) since = now()
        if ("</think>" !in reply) {
            count++
            seconds = (now() - since) / 1000.0
        }
        return Thoughts(thought, count, seconds) to answer
    }

    /** The finished reply, with what the engine itself said about it. */
    fun finish(reply: String, stats: ReplyStats?): Pair<Thoughts?, String> {
        val (thought, answer) = Thoughts.split(reply)
        if (thought == null) return null to answer
        val tokens = stats?.thoughtTokens?.takeIf { it > 0 } ?: count
        return Thoughts(thought, tokens, seconds, stats?.thoughtEnded ?: Thoughts.Ended.ITSELF) to answer
    }
}
