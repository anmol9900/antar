package com.kaaldhwani.antar.bench

import com.kaaldhwani.antar.agent.Checks

/** One right answer, but one that has to be thought about. */
class Puzzle(val id: String, answer: Int, text: String) {
    val text = "$text End your answer with that number."
    val right: (String) -> Boolean = { said ->
        Regex("""\d[\d,]*""").findAll(said).lastOrNull()?.value?.replace(",", "") == "$answer"
    }
}

/** For the full test: sums, dates, order, rates and code. Every answer was worked out by a program. */
object Puzzles {
    val all = listOf(
        Puzzle(
            "remainders",
            79,
            "Find the smallest whole number above 0 that leaves 3 when divided by 4, 4 when divided by 5, and 2 when " +
                "divided by 7."
        ),
        Puzzle(
            "shots",
            21,
            "A film has 6 shots. Each one is 3 seconds longer than the one before it. The whole film lasts 81 " +
                "seconds. How many seconds is the last shot?"
        ),
        Puzzle(
            "either",
            42,
            "How many whole numbers from 1 to 200 can be divided by 6 or by 8, but not by both?"
        ),
        Puzzle(
            "price",
            25_000,
            "A camera is sold with 20 percent off. After that 18 percent tax is added, and the buyer pays 23,600 " +
                "rupees. What was the price before the discount, in rupees?"
        ),
        Puzzle(
            "songs",
            4,
            "Five songs A, B, C, D and E are played one after another. A comes right after C. B comes after D, " +
                "with at least one song in between. E is neither first nor last. D is not first and comes before E. " +
                "At which place, counted from 1, is E played?"
        ),
        Puzzle(
            "date",
            3,
            "The 1st of March is a Monday. A reel goes out on that day and then on every third day. On which day of " +
                "April does the 12th reel go out?"
        ),
        Puzzle(
            "render",
            24,
            "One computer renders a film in 60 minutes, another one in 40 minutes. How many minutes do they need " +
                "together, if both work at their own speed from the start?"
        ),
        Puzzle(
            "code",
            CODE_ANSWER,
            "What does this Python program print?\n```python\na, b = 1, 2\nfor i in range(6):\n    if (a + b) % 3 == " +
                "0:\n        a = a + b\n    else:\n        a, b = b, a + i\nprint(a * 10 + b)\n```"
        )
    )
}

private const val CODE_ANSWER = 94

/** A task as the person gives it, of which code can say whether it was done. */
class Work(val id: String, val text: String, val right: (String) -> Boolean) {
    companion object {
        val all = listOf(
            checked(
                "shot-list",
                "Write a shot list for a 30-second reel about rain on a temple, as JSON only: a list of 6 shots, " +
                    "each with \"shot\", \"what\" and \"seconds\". The seconds must add up to 30.",
                finds = 3
            ),
            checked("titles", "Give me 7 titles for a slow song about a river, as a numbered list. Titles only.", 1),
            Work(
                "lyrics",
                "बारिश की रात पर एक धीमे गीत के लिए चार पंक्तियाँ लिखो। केवल चार पंक्तियाँ, हिंदी में।"
            ) { said ->
                val lines = said.lines().filter { it.isNotBlank() }
                lines.size == 4 && lines.all { l -> l.any { it in 'ऀ'..'ॿ' } && l.none { it in 'a'..'z' } }
            },
            Work(
                "costs",
                "A video needs 4 clips at 35 credits each, 2 at 120 and 1 at 90. Make a table with the columns Clip, " +
                    "Count, Each and Total, and write the sum of all below it."
            ) { said -> "|" in said && "470" in said && Checks.of("", said).faults.isEmpty() }
        )

        /** Antar's own checks must find no fault, and at least so many things that are as asked. */
        private fun checked(id: String, text: String, finds: Int) =
            Work(id, text) { said -> Checks.of(text, said).run { faults.isEmpty() && fine.size >= finds } }
    }
}

/** A long list in which each line can be asked for: about 2,700 tokens. */
object Boxes {
    private val colours = listOf("blue", "red", "green", "white", "brown")
    private fun lamps(box: Int) = box * 7 % 31 + 3

    val list = "This is the archive's list of boxes:\n" + (1..130).joinToString("\n") { n ->
        "Box $n: ${lamps(n)} lamps, ${colours[n * 3 % 5]}, shelf ${'A' + n % 7}${n % 9 + 1}"
    }

    fun right(box: Int): (String) -> Boolean =
        { said -> Regex("""\d+""").findAll(said).lastOrNull()?.value == "${lamps(box)}" }
}
