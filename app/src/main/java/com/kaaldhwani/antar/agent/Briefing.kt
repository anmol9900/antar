package com.kaaldhwani.antar.agent

/** What the model has been told in a chat about its tools and the person's wishes, so that it is told only what changed. */
data class Told(
    val internet: Boolean = false,
    val project: String? = null,
    val day: String = "",
    /** Tools it has read about in this chat, even if they are switched off now. */
    val knowsInternet: Boolean = internet,
    val knowsCode: Boolean = project != null,
    /** How the person wants every answer. */
    val wishes: String = "",
    /** How long it thinks. The model reads that before everything else, so with another level it all starts afresh. */
    val level: String? = null,
    /** Which model it was: another one has read nothing yet. */
    val model: String = FIRST_MODEL
) {
    val hasTools get() = knowsInternet || knowsCode

    companion object {
        /** The only model there was before chats noted theirs. */
        const val FIRST_MODEL = "qwen4-35b-a3b"
    }
}

/**
 * Tells the model about its tools without making it read the chat again. The engine can only go on from what it has
 * read; any change to earlier text means reading everything from the start, a minute or more on a phone. So a chat's
 * first words never change, and a switch turned later is told at that point.
 */
object Briefing {
    /** The first one is the same in every chat with the same tools: the engine keeps what it made of it as a file. */
    fun start(now: Told): List<String> {
        val tools = Toolbox.prompt(now.internet, now.project != null) ?: return listOfNotNull(wishes(now))
        return listOf(tools, facts(now).joinToString("\n"))
    }

    private fun facts(now: Told) = listOfNotNull(
        "Today is ${now.day}.".takeIf { now.internet },
        now.project?.let(::projectIs),
        wishes(now)
    )

    private fun wishes(now: Told) =
        now.wishes.takeIf { it.isNotBlank() }?.let { "The person's wishes for every answer in this chat: $it" }

    private fun projectIs(name: String) =
        "The open project is $name. Look things up in it with your functions instead of guessing."

    /** What to say when [old] became [now], or null, and what the model then knows. */
    fun change(old: Told, now: Told): Pair<String?, Told> {
        val knows = now.copy(
            // Without the internet the day doesn't matter, and isn't told.
            day = if (now.internet) now.day else old.day,
            knowsInternet = old.knowsInternet || now.internet,
            knowsCode = old.knowsCode || now.project != null
        )
        if (!old.hasTools && now.hasTools) return start(now).joinToString("\n\n").ifEmpty { null } to knows
        val said = mutableListOf<String>()
        val newInternet = now.internet && !old.knowsInternet
        val newCode = now.project != null && !old.knowsCode
        if (newInternet || newCode) said += Toolbox.more(newInternet, newCode)
        if (now.internet && !old.internet && old.knowsInternet) {
            said += "Internet is on again: you can use search, open_page and get_repo."
        }
        if (!now.internet && old.internet) {
            said += "Internet is switched off now. Don't call search, open_page or get_repo."
        }
        if (now.project != old.project) {
            said += now.project?.let(::projectIs)
                ?: "No project is open now. Don't call list_files, search_code, read_file or edit_file."
        }
        if (now.internet && now.day != old.day) said += "Today is ${now.day}."
        if (now.wishes != old.wishes) said += wishes(now) ?: "The person has no more wishes for how you answer."
        return said.joinToString("\n\n").ifEmpty { null } to knows
    }
}
