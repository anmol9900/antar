package com.kaaldhwani.antar

import com.kaaldhwani.antar.engine.ChatMessage
import java.io.File
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReportTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val noon = LocalDateTime.of(2026, 12, 28, 12, 0, 5)

    @Test
    fun logLinesStayOnOneLineAndSkipUnknowns() {
        val log = TestLog(File(tmp.root, "log"), now = { noon })
        log.add("answer", "writing" to 8.44, "why" to "a b\n  c", "missing" to null)
        assertEquals("12-28 12:00:05 answer writing=8.4 why=\"a b | c\"\n", log.text())
    }

    @Test
    fun logSurvivesARestartAndStaysSmall() {
        val f = File(tmp.root, "log")
        TestLog(f, maxBytes = 1000) { noon }.add("first")
        assertTrue("first" in TestLog(f, maxBytes = 1000) { noon }.text())
        val log = TestLog(f, maxBytes = 1000) { noon }
        repeat(500) { log.add("line", "n" to it) }
        assertTrue(log.text().length < 2200)
        assertTrue(log.text().trimEnd().endsWith("n=499"))
        assertFalse("first" in log.text())
    }

    @Test
    fun aLogThatCannotBeWrittenDoesNotThrow() = TestLog(File(tmp.root, "no/such/folder/log")).add("x")

    @Test
    fun readsTheKernelsNumbers() {
        val status = "Name:\tantar\nVmRSS:\t 5304320 kB\nVmSwap:\t       0 kB\n"
        assertEquals(5_304_320L, PhoneMeter.number(status, "VmRSS"))
        assertEquals(0L, PhoneMeter.number(status, "VmSwap"))
        assertEquals(null, PhoneMeter.number(status, "RssAnon"))
        val stat = "4242 (kaal (x) antar) S 1 2 3 4 5 6 7 8 77 10 11"
        assertEquals(77L, PhoneMeter.majorFaults(stat))
        assertEquals(0L, PhoneMeter.majorFaults(""))
    }

    @Test
    fun crashRecordsNameThePlaceAndNothingElse() {
        fun num(field: Int, v: Int) = byteArrayOf((field shl 3).toByte(), v.toByte())
        fun sub(field: Int, body: ByteArray): ByteArray {
            val tag = (field shl 3) or 2
            val head = if (tag <
                128
            ) {
                byteArrayOf(tag.toByte())
            } else {
                byteArrayOf((tag or 128).toByte(), (tag shr 7).toByte())
            }
            return head + body.size.toByte() + body
        }
        val frame =
            num(1, 0x20) + sub(4, "vk_step".toByteArray()) + num(5, 12) + sub(6, "/data/app/libx.so".toByteArray())
        fun thread(id: Int, name: String) = sub(16, num(1, id) + sub(2, sub(2, name.toByteArray()) + sub(4, frame)))
        val signal = sub(10, num(1, 11) + sub(2, "SIGSEGV".toByteArray()) + sub(4, "SEGV_MAPERR".toByteArray()))
        val record =
            num(6, 7) + signal + thread(5, "main") + thread(7, "antar-engine") + sub(17, "private words".toByteArray())
        assertEquals(
            "SIGSEGV (SEGV_MAPERR) at 0x0\nThread antar-engine\n#0 libx.so 0x20 vk_step+12",
            Tombstone.describe(record)
        )
        assertEquals("The crash record could not be read", Tombstone.describe(byteArrayOf(82, 100, 1)))
    }

    @Test
    fun conversationGoesInOnlyWhenAsked() {
        val said = listOf(ChatMessage(true, "नमस्ते"), ChatMessage(false, "Hello"))
        fun text(chat: List<ChatMessage>?) = Report("slow", listOf("Phone" to "x"), emptyList(), "l", chat).text()
        assertFalse("नमस्ते" in text(null))
        assertFalse("Conversation" in text(null))
        assertTrue("Me: नमस्ते\n\nModel: Hello" in text(said))
        assertTrue("slow" in text(null) && "Phone: x" in text(null))
        assertEquals("antar-report-20261228-120005.txt", Report.fileName(noon))
    }
}
