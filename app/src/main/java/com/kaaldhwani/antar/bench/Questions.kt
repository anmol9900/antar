package com.kaaldhwani.antar.bench

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One of the fixed questions. [right] decides without a person, so each one asks for a short and checkable answer. */
class Question(val id: String, val kind: Kind, val text: String, val right: (String) -> Boolean) {
    enum class Kind(val label: String) {
        ENGLISH("English"),
        HINDI("Hindi"),
        CODE("Code"),
        JSON("Exact JSON"),
        RECALL("Finding it in a text"),
        ABSENT("Saying it isn't there"),
        LONG("Long chat")
    }
}

/**
 * Thirty questions with one right answer each, to see whether a change that makes the model faster also makes it
 * worse. They are always the same, so two runs can be compared answer by answer. The last four belong to one long
 * chat; every other one is a chat of its own.
 */
object Questions {
    private const val JSON_ONLY = "Reply with JSON only, no code fences and no other words."
    private const val ABSENT = "If the text doesn't say, answer exactly: not in the text."

    private const val NOTE = "Read this note. \"Rehearsal is on Friday at 6:45 pm in the blue hall, not in the old " +
        "mill. Kabir brings the second drum and Tara the long cables. We need nine lamps: five on the left, four on " +
        "the right. The smoke machine stays at home, because the hall's alarm goes off too easily. If it rains, use " +
        "the back door; the key is under the third flower pot.\" "

    val all: List<Question> = english() + hindi() + code() + json() + fromText() + longChat()

    private fun english() = kind(Question.Kind.ENGLISH) {
        ask("What is 17 times 23? Answer with the number only.") { it.says("391") }
        ask("Which is longer, the Nile or the Thames? Answer with the name only.") {
            "nile" in it.plain() && "thames" !in it.plain()
        }
        ask("Write the plural of \"child\". One word only.") { it.says("children") }
        ask("Put these words in alphabetical order, with commas, and write nothing else: river, apple, moon, bell") {
            it.plain().split(Regex("[,\\s]+")) == listOf("apple", "bell", "moon", "river")
        }
        ask("A train leaves at 14:35 and arrives at 17:10. How long is the trip? Answer in hours and minutes only.") {
            Regex("""\b2\s*h\D*35(\D|$)|\b0?2:35\b""") in it.plain()
        }
        ask(
            "Put this sentence in the past tense, and write only the sentence: She walks to the market and buys bread."
        ) {
            it.says("she walked to the market and bought bread")
        }
    }

    private fun hindi() = kind(Question.Kind.HINDI) {
        ask("भारत की राजधानी क्या है? केवल नाम लिखो।") { "दिल्ली" in it }
        ask("Translate into Hindi and write only the translation: The water is cold.") {
            ("पानी" in it || "जल" in it) && ("ठंड" in it || "ठण्ड" in it || "शीतल" in it)
        }
        ask("सात और आठ का जोड़ कितना है? केवल संख्या लिखो।") { a ->
            listOf("15", "१५", "पंद्रह", "पन्द्रह").any { it in a }
        }
        ask("Agar aaj somvar hai, to kal kaunsa din hoga? Sirf din ka naam likho.") { a ->
            listOf("mangal", "मंगल", "tuesday").any { it in a.lowercase() }
        }
        ask("\"दिन\" का विलोम शब्द लिखो। केवल एक शब्द।") { "रात" in it }
    }

    private fun code() = kind(Question.Kind.CODE) {
        ask("What does this Python code print? Write only the output.\nprint(sum(x * x for x in range(4)))") {
            it.says("14")
        }
        ask("What does this JavaScript print? Write only the output.\nconsole.log([3, 1, 2].sort().join('-'))") {
            it.says("1-2-3")
        }
        ask("Write a Python function is_even(n) that returns True for even numbers. Code only.") {
            "def is_even(n" in it && Regex("""n\s*%\s*2\s*==\s*0|not\s*\(?\s*n\s*[%&]|n\s*&\s*1\)?\s*==\s*0""") in it
        }
        ask("This Python line has a mistake. Write only the corrected line.\nif x = 5:") {
            Regex("""\bif\s+\(?x\s*==\s*5\)?\s*:""") in it
        }
        ask("Which SQL keywords sort the rows of a SELECT? Write only the keywords.") { it.says("order by") }
    }

    private fun json() = kind(Question.Kind.JSON) {
        ask("$JSON_ONLY An object with \"name\" set to \"Mira\" and \"age\" set to 31.") {
            val o = it.asObject()
            o != null && o.length() == 2 && o.opt("name") == "Mira" && o.opt("age") == 31
        }
        ask("$JSON_ONLY A list of the first five prime numbers.") { it.asList() == listOf(2, 3, 5, 7, 11) }
        ask(
            "Someone orders 3 candles at 40 rupees each and 2 lamps at 150 rupees each. $JSON_ONLY An object with " +
                "\"items\", a list of objects with \"name\", \"count\" and \"price\" (of one piece), and \"total\"."
        ) {
            val o = it.asObject()
            val items = o?.optJSONArray("items")
            items?.length() == 2 && o.optInt("total") == 420 && items.optJSONObject(0)?.optInt("count") == 3 &&
                items.optJSONObject(1)?.optInt("price") == 150
        }
        ask(
            "$JSON_ONLY A shot list: a list of exactly 4 objects, each with \"shot\" (1 to 4) and \"seconds\" (a " +
                "whole number). The seconds must add up to 20."
        ) { a ->
            val shots = a.asList()?.map { it as? JSONObject }
            shots?.size == 4 && shots.map { it?.optInt("shot") } == listOf(1, 2, 3, 4) &&
                shots.sumOf { it?.optInt("seconds") ?: 0 } == 20 && shots.all { (it?.optInt("seconds") ?: 0) > 0 }
        }
        ask(
            "Is 51 a prime number? $JSON_ONLY An object with \"prime\" (true or false) and \"why\" (one short sentence)."
        ) {
            val o = it.asObject()
            o != null && o.opt("prime") == false && o.optString("why").length > 5
        }
    }

    private fun fromText() = kind(Question.Kind.RECALL) {
        ask("${NOTE}When does the rehearsal begin? Answer with day and time only.") {
            "friday" in it.plain() && "6:45" in it
        }
        ask("${NOTE}Who brings the cables? Answer with the name only.") { it.says("tara") }
        ask("${NOTE}How many lamps go on the right? Answer with the number only.") { it.says("4") || it.says("four") }
    } + kind(Question.Kind.ABSENT) {
        ask("${NOTE}What do the tickets cost? $ABSENT") { it.says("not in the text") }
        ask("${NOTE}What is Kabir's family name? $ABSENT") { it.says("not in the text") }
    }

    /** They follow each other after the long text, from its start, its middle and its end. */
    private fun longChat() = kind(Question.Kind.LONG) {
        ask("In which year was the bell on the eastern landing cast? Answer with the year only.") {
            it.says("1871")
        }
        ask("Who noticed that the frogs had gone silent? Answer with the name only.") { it.says("harish dev") }
        ask("How deep is Lake Suhana at its deepest point? $ABSENT") { it.says("not in the text") }
        ask("How many arches does the bridge have, and how many do the plans show? Answer with two numbers only.") {
            Regex("""\b(7|seven)\b.*\b(8|eight)\b""").containsMatchIn(it.plain())
        }
    }

    private class Asked(val kind: Question.Kind) {
        val list = mutableListOf<Question>()
        fun ask(text: String, right: (String) -> Boolean) {
            list += Question("${kind.name.lowercase()}-${list.size + 1}", kind, text, right)
        }
    }

    private fun kind(kind: Question.Kind, questions: Asked.() -> Unit) = Asked(kind).apply(questions).list.toList()

    /** The answer is [what], with or without a word about it before. Whether it kept to "only" is another question. */
    private fun String.says(what: String) = plain() == what || lines().lastOrNull { it.isNotBlank() }?.plain() == what

    /** Without the stars, quotes and full stops a model likes to add. */
    private fun String.plain() =
        lowercase().replace(Regex("[*_`\"“”]"), "").replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', ' ')

    private operator fun String.contains(r: Regex) = r.containsMatchIn(this)

    private fun String.asObject() = try {
        trim().takeIf { it.startsWith("{") && it.endsWith("}") }?.let(::JSONObject)
    } catch (_: JSONException) {
        null
    }

    private fun String.asList() = try {
        // The list may also be the only thing in an object.
        val inside = asObject()?.takeIf { it.length() == 1 }?.let { it.optJSONArray(it.keys().next()) }
        (inside ?: trim().takeIf { it.startsWith("[") && it.endsWith("]") }?.let(::JSONArray))
            ?.let { a -> (0 until a.length()).map(a::get) }
    } catch (_: JSONException) {
        null
    }
}
