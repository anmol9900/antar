package com.kaaldhwani.antar.controls

import com.kaaldhwani.antar.agent.ThinkOn
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.models.MAKERS
import com.kaaldhwani.antar.models.MAKERS_DRAW

/** Everything a control can change, with the values in force. */
data class ControlValues(
    val tuning: Tuning = Tuning(),
    val phone: PhoneProfile = PhoneProfile(),
    val engine: Engine = Engine.E3,
    /** Engine settings by the engine's own names, on top of those that follow from the rest; null takes one away. */
    val changes: Map<String, String?> = emptyMap(),
    /** Memory that [changes] take on top of the usual. The expert cache gets so much less. */
    val extraMb: Int = 0,
    /** The id of a level of thinking, or null for none. */
    val thinking: String? = null,
    val style: String? = null,
    /** How the next word is drawn, by the engine's names. */
    val drawing: Map<String, String> = emptyMap(),
    /** Answers in parts when the thinking reaches its limit, and thinks on in between. */
    val thinkOn: ThinkOn.Way = ThinkOn.Way.AT_LIMIT,
    /** An answer goes on until it is finished, whatever room it takes. */
    val untilDone: Boolean = true,
    /** Goes on from notes once a chat is long. */
    val compact: Boolean = true,
    val internet: Boolean = false,
    val mobileData: Boolean = false,
    /** The engine's numbers under a reply. */
    val numbers: Boolean = true
) {
    /** What the engine only looks at while it loads the model. */
    val loading get() = listOf(tuning, engine, changes, extraMb, phone.keepFreeMb, phone.headroomMb)

    /** What of it changes the numbers that the engine keeps of a chat. */
    val precision
        get() = listOf("TF_VK_BODY", "TF_VK_Q4", "TF_VK_EXP_BITS", "TF_VK_LOOKBACK")
            .mapNotNull { k -> changes[k]?.let { "$k=$it" } }.joinToString("-")

    /** [drawing] for a reply that thinks or not. Always the likeliest word makes Qwen think in circles. */
    fun drawing(thinks: Boolean): Map<String, String> {
        if (!thinks) return drawing
        val own = if (style == MAKERS) drawing.filter { (k, v) -> MAKERS_DRAW[k] != v } else drawing
        return if (own[TEMPERATURE]?.toDouble() == 0.0) own - TEMPERATURE else own
    }

    companion object {
        const val TEMPERATURE = "TF_VK_TEMPERATURE"
        const val TOP_P = "TF_VK_TOP_P"
        const val TOP_K = "TF_VK_TOP_K"
        const val PRESENCE = "TF_VK_PRESENCE"
    }
}

/** Who says what a control is set to as long as the person hasn't chosen. */
enum class Owner { MODEL, PHONE, APP }

enum class Section(val title: String) {
    MODEL("Engine and precision"),
    ANSWERS("Answers"),
    SPEED("Speed"),
    READING("Reading long texts"),
    PHONE("Memory and heat"),
    APP("App")
}

/** What this phone and the model's files allow. */
data class Means(
    val slimmed: Boolean = false,
    val npu: Boolean = false,
    /** The file with the finer experts is there. */
    val finer: Boolean = false,
    /** There is free storage for it. */
    val room: Boolean = true
)

/** What has to be there for a control, or for one of its options, and what to say when it is not. */
enum class Need(val why: String, val met: (ControlValues, Means) -> Boolean) {
    ENGINE_THREE("Only ${Engine.E3.build.name} can do this.", { v, _ -> v.engine == Engine.E3 }),
    ORIGINALS("The finer experts were deleted to free storage.", { _, m -> !m.slimmed }),
    FINER(
        "This needs about 17 GB of free storage once, and the original experts, which freeing storage deletes.",
        { v, m -> if (v.engine == Engine.E3) m.finer || (!m.slimmed && m.room) else !m.slimmed }
    ),
    NPU("Antar can't use an NPU on this phone.", { _, m -> m.npu }),
    USUAL_PRECISION(
        "A finer body or finer experts are read in one way only, which is slower.",
        { v, _ -> v.changes["TF_VK_Q4"] != "0" && v.changes["TF_VK_EXP_BITS"] == null }
    )
}

class Option(val id: String, val label: String, val about: String = "", val need: Need? = null)

/** One setting on the Controls page. */
class Control(
    val id: String,
    val section: Section,
    val owner: Owner,
    val title: String,
    /** What it does, and what more of it costs. */
    val about: String,
    val options: List<Option>,
    val need: Need? = null,
    /** Names a value that a profile gave and that is not among [options]. */
    val inWords: (ControlValues) -> String = { "" },
    /** The id of the option in force. */
    val read: (ControlValues) -> String,
    val set: (ControlValues, String) -> ControlValues
) {
    /** The choice counts for one model, not for all. */
    val isOfModel get() = owner == Owner.MODEL || section == Section.MODEL
}

data class OptionRow(
    val id: String,
    val label: String,
    val about: String,
    val chosen: Boolean,
    /** Who says so: the profile whose value this is. */
    val of: String?,
    /** Why it can't be chosen now. */
    val why: String?
)

/** A control as the page shows it. */
data class ControlRow(
    val id: String,
    val section: Section,
    val title: String,
    val about: String,
    val value: String,
    /** Who set it: a profile, a test, Antar or the person. */
    val by: String,
    val yours: Boolean,
    /** What it would be without the person's choice. */
    val instead: String?,
    val options: List<OptionRow>,
    val why: String? = null
)

data class ControlsState(
    val rows: List<ControlRow> = emptyList(),
    /** The profiles in use, as "Qwen profile" to "Built in". */
    val profiles: List<Pair<String, String>> = emptyList(),
    /** Whether the engine's numbers are shown under a reply. */
    val numbers: Boolean = true,
    val message: String? = null
) {
    val yours get() = rows.count { it.yours }
}
