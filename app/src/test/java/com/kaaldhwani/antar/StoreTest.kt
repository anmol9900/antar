package com.kaaldhwani.antar

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaaldhwani.antar.agent.Change
import com.kaaldhwani.antar.agent.Evidence
import com.kaaldhwani.antar.agent.Told
import com.kaaldhwani.antar.agent.ToolStep
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.ProfileFile
import com.kaaldhwani.antar.models.qwen4
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class StoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `conversations are kept apart and survive a restart`() {
        var time = 100L
        val dir = File(tmp.root, "chats")
        val store = ChatStore(dir) { time }
        assertNull(store.latest())
        assertEquals(Chat(), store.save(Chat()))
        val file = ChatFile("a.txt", "part", 9)
        val one = store.save(Chat(listOf(ChatMessage(true, "नमस्ते \"x\"", listOf(file)), ChatMessage(false, "🙏")), 1))
        val change = Change("a.js", "x", "y", Change.State.MADE)
        val seen = Evidence(1, 2, listOf("a.org"), "2026-12-21", 1.5, 900, 2, 1, 4, 3)
        val thought = Thoughts("\nso\n", 3, 1.5, Thoughts.Ended.ASKED)
        val steps = listOf(ToolStep("<function=", "Read a", "r"), ToolStep("", "s", "", change, "now answer", thought))
        val tooled = store.save(
            Chat(
                listOf(
                    ChatMessage(true, "q", before = listOf("tools", "day")),
                    ChatMessage(false, "a", steps = steps, evidence = seen, thoughts = thought)
                ),
                project = "o--r",
                told = Told(true, null, "1 May 2026", knowsCode = true, wishes = "short", level = "high"),
                thinking = "high"
            )
        )
        assertEquals(tooled, ChatStore(dir).load(tooled.id))
        store.delete(tooled.id)
        val two = store.save(Chat(listOf(ChatMessage(true, "\n second  \nline"))))
        assertEquals(listOf("100", "101"), listOf(one.id, two.id))
        time = 200
        val more = store.save(one.copy(messages = one.messages + ChatMessage(true, "go on")))
        val again = ChatStore(dir)
        assertEquals(more, again.load("100"))
        assertEquals(more, again.latest())
        assertEquals(listOf("नमस्ते \"x\"", "Conversation"), again.list().map { it.title })
        assertNull(again.load("../chat"))
        again.delete("100")
        assertEquals(listOf("101"), again.list().map { it.id })
    }

    @Test
    fun `the conversation of version 0_2 is brought along once`() {
        val old = File(tmp.root, "chat.json")
        old.writeText("""{"messages":[{"user":true,"text":"hello"},{"user":false,"text":"Hi"}],"start":0}""")
        val store = ChatStore(File(tmp.root, "chats"), old)
        assertEquals("hello", store.latest()!!.title)
        assertFalse(old.exists())
        assertEquals(1, store.list().size)
    }

    @Test
    fun `attached files are kept and can't leave their folder`() {
        val library = Library(File(tmp.root, "library"))
        val a = library.save("../../etc/pass\nwd", "x")
        assertEquals(File(tmp.root, "library"), File(tmp.root, "library").listFiles()!!.single().parentFile)
        library.save("code.js", "1")
        library.save("code.js", "2")
        assertEquals("code.js" to "2", library.read("code.js.txt"))
        assertNull(library.read("../chat.json"))
        library.delete(a.id)
        assertEquals(listOf("code.js"), library.list().map { it.name })
    }

    @Test
    fun `text is told from pictures`() {
        assertEquals("a\nb", TextReader.plain("\uFEFFa\r\nb".toByteArray()))
        assertEquals("नमस्ते", TextReader.plain("नमस्ते".toByteArray()))
        assertEquals("hi", TextReader.plain(byteArrayOf(-1, -2, 'h'.code.toByte(), 0, 'i'.code.toByte(), 0)))
        assertThrows(IOException::class.java) { TextReader.plain(ByteArray(4000) { (it * 37).toByte() }) }
    }

    @Test
    fun `a long file is cut at a line and says so`() {
        val whole = List(500) { "line number $it of the file" }.joinToString("\n")
        val f = ChatFile.fitting("f.txt", whole, 1000)
        assertTrue(f.cut && f.tokens <= 1000 && f.tokens > 900)
        assertTrue(whole.startsWith(f.text + "\n"))
        val prompt = ChatMessage(true, "Sum it up", listOf(f)).prompt
        assertTrue(
            prompt,
            "only the first ${f.text.length} of ${whole.length} letters" in prompt && prompt.endsWith("Sum it up")
        )
        assertFalse(ChatFile.fitting("f.txt", "short", 1000).cut)
        val hindi = ChatFile.fitting("f.txt", "नमस्ते 🙏".repeat(400), 500)
        assertTrue(hindi.tokens <= 500 && !hindi.text.last().isHighSurrogate())
    }

    @Test
    fun `profiles are kept by name and chosen between`() {
        val shelf = ProfileShelf(File(tmp.root, "p"), ModelSettings::name) { ProfileFile.model(it, qwen4) }
        assertEquals(ProfileChoice(), shelf.choice(null))
        val s =
            ModelSettings(
                "Speed test result",
                Tuning(4, 1, 64, 2048, npu = true, grouped = true),
                1300,
                640,
                mapOf("TF_VK_IO_CHUNKS" to "1")
            )
        assertEquals(s, shelf.save(ProfileFile.write(s, qwen4)))
        shelf.save(ProfileFile.write(s.copy(name = "B/../b"), qwen4))
        shelf.save(ProfileFile.write(s.copy(tuning = Tuning(8, 1, 64, 2048)), qwen4))
        assertEquals(2, shelf.all().size)
        assertEquals(8, shelf.find("Speed test result")!!.tuning.readerThreads)
        assertNull(shelf.find("Built in"))
        assertThrows(IOException::class.java) {
            shelf.save(ProfileFile.write(s.copy(name = PhoneProfile.BUILT_IN), qwen4))
        }
        shelf.delete("B/../b")
        assertEquals(ProfileChoice(listOf("Built in", s.name), s.name), shelf.choice(s))
    }
}
