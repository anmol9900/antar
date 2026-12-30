package com.kaaldhwani.antar.controls

import com.kaaldhwani.antar.agent.GoOn
import com.kaaldhwani.antar.agent.Kinds
import com.kaaldhwani.antar.agent.ThinkOn
import com.kaaldhwani.antar.controls.ControlValues.Companion.PRESENCE
import com.kaaldhwani.antar.controls.ControlValues.Companion.TEMPERATURE
import com.kaaldhwani.antar.controls.ControlValues.Companion.TOP_K
import com.kaaldhwani.antar.controls.ControlValues.Companion.TOP_P
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Switch
import com.kaaldhwani.antar.models.ModelProfile
import java.util.Locale

/**
 * What the person can set by hand for a model, the phone and the app. The profiles say what holds without them; a
 * choice of the person's lies on top, is kept apart, and can always be taken back.
 *
 * Their order matters: what a control needs is decided by those before it.
 */
class Controls(private val model: ModelProfile) {
    /** The engine was built around Qwen 4. Of the other models it knows few settings. */
    private val qwen = model.keepsChats
    private val name = model.shortName

    val all: List<Control> = precision() + answers() + speed() + reading() + phone() + app()

    /** The values in force: what the profiles say, with the person's choices ([own], by control) on top. */
    fun apply(profiles: ControlValues, own: Map<String, String>, means: Means): ControlValues =
        all.fold(profiles) { v, c -> choice(c, v, own, means)?.let { c.set(v, it) } ?: v }

    /** The person's choice, if it can be used now. One that can't waits until it can. */
    private fun choice(c: Control, v: ControlValues, own: Map<String, String>, means: Means): String? {
        val id = own[c.id] ?: return null
        val option = c.options.find { it.id == id } ?: return null
        return id.takeIf { listOfNotNull(c.need, option.need).all { it.met(v, means) } }
    }

    /** [by] names who set a control that the person hasn't. */
    fun rows(
        profiles: ControlValues,
        own: Map<String, String>,
        means: Means,
        by: (Control) -> String
    ): List<ControlRow> {
        var v = profiles
        return all.map { c ->
            val before = v
            val pick = choice(c, v, own, means)
            if (pick != null) v = c.set(v, pick)
            val usual = c.read(before)
            val now = pick ?: usual
            val from = by(c)
            ControlRow(
                c.id,
                c.section,
                c.title,
                c.about,
                value = label(c, now, v),
                by = if (pick != null) YOU else from,
                yours = pick != null,
                instead = "$from: ${label(c, usual, before)}".takeIf { pick != null },
                options = options(c, usual, now, before, means, from),
                why = c.need?.takeIf { !it.met(before, means) }?.why
            )
        }
    }

    private fun label(c: Control, id: String, v: ControlValues) =
        c.options.find { it.id == id }?.label ?: c.inWords(v).ifEmpty { id }

    private fun options(c: Control, usual: String, now: String, v: ControlValues, means: Means, from: String) =
        // A profile may hold a value between those offered here. It comes first, or there would be no way back to it.
        listOfNotNull(
            OptionRow(usual, label(c, usual, v), "", now == usual, from, null).takeIf {
                c.options.none { it.id == usual }
            }
        ) + c.options.map { o ->
            OptionRow(
                o.id,
                o.label,
                o.about,
                o.id == now,
                from.takeIf { o.id == usual },
                o.need?.takeIf { !it.met(v, means) }?.why
            )
        }

    // --- The model ---

    private fun precision() = if (!qwen) {
        emptyList()
    } else {
        listOf(
            Control(
                "engine",
                Section.MODEL,
                Owner.APP,
                "Engine for chats",
                "The program that runs $name. If ${Engine.E3.build.name} ever gives trouble, 2.0 is a tap away.",
                listOf(
                    Option(Engine.E3.name, Engine.E3.build.name, "${Engine.E3.build.code}. Knows all of this page."),
                    Option(Engine.E2.name, Engine.E2.build.name, "${Engine.E2.build.code}. Passed the full test here.")
                ),
                read = { it.engine.name },
                set = { v, id -> v.copy(engine = Engine.valueOf(id)) }
            ),
            Control(
                "body",
                Section.MODEL,
                Owner.MODEL,
                "Body of the model",
                "The part of $name that works on every word. Finer is closer to the original model.",
                listOf(
                    Option("plain", "4 bits"),
                    Option("best", "4 bits, rounded otherwise", "No better in the full test, and loads twice as long."),
                    Option(
                        "8",
                        "8 bits",
                        "The closest. Takes 1.2 GB more, which the expert cache has to give up, so $name writes slower."
                    )
                ),
                read = {
                    when {
                        it.changes["TF_VK_Q4"] == "0" -> "8"
                        it.changes["TF_VK_BODY"] == "best" -> "best"
                        else -> "plain"
                    }
                },
                set = { v, id ->
                    when (id) {
                        "8" -> plainly(v).run {
                            val fine = mapOf("TF_VK_Q4" to "0", "TF_VK_Q4_LM" to "0")
                            copy(changes = changes + fine, extraMb = extraMb + BODY_MB)
                        }

                        else -> v.copy(changes = v.changes + ("TF_VK_BODY" to id))
                    }
                }
            ),
            Control(
                EXPERTS,
                Section.MODEL,
                Owner.MODEL,
                "Experts",
                "$name keeps what it knows in 10,240 small parts, the experts. Every word uses a few of them, which " +
                    "come from storage unless they are in memory already.",
                listOf(
                    Option("2", "2 bits", "The smallest, so more of them are in memory. The fastest."),
                    Option(
                        "3",
                        "3 bits, careful",
                        "Closer to the original, but slower. Before the first reply Antar packs a file " +
                            "of 14.5 GB for it, once.",
                        Need.FINER
                    ),
                    Option("4", "4 bits", "As $name was downloaded. The slowest.", Need.ORIGINALS)
                ),
                read = { it.changes["TF_VK_EXP_BITS"] ?: "2" },
                set = { v, id ->
                    if (id == "2") {
                        v
                    } else {
                        // Engine 3.0 packs them at 3 bits too, so that they load as fast for their size as at 2.
                        val pack = if (id == "3" && v.engine == Engine.E3) "1" else "0"
                        val fine = mapOf("TF_VK_EXP_BITS" to id, "TF_VK_EXP_Q2" to null, "TF_VK_Q2_PACK" to pack)
                        plainly(v).run { copy(changes = changes + fine) }
                    }
                }
            )
        )
    }

    /** Reading in groups and on the NPU is made for the usual precision only. */
    private fun plainly(v: ControlValues) = v.copy(
        tuning = v.tuning.copy(npu = false, grouped = false),
        changes = v.changes + ("TF_VK_PREFILL_MOE_MB" to null)
    )

    // --- Answers ---

    private fun answers() = listOfNotNull(
        Control(
            THINKING,
            Section.ANSWERS,
            Owner.APP,
            "Thinking in new chats",
            "Better at sums, code and plans, but the answer takes longer to come.",
            listOf(Option(OFF, "Off"), Option(Kinds.AUTO, "By the question")) +
                model.thinking.map { Option(it.id, it.name, it.about) },
            read = { it.thinking ?: OFF },
            set = { v, id -> v.copy(thinking = id.ifEmpty { null }) }
        ).takeIf { model.thinking.isNotEmpty() },
        Control(
            THINK_ON,
            Section.ANSWERS,
            Owner.APP,
            "Think on while the answer types",
            "$name first writes what it is sure of, and thinks on while you read that. The answer then goes on from " +
                "there. Not with the internet or a project, where it has to look things up.",
            listOf(
                Option(ON, "When its time is up", "The first part comes when the time to think is used up."),
                Option(
                    EARLY,
                    "Early",
                    "The first part comes after a short thought, also with much time to think. It thinks at least as " +
                        "long in all, but may correct itself more often."
                ),
                Option(OFF, "Off", "The answer comes in one piece.")
            ),
            Need.ENGINE_THREE,
            read = { WAYS.getValue(it.thinkOn) },
            set = { v, id -> v.copy(thinkOn = WAYS.entries.first { it.value == id }.key) }
        ).takeIf { qwen && model.thinking.isNotEmpty() },
        Control(
            CONTEXT,
            Section.ANSWERS,
            Owner.MODEL,
            "Length of a chat",
            "How much $name sees at once: your questions, the answers, files and its thinking. Longer takes more " +
                "memory, and $name slows down towards the end.",
            model.contexts.map { n -> Option("$n", "%,d tokens".en(n), "About %,d words.".en(n * 7 / 10 / 500 * 500)) },
            read = { "${it.tuning.context.takeIf { n -> n > 0 } ?: Profiles.USUAL_CONTEXT}" },
            set = { v, id -> v.copy(tuning = v.tuning.copy(context = id.toInt())) }
        ).takeIf { model.contexts.size > 1 },
        Control(
            COMPACT,
            Section.ANSWERS,
            Owner.APP,
            "Notes for long chats",
            "Once a chat fills half of its length, $name writes short notes on the older part while you read " +
                "an answer, and goes on from those and the newest messages. It then reads and writes faster and has " +
                "room to think. " +
                "You still see the whole chat, but $name may miss a detail that isn't in its notes.",
            listOf(
                Option(ON, "On"),
                Option(OFF, "Off", "When the chat is full, $name forgets its older half.")
            ),
            Need.ENGINE_THREE,
            read = { if (it.compact) ON else OFF },
            set = { v, id -> v.copy(compact = id == ON) }
        ).takeIf { qwen },
        Control(
            UNTIL_DONE,
            Section.ANSWERS,
            Owner.APP,
            "Goes on until it is done",
            "An answer has no fixed end. When the chat is full in the middle of it, $name notes how far it has come, " +
                "makes room and goes on, up to ${GoOn.MOST} times. A hard question can take over an hour; you can " +
                "stop it at any time. With the internet or a project it uses all the room of the chat, but " +
                "doesn't make more.",
            listOf(
                Option(ON, "On"),
                Option(OFF, "Off", "It stops at the longest answer below, and you can ask it to go on.")
            ),
            Need.ENGINE_THREE,
            read = { if (it.untilDone) ON else OFF },
            set = { v, id -> v.copy(untilDone = id == ON) }
        ).takeIf { qwen },
        choices(
            "reply",
            Section.ANSWERS,
            Owner.MODEL,
            "Longest answer",
            "Counts only when \"Goes on until it is done\" is off. $name then stops there, and you can ask it to go " +
                "on. Its thinking doesn't count.",
            listOf(256, 512, 1024),
            { "%,d tokens, about %,d words".en(it, it * 7 / 10 / 50 * 50) },
            { it.changes[REPLY]?.toIntOrNull() ?: MOST_REPLY },
            { v, n -> v.copy(changes = v.changes + (REPLY to "$n")) }
        ).takeIf { qwen },
        Control(
            STYLE,
            Section.ANSWERS,
            Owner.MODEL,
            "Choice of words",
            "Sets the temperature and the two settings below it in one go.",
            model.styles.map { Option(it.id, it.name, it.about) },
            read = { v -> (model.style(v.style) ?: model.styles.first()).id },
            set = { v, id -> v.copy(style = id, drawing = model.style(id)?.settings.orEmpty()) }
        ).takeIf { model.styles.isNotEmpty() },
        drawing(
            "temperature",
            "Temperature",
            "0 always takes the likeliest word. Higher gives less likely words a chance. While $name thinks, 0 " +
                "counts as 1.0, or it would go round in circles.",
            TEMPERATURE,
            "0",
            listOf("0", "0.3", "0.5", "0.7", "0.8", "1.0", "1.2")
        ),
        drawing(
            "top_p",
            "Top-p",
            "Draws only among the likeliest words that together have this share of the chances. $AT_ZERO",
            TOP_P,
            "0.95",
            listOf("0.5", "0.8", "0.9", "0.95", "1.0")
        ),
        drawing(
            "top_k",
            "Top-k",
            "Draws only among this many of the likeliest words. $AT_ZERO",
            TOP_K,
            "20",
            listOf("5", "10", "20", "40", "64")
        ),
        drawing(
            "repeats",
            "Repeat brake",
            "Makes words that the answer has already used less likely. The makers of $name suggest 1.5 for answers " +
                "without thinking. $AT_ZERO",
            PRESENCE,
            "0",
            listOf("0", "0.5", "1.0", "1.5")
        )
    )

    private fun drawing(
        id: String,
        title: String,
        about: String,
        setting: String,
        usual: String,
        values: List<String>,
        need: Need? = null
    ) = Control(
        id,
        Section.ANSWERS,
        Owner.MODEL,
        title,
        about,
        values.map { Option(it, if (it == "0" && setting == PRESENCE) "Off" else it) },
        need,
        read = { it.drawing[setting] ?: usual },
        set = { v, to -> v.copy(drawing = v.drawing + (setting to to)) }
    ).takeIf { model.styles.isNotEmpty() }

    // --- Speed ---

    private fun speed() = listOfNotNull(
        Control(
            "cache",
            Section.SPEED,
            Owner.MODEL,
            "Expert cache",
            "Memory for the experts that $name uses most. More is faster until the phone runs short. Antar takes " +
                "less when too little memory is free.",
            listOf(1024, 1536, 2048, 2304, 2560, 3072, 3584).map { Option("$it", "%,d MB".en(it)) },
            inWords = { "Planned from free memory, at most %,d MB".en(it.tuning.cacheCapMb) },
            read = { v ->
                val t = v.tuning
                if (t.cacheMb in 1..t.cacheCapMb) "${t.cacheMb}" else PLANNED
            },
            set = { v, id -> v.copy(tuning = v.tuning.copy(cacheMb = id.toInt(), cacheCapMb = id.toInt())) }
        ).takeIf { model.minCacheMb > 0 },
        Control(
            "guesses",
            Section.SPEED,
            Owner.MODEL,
            "Words guessed ahead",
            "$name guesses the next words and then checks them in one go. A wrong guess costs a little time and " +
                "never gets into the answer.",
            listOf(
                Option("0", "None"),
                Option("1", "One"),
                Option("2", "Two"),
                Option("3", "Three"),
                Option("auto", "Up to three", "Fewer while its guesses are wrong.")
            ),
            read = { v ->
                when {
                    v.changes["TF_VK_MTP"] == "0" -> "0"
                    v.tuning.fewerWhenUnsure -> "auto"
                    else -> "${v.tuning.draftDepth}"
                }
            },
            set = { v, id ->
                when (id) {
                    "0" -> v.copy(changes = v.changes + ("TF_VK_MTP" to "0"))
                    "auto" -> v.copy(tuning = v.tuning.copy(draftDepth = 3, fewerWhenUnsure = true))
                    else -> v.copy(tuning = v.tuning.copy(draftDepth = id.toInt(), fewerWhenUnsure = false))
                }
            }
        ).takeIf { qwen && model.withoutGuessing.isNotEmpty() }
    ) + if (!qwen) emptyList() else experts() + chip()

    private fun experts() = listOf(
        choices(
            "ahead",
            Section.SPEED,
            Owner.MODEL,
            "Experts fetched ahead",
            "Fetches the experts that the next layer probably needs while the graphics chip still works on this one.",
            listOf(0, 2, 4, 8),
            { if (it == 0) "None" else "$it" },
            { it.tuning.readAhead },
            { v, n -> v.copy(tuning = v.tuning.copy(readAhead = n)) }
        ),
        onOff(
            "learns",
            "Learn which experts come next",
            "Notes which experts were missing and fetches those ahead the next time.",
            { it.tuning.learnAhead },
            { v, on -> v.copy(tuning = v.tuning.copy(learnAhead = on)) }
        ),
        choices(
            "readers",
            Section.SPEED,
            Owner.MODEL,
            "Storage readers",
            "How many experts are read from storage at the same time.",
            listOf(2, 4, 6, 8, 12),
            { "$it" },
            { it.tuning.readerThreads },
            { v, n -> v.copy(tuning = v.tuning.copy(readerThreads = n)) }
        ),
        engineSwitch(
            "parts",
            "Read each expert in four parts",
            "Four readers share one expert, so a single missing one comes sooner. For 2-bit experts.",
            Switch.PARTS
        )
    )

    private fun chip() = listOf(
        engineSwitch(
            "spin",
            "Watch the graphics chip closely",
            "The next step starts a moment sooner. Takes more power and makes the phone warmer.",
            Switch.SPIN
        ),
        engineSwitch(
            "cores",
            "Stay on the fastest cores",
            "Keeps the engine's main thread off the slow processor cores. Takes more power.",
            Switch.BIG_CORES
        ),
        engineSwitch(
            "light",
            "Guess the next word lightly",
            "A guess looks at a short list of words first. Takes 61 MB. Answers stay as good.",
            Switch.LIGHT_GUESS
        ),
        engineSwitch(
            "one_go",
            "Give each layer's work in one go",
            "Waits until all experts of a layer are there, instead of starting with those in memory.",
            Switch.ONE_GO
        ),
        onOff(
            "screen",
            "The phone's screen goes first",
            "The phone stays smooth while $name works. Off may be a little faster, but the phone may stutter.",
            { it.changes[QUEUE_LOW] != "0" },
            { v, on -> v.copy(changes = v.changes + (QUEUE_LOW to if (on) "1" else "0")) }
        )
    )

    // --- Reading ---

    private fun reading() = if (!qwen) {
        emptyList()
    } else {
        listOf(
            Control(
                "reading",
                Section.READING,
                Owner.MODEL,
                "Way of reading",
                "How $name reads files, web pages and long questions before it answers.",
                listOf(
                    Option("groups", "In groups on the graphics chip"),
                    Option("npu", "On the NPU", "Takes 900 MB, which the expert cache has to give up.", Need.NPU),
                    Option("plain", "Two words at a time", "The slowest. For finding out whether reading is at fault.")
                ),
                Need.USUAL_PRECISION,
                read = {
                    val t = it.tuning
                    if (t.npu) {
                        "npu"
                    } else if (t.grouped && t.promptChunk > 0) {
                        "groups"
                    } else {
                        "plain"
                    }
                },
                set = { v, id ->
                    val chunk = v.tuning.promptChunk.takeIf { it > 0 } ?: LARGEST_PART
                    val t = v.tuning
                    v.copy(
                        tuning = when (id) {
                            "npu" -> t.copy(npu = true, promptChunk = chunk)
                            "groups" -> t.copy(npu = false, grouped = true, promptChunk = chunk)
                            else -> t.copy(npu = false, grouped = false, promptChunk = 0)
                        }
                    )
                }
            ),
            Control(
                "part_size",
                Section.READING,
                Owner.MODEL,
                "Size of the parts",
                "$name reads a long text in parts of so many tokens. Larger parts are faster and take more memory. " +
                    "The NPU has a size of its own.",
                listOf(128, 256, 512).map { Option("$it", "$it") },
                Need.USUAL_PRECISION,
                inWords = { if (it.tuning.promptChunk == 0) "No parts" else "${it.tuning.promptChunk}" },
                read = { "${it.tuning.promptChunk}" },
                set = { v, id ->
                    // Without parts there is nothing to give a size to.
                    if (v.tuning.promptChunk == 0) v else v.copy(tuning = v.tuning.copy(promptChunk = id.toInt()))
                }
            ),
            onOff(
                "look_back",
                "Look back only where it matters",
                "Past about 1,400 words, $name looks only at the places of the chat that fit best, as its makers " +
                    "trained it. Off looks at all of it, which is slower in long chats.",
                { it.changes[LOOK_BACK] != "0" },
                { v, on -> v.copy(changes = v.changes + (LOOK_BACK to if (on) "1" else "0")) },
                section = Section.READING
            )
        )
    }

    // --- The phone ---

    private fun phone(): List<Control> {
        fun number(
            id: String,
            title: String,
            about: String,
            values: List<Int>,
            label: (Int) -> String,
            get: (PhoneProfile) -> Int,
            put: (PhoneProfile, Int) -> PhoneProfile
        ) = choices(
            id,
            Section.PHONE,
            Owner.PHONE,
            title,
            about,
            values,
            label,
            { get(it.phone) },
            { v, n -> v.copy(phone = put(v.phone, n)) }
        )

        fun mb(n: Int) = "%,d MB".en(n)
        fun rest(ms: Int) = if (ms == 0) "None" else "$ms ms"
        return listOf(
            number(
                "keep_free",
                "Memory kept free",
                "What $name leaves for Android and your other apps. More makes the phone smoother and the expert " +
                    "cache smaller.",
                listOf(750, 1000, 1500, 2000),
                ::mb,
                { it.keepFreeMb },
                { p, n -> p.copy(keepFreeMb = n) }
            ),
            number(
                "headroom",
                "Distance to Android's limit",
                "Android closes apps when less memory is free than its own limit. Antar stays at least this far above.",
                listOf(200, 400, 600, 800),
                ::mb,
                { it.headroomMb },
                { p, n -> p.copy(headroomMb = n) }
            ),
            number(
                "swap",
                "Shrink after swapping",
                "When Android has pushed more of $name than this out of memory, the expert cache is smaller next time.",
                listOf(200, 400, 800, 1200),
                ::mb,
                { it.swapLimitMb },
                { p, n -> p.copy(swapLimitMb = n) }
            ),
            number(
                "least_free",
                "Shrink when little is free",
                "When less memory than this is free after an answer, the expert cache is smaller next time.",
                listOf(300, 500, 800, 1000),
                ::mb,
                { it.freeLimitMb },
                { p, n -> p.copy(freeLimitMb = n) }
            ),
            number(
                "away",
                "Stay ready after you leave",
                "How long $name stays in memory while you use another app. After that it has to load again.",
                listOf(30, 60, 120, 300, 600, 1800),
                {
                    if (it < 60) {
                        "$it seconds"
                    } else if (it == 60) {
                        "1 minute"
                    } else {
                        "${it / 60} minutes"
                    }
                },
                { it.awaySeconds },
                { p, n -> p.copy(awaySeconds = n) }
            ),
            number(
                "warm",
                "Rest while the phone is warm",
                "A pause after every word or two. Longer keeps the phone cooler and makes $name slower.",
                listOf(0, 15, 30, 60, 120),
                ::rest,
                { it.pauseWarmMs },
                { p, n -> p.copy(pauseWarmMs = n) }
            ),
            number(
                "hot",
                "Rest while the phone is hot",
                "The same, for when Android already slows the phone down.",
                listOf(60, 120, 250, 500),
                ::rest,
                { it.pauseHotMs },
                { p, n -> p.copy(pauseHotMs = n) }
            ),
            onOff(
                "early",
                "Rest before it gets warm",
                "Rests a little as soon as Android expects the phone to get warm.",
                { it.phone.easeEarly },
                { v, on -> v.copy(phone = v.phone.copy(easeEarly = on)) },
                section = Section.PHONE,
                owner = Owner.PHONE
            )
        )
    }

    // --- The app ---

    private fun app() = listOfNotNull(
        onOff(
            INTERNET,
            "Internet",
            "Lets $name ask for a search or a web page. Antar asks you before each one goes out.",
            { it.internet },
            { v, on -> v.copy(internet = on) },
            section = Section.APP,
            owner = Owner.APP
        ).takeIf { model.tools },
        onOff(
            MOBILE_DATA,
            "Download models on mobile data",
            "Off waits for Wi-Fi.",
            { it.mobileData },
            { v, on -> v.copy(mobileData = on) },
            section = Section.APP,
            owner = Owner.APP
        ),
        onOff(
            "numbers",
            "Engine's numbers under answers",
            "The speed of the last answer and, with a tap, everything that was measured.",
            { it.numbers },
            { v, on -> v.copy(numbers = on) },
            section = Section.APP,
            owner = Owner.APP
        )
    )

    // --- Kinds of controls ---

    private fun choices(
        id: String,
        section: Section,
        owner: Owner,
        title: String,
        about: String,
        values: List<Int>,
        label: (Int) -> String,
        get: (ControlValues) -> Int,
        put: (ControlValues, Int) -> ControlValues,
        need: (Int) -> Need? = { null }
    ) = Control(
        id,
        section,
        owner,
        title,
        about,
        values.map { Option("$it", label(it), need = need(it)) },
        inWords = { label(get(it)) },
        read = { "${get(it)}" },
        set = { v, to -> put(v, to.toInt()) }
    )

    private fun onOff(
        id: String,
        title: String,
        about: String,
        get: (ControlValues) -> Boolean,
        put: (ControlValues, Boolean) -> ControlValues,
        need: Need? = null,
        section: Section = Section.SPEED,
        owner: Owner = Owner.MODEL
    ) = Control(
        id,
        section,
        owner,
        title,
        about,
        listOf(Option(ON, "On"), Option(OFF, "Off")),
        need,
        read = { if (get(it)) ON else OFF },
        set = { v, to -> put(v, to == ON) }
    )

    /** One of the engine's own switches. */
    private fun engineSwitch(id: String, title: String, about: String, switch: Switch) = onOff(
        id,
        title,
        about,
        { switch in it.tuning.switches },
        { v, on ->
            val now = v.tuning.switches
            v.copy(tuning = v.tuning.copy(switches = if (on) now + switch else now - switch))
        }
    )

    companion object {
        const val YOU = "You"
        const val ON = "on"
        const val OFF = ""

        // These have a place of their own in the settings, because other screens change them too.
        const val THINKING = "thinking"
        const val CONTEXT = "context"
        const val EXPERTS = "experts"
        const val THINK_ON = "think_on"
        const val COMPACT = "compact"
        const val UNTIL_DONE = "until_done"
        const val EARLY = "early"
        private val WAYS = mapOf(ThinkOn.Way.AT_LIMIT to ON, ThinkOn.Way.EARLY to EARLY, ThinkOn.Way.OFF to OFF)
        const val STYLE = "style"
        const val INTERNET = "internet"
        const val MOBILE_DATA = "mobile_data"
        private const val PLANNED = "planned"
        private const val AT_ZERO = "Does nothing at temperature 0."
        private const val REPLY = "TF_VK_CHAT_MAX_TOKENS"
        private const val QUEUE_LOW = "TF_VK_QUEUE_LOW"
        private const val LOOK_BACK = "TF_VK_LOOKBACK"
        private const val MOST_REPLY = 1024
        private const val LARGEST_PART = 512

        /** What the body takes on top at 8 bits. */
        private const val BODY_MB = 1152

        private fun String.en(vararg of: Any) = format(Locale.ENGLISH, *of)
    }
}
