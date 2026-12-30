package com.kaaldhwani.antar

import com.kaaldhwani.antar.engine.Engine
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutTest {
    private val app = AppFacts("0.10", 9, "29 Dec 2026", "30 Dec 2026", "com.kaaldhwani.antar")
    private val system = SystemFacts(
        "SM-S948B",
        "SM8850",
        "17, API 37",
        "CP2A",
        "2026-12-01",
        "6.12.58-android16-6-ab4k",
        "#1 SMP PREEMPT",
        listOf(
            "Adreno (TM) 840",
            "1.4.295",
            "512.842.6",
            "Qualcomm Driver Build: 8b6a",
            "Date: 12/01/26 ",
            "",
            "E031.52"
        )
    )

    private fun about(inUse: Engine, s: SystemFacts = system) = About.of(app, inUse, s, listOf("Model" to "Qwen 4 35B"))

    @Test
    fun `every engine carries the name and the fingerprint of the file that is in the app`() {
        for (e in Engine.entries) {
            val file = File("src/main/jniLibs/arm64-v8a/${e.file}").readBytes()
            val sha = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }
            assertEquals("${e.name}: another file needs another build name", sha.take(8), e.build.fingerprint)
            assertEquals(e.name, graphicsPrograms(file), e.build.kernels)
        }
        assertEquals("one name each", Engine.entries.size, Engine.entries.map { it.build.code }.toSet().size)
    }

    /** Each starts with SPIR-V's own number and its version. */
    private fun graphicsPrograms(file: ByteArray): Int {
        val head = byteArrayOf(0x03, 0x02, 0x23, 0x07, 0x00)
        return (0..file.size - 8).count { at ->
            head.indices.all { file[at + it] == head[it] } && file[at + 5] in 0..6 && file[at + 6].toInt() == 1 &&
                file[at + 7].toInt() == 0
        }
    }

    @Test
    fun `the page names the app, both engines, the kernel and the graphics driver`() {
        val a = about(Engine.E2)
        assertEquals("Version 0.10. Antar Engine 2.0. Kernel 6.12.58.", a.line)
        assertEquals(
            listOf("Antar 0.10", "Antar Engine 3.0", "Antar Engine 2.0", "This phone", "Running now"),
            a.parts.map { it.title }
        )
        fun part(title: String) = a.parts.first { it.title == title }.facts.toMap()
        assertEquals("Your chats", part("Antar Engine 2.0")["Runs"])
        assertTrue(part("Antar Engine 3.0").getValue("Runs") != "Your chats")
        assertEquals(Engine.E3.build.code, part("Antar Engine 3.0")["Build"])
        assertEquals("29 Dec 2026", part("Antar Engine 2.0")["Built"])
        val phone = part("This phone")
        assertEquals("6.12.58-android16-6-ab4k", phone["Kernel"])
        assertEquals("Qualcomm Driver Build: 8b6a. Date: 12/01/26. E031.52", phone["Driver says"])
        assertEquals("Your chats", about(Engine.E3).parts[1].facts.toMap()["Runs"])
    }

    @Test
    fun `what the graphics driver keeps to itself is left out`() {
        val silent = about(Engine.E2, system.copy(graphics = emptyList())).parts[3].facts.map { it.first }
        assertEquals(listOf("Phone", "Android", "Android build", "Security update", "Kernel", "Kernel built"), silent)
        val short = about(Engine.E2, system.copy(graphics = listOf("Chip", "1.1.0", "0.0.1", " "))).parts[3].facts
        assertEquals("Graphics driver" to "0.0.1", short.last())
    }
}
