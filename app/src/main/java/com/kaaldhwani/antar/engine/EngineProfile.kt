package com.kaaldhwani.antar.engine

import com.kaaldhwani.antar.models.ModelProfile
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.RunPlan

/** What the app reads from the phone before it starts the engine. */
data class DeviceFacts(
    val model: String,
    val soc: String,
    val totalMb: Int,
    val availableMb: Int,
    /** Below this much free memory Android starts closing apps. */
    val lowMemoryMb: Int,
    val npuLibrary: Boolean
)

/** The settings the speed test may change. Each model's profile has its own starting point. */
data class Tuning(
    val readerThreads: Int = 8,
    val draftDepth: Int = 1,
    val promptChunk: Int = 0,
    val cacheCapMb: Int = 0,
    /** Read long prompts on the NPU. Off until the speed test has shown on this phone that it helps. */
    val npu: Boolean = false,
    /** Read long prompts in groups on the graphics chip: the same way, without the NPU. */
    val grouped: Boolean = false,
    /** Experts of the next layer to fetch while the graphics chip works on this one. */
    val readAhead: Int = 2,
    /** Whether that guess learns from the experts it missed. */
    val learnAhead: Boolean = false,
    /**
     * An expert cache measured to fit on this phone, although the careful plan would give less. 0: as planned.
     * [cacheCapMb] still holds, and so does a smaller cache after memory ran short.
     */
    val cacheMb: Int = 0,
    /**
     * How the layers that look back at the chat run while writing. "": as the engine's makers wrote it. "mb": with
     * the program for reading. "2p": in two passes that never wait. The numbers are the same in all three.
     */
    val lookBack: String = "",
    /** Tokens a chat may hold; 0: the model's usual. More takes memory, and looking back takes longer. */
    val context: Int = 0,
    /** What the engine does differently while it writes, besides [readAhead] and [learnAhead]. */
    val switches: Set<Switch> = emptySet(),
    /** Guesses fewer than [draftDepth] words while its guesses are unsure. */
    val fewerWhenUnsure: Boolean = false
) {
    /** All of the engine's switches in one number. It takes them anew with every reply. */
    val switchMask
        get() = (
            switches +
                listOfNotNull(Switch.LEARNS.takeIf { learnAhead }, Switch.FOUR_AHEAD.takeIf { readAhead > 2 })
            )
            .sumOf { it.bit }
}

data class EngineProfile(
    val phone: String,
    val cacheMb: Int,
    val env: Map<String, String>,
    /** What stands for the way of answering that every chat's text begins with; see ModelProfile.ways. */
    val firstWords: String = "",
    val engine: Engine = Engine.E3
) {
    /** The same with other engine settings; null takes one away. */
    fun with(changes: Map<String, String?>) =
        copy(env = (env + changes).mapNotNull { (k, v) -> v?.let { k to it } }.toMap())
}

/**
 * Fits a model to the phone it runs on. The Galaxy S26 Ultra (12 GB) is the phone it was planned for.
 *
 * Memory: from what Android says is free, the model's fixed parts come off and about 1 GB stays free. The rest, up
 * to a cap, caches experts. Filling memory to the brim is slower, not faster: Android then compresses the cache into
 * zram and every token waits for it.
 */
object Profiles {
    private val npuChips = setOf("SM8850", "SM8975")

    const val USUAL_CONTEXT = 4096

    /** Finer experts are larger. Fewer than fit in this can't read a prompt in parts, which takes ten times longer. */
    const val FINE_CACHE_MB = 640

    /** The ways [Tuning.lookBack] knows, as a profile file numbers them. */
    val LOOK_BACK = listOf("", "mb", "2p")

    /** What the engine keeps of 4,096 more tokens: keys and values of the layers that look back, and their scores. */
    private const val LONG_CHAT_MB = 96

    /** The short list of words that a light guess looks at first. */
    private const val LIGHT_GUESS_MB = 61

    fun isS26Ultra(model: String) = model.startsWith("SM-S948")

    fun phoneName(model: String) = if (isS26Ultra(model)) "Galaxy S26 Ultra" else "Generic ($model)"

    fun hasNpu(facts: DeviceFacts) = facts.npuLibrary && facts.soc.uppercase().take(6) in npuChips

    /** What the speed test tries on this phone. */
    fun tests(model: ModelProfile, facts: DeviceFacts) = model.tests.map { part ->
        val npu = model.npu?.idea?.takeIf { part.forReading && hasNpu(facts) } ?: return@map part
        TestPart(part.id, part.label, part.about, part.ideas + npu, forReading = true)
    }

    /**
     * [custom] and [phone] are uploaded profiles; [addOn] is the path of a merged add-on; [extraMb] is cache that
     * [MemoryGuard] allows on top, because this phone kept more free than was planned. The cap still holds.
     * [programs]: where the engine keeps its graphics programs, so that it doesn't build them at every start.
     * [changes]: engine settings that count more than all others; null takes one away. They take [takesMb] of memory.
     */
    fun build(
        model: ModelProfile,
        facts: DeviceFacts,
        tuning: Tuning,
        slimmed: Boolean,
        phone: PhoneProfile = PhoneProfile(),
        custom: ModelSettings? = null,
        addOn: String? = null,
        extraMb: Int = 0,
        engine: Engine = Engine.E3,
        programs: String? = null,
        changes: Map<String, String?> = emptyMap(),
        takesMb: Int = 0
    ): EngineProfile {
        // The engine copies the weights for the NPU after an add-on has changed them, so the two go together.
        val npu = model.npu.takeIf { tuning.npu && hasNpu(facts) }
        val finer = if (changes["TF_VK_EXP_BITS"] != null) FINE_CACHE_MB else 0
        val minCacheMb = if (model.minCacheMb == 0) 0 else maxOf(custom?.minCacheMb ?: model.minCacheMb, finer)
        val keepFree = maxOf(phone.keepFreeMb, facts.lowMemoryMb + phone.headroomMb)
        val long = if (tuning.context > USUAL_CONTEXT) LONG_CHAT_MB else 0
        val light = if (Switch.LIGHT_GUESS in tuning.switches) LIGHT_GUESS_MB else 0
        val fixed = (custom?.fixedMb ?: model.fixedMb) + long + light + takesMb
        val room = facts.availableMb - fixed - keepFree - (npu?.memoryMb ?: 0) + extraMb
        // Steps of 128 MB, so a few MB more or less free memory doesn't count as a new setting.
        val measured = minOf(tuning.cacheMb, room - extraMb + maxOf(extraMb, MemoryGuard.MAX_EXTRA_MB))
        val cache = if (minCacheMb == 0) {
            0
        } else {
            (minOf(maxOf(room, measured), tuning.cacheCapMb) / 128 * 128).coerceAtLeast(minCacheMb)
        }
        val env = model.engineSettings(RunPlan(cache, tuning, npu != null, slimmed, addOn)) + custom?.engine.orEmpty() +
            programs?.let { mapOf("TF_VK_PROGRAMS" to it) }.orEmpty()
        return EngineProfile(phoneName(facts.model), cache, env, engine = engine).with(changes)
    }
}
