package com.kaaldhwani.antar.model

data class Hole(val offset: Long, val length: Long)

/**
 * Which stretches of a model file can be emptied, given which tensors the engine never reads (the model's profile
 * says). The file keeps its length, so everything else stays where it was.
 *
 * The engine recognises the files it packed by 16 samples of 4 KB from every original, so those stay.
 */
object SlimPlan {
    private const val PAGE = 4096L
    private const val SAMPLES = 16
    private const val MIN_HOLE = 64 * 1024L

    fun samples(fileSize: Long): List<Hole> {
        val last = (fileSize - PAGE).coerceAtLeast(0)
        return (0 until SAMPLES).map { Hole(last * it / (SAMPLES - 1), minOf(PAGE, fileSize)) }
    }

    fun holes(fileSize: Long, spans: List<TensorSpan>, isUnread: (String) -> Boolean): List<Hole> {
        // Join neighbours first, so a page shared by two unread tensors can go as well.
        val joined = mutableListOf<LongArray>()
        spans.filter { isUnread(it.name) && it.end > it.start }.sortedBy { it.start }.forEach {
            val prev = joined.lastOrNull()
            if (prev != null && prev[1] == it.start) prev[1] = it.end else joined += longArrayOf(it.start, it.end)
        }
        val kept = samples(fileSize).map { down(it.offset) to up(it.offset + it.length) }
        return joined.flatMap { (start, end) -> cut(up(start), down(end), kept) }.filter { it.length >= MIN_HOLE }
    }

    private fun cut(start: Long, end: Long, kept: List<Pair<Long, Long>>): List<Hole> {
        val out = mutableListOf<Hole>()
        var at = start
        for ((from, to) in kept) {
            if (to <= at || from >= end) continue
            if (from > at) out += Hole(at, from - at)
            at = maxOf(at, to)
        }
        if (end > at) out += Hole(at, end - at)
        return out
    }

    private fun down(x: Long) = x / PAGE * PAGE

    private fun up(x: Long) = (x + PAGE - 1) / PAGE * PAGE
}
