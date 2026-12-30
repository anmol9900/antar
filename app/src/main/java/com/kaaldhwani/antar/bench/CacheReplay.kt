package com.kaaldhwani.antar.bench

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * What the engine recorded with TF_VK_EXPERT_TRACE: every expert it asked for, in order, as layer * 256 + expert in
 * two bytes. From that a cache of any size can be tried without the phone doing the work again.
 */
object CacheReplay {
    fun keys(bytes: ByteArray) = IntArray(bytes.size / 2) {
        (bytes[it * 2].toInt() and 0xFF) or ((bytes[it * 2 + 1].toInt() and 0xFF) shl 8)
    }

    /**
     * The share of [keys] that a cache of [slots] experts would have had at hand, if it drops the one unused longest.
     * The engine's own rule also counts how often an expert is used, so this is a little on the low side.
     */
    fun found(keys: IntArray, slots: Int): Double {
        if (keys.isEmpty() || slots <= 0) return 0.0
        val held = object : LinkedHashMap<Int, Unit>(slots * 2, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Unit>?) = size > slots
        }
        var hits = 0
        for (k in keys) {
            if (held.put(k, Unit) != null) hits++
        }
        return hits.toDouble() / keys.size
    }

    /** As text for the report file: deflated, then base64 in lines. */
    fun pack(bytes: ByteArray): String {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(bytes) }
        return Base64.getMimeEncoder().encodeToString(out.toByteArray())
    }
}
