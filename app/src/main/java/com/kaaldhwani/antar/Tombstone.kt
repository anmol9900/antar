package com.kaaldhwani.antar

/**
 * Reads the crash record Android keeps for native code (a protobuf, AOSP's tombstone.proto) far enough to say what
 * went wrong and where. It leaves out the rest, which includes pieces of the app's memory.
 */
object Tombstone {
    private const val MAX_FRAMES = 40

    fun describe(bytes: ByteArray): String = try {
        val t = Message(bytes)
        val signal = t.message(10)
        val crashed = t.long(6)
        val thread = t.messages(16).firstOrNull { it.long(1) == crashed }?.message(2)
        buildList {
            if (signal != null) add("${signal.text(2)} (${signal.text(4)}) at 0x${signal.long(9).toString(16)}")
            t.text(14).ifEmpty { null }?.let { add("Said: $it") }
            t.messages(15).forEach { add("Cause: ${it.text(1)}") }
            if (thread != null) {
                add("Thread ${thread.text(2)}")
                thread.messages(4).take(MAX_FRAMES).forEachIndexed { i, f ->
                    val name = f.text(4).ifEmpty { "?" }
                    add("#$i ${f.text(6).substringAfterLast('/')} 0x${f.long(1).toString(16)} $name+${f.long(5)}")
                }
            }
        }.joinToString("\n")
    } catch (_: IndexOutOfBoundsException) {
        "The crash record could not be read"
    }

    /** One protobuf message: its fields by number, as raw numbers or byte ranges. */
    private class Message(private val b: ByteArray, private var at: Int = 0, private val end: Int = b.size) {
        private val numbers = mutableMapOf<Int, Long>()
        private val ranges = mutableMapOf<Int, MutableList<IntRange>>()

        init {
            while (at < end) {
                val tag = varint().toInt()
                val field = tag ushr 3
                when (tag and 7) {
                    0 -> numbers[field] = varint()

                    1 -> at += 8

                    5 -> at += 4

                    2 -> {
                        val size = varint()
                        if (size < 0 || size > end - at) throw IndexOutOfBoundsException()
                        ranges.getOrPut(field) { mutableListOf() } += at until at + size.toInt()
                        at += size.toInt()
                    }

                    else -> throw IndexOutOfBoundsException()
                }
            }
        }

        private fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                if (at >= end) throw IndexOutOfBoundsException()
                val x = b[at++].toLong()
                v = v or ((x and 0x7f) shl shift)
                if (x >= 0) return v
                shift += 7
            }
        }

        fun long(field: Int) = numbers[field] ?: 0

        fun text(field: Int) = ranges[field]?.last()?.let { b.decodeToString(it.first, it.last + 1) }.orEmpty()

        fun messages(field: Int) = ranges[field].orEmpty().map { Message(b, it.first, it.last + 1) }

        fun message(field: Int) = messages(field).lastOrNull()
    }
}
