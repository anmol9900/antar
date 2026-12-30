package com.kaaldhwani.antar.engine

data class MemorySample(val availableMb: Int, val swappedMb: Int, val residentMb: Int, val low: Boolean)

sealed interface MemoryDecision {
    data object Keep : MemoryDecision

    /** Reload with a smaller cache before the next reply. */
    data class Shrink(val capMb: Int, val why: String) : MemoryDecision
}

/**
 * Borrows Apple's approach to memory on phones:
 * - there is no useful swap, so memory pushed out to zram counts as a failure and not as extra room;
 * - the expert cache is "purgeable": it can always be read again from storage, so it is the first thing to go;
 * - the answer comes in steps: a smaller cache first, then everything, with the chat already saved.
 *
 * It looks at memory after each reply. A changed cache size makes the engine load again (tens of seconds), so it acts
 * only on real pressure: Android calling memory low, or a good part of the engine pushed out to zram.
 *
 * The other way it never forces a reload: a larger cache waits until the engine is loaded again anyway.
 */
object MemoryGuard {
    private const val STEP_MB = 512

    /** Growing waits for a calm reply, leaves this much over, and has an end. */
    const val GROW_MB = 256
    const val MAX_EXTRA_MB = 1024

    fun decide(
        sample: MemorySample,
        cacheMb: Int,
        minCacheMb: Int,
        phone: PhoneProfile = PhoneProfile()
    ): MemoryDecision {
        val why = when {
            sample.low -> "Android reported low memory"
            sample.swappedMb > phone.swapLimitMb -> "${sample.swappedMb} MB of the engine was swapped out"
            sample.availableMb < phone.freeLimitMb -> "only ${sample.availableMb} MB was free"
            else -> return MemoryDecision.Keep
        }
        val cap = (cacheMb - STEP_MB).coerceAtLeast(minCacheMb)
        return if (cap < cacheMb) MemoryDecision.Shrink(cap, why) else MemoryDecision.Keep
    }

    /**
     * Whether the phone kept so much free after a reply that a cache [GROW_MB] larger would still leave everything
     * that must stay free. How much the engine really takes differs from what was planned, and only shows in use.
     */
    fun hasSpare(sample: MemorySample, lowMemoryMb: Int, phone: PhoneProfile = PhoneProfile()): Boolean {
        val keepFree = maxOf(phone.keepFreeMb, lowMemoryMb + phone.headroomMb)
        return !sample.low && sample.swappedMb <= phone.swapLimitMb / 2 &&
            sample.availableMb >= keepFree + GROW_MB + GROW_MB / 2
    }

    /**
     * The largest cache that would have left enough free, seen from a reply made with a cache of [cacheMb] during
     * which at least [leastFreeMb] stayed free.
     */
    fun largestCache(cacheMb: Int, leastFreeMb: Int, lowMemoryMb: Int, phone: PhoneProfile = PhoneProfile()): Int =
        cacheMb + leastFreeMb - maxOf(phone.keepFreeMb, lowMemoryMb + phone.headroomMb)

    /**
     * How much more cache a reply showed room for, in steps of 128 MB up to [MAX_EXTRA_MB], with [GROW_MB] left
     * over. On a Galaxy S26 Ultra 3.3 GB stayed free beside a cache of 1,024 MB, and one of 2,048 MB was 19% faster.
     */
    fun spareMb(cacheMb: Int, leastFreeMb: Int, lowMemoryMb: Int, phone: PhoneProfile = PhoneProfile()): Int =
        ((largestCache(cacheMb, leastFreeMb, lowMemoryMb, phone) - cacheMb - GROW_MB) / 128 * 128)
            .coerceIn(0, MAX_EXTRA_MB)

    /** Whether to let go of the whole engine (about 4 GB) while nobody is waiting for a reply. */
    fun shouldRelease(visible: Boolean, low: Boolean, idleMs: Long, phone: PhoneProfile = PhoneProfile()) =
        low || (!visible && idleMs >= phone.awaySeconds * 1000L)
}
