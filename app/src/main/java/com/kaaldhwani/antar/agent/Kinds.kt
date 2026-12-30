package com.kaaldhwani.antar.agent

import com.kaaldhwani.antar.models.ThinkLevel

/** How much a question needs to be thought about, as far as its words tell. */
enum class Kind { QUICK, USUAL, HARD }

/**
 * Picks how long the model thinks from the question that begins a chat. Only there: the level is the first thing the
 * model reads, so another one later means reading the whole chat again.
 */
object Kinds {
    /** In place of a level: Antar picks one. */
    const val AUTO = "auto"

    private const val SHORT = 120
    private const val LONG = 600
    private val hard = Regex(
        """\b(prove|proof|solve|derive|calculate|compute|how many ways|probability|equation|puzzle|riddle|logic|""" +
            """debug|bug|algorithm|optimi[sz]e|refactor|step by step|plan|strategy|schedule|budget|compare|""" +
            """analy[sz]e|trade-?offs?|pros and cons|design|architecture|why (does|is|are|do|did|would)|what if|""" +
            """explain why|review|critique|estimate|function|script|code)\b""",
        RegexOption.IGNORE_CASE
    )
    private val sum = Regex("""\d\s*[+*×÷^]\s*\d|\d\s+[x/−-]\s+\d""")
    private val quick = Regex(
        """^\W*(hi|hello|hey|thanks|thank you|ok|okay|namaste|good (morning|evening|night)|translate|rewrite|""" +
            """rephrase|reword|shorten|fix (the )?(grammar|spelling)|correct|spell|define|synonyms?|caption|title|""" +
            """what is|what's|what are|who is|who's|who was|when (is|was)|where is|meaning of|tell me a joke)\b""",
        RegexOption.IGNORE_CASE
    )

    fun of(question: String, files: Boolean = false): Kind = when {
        hard.containsMatchIn(question) || sum.containsMatchIn(question) || "```" in question -> Kind.HARD
        question.length > LONG -> Kind.HARD
        !files && question.length <= SHORT && quick.containsMatchIn(question) -> Kind.QUICK
        else -> Kind.USUAL
    }

    /** None for quick things, the shortest level for most, the next for hard ones. The longest are for the person to pick. */
    fun level(kind: Kind, levels: List<ThinkLevel>): String? = when (kind) {
        Kind.QUICK -> null
        Kind.USUAL -> levels.firstOrNull()?.id
        Kind.HARD -> (levels.getOrNull(1) ?: levels.firstOrNull())?.id
    }
}
