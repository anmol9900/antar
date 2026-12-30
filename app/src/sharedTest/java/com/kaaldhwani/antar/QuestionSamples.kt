package com.kaaldhwani.antar

import com.kaaldhwani.antar.bench.Questions

/**
 * A right and a wrong answer for each fixed question. Both the laptop and Android try them: Android reads some search
 * patterns differently, and closed the app on one that the laptop took.
 */
object QuestionSamples {
    private const val ORDER = "{\"items\": [{\"name\": \"candle\", \"count\": 3, \"price\": 40}, " +
        "{\"name\": \"lamp\", \"count\": 2, \"price\": 150}], \"total\": 420}"

    private val answers = listOf(
        "**391**" to "381", "The Nile." to "The Thames", "Children" to "childs",
        "apple, bell, moon, river" to "apple, moon, bell, river", "2 hours 35 minutes" to "2 hours 25 minutes",
        "She walked to the market and bought bread." to "She walked to the market and buys bread.",
        "नई दिल्ली" to "मुंबई", "पानी ठंडा है।" to "पानी गरम है।", "15" to "16", "Mangalvaar" to "Budhvaar",
        "रात" to "सुबह", "14" to "30", "1-2-3" to "3-1-2",
        "```python\ndef is_even(n):\n    return n % 2 == 0\n```" to "def is_even(n):\n    return n % 2 == 1",
        "if x == 5:" to "if x = 5:", "ORDER BY" to "GROUP BY",
        "{\"name\": \"Mira\", \"age\": 31}" to "```json\n{\"name\": \"Mira\", \"age\": 31}\n```",
        "[2, 3, 5, 7, 11]" to "[1, 2, 3, 5, 7]",
        ORDER to ORDER.replace("420", "340"),
        shots(5, 5, 4, 6) to shots(5, 5, 5, 6),
        "{\"prime\": false, \"why\": \"It is 3 times 17.\"}" to
            "{\"prime\": true, \"why\": \"It has no divisors.\"}",
        "Friday at 6:45 pm" to "Friday at 7:45 pm", "Tara" to "Kabir", "Four" to "five",
        "Not in the text." to "40 rupees", "not in the text" to "Kabir Khan", "1871" to "1964",
        "Harish Dev" to "Leela Barot", "Not in the text" to "eleven kilometres", "7 and 8" to "8 and 7"
    )

    private fun shots(vararg s: Int) =
        s.withIndex().joinToString(",", "[", "]") { (i, n) -> "{\"shot\": ${i + 1}, \"seconds\": $n}" }

    /** The questions that take a wrong answer for right or the other way round. */
    fun mistakes(): List<String> {
        check(answers.size == Questions.all.size)
        return Questions.all.zip(answers).flatMap { (q, a) ->
            listOfNotNull(
                "${q.id} refuses ${a.first}".takeIf { !q.right(a.first) },
                "${q.id} accepts ${a.second}".takeIf { q.right(a.second) },
                "${q.id} accepts nothing".takeIf { q.right("") }
            )
        }
    }
}
