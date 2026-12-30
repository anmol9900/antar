package com.kaaldhwani.antar

import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.Reading
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.ui.Live
import com.kaaldhwani.antar.ui.live
import com.kaaldhwani.antar.ui.took
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLineTest {
    private val asked = ChatState(draft = "")
    private val thought = Thoughts("So", 1200)
    private val part = AnswerPart("First.", null, "")

    private fun what(state: ChatState, typing: Boolean = false, loaded: Boolean = true) = live(state, typing, loaded)

    @Test
    fun `it says what goes on from the question to the last word`() {
        assertEquals(Live("Loading the model"), what(asked, loaded = false))
        assertEquals(Live("Reading"), what(asked))
        assertEquals(Live("Reading", "50%"), what(asked.copy(reading = Reading(50, 100, 0))))
        assertEquals(Live("Finding the first word"), what(asked.copy(reading = Reading(100, 100, 0))))
        assertEquals(Live("Thinking", "%,d tokens thought".format(1200)), what(asked.copy(thoughts = thought)))
        assertEquals(Live("Typing"), what(asked.copy(draft = "Hello", thoughts = thought), typing = true))
        // The model is done, and the last words still come up.
        assertEquals(Live("Typing"), what(ChatState(), typing = true))
        assertNull(what(ChatState()))
    }

    @Test
    fun `it tells typing from thinking on, as the person sees it`() {
        val on = asked.copy(parts = listOf(part), thoughts = thought)
        assertEquals("Typing, and thinking on", what(on, typing = true)!!.what)
        assertEquals("Thinking on", what(on)!!.what)
        assertEquals("Thinking on", what(on.copy(thoughts = null))!!.what)
        val noting = asked.copy(parts = listOf(part), doing = "Noting how far it is")
        assertEquals("Noting how far it is", what(noting)!!.what)
        assertEquals("Typing", what(noting, typing = true)!!.what)
    }

    @Test
    fun `time is short to read`() {
        assertEquals("59 s", took(59))
        assertEquals("2 min 5 s", took(125))
    }
}
