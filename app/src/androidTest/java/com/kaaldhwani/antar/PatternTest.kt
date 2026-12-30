package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android's search patterns are not quite the laptop's: `\b?` closes the app here and works there. */
@RunWith(AndroidJUnit4::class)
class PatternTest {
    private val sources = InstrumentationRegistry.getInstrumentation().context.assets

    @Test
    fun theFixedQuestionsAreCheckedAlikeOnAndroid() = assertEquals(emptyList<String>(), QuestionSamples.mistakes())

    /** The app's own source is packed into this test, so that new patterns are tried without being listed. */
    @Test
    fun androidTakesEveryPatternInTheApp() {
        val patterns = files("com").flatMap { f ->
            val code = sources.open(f).use { it.readBytes().decodeToString() }
            RAW.findAll(code).map { it.groupValues[1] } +
                PLAIN.findAll(code).map { m -> ESCAPE.replace(m.groupValues[1]) { unescaped(it.groupValues[1]) } }
        }.filter { "\${" !in it }
        assertTrue("found ${patterns.size}", patterns.size > 60)
        val refused = patterns.filter { runCatching { Regex(it) }.isFailure }
        assertEquals(emptyList<String>(), refused)
    }

    private fun files(dir: String): List<String> = sources.list(dir).orEmpty().flatMap {
        if (it.endsWith(".kt")) listOf("$dir/$it") else files("$dir/$it")
    }

    private fun unescaped(c: String) = when {
        c == "n" -> "\n"
        c == "t" -> "\t"
        c == "r" -> "\r"
        c.length == 5 -> c.drop(1).toInt(16).toChar().toString()
        else -> c
    }

    private companion object {
        val RAW = Regex("Regex\\(\\s*\"\"\"(.*?)\"\"\"", RegexOption.DOT_MATCHES_ALL)
        val PLAIN = Regex("Regex\\(\\s*\"((?:[^\"\\\\\\n]|\\\\.)+)\"")
        val ESCAPE = Regex("\\\\(u[0-9a-fA-F]{4}|.)")
    }
}
