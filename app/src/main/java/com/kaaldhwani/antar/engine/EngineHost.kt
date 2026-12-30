package com.kaaldhwani.antar.engine

import com.kaaldhwani.antar.Chat
import com.kaaldhwani.antar.agent.Toolbox
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

sealed interface Outcome {
    data class Done(val text: String, val stats: ReplyStats?) : Outcome

    /** The conversation no longer fits the model's memory. */
    data object TooLong : Outcome

    data class Failed(val reason: String) : Outcome
}

/** Owns the engine: one thread does everything, as the engine keeps per-thread state and one model in memory. */
class EngineHost(
    private val api: EngineApi,
    private val log: EngineLog,
    private val heat: () -> Int = { 0 },
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val phone: () -> PhoneProfile = { PhoneProfile() },
    private val keeper: ChatKeeper? = null,
    /** Android's forecast of the heat, see [HeatPacer.SOON]. */
    private val forecast: () -> Float = { 0f }
) {
    private val dispatcher = Executors.newSingleThreadExecutor {
        Thread(null, it, "antar-engine", STACK_BYTES)
    }.asCoroutineDispatcher()

    private var settingsInUse = emptySet<String>()

    /** The engine in use; null until the first question chooses one. */
    private var engine: Engine? = null

    /** The chat whose text the engine has read, and whether its file is behind. Used on the engine's thread only. */
    private var held: String? = null
    private var unsaved = false

    /** The file of that chat says all that the chat does. */
    private var current = false

    @Volatile
    private var stopAsked = false

    @Volatile
    var busy = false
        private set

    suspend fun generate(
        modelDir: String,
        profile: EngineProfile,
        messages: List<ChatMessage>,
        /** The chat this belongs to, to go on from what the engine knows of it. Null for a test question. */
        chat: String? = null,
        /** Not part of the chat, only asked in it. The chat's file stays as it is, and the chat goes on from that. */
        aside: Boolean = false,
        onText: (String) -> Unit
    ): Outcome = withContext(dispatcher) {
        busy = true
        val phoneNow = phone()
        stopAsked = false
        try {
            if (chat != held) save()
            if (!use(profile, settings(chat, messages, profile))) return@withContext Outcome.Failed(NO_ENGINE)
            if (!aside || chat != held) current = false
            held = chat
            unsaved = chat != null && !aside
            log.reading = null
            log.scoring = null
            val before = log.replies
            var last = ByteArray(0)
            var hot = false
            val rc = api.generate(
                modelDir,
                toJson(messages),
                object : TextSink {
                    override fun onText(utf8: ByteArray) {
                        last = utf8
                        // Errors arrive through this same callback, so a lone name isn't shown as a reply yet.
                        if (!looksLikeError(utf8)) onText(utf8.decodeWhole())
                        val status = heat()
                        if (HeatPacer.mustStop(status)) {
                            hot = true
                            api.stop()
                        }
                        val pause = HeatPacer.pauseMs(status, phoneNow, forecast)
                        if (pause > 0 && !stopAsked) sleep(pause)
                    }
                }
            )
            when {
                rc == 0 && hot -> Outcome.Failed("The phone is too hot. Let it cool for a few minutes.")
                rc == 0 -> Outcome.Done(last.decodeWhole(), statsAfter(before))
                rc == -2 -> Outcome.Failed("The graphics driver could not give the model its memory.")
                last.decodeToString() == "PromptTooLong" -> Outcome.TooLong
                else -> Outcome.Failed(inWords(last.decodeToString()))
            }
        } finally {
            busy = false
        }
    }

    /** Settings of an earlier model or run must not leak into this one. False: the phone can't open this engine. */
    private fun use(profile: EngineProfile, more: Map<String, String>): Boolean {
        if (profile.engine != engine) {
            save()
            held = null
            api.unload()
            if (!api.choose(profile.engine.file)) return false
            engine = profile.engine
        }
        val env = profile.env + more
        (settingsInUse - env.keys).forEach { api.setEnv(it, null) }
        env.forEach { (k, v) -> api.setEnv(k, v) }
        settingsInUse = env.keys
        return true
    }

    private fun settings(chat: String?, messages: List<ChatMessage>, profile: EngineProfile) = chat?.let { id ->
        // The first of two notes at the start is the same in many chats; a single one is this chat's own.
        // How much the model thinks is written before even that.
        keeper?.settings(id, messages.first().before.takeIf { it.size > 1 }?.first()?.let { profile.firstWords + it })
    }.orEmpty()

    private fun save() {
        val id = held
        if (unsaved && id != null) current = keeper?.keep(id, api::save) == true
        unsaved = false
    }

    /**
     * The chat no longer says what the engine read last, as when a repeating reply was cut short. Its file stays
     * as it was: older, but the chat still goes on from it.
     */
    fun forgetReply() {
        unsaved = false
        current = false
    }

    /**
     * Has the engine read the chat [messages] before the next question comes, up to where that will begin. False when
     * it didn't get there. The last message only stands for that question.
     */
    suspend fun readAhead(modelDir: String, profile: EngineProfile, messages: List<ChatMessage>, chat: String) =
        withContext(dispatcher) {
            busy = true
            stopAsked = false
            try {
                if (chat != held) save()
                if (!use(
                        profile,
                        settings(chat, messages, profile) + ("TF_VK_READ_AHEAD" to "1")
                    )
                ) {
                    return@withContext false
                }
                held = chat
                current = false
                val rc = api.generate(
                    modelDir,
                    toJson(messages),
                    object : TextSink {
                        override fun onText(utf8: ByteArray) = Unit
                    }
                )
                unsaved = rc == 0 && !stopAsked
                unsaved
            } finally {
                busy = false
            }
        }

    /** Writes what the engine knows of the chat to its file, if that is behind. True: the file now says all of it. */
    suspend fun keep() = withContext(dispatcher) {
        save()
        current
    }

    /** Proves once, after a reply, that a chat's file stands for what the engine knows. */
    suspend fun check() = withContext(dispatcher) {
        if (keeper?.needsCheck != true) return@withContext
        held?.let { keeper?.check(it, api::save) }
        unsaved = held != null
    }

    /** Loads the model, and the chat if it has a file, while the person is still typing. */
    suspend fun prepare(modelDir: String, profile: EngineProfile, chat: Chat) = withContext(dispatcher) {
        if (held != null) return@withContext true
        val more = settings(chat.id, chat.visibleToModel.ifEmpty { listOf(ChatMessage(true, "")) }, profile)
        if (!use(profile, more)) return@withContext false
        val file = keeper?.file(chat.id).orEmpty()
        val loaded = api.prepare(modelDir, file) == 0
        if (loaded && file.isNotEmpty()) held = chat.id
        unsaved = false
        loaded
    }

    fun stop() {
        stopAsked = true
        api.stop()
    }

    fun answerNow() = api.answerNow()

    /** While on, the engine stands still between two words. It forgets this when the next question comes. */
    fun standStill(on: Boolean) = api.standStill(on)

    fun standing() = api.standing()

    /** Writes what the engine knows now to [path], for a reply or a text that goes on another time. */
    suspend fun saveTo(path: String) = withContext(dispatcher) { api.save(path, false) == 0 }

    suspend fun unload() = withContext(dispatcher) {
        save()
        held = null
        api.unload()
    }

    /** The log travels through a pipe, so the closing line can land just after the call returns. */
    private fun statsAfter(before: Int): ReplyStats? {
        repeat(LOG_WAIT_TRIES) {
            if (log.replies > before) return log.lastReply
            sleep(LOG_WAIT_MS)
        }
        return null
    }

    companion object {
        private const val STACK_BYTES = 64L shl 20
        private const val LOG_WAIT_TRIES = 25
        private const val LOG_WAIT_MS = 20L
        private const val NO_ENGINE = "This phone can't open that engine."
        private val errorName = Regex("[A-Z][a-z]+([A-Z][A-Za-z0-9]*)+")

        private fun inWords(error: String) = reasons[error]?.let { "$it ($error)" }
            ?: "Engine error: ${error.ifEmpty { "unknown" }}"

        private const val BROKEN = "The model's files are not as the engine needs them."
        private val reasons = mapOf(
            "NotEnoughMemory" to "There is too little free memory for this model. Close other apps and try again.",
            "VkAllocFailed" to "The graphics chip could not give the model its memory. Close other apps and try again.",
            "TemplateFailed" to "This model's chat template can't be used for this conversation. Try a new chat.",
            "NoChatTemplate" to "The model has no chat template.",
            "MissingTensor" to BROKEN,
            "BadTensorShape" to BROKEN,
            "UnexpectedDType" to BROKEN,
            "BadSafetensors" to BROKEN,
            "ShortRead" to BROKEN,
            "BadIndex" to BROKEN,
            "UnsupportedModel" to "The engine doesn't know this kind of model."
        )

        fun looksLikeError(utf8: ByteArray) = utf8.size < 64 && errorName.matches(utf8.decodeToString())

        /** Leaves out a character whose last bytes haven't arrived yet. */
        fun ByteArray.decodeWhole(): String = decodeToString().trimEnd('\uFFFD')

        const val UNANSWERED = "(Not answered: web search was down for a moment. It may work again now.)"

        fun toJson(messages: List<ChatMessage>): ByteArray {
            val said = mutableListOf<Triple<String, String, String?>>()
            for ((i, m) in messages.withIndex()) {
                m.before.forEach { said += Triple("system", it, null) }
                // The model copies its own words. One "I can't search" in a chat, and it never tries again.
                if (!m.fromUser && i < messages.lastIndex && Toolbox.lookedInVain(m.steps)) {
                    said += Triple("assistant", UNANSWERED, null)
                    continue
                }
                m.steps.forEach {
                    said += Triple("assistant", it.text, it.thoughts?.text)
                    said += Triple("tool", it.result, null)
                    it.after?.let { told -> said += Triple("system", told, null) }
                }
                m.parts.filter { !it.noted }.forEach { it ->
                    said += Triple("assistant", it.text, it.thoughts?.takeIf { t -> t.kept }?.text)
                    said += Triple("system", it.after, null)
                }
                if (m.fromUser) {
                    said += Triple("user", m.prompt, null)
                } else if (m.text.isNotEmpty() || m.thoughts?.kept == true) {
                    said += Triple("assistant", m.prompt, m.thoughts?.takeIf { it.kept }?.text)
                }
            }
            return said.joinToString(",", "[", "]") { (role, text, thought) ->
                val before = thought?.let { """"reasoning_content":${quote(it)},""" }.orEmpty()
                """{"role":"$role",$before"content":${quote(text)}}"""
            }.toByteArray()
        }

        private fun quote(s: String) = buildString(s.length + 2) {
            append('"')
            for (c in s) {
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
    }
}
