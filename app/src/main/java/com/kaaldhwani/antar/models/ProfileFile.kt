package com.kaaldhwani.antar.models

import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.engine.Tuning
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** Settings for one model that came from an uploaded file. [engine]: more settings for the engine, by its own names. */
data class ModelSettings(
    val name: String,
    val tuning: Tuning,
    val fixedMb: Int,
    val minCacheMb: Int,
    val engine: Map<String, String> = emptyMap()
)

/**
 * Reads uploaded profiles: small JSON files that hold numbers and nothing else. Only settings known to be safe are
 * accepted, each within limits, and a file with anything else in it is refused whole.
 */
object ProfileFile {
    const val MAX_BYTES = 64 * 1024
    private const val FORMAT = 1
    private const val MODEL = "model"
    private const val PHONE = "phone"

    /** These follow from "learn_ahead" and "read_ahead". */
    private val BY_THEMSELVES = setOf(Switch.LEARNS, Switch.FOUR_AHEAD)

    /** [phone] is Android's name for the phone. What the file leaves out is as Antar has it for this phone. */
    fun model(text: String, model: ModelProfile, phone: String = ""): ModelSettings = Fields(text, MODEL).run {
        val usual = model.tuningOn(phone)
        val target = string("for")
        if (target != model.id) throw IOException("This profile is for \"$target\", not for ${model.name}.")
        val extra = engine(model.adjustable)
        ModelSettings(
            name = string("name"),
            tuning = Tuning(
                readerThreads = int("reader_threads", 1..16, usual.readerThreads),
                draftDepth = int("draft_depth", 1..3, usual.draftDepth),
                promptChunk = int("prompt_chunk", 0..512, usual.promptChunk),
                cacheCapMb = int("cache_cap_mb", 512..4608, usual.cacheCapMb),
                npu = int("npu", 0..1, 0) == 1,
                grouped = int("grouped", 0..1, if (usual.grouped) 1 else 0) == 1,
                readAhead = int("read_ahead", 0..8, usual.readAhead),
                learnAhead = int("learn_ahead", 0..1, if (usual.learnAhead) 1 else 0) == 1,
                cacheMb = int("cache_measured_mb", 0..4608, usual.cacheMb),
                lookBack = Profiles.LOOK_BACK[int("look_back", 0..2, lookBack(usual))],
                // 0 was the usual length when these files were made. This phone may have a longer one by now.
                context = int("context", 0..0, 0, model.contexts).takeIf { it > 0 } ?: usual.context,
                switches =
                    Switch.of(int("switches", 0..127, usual.switches.sumOf { it.bit })).toSet() - BY_THEMSELVES,
                fewerWhenUnsure = int("fewer_when_unsure", 0..1, if (usual.fewerWhenUnsure) 1 else 0) == 1
            ),
            fixedMb = int("fixed_mb", 500..4000, model.fixedMb),
            minCacheMb = int("min_cache_mb", 256..2048, model.minCacheMb),
            engine = extra
        ).also { done() }
    }

    /** [phone] is Android's name for the phone, such as SM-S948B; the file names its beginning. */
    fun phone(text: String, phone: String): PhoneProfile = Fields(text, PHONE).run {
        val target = string("for")
        if (target.length < 4 || !phone.startsWith(target)) {
            throw IOException("This profile is for \"$target\", and this phone is a $phone.")
        }
        val d = PhoneProfile()
        PhoneProfile(
            name = string("name"),
            keepFreeMb = int("keep_free_mb", 500..4000, d.keepFreeMb),
            headroomMb = int("headroom_mb", 200..2000, d.headroomMb),
            pauseWarmMs = int("pause_warm_ms", 0..500, d.pauseWarmMs),
            pauseHotMs = int("pause_hot_ms", 50..1000, d.pauseHotMs),
            swapLimitMb = int("swap_limit_mb", 100..2000, d.swapLimitMb),
            freeLimitMb = int("free_limit_mb", 300..2000, d.freeLimitMb),
            awaySeconds = int("away_seconds", 15..1800, d.awaySeconds),
            easeEarly = int("ease_early", 0..1, 0) == 1
        ).also { done() }
    }

    private fun lookBack(t: Tuning) = Profiles.LOOK_BACK.indexOf(t.lookBack).coerceAtLeast(0)

    /** The file for a profile the app made itself. */
    fun write(s: ModelSettings, model: ModelProfile): String = JSONObject()
        .put("antar_profile", MODEL).put("format", FORMAT).put("for", model.id).put("name", s.name)
        .put("reader_threads", s.tuning.readerThreads).put("draft_depth", s.tuning.draftDepth)
        .put("prompt_chunk", s.tuning.promptChunk).put("cache_cap_mb", s.tuning.cacheCapMb)
        .put("npu", if (s.tuning.npu) 1 else 0).put("grouped", if (s.tuning.grouped) 1 else 0)
        .put("read_ahead", s.tuning.readAhead).put("learn_ahead", if (s.tuning.learnAhead) 1 else 0)
        .put("cache_measured_mb", s.tuning.cacheMb).put("look_back", lookBack(s.tuning))
        .put("context", s.tuning.context).put("switches", s.tuning.switches.sumOf { it.bit })
        .put("fewer_when_unsure", if (s.tuning.fewerWhenUnsure) 1 else 0)
        .put("fixed_mb", s.fixedMb).put("min_cache_mb", s.minCacheMb)
        .put("engine", JSONObject(s.engine)).toString(2)

    private class Fields(text: String, kind: String) {
        private val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            throw IOException("This is not a profile file.")
        }
        private val seen = mutableSetOf("antar_profile", "format")

        init {
            val found = json.optString("antar_profile")
            if (found != kind) {
                throw IOException(
                    when (found) {
                        MODEL -> "This is a model profile. Use the button for the model."
                        PHONE -> "This is a phone profile. Use the button for the phone."
                        else -> "This is not a profile file."
                    }
                )
            }
            if (json.optInt("format") != FORMAT) throw IOException("This profile needs a newer version of Antar.")
        }

        fun string(key: String): String {
            seen += key
            return json.optString(key).trim().take(60).ifEmpty { throw IOException("The profile has no \"$key\".") }
        }

        fun int(key: String, limits: IntRange, default: Int, others: List<Int> = emptyList()): Int {
            seen += key
            if (!json.has(key)) return default
            val v = json.get(key) as? Int ?: throw IOException("\"$key\" must be a whole number.")
            // A model without an expert cache has 0 for its size, which no other model may have.
            if (v !in limits && v != default && v !in others) {
                val also = others.joinToString("") { " or $it" }
                throw IOException("\"$key\" is $v; it must be from ${limits.first} to ${limits.last}$also.")
            }
            return v
        }

        fun engine(allowed: Map<String, Regex>): Map<String, String> {
            seen += "engine"
            val o = json.optJSONObject("engine") ?: return emptyMap()
            return o.keys().asSequence().associateWith { key ->
                val v = o.get(key).toString()
                if (allowed[key]?.matches(v) != true) throw IOException("The profile may not set $key to \"$v\".")
                v
            }
        }

        /** A misspelt setting must not pass for one that was applied. */
        fun done() {
            val unknown = json.keys().asSequence().filter { it !in seen }.toList()
            if (unknown.isNotEmpty()) throw IOException("Unknown settings: ${unknown.joinToString()}")
        }
    }
}
