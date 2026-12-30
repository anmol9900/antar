package com.kaaldhwani.antar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.kaaldhwani.antar.agent.Asking
import com.kaaldhwani.antar.agent.Change
import com.kaaldhwani.antar.agent.Evidence
import com.kaaldhwani.antar.agent.Project
import com.kaaldhwani.antar.agent.Rating
import com.kaaldhwani.antar.agent.Room
import com.kaaldhwani.antar.agent.ToolStep
import com.kaaldhwani.antar.bench.FullState
import com.kaaldhwani.antar.bench.FullState.Phase
import com.kaaldhwani.antar.bench.TestChoice
import com.kaaldhwani.antar.bench.TestResult
import com.kaaldhwani.antar.controls.ControlValues
import com.kaaldhwani.antar.controls.Controls
import com.kaaldhwani.antar.controls.ControlsState
import com.kaaldhwani.antar.controls.Means
import com.kaaldhwani.antar.controls.Owner
import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.MemorySample
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Reading
import com.kaaldhwani.antar.engine.ReplyEnd
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.ReplyTimes
import com.kaaldhwani.antar.engine.Spent
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.model.AddOnInfo
import com.kaaldhwani.antar.models.Models
import com.kaaldhwani.antar.models.SetupStage
import com.kaaldhwani.antar.models.qwen4
import com.kaaldhwani.antar.ui.AboutList
import com.kaaldhwani.antar.ui.AnswerActions
import com.kaaldhwani.antar.ui.AnswerChoices
import com.kaaldhwani.antar.ui.AntarTheme
import com.kaaldhwani.antar.ui.ChatDrawer
import com.kaaldhwani.antar.ui.ChatScreen
import com.kaaldhwani.antar.ui.ControlList
import com.kaaldhwani.antar.ui.ControlOptions
import com.kaaldhwani.antar.ui.ControlsEntry
import com.kaaldhwani.antar.ui.ControlsScreen
import com.kaaldhwani.antar.ui.DrawerActions
import com.kaaldhwani.antar.ui.EngineScreen
import com.kaaldhwani.antar.ui.EvidenceCard
import com.kaaldhwani.antar.ui.FullTestActions
import com.kaaldhwani.antar.ui.FullTestCard
import com.kaaldhwani.antar.ui.GrowingReply
import com.kaaldhwani.antar.ui.Markdown
import com.kaaldhwani.antar.ui.ModelActions
import com.kaaldhwani.antar.ui.ModelList
import com.kaaldhwani.antar.ui.ModelTitle
import com.kaaldhwani.antar.ui.NotesCard
import com.kaaldhwani.antar.ui.PageEntry
import com.kaaldhwani.antar.ui.ReadingBar
import com.kaaldhwani.antar.ui.ReportButton
import com.kaaldhwani.antar.ui.SetupScreen
import com.kaaldhwani.antar.ui.StatsCard
import com.kaaldhwani.antar.ui.Tests
import com.kaaldhwani.antar.ui.ThinkingCard
import com.kaaldhwani.antar.ui.UploadActions
import com.kaaldhwani.antar.ui.UploadSection
import com.kaaldhwani.antar.web.Hit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = RobolectricDeviceQualifiers.Pixel7, application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val engine = EngineState(
        model = ModelChoice("q", "Qwen 4 35B", "Qwen"),
        phone = "Galaxy S26 Ultra",
        cacheMb = 3072,
        loaded = true,
        memory = MemorySample(1240, 18, 5180, false),
        totalMb = 11_214,
        directReads = true,
        stats = ReplyStats(
            tokens = 164,
            tokensPerSecond = 8.4,
            promptPerSecond = 41.0,
            cacheHitPercent = 87,
            cacheMb = 3072
        ),
        storageBytes = 57_700_000_000,
        slimmableBytes = 20_500_000_000
    )

    private val models = Models.listed.mapIndexed { i, m ->
        val used = if (i == 0) 57_700_000_000 else 0
        val have = listOf(m.downloadBytes, 4_100_000_000).getOrElse(i) { 0 }
        ModelEntry(
            m.id, m.name, m.source.about, m.source.licence, m.source.page, m.downloadBytes, have, maxOf(used, have * i),
            m.fixedMb + m.minCacheMb, i == 0
        )
    }

    private fun title(name: String, big: Boolean = true) = @Composable {
        val style = MaterialTheme.typography.run { if (big) headlineSmall else titleMedium }
        ModelTitle(name, style, true, models, models[0].id, AddState(), ModelActions())
    }

    private val saved = @Composable {
        ReportButton("Saved in Downloads as antar-report-20261228-124500.txt", true, { _, _ -> })
    }

    private val plain = @Composable { UploadSection("Qwen 4 35B", UploadState(), true, UploadActions()) }

    private fun shoot(name: String, content: @Composable () -> Unit) {
        rule.setContent { AntarTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } } }
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    fun setup() = shoot("setup") {
        SetupScreen(
            SetupState(
                model = ModelChoice("q", "Qwen 4 35B", "Qwen"),
                running = true,
                fraction = 0.38f,
                detail = "17.8 GB of 46.9 GB, about 24 min left",
                neededBytes = 41_900_000_000,
                freeBytes = 96_000_000_000
            ),
            models = title("Qwen 4 35B"),
            about = models[0],
            mobileData = false,
            onMobileData = {},
            onStart = {},
            onPause = {},
            report = { ReportButton(null, false, { _, _ -> }) }
        )
    }

    @Composable
    private fun Conversation(state: ChatState, engine: EngineState = this.engine) = ChatScreen(
        state, engine, {}, {}, {}, {}, {}, {}, {}, {}, {},
        project = state.chat.project,
        onCloseProject = {},
        internet = state.chat.project != null,
        onAnswer = {},
        onDecide = { _, _, _ -> },
        answers = answers,
        answerActions = AnswerActions(),
        models = title("Qwen 4 35B", big = false)
    )

    private val answers = AnswerState("Qwen", qwen4.thinking, null, qwen4.styles, "exact")

    private val puzzle =
        listOf(
            ChatMessage(
                true,
                "a bat and a ball cost 1.10. the bat costs 1 more than the ball. what does the ball cost?"
            )
        )

    @Test
    fun thinkingOn() {
        val first = Thoughts("Call the ball x. Then the bat is x + 1.", 512, 31.0, Thoughts.Ended.BUDGET)
        val part = "Call the price of the ball x. The bat costs 1 more, so it is x + 1.\n"
        val state = ChatState(
            Chat(puzzle, thinking = "low"),
            draft = "",
            parts = listOf(AnswerPart(part, first, "")),
            thoughts = Thoughts("Together that is 2x + 1 = 1.10, so", 60, 4.0),
            limit = 512
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AntarTheme { Surface(color = MaterialTheme.colorScheme.background) { Conversation(state) } }
        }
        rule.mainClock.advanceTimeBy(6000)
        rule.onRoot().captureRoboImage("src/test/screenshots/thinking-on.png")
    }

    @Test
    fun notes() = shoot("notes") {
        val told = "- The person plans a show on 14 March in the blue hall.\n- They want 12 lights, 48,000 rupees at " +
            "most.\n- Decided: no smoke machine. Open: who brings the long cables."
        val chat = Chat(
            listOf(
                ChatMessage(true, "can we have a smoke machine?"),
                ChatMessage(false, "Better not: the hall's alarm goes off too easily."),
                ChatMessage(true, "what is still open?"),
                ChatMessage(false, "Who brings the long cables.")
            ),
            contextStart = 2,
            notes = told
        )
        Column {
            NotesCard(told, Modifier.padding(20.dp), startOpen = true)
            Conversation(ChatState(chat))
        }
    }

    @Test
    fun thinking() = shoot("thinking") {
        val said = "\nThe ball costs x, so the bat costs x + 1. Together that is 2x + 1 = 1.10, so x = 0.05. " +
            "Let me check it: 1.05 + 0.05 = 1.10, and 1.05 is 1 more than 0.05. The quick answer 0.10 would"
        ThinkingCard(Thoughts(said, 164, 19.6), 1024, {})
    }

    @Test
    fun thought() = shoot("thought") {
        val t = Thoughts("\n2x + 1 = 1.10, so x = 0.05.\n", 212, 25.0, Thoughts.Ended.ASKED)
        val stopped = Thoughts("\nLet me", 12, 1.4, Thoughts.Ended.STOPPED)
        val chat = puzzle + ChatMessage(false, "The ball costs **0.05**.", thoughts = t) +
            ChatMessage(true, "and with 2.20?") + ChatMessage(false, "", thoughts = stopped)
        Conversation(ChatState(Chat(chat, thinking = "high")))
    }

    @Test
    fun answerChoices() = shoot("answer_choices") {
        // As the app shows them: each level with what it can really use in a chat of this length.
        val levels = qwen4.thinking.map { it.copy(tokens = Room.most(it, 4096)) }
        val state = answers.copy(
            levels = levels,
            wishes = "short answers in plain words",
            contexts = qwen4.contexts,
            context = 4096
        )
        AnswerChoices(state, "high", true, 8.4, AnswerActions())
    }

    @Test
    fun checked() = shoot("checked") {
        val worked = listOf("48000 * 12 + 15000 = 591,000")
        val chat = listOf(
            ChatMessage(
                true,
                "Rent is 48000 * 12 + 15000 a year. Give me 4 shots for a 20 second reel on it.",
                worked = worked
            ),
            ChatMessage(
                false,
                "That is **591,000** a year, and 591,000 / 12 = 49,000 a month.\n\n" +
                    "| Shot | Seconds | What |\n|---|---|---|\n| 1 | 5 | The bill |\n| 2 | 5 | The sum |\n| 3 | 4 | The face |",
                ended = ReplyEnd.LIMIT
            )
        )
        Conversation(ChatState(Chat(chat)))
    }

    @Test
    fun tools() = shoot("tools") {
        val edit = Change("src/player.js", "const COYOTE = 0", "const COYOTE = 0.12 // seconds of grace")
        val steps = listOf(
            ToolStep("I'll look at the jump.", "Searched the code for \"jump\"", ""),
            ToolStep("", "Read src/player.js", ""),
            ToolStep("", "Suggested a change to src/player.js", "", edit)
        )
        val chat = Chat(
            listOf(
                ChatMessage(true, "The wall jump feels too strict"),
                ChatMessage(false, "The jump now has a **short grace time** after leaving the wall.", steps = steps)
            ),
            project = "kaal/parkour"
        )
        Conversation(ChatState(chat, asking = Asking("Open this page?", "https://phaser.io/docs/arcade", "phaser.io")))
    }

    @Test
    fun geek() = shoot("geek") {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(20.dp)) {
            ReadingBar(Reading(900, 1420, 500, "file"), 1010, 18.4, beat = 7)
            StatsCard(
                ReplyStats(
                    164, 8.4, 920, 18.4, 500, 7100, 87, 55, "file", false, 28.3, 47.9, 2048, 1,
                    spent = Spent(106, 1420, 1584, 15_300.0, 4300.0, 9400.0, 2600.0, 3100.0, 5900.0, 9, 1, 210, 138),
                    times = ReplyTimes(7.1, 6.4, 3.2, 24.8, 19.4, 62.3, 1.6)
                ),
                startOpen = true
            )
        }
    }

    @Test
    fun batterySaver() = shoot("battery-saver") {
        val chat = Chat(listOf(ChatMessage(true, "Which is higher, K2 or Everest?"), ChatMessage(false, "Everest.")))
        Conversation(ChatState(chat), engine.copy(batterySaver = true))
    }

    @Test
    fun chat() = shoot("chat") {
        val file = ChatFile("player.js", "let x = 1", 40_000)
        val messages = listOf(
            ChatMessage(true, "What does this do?", listOf(file)),
            ChatMessage(false, SAMPLE)
        )
        Conversation(ChatState(Chat(messages), files = listOf(ChatFile("level-2.json", "x".repeat(6000)))))
    }

    /** A question with paragraphs, a list and code keeps its shape, and a short one stays small. */
    @Test
    fun question() = shoot("question") {
        val long = "my game has two problems\n\n- the jump feels late\n- the wall slide never stops\n\n" +
            "this is the part:\n```js\nif (keys.space) jump();\n```\nwhat should i change first?"
        val answer = "## Start with the jump\n\nIt is the one players feel most.\n\n1. Give it a short grace time\n" +
            "   - about 0.1 seconds\n2. Then stop the slide\n\n### Why this order\n\nThe slide **depends** on the jump."
        Conversation(
            ChatState(
                Chat(
                    listOf(
                        ChatMessage(true, "hi. can you help"),
                        ChatMessage(false, "Yes."),
                        ChatMessage(true, long),
                        ChatMessage(false, answer)
                    )
                )
            )
        )
    }

    /** The animation half-way: whole words, the newest of them faint, and none of the marks. */
    @Test
    fun growingReply() = shoot("growing-reply") {
        GrowingReply(Markdown.parse(SAMPLE.take(330), true), 215.0, Modifier.padding(20.dp))
    }

    @Test
    fun evidence() = shoot("evidence") {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            val e =
                Evidence(
                    1, 2,
                    listOf(
                        "rbi.org.in",
                        "thehindu.com",
                        "wikipedia.org"
                    ),
                    "2026-12-21", 3.4, 5120, 3, 3, 9, 8
                )
            EvidenceCard(e, Rating(8, 9), startOpen = true)
            EvidenceCard(e.copy(sites = listOf("a.org"), realLinks = 2), Rating(9, 4))
            EvidenceCard(e, null)
        }
    }

    @Test
    fun drawer() = shoot("drawer") {
        val now = System.currentTimeMillis()
        ChatDrawer(
            DrawerState(
                listOf(
                    ChatSummary("2", "How do I fix the wall jump?", now),
                    ChatSummary("1", "What is a skill in AI", now)
                ),
                listOf(SavedFile("player.js.txt", "player.js", now, 41_200)),
                listOf(Project("p", "kaal/parkour", 84, 900_000, now)),
                internet = true
            ),
            openId = "2",
            openProject = "p",
            enabled = true,
            actions = DrawerActions()
        )
    }

    @Test
    fun engine() = shoot("engine") {
        val entry = @Composable { ControlsEntry(controls, true, {}) }
        val about = @Composable {
            PageEntry("About Antar", "Version 1.0. Antar Engine 3.0. Kernel 6.12.58.", enabled = true, onOpen = {})
        }
        EngineScreen(
            engine,
            TuneState(),
            title("Qwen 4 35B"),
            {},
            {},
            {},
            {},
            plain,
            saved,
            controls = entry,
            about = about
        ) { full(FullState()) }
    }

    @Composable
    private fun full(s: FullState, obstacle: String? = null, addOn: Boolean = false) =
        FullTestCard(s, 47, obstacle, FullTestActions({}, {}, {}), addOn = addOn)

    private val found = listOf(
        TestResult(
            "Words a second",
            listOf("Engine 2.0" to "12.0, copying 13.4", "Engine 3.0 as in your chats" to "15.9, copying 20.1")
        ),
        TestResult(
            "Held against the model at its most precise",
            listOf(
                "Experts at 2 bits" to "78% the same word",
                "Experts at 3 bits" to "84% the same word"
            ),
            "How often it would write the same next word."
        )
    )

    @Test
    fun fullTest() = shoot("full-test") {
        val going = FullState(
            Phase.RUNNING,
            "3 of 5: Antar Engine 3.0 and its switches",
            "Word 128 of 372",
            0.31f,
            588,
            found.take(1),
            running = true
        )
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(36.dp)) {
            full(
                FullState(),
                "The battery is at 12%. Charge it to 35% or more, then take the phone off the charger.",
                addOn = true
            )
            full(going)
            full(going.copy(phase = Phase.PAUSED, results = emptyList()))
        }
    }

    @Test
    fun fullTestDone() = shoot("full-test-done") {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(36.dp)) {
            full(FullState(Phase.DONE, fraction = 1f, results = found))
            full(FullState(Phase.HUNG, fraction = 0.4f, secondsLeft = 500))
        }
    }

    private val controls = Controls(qwen4).run {
        val profiles = ControlValues(
            qwen4.tuning.copy(cacheMb = 2048),
            PhoneProfile("S26 Ultra 1", pauseWarmMs = 0),
            Engine.E3
        )
        val own = mapOf("cache" to "2304", "temperature" to "0.7", "warm" to "30", "screen" to Controls.OFF)
        val rows = rows(profiles, own, Means(slimmed = true, npu = true)) {
            when (it.owner) {
                Owner.MODEL -> "Qwen profile"
                Owner.PHONE -> "Phone profile"
                Owner.APP -> if (it.id == "engine") "Full test" else "Antar"
            }
        }
        ControlsState(rows, listOf("Qwen profile" to "Speed test result", "Phone profile" to "S26 Ultra 1"))
    }

    @Test
    fun controls() = shoot("controls") {
        ControlsScreen(controls, "Qwen", true, {}, { _, _ -> }, {})
    }

    /** The whole list, longer than any screen. */
    @Test
    @Config(qualifiers = "w411dp-h2600dp-xhdpi")
    fun allControls() = shoot("controls-all") { ControlList(controls, "Qwen", true, {}, {}) }

    @Test
    fun controlOptions() = shoot("control-options") {
        Column(Modifier.padding(vertical = 20.dp), Arrangement.spacedBy(24.dp)) {
            listOf("cache", "experts").forEach { id -> ControlOptions(controls.rows.first { it.id == id }, {}) }
        }
    }

    /** The whole page, longer than any screen. */
    @Test
    @Config(qualifiers = "w411dp-h2000dp-xhdpi")
    fun about() = shoot("about") {
        val system = SystemFacts(
            "SM-S948B",
            "SM8850",
            "17, API 37",
            "CP2A.260705.006.S948BXXU2BZL1",
            "2026-12-01",
            "6.12.58-android16-6-31998796-abS948BXXU2BZL1-4k",
            "#1 SMP PREEMPT Tue Dec 1 09:12:44 UTC 2026",
            listOf("Adreno (TM) 840", "1.4.295", "512.842.6", "Qualcomm Technologies Inc. Adreno Vulkan Driver")
        )
        val running = listOf("Model" to "Qwen 4 35B", "Qwen profile" to "Speed test result", "Model upgrade" to "None")
        val app = AppFacts("1.0", 10, "30 Dec 2026", "30 Dec 2026", "com.kaaldhwani.antar")
        AboutList(About.of(app, Engine.E2, system, running).parts)
    }

    @Test
    fun uploads() = shoot("uploads") {
        val upgrade = AddOnInfo("Kimi K3 coding", on = true, parts = 250, strengthPercent = 0.4, changedPercent = 6.2)
        val state = UploadState(
            model = ProfileChoice(
                listOf("Built in", "Qwen for S26 Ultra 1", "Speed test result"),
                "Qwen for S26 Ultra 1"
            ),
            phone = ProfileChoice(listOf("Built in", "S26 Ultra 1"), "S26 Ultra 1"),
            addOn = upgrade,
            addOnBytes = 2_800_000_000,
            message = "The upgrade is on, and the test question came back right."
        )
        UploadSection("Qwen 4 35B", state, true, UploadActions(), Modifier.padding(20.dp))
    }

    private val choices = listOf(
        TestChoice("times", "Where the time goes", "What each word waits for, in a short and a long chat", 200),
        TestChoice("ahead", "Fetching experts ahead", "Learns from wrong guesses; fetches 4 or 8 instead of 2", 1000),
        TestChoice("questions", "30 fixed questions", "English, Hindi, code, exact JSON and finding facts", 360)
    )

    @Test
    fun tests() = shoot("tests") {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(40.dp)) {
            Tests(TuneState(choices), {}, {}, first = setOf("times", "ahead"))
        }
    }

    @Test
    fun testsRunning() = shoot("tests-running") {
        val times = TestResult(
            "Where the time goes",
            listOf(
                "Speed" to "9.6 and 7.1 tokens a second",
                "One step of writing" to "148 and 196 ms",
                "Waiting for storage" to "41 and 43 ms",
                "Graphics chip" to "72 and 118 ms"
            ),
            "First number: short chat, second: long chat. Measuring did not change the reply."
        )
        val ahead = TestResult(
            "Fetching experts ahead",
            listOf(
                "Now, in tokens a second" to "9.4, copying 11.8",
                "Learn from wrong guesses" to "+6% ±2, faster",
                "Fetch 8 ahead" to "-9% ±3, slower in the first 2 rounds, so left at that"
            ),
            "Now in use: learn from wrong guesses. The phone itself got 12% slower during the test."
        )
        val s = TuneState(choices, true, "30 fixed questions: question 4 of 30", 0.8f, 312, listOf(times, ahead))
        Column(Modifier.padding(20.dp)) { Tests(s, {}, {}) }
    }

    /** A model that can do less than Qwen shows only what applies to it. */
    @Test
    fun engineOtherModel() = shoot("engine-other-model") {
        val other = engine.copy(
            model = ModelChoice("x", "LFM3 1.7B", "LFM3", tools = false, keepsChats = false),
            cacheMb = 0,
            directReads = null,
            slimmableBytes = 0,
            storageBytes = 3_480_000_000
        )
        val uploads = @Composable { UploadSection("LFM3 1.7B", UploadState(upgradable = false), true, UploadActions()) }
        EngineScreen(other, TuneState(), title("LFM3 1.7B"), {}, {}, {}, {}, uploads, saved)
    }

    @Test
    fun setupCopying() = shoot("setup-copying") {
        val own = ModelEntry(
            "own",
            "Model from this phone",
            "Added by you. Antar has no profile for it, so it runs on basic settings.",
            downloadBytes = 3_400_000_000,
            added = true
        )
        SetupScreen(
            SetupState(
                model = ModelChoice("own", own.name),
                stages = listOf(SetupStage.DOWNLOAD, SetupStage.CHECK),
                copying = true,
                neededBytes = 5_400_000_000,
                freeBytes = 96_000_000_000
            ),
            models = title(own.name),
            about = own,
            mobileData = false,
            onMobileData = {},
            onStart = {},
            onPause = {},
            report = {}
        )
    }

    @Test
    fun modelList() = shoot("models") { ModelList(models, models[0].id, AddState(), ModelActions()) }

    @Test
    fun modelFound() = shoot("model-found") {
        val found = ModelEntry(
            "own-x",
            "LFM3-1.7B-Hindi",
            "Added by you. Runs with the settings of LFM3 1.7B, which it is built like.",
            "Apache 2.0",
            "huggingface.co/someone/LFM3-1.7B-Hindi",
            3_480_000_000,
            memoryMb = 1900,
            added = true
        )
        val hits = listOf(Hit("someone/LFM3-1.7B-Hindi", 12_400), Hit("another/LFM3-1.7B-Stories", 310))
        ModelList(models.take(1), models[0].id, AddState(hits = hits, others = 41, found = found), ModelActions())
    }

    @Test
    fun modelRefused() = shoot("model-refused") {
        val why = "This is a GGUF model. Antar's engine reads only the original form, with .safetensors files and a " +
            "config.json."
        ModelList(models.take(1), models[0].id, AddState(error = why), ModelActions())
    }

    private companion object {
        const val SAMPLE = "It moves the player. **Two things** to fix:\n\n### 1. The jump\n" +
            "- It never checks `onGround`, so you can jump in the air\n- The speed is *added*, not set\n\n" +
            "| Setting | Now | Better |\n|---|---|---|\n| Jump | 9 | 12 |\n| Gravity | 0.4 | 0.6 |\n\n" +
            "```js\nif (keys.space && onGround) {\n  player.vy = -12;\n}\n```\n> Test it on a phone too.\n\n" +
            "1. Change the jump\n2. Run it again"
    }
}
