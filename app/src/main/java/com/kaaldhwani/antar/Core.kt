package com.kaaldhwani.antar

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import com.kaaldhwani.antar.agent.Allow
import com.kaaldhwani.antar.agent.Asking
import com.kaaldhwani.antar.agent.Briefing
import com.kaaldhwani.antar.agent.Change
import com.kaaldhwani.antar.agent.Compaction
import com.kaaldhwani.antar.agent.Evidence
import com.kaaldhwani.antar.agent.GoOn
import com.kaaldhwani.antar.agent.Kinds
import com.kaaldhwani.antar.agent.Project
import com.kaaldhwani.antar.agent.Projects
import com.kaaldhwani.antar.agent.Rating
import com.kaaldhwani.antar.agent.Room
import com.kaaldhwani.antar.agent.Sums
import com.kaaldhwani.antar.agent.ThinkOn
import com.kaaldhwani.antar.agent.Told
import com.kaaldhwani.antar.agent.ToolCall
import com.kaaldhwani.antar.agent.ToolStep
import com.kaaldhwani.antar.agent.Toolbox
import com.kaaldhwani.antar.agent.textFiles
import com.kaaldhwani.antar.bench.Answer
import com.kaaldhwani.antar.bench.Climate
import com.kaaldhwani.antar.bench.FullBook
import com.kaaldhwani.antar.bench.FullPiece
import com.kaaldhwani.antar.bench.FullPieces
import com.kaaldhwani.antar.bench.FullResults
import com.kaaldhwani.antar.bench.FullRig
import com.kaaldhwani.antar.bench.FullState
import com.kaaldhwani.antar.bench.FullTest
import com.kaaldhwani.antar.bench.TestChoice
import com.kaaldhwani.antar.bench.TestResult
import com.kaaldhwani.antar.bench.TestRig
import com.kaaldhwani.antar.bench.TestRuns
import com.kaaldhwani.antar.controls.Control
import com.kaaldhwani.antar.controls.ControlValues
import com.kaaldhwani.antar.controls.Controls
import com.kaaldhwani.antar.controls.ControlsState
import com.kaaldhwani.antar.controls.Means
import com.kaaldhwani.antar.controls.Owner
import com.kaaldhwani.antar.engine.AnswerPart
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatKeeper
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.ChatStates
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.engine.EngineApi
import com.kaaldhwani.antar.engine.EngineHost
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.EngineProfile
import com.kaaldhwani.antar.engine.KeptFile
import com.kaaldhwani.antar.engine.Loops
import com.kaaldhwani.antar.engine.MemoryDecision
import com.kaaldhwani.antar.engine.MemoryGuard
import com.kaaldhwani.antar.engine.MemorySample
import com.kaaldhwani.antar.engine.NativeEngine
import com.kaaldhwani.antar.engine.Outcome
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.Reading
import com.kaaldhwani.antar.engine.RepeatGuard
import com.kaaldhwani.antar.engine.ReplyEnd
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.ReplyTimes
import com.kaaldhwani.antar.engine.StateTrust
import com.kaaldhwani.antar.engine.ThoughtMeter
import com.kaaldhwani.antar.engine.Thoughts
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.engine.onlyWords
import com.kaaldhwani.antar.engine.readBy
import com.kaaldhwani.antar.model.AddOnSlot
import com.kaaldhwani.antar.model.ModelStore
import com.kaaldhwani.antar.model.PickedModel
import com.kaaldhwani.antar.model.StoppedException
import com.kaaldhwani.antar.models.AddedModels
import com.kaaldhwani.antar.models.AnswerStyle
import com.kaaldhwani.antar.models.Candidate
import com.kaaldhwani.antar.models.FitCheck
import com.kaaldhwani.antar.models.ModelOrigin
import com.kaaldhwani.antar.models.ModelProfile
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.Models
import com.kaaldhwani.antar.models.NoFitException
import com.kaaldhwani.antar.models.SetupStage
import com.kaaldhwani.antar.models.ThinkLevel
import com.kaaldhwani.antar.web.Hit
import com.kaaldhwani.antar.web.HubRef
import com.kaaldhwani.antar.web.HuggingFace
import com.kaaldhwani.antar.web.NoSearchException
import com.kaaldhwani.antar.web.RepoLink
import com.kaaldhwani.antar.web.Web
import com.kaaldhwani.antar.web.WebSearch
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The model in use, as far as the screens must know what it can do. */
data class ModelChoice(
    val id: String = "",
    val name: String = "",
    /** What it is called in a sentence. */
    val shortName: String = name,
    /** It can use the internet and GitHub projects. */
    val tools: Boolean = true,
    /** What it has read of a chat is kept as a file. */
    val keepsChats: Boolean = true
)

/** A model in the list to choose from. */
data class ModelEntry(
    val id: String,
    val name: String,
    val about: String = "",
    val licence: String = "",
    /** Its page on the internet, or null for one that came from this phone. */
    val page: String? = null,
    val downloadBytes: Long = 0,
    /** Of [downloadBytes], what is here already. */
    val haveBytes: Long = 0,
    /** What all of it takes on this phone now. */
    val usedBytes: Long = 0,
    /** The memory it needs at the least while it runs. */
    val memoryMb: Int = 0,
    val ready: Boolean = false,
    val added: Boolean = false
)

/** How adding a model goes. */
data class AddState(
    /** What is being done now. */
    val busy: String? = null,
    /** What the search found; null before one. */
    val hits: List<Hit>? = null,
    /** How many more it found that this engine can't run. */
    val others: Int = 0,
    /** Looked into, and ready to be added. */
    val found: ModelEntry? = null,
    val error: String? = null
)

data class SetupState(
    val model: ModelChoice = ModelChoice(),
    val stages: List<SetupStage> = SetupStage.entries,
    /** The files come from this phone, not from the internet. */
    val copying: Boolean = false,
    val stage: SetupStage = SetupStage.DOWNLOAD,
    val running: Boolean = false,
    val ready: Boolean = false,
    val fraction: Float = 0f,
    val detail: String = "",
    val error: String? = null,
    val neededBytes: Long = 0,
    val freeBytes: Long = 0
)

data class EngineState(
    val model: ModelChoice = ModelChoice(),
    val phone: String = "",
    val cacheMb: Int = 0,
    val loaded: Boolean = false,
    val memory: MemorySample = MemorySample(0, 0, 0, false),
    val totalMb: Int = 0,
    val thermalStatus: Int = 0,
    val directReads: Boolean? = null,
    val npu: Boolean = false,
    /** The graphics chip reads prompts in groups. */
    val grouped: Boolean = false,
    val stats: ReplyStats? = null,
    val note: String? = null,
    val storageBytes: Long = 0,
    val slimmableBytes: Long = 0,
    /** What the finer experts take while nobody uses them. */
    val finerBytes: Long = 0,
    val slimmed: Boolean = false,
    /** Android holds the chips back then, which this app feels more than any other. */
    val batterySaver: Boolean = false,
    val chatFiles: ChatFilesState = ChatFilesState(),
    /** Whether the screen's drawing goes before the model's work. */
    val screenFirst: Boolean? = null,
    /** The engine that chats use. */
    val engine: Engine = Engine.E3,
    val batteryPercent: Int? = null
)

/** The files that let a chat go on without being read again. [proven]: null until this phone has checked them. */
data class ChatFilesState(
    val chats: Int = 0,
    val bytes: Long = 0,
    val proven: Boolean? = null,
    val last: KeptFile? = null
)

/** The speed and quality tests: which there are, how the run is going and what it has found. */
data class TuneState(
    val choices: List<TestChoice> = emptyList(),
    val running: Boolean = false,
    val label: String = "",
    val fraction: Float = 0f,
    val secondsLeft: Int = 0,
    val results: List<TestResult> = emptyList(),
    val error: String? = null
)

data class ChatState(
    val chat: Chat = Chat(),
    val draft: String? = null,
    val error: String? = null,
    /** Files that go with the next message. */
    val files: List<ChatFile> = emptyList(),
    /** The tools used so far for the reply being written. */
    val steps: List<ToolStep> = emptyList(),
    /** What the model wants from the internet, waiting for a yes or no. */
    val asking: Asking? = null,
    /** What a tool is doing now. */
    val doing: String? = null,
    /** How far the model is with reading, before it writes. */
    val reading: Reading? = null,
    /** What it has thought so far, before [draft]. */
    val thoughts: Thoughts? = null,
    /** What it wrote before it thought on, before [thoughts]. */
    val parts: List<AnswerPart> = emptyList(),
    /** More thinking comes after what it writes now. */
    val thinksOn: Boolean = false,
    /** The most it may think this time, in tokens; 0: as its level says. */
    val limit: Int = 0
) {
    /** It thinks on, or gets ready to, and [parts] are all there is to read. */
    val resting get() = writing && parts.isNotEmpty() && draft.isNullOrEmpty()

    val writing get() = draft != null
}

/** The ways of answering that the model offers, and what the person chose. */
data class AnswerState(
    /** What the model is called in a sentence. Empty until that is known. */
    val model: String = "",
    val levels: List<ThinkLevel> = emptyList(),
    /** For new chats; a chat that has begun has its own. */
    val level: String? = null,
    val styles: List<AnswerStyle> = emptyList(),
    val style: String? = null,
    val wishes: String = "",
    /** The chat lengths to choose from, in tokens, and the one in use. */
    val contexts: List<Int> = emptyList(),
    val context: Int = 0
)

data class DrawerState(
    val chats: List<ChatSummary> = emptyList(),
    val files: List<SavedFile> = emptyList(),
    val projects: List<Project> = emptyList(),
    val internet: Boolean = false,
    /** Whether the person added a key of their own for web search. */
    val ownSearchKey: Boolean = false,
    /** How getting or saving a project goes, or went. */
    val message: String? = null,
    /** What "Try a search" found. */
    val searchTest: String? = null,
    /** The name of the model in use, if it can use neither the internet nor projects. */
    val without: String? = null
)

/** The app's one long-lived object: setup, the conversation, the engine and its memory. */
class Core(
    private val context: Context,
    /** A test puts one of its own here, with the [log] that it writes to. */
    private val api: EngineApi = NativeEngine,
    private val log: EngineLog = EngineLog()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val phone = Phone(context)
    private val meter = PhoneMeter(context, phone::thermalForecast)
    private val settings = Settings(context)
    private val modelsDir = File(context.filesDir, "models")
    private val addedModels = AddedModels(File(context.filesDir, "added-models"))
    private val hub = HuggingFace()

    /** All models to choose from. */
    @Volatile
    private var profiles = Models.listed + addedModels.all()

    @Volatile
    private var store = storeOf(profiles.find { it.id == settings.modelId } ?: profiles.first())
    private val model get() = store.profile
    private val chats = ChatStore(File(context.filesDir, "chats"), File(context.filesDir, "chat.json"))
    private val library = Library(File(context.filesDir, "library"))
    private val reader = TextReader(context)
    private val projects = Projects(File(context.filesDir, "projects"))
    private val web = Web({ settings.internet })

    /** Sites the person allowed for the rest of a chat. Kept in memory only: a restart asks again. */
    private val allowedSites = mutableMapOf<String, Set<String>>()

    @Volatile
    private var answer: CompletableDeferred<Boolean>? = null

    @Volatile
    private var stopped = false

    /** How long the person was asked for a yes while this reply was made. */
    @Volatile
    private var askedMs = 0L

    /** The person said yes to everything for the question being answered. */
    @Volatile
    private var allowedAll = false
    private val testLog = TestLog(File(context.filesDir, "test-log.txt"))

    /** Which experts the engine used, when a test asked it to write that down. */
    private val traceFile = File(context.filesDir, "expert-trace.bin")

    private val fullBook = FullBook(File(context.filesDir, "full-test"))
    private val full = FullTest(fullBook, FullTestRig(), FullPieces.all(::longText), onEnd = ::fullTestEnded)

    /** The engine hangs in the middle of something, and only a new start of the app helps. */
    @Volatile
    private var engineHangs = false

    /** What the tests found, apart from the rest: a long test writes so much that its own start would drop out. */
    private val testResults = TestLog(File(context.filesDir, "test-results.txt"))
    private val files = Uploads(context, Build.MODEL)

    /** Before anything asks which profile is in use. */
    private val putAside = settings.startWithBuiltIn()

    @Volatile
    private var phoneProfile = chosenPhone()

    @Volatile
    private var modelSettings = files.models(model).find(settings.profile(model))
    private val slot get() = files.slot(model)

    /** What the person can set by hand for the model in use. */
    @Volatile
    private var controls = Controls(model)
    private val states = ChatStates(File(context.filesDir, "chat-memory"))
    private val trust = StateTrust({ settings.stateTrust }, { settings.stateTrust = it })
    private val keeper = ChatKeeper(states, trust, ::stateTag, phone::freeStorage, { model.keepsChats }) { what, rc ->
        testLog.add(what, "result" to rc, "all_files_mb" to (states.bytes() shr 20))
    }

    /** The ten-minute test tries the early rest without changing the phone's profile. */
    @Volatile
    private var easeForTest = false
    private val host = EngineHost(
        api,
        log,
        phone::thermalStatus,
        phone = { if (easeForTest) phoneProfile.copy(easeEarly = true) else phoneNow() },
        keeper = keeper,
        forecast = phone::thermalForecast
    )
    private val standIn = (api as? NativeEngine)?.isStandIn() ?: true

    private val setupFlow = MutableStateFlow(SetupState())
    private val engineFlow = MutableStateFlow(EngineState())
    private val tuneFlow = MutableStateFlow(TuneState())
    private val chatFlow = MutableStateFlow(ChatState())
    private val reportFlow = MutableStateFlow<String?>(null)
    private val drawerFlow = MutableStateFlow(DrawerState())
    private val uploadFlow = MutableStateFlow(UploadState())
    private val answerFlow = MutableStateFlow(AnswerState())
    private val controlsFlow = MutableStateFlow(ControlsState())
    private val modelsFlow = MutableStateFlow(emptyList<ModelEntry>())
    private val addFlow = MutableStateFlow(AddState())
    private val aboutFlow = MutableStateFlow(AboutState())
    val setup: StateFlow<SetupState> = setupFlow.asStateFlow()
    val engine: StateFlow<EngineState> = engineFlow.asStateFlow()
    val tune: StateFlow<TuneState> = tuneFlow.asStateFlow()
    val chat: StateFlow<ChatState> = chatFlow.asStateFlow()

    val drawer: StateFlow<DrawerState> = drawerFlow.asStateFlow()
    val uploads: StateFlow<UploadState> = uploadFlow.asStateFlow()
    val answers: StateFlow<AnswerState> = answerFlow.asStateFlow()
    val controlsState: StateFlow<ControlsState> = controlsFlow.asStateFlow()
    val models: StateFlow<List<ModelEntry>> = modelsFlow.asStateFlow()
    val adding: StateFlow<AddState> = addFlow.asStateFlow()
    val about: StateFlow<AboutState> = aboutFlow.asStateFlow()
    val fullTest: StateFlow<FullState> get() = full.state
    val fullTestMinutes get() = full.minutes
    val canPackFiner get() = !store.slimmed && !store.finerMade

    /** Where the last downloaded report went. */
    val reportResult: StateFlow<String?> = reportFlow.asStateFlow()

    private var job: Job? = null

    /** Reads the chat before the next question; see [getReady]. */
    @Volatile
    private var ahead: Job? = null

    @Volatile
    private var visible = false

    /** The person left the app during a speed test try, which Android then slows down. */
    @Volatile
    private var left = false

    @Volatile
    private var preparing = false

    /** The service is up only so that the model can stay in memory a little after the person left. */
    private var keeping = false

    /** Free memory at the start of the speed test: every try plans with it. */
    private var tuneFreeMb = 0

    @Volatile
    private var idleSince = SystemClock.elapsedRealtime()

    /** The profile the engine was loaded with. Kept while it is loaded: a new cache size means loading again. */
    @Volatile
    private var profile: EngineProfile? = null

    /** A smaller cache cap after memory ran short. It lasts until the app restarts. */
    @Volatile
    private var pressureCapMb = Int.MAX_VALUE

    /** Replies in a row that left memory to spare, and the load for which more was already allowed. */
    private var grownAfter: EngineProfile? = null

    /** The search for a model to add, or the look into one. */
    private var finding: Job? = null

    @Volatile
    private var candidate: Candidate? = null

    val allowMobileData get() = settings.allowMobileData

    /** Engine settings already in the log, so they are written again only when they change. */
    private var loggedSettings: Map<String, String>? = null

    init {
        // Where the NPU looks for the part of the engine that runs on it.
        api.setEnv("ADSP_LIBRARY_PATH", context.applicationInfo.nativeLibraryDir)
        logCrashes()
        testLog.add(
            "app_start",
            listOf("version" to phone.appVersion(), "last_exit" to phone.lastExit()) + meter.sample()
        )
        if (putAside.isNotEmpty()) testLog.add("built_in_profiles_now", "instead_of" to putAside.joinToString())
        if (phone.wasClosedForMemory()) settings.extraCacheMb = 0
        startLogReader()
        scope.launch {
            chatFlow.update { it.copy(chat = chats.latest() ?: Chat()) }
            engineFlow.update { it.copy(note = phone.lastExit()) }
            refreshDrawer()
            refreshSetup()
            tuneFlow.value = TuneState(testRuns().choices)
            full.refresh()
            slot.cleanUp()
            refreshUploads()
        }
        scope.launch { watch() }
    }

    // --- Models ---

    /** Switches to another model. The conversation stays; the new model reads it when it next replies. */
    fun selectModel(id: String) {
        val to = profiles.find { it.id == id } ?: return
        if (id != model.id) begin("Changing the model") { change(to) }
    }

    private suspend fun change(to: ModelProfile) {
        while (preparing) delay(SHOW_EVERY_MS)
        release()
        forgetMemory()
        // What the engine said of the model before says nothing about this one.
        log.forget()
        settings.modelId = to.id
        testLog.add("model", "id" to to.id, "from" to (to.source.page ?: "this phone"))
        store = storeOf(to)
        modelSettings = files.models(model).find(settings.profile(model))
        controls = Controls(model)
        refreshUploads()
        refreshDrawer()
        tuneFlow.value = TuneState(testRuns().choices)
        engineFlow.update { it.copy(model = choice(), stats = null, note = null) }
        setupFlow.update { it.copy(error = null) }
        refreshSetup()
    }

    private fun storeOf(m: ModelProfile) = ModelStore(m, modelsDir) { openPicked(context, it.toUri()) }

    private fun choice() = ModelChoice(model.id, model.name, model.shortName, model.tools, model.keepsChats)

    /** On the emulator the stand-in engine plays the first model without its files. */
    private fun isReady(s: ModelStore) = s.ready || (standIn && s.profile.id == Models.listed.first().id) ||
        (debuggable && File(s.dir, TEST_MODEL).exists())

    private val debuggable get() = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun entry(m: ModelProfile): ModelEntry {
        val s = storeOf(m)
        return ModelEntry(
            m.id,
            m.name,
            m.source.about,
            m.source.licence,
            m.source.page,
            m.downloadBytes,
            s.downloader.bytesPresent(m.files),
            s.usedBytes(),
            m.fixedMb + m.minCacheMb,
            isReady(s),
            m.source.added
        )
    }

    private fun refreshModels() {
        modelsFlow.value = profiles.map(::entry)
    }

    /** [text]: a model's address on Hugging Face, or words to search for. */
    fun findModel(text: String) {
        val ref = HubRef.parse(text)
        if (ref != null) return look { hub.open(ref) }
        if (text.isBlank()) return
        find("Searching Hugging Face") {
            val (hits, others) = hub.search(text.trim(), fitCheck())
            AddState(hits = hits, others = others)
        }
    }

    fun findInFolder(tree: Uri) = look { PickedModel.folder(context, tree) }

    fun findInFiles(uris: List<Uri>) = look { PickedModel.files(context, uris) }

    /** Reads the beginnings of the model's files to see whether the engine can run it. */
    private fun look(open: () -> ModelOrigin) = find("Looking into the model") {
        val before = addFlow.value
        val origin = open()
        Models.listed.find { it.source.page != null && it.source.page == origin.page }?.let {
            throw NoFitException("This is ${it.name}, which is in the list above.")
        }
        val c = Candidate.of(origin, fitCheck()) { step ->
            ensureActive()
            addFlow.update { it.copy(busy = step) }
        }
        ensureActive()
        candidate = c
        testLog.add("model_fits", "is" to c.source.name, "how" to c.fit)
        before.copy(busy = null, found = entry(c.fit.profile(c.source)))
    }

    private fun fitCheck() = FitCheck(
        { name -> context.assets.open("models/$name.txt").use { it.readBytes().decodeToString() } },
        phone.facts().totalMb
    )

    private fun find(what: String, work: suspend CoroutineScope.() -> AddState) {
        finding?.cancel()
        candidate = null
        addFlow.update { it.copy(busy = what, found = null, error = null) }
        finding = scope.launch(Dispatchers.IO) {
            try {
                val found = work()
                // A newer search may have taken its place in the meantime.
                ensureActive()
                addFlow.value = found
            } catch (e: IOException) {
                ensureActive()
                testLog.add("model_not_found", "why" to e.message)
                addFlow.update { it.copy(busy = null, error = e.message ?: "That didn't work.") }
            }
        }
    }

    /** Puts the model that was looked into in the list and switches to it. Its files come with [startSetup]. */
    fun addFound() {
        val c = candidate ?: return
        if (job?.isActive == true) return addFlow.update { it.copy(error = BUSY) }
        begin("Adding the model") {
            try {
                val added = addedModels.add(c.source, c.fit)
                profiles = profiles.filter { it.id != added.id } + added
                candidate = null
                addFlow.value = AddState()
                change(added)
            } catch (e: IOException) {
                addFlow.update { it.copy(error = e.message) }
            }
        }
    }

    /** Deletes a model's files. One that the person added also leaves the list. */
    fun deleteModel(id: String) {
        val m = profiles.find { it.id == id } ?: return
        if (job?.isActive == true) return addFlow.update { it.copy(error = BUSY) }
        begin("Deleting the model") {
            if (id == model.id) release()
            try {
                files.slot(m).remove()
                storeOf(m).delete()
                testLog.add("model_deleted", "id" to id)
                if (m.source.added) {
                    addedModels.remove(id)
                    profiles = profiles.filter { it.id != id }
                }
            } catch (e: IOException) {
                addFlow.update { it.copy(error = e.message) }
            }
            letGoOfPicked()
            if (model.id in profiles.map { it.id }) refreshSetup() else change(profiles.first())
        }
    }

    /** Once nothing is left to copy, Antar needs no right to read the picked files any more. */
    private fun letGoOfPicked() {
        if (profiles.none { it.isPicked && !storeOf(it).downloaded }) PickedModel.letGo(context)
    }

    private val ModelProfile.isPicked get() = source.added && source.page == null

    // --- Setup ---

    fun startSetup() = begin("Setting up the model") {
        try {
            setupFlow.update { it.copy(running = true, error = null) }
            val needed = store.bytesStillNeeded()
            if (needed > phone.freeStorage()) {
                throw IOException("Setting up needs ${gb(needed)} free. This phone has ${gb(phone.freeStorage())}.")
            }
            download()
            makeFiles()
            firstStart()
        } catch (_: StoppedException) {
            // The person paused it.
        } catch (e: IOException) {
            testLog.add("setup_error", "why" to e.message)
            setupFlow.update { it.copy(error = e.message ?: "Something went wrong") }
        } finally {
            refreshSetup()
        }
    }

    fun pause() {
        job?.cancel()
        host.stop()
    }

    fun setAllowMobileData(allow: Boolean) {
        settings.allowMobileData = allow
    }

    private suspend fun CoroutineScope.download() {
        val files = model.files
        val total = model.downloadBytes
        val picked = model.isPicked
        store.writeTexts()
        val meter = SpeedMeter()
        for (f in files) {
            if (store.downloader.isDone(f)) continue
            while (!picked) {
                val blocker = phone.downloadBlocker(settings.allowMobileData) ?: break
                progress(SetupStage.DOWNLOAD, setupFlow.value.fraction, blocker)
                delay(WAIT_MS)
            }
            val others = store.downloader.bytesPresent(files.filter { it !== f })
            var lastShown = 0L
            val start = SystemClock.elapsedRealtime()
            val had = store.downloader.bytesPresent(listOf(f))
            store.downloader.fetch(
                f,
                onBytes = { have ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastShown > SHOW_EVERY_MS) {
                        lastShown = now
                        val done = others + have
                        val left = meter.timeLeft(now, done, total)
                        progress(SetupStage.DOWNLOAD, done.toFloat() / total, "${gb(done)} of ${gb(total)}$left")
                    }
                },
                onChecking = {
                    progress(SetupStage.DOWNLOAD, setupFlow.value.fraction, "Checking ${f.name}")
                },
                keepGoing = { if (picked) isActive else waitForNetwork() }
            )
            val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
            testLog.add("downloaded", "file" to f.name, "mb" to (f.size - had) / 1_000_000, "seconds" to seconds)
        }
        if (picked) letGoOfPicked()
    }

    /** Called between reads when the network isn't usable. Waits here so the partial file and the loop survive. */
    private fun CoroutineScope.waitForNetwork(): Boolean {
        while (isActive) {
            val blocker = phone.downloadBlocker(settings.allowMobileData) ?: return true
            progress(SetupStage.DOWNLOAD, setupFlow.value.fraction, blocker)
            Thread.sleep(WAIT_MS)
        }
        return false
    }

    private fun CoroutineScope.makeFiles() {
        for (file in store.toMake) {
            val build = file.build ?: continue
            val start = SystemClock.elapsedRealtime()
            build(store.dir) { done, total ->
                progress(file.stage, done.toFloat() / total, "$done of $total")
                isActive
            }
            testLog.add("made", "file" to file.name, "seconds" to (SystemClock.elapsedRealtime() - start) / 1000.0)
        }
    }

    private suspend fun CoroutineScope.firstStart() {
        if (store.ready) return
        // What is left to make, the engine makes when it first opens the model. It can't report progress, but its
        // file grows.
        val watcher = launch {
            while (isActive) {
                val file = store.toMake.firstOrNull()
                if (file == null) {
                    progress(SetupStage.CHECK, 0f, "Loading, then answering")
                } else {
                    val have = store.bytesMade(file)
                    val f = (have.toFloat() / file.bytes).coerceIn(0f, 1f)
                    progress(file.stage, f, "${gb(have)} of about ${gb(file.bytes)}")
                }
                delay(SHOW_EVERY_MS * 2)
            }
        }
        try {
            selfCheck()
            store.toMake.firstOrNull()?.let { throw IOException("${it.name} was not made. Is the storage full?") }
            store.checked = true
        } finally {
            watcher.cancel()
        }
    }

    /** A wrong answer means the graphics driver computes wrongly, and every later answer would be nonsense. */
    private suspend fun selfCheck() {
        val question = ChatMessage(true, "What is 17 + 25? Answer with the number only.")
        when (val o = ask("self_check", currentProfile(), listOf(question))) {
            is Outcome.Done -> {
                val said = o.text.trim().take(60)
                val right = "42" in o.text
                // Of a model that isn't on Antar's own list it is enough that it answers: it may just be bad at sums.
                val unknown = model.source.added
                if (!right && (!unknown || said.none { it.isLetterOrDigit() })) {
                    throw IOException(
                        "The test question came back wrong (\"$said\"). " +
                            "The phone's graphics driver may not suit this model."
                    )
                }
                if (unknown) note("Asked what 17 + 25 is, it said \"$said\"." + if (right) "" else " Right is 42.")
            }

            is Outcome.Failed -> throw IOException(o.reason)

            Outcome.TooLong -> throw IOException("The model refused the test question")
        }
    }

    private fun progress(stage: SetupStage, fraction: Float, detail: String) {
        setupFlow.update { it.copy(stage = stage, fraction = fraction, detail = detail) }
        WorkService.update(context, "${stage.label}: $detail")
    }

    private fun refreshSetup() {
        refreshAnswers()
        val ready = isReady(store)
        val downloaded = store.downloaded
        val done = store.downloader.bytesPresent(model.files)
        setupFlow.update {
            it.copy(
                model = choice(),
                copying = model.isPicked,
                stages = model.stages,
                running = false,
                ready = ready,
                stage = store.nextStage,
                fraction = if (downloaded) 0f else done.toFloat() / model.downloadBytes,
                detail = if (done > 0 && !downloaded) "${gb(done)} of ${gb(model.downloadBytes)}" else "",
                neededBytes = store.bytesStillNeeded(),
                freeBytes = phone.freeStorage()
            )
        }
        refreshStorage()
    }

    private fun refreshStorage() {
        val slimmable = try {
            if (store.ready) store.slimmableBytes() else 0
        } catch (e: IOException) {
            Log.w(TAG, "cannot plan", e)
            0
        }
        engineFlow.update {
            it.copy(
                storageBytes = store.usedBytes(),
                slimmableBytes = slimmable,
                slimmed = store.slimmed,
                finerBytes = if (values().changes["TF_VK_EXP_BITS"] == "3") 0 else store.finerBytes
            )
        }
        refreshModels()
    }

    /** Gives back the storage of the finer experts. */
    fun deleteFiner() = begin("Freeing storage") {
        if (values().changes["TF_VK_EXP_BITS"] != "3") {
            release()
            store.deleteFiner()
            testLog.add("finer_deleted", "free_storage" to gb(phone.freeStorage()))
        }
        refreshStorage()
        refreshControls()
    }

    /** Empties the parts of the model the fast engine never reads, then asks the test question again. */
    fun slim() = begin("Freeing storage") {
        try {
            release()
            store.slim { done, total -> note("Freeing storage: file ${done + 1} of $total") }
            profile = null
            selfCheck()
            testLog.add("slimmed", "free_storage" to gb(phone.freeStorage()))
            note("Done. The test question still comes back right.")
        } catch (e: IOException) {
            testLog.add("slim_error", "why" to e.message)
            note(e.message)
        } finally {
            refreshStorage()
        }
    }

    // --- Chat ---

    fun send(text: String) {
        val clean = text.trim()
        val with = chatFlow.value.files
        if ((clean.isEmpty() && with.isEmpty()) || chatFlow.value.writing || job?.isActive == true) return
        begin("Writing a reply") {
            val asked = chatFlow.value.chat.let {
                val level = if (it.messages.isEmpty()) settings.thinking else it.thinking
                // Left to Antar, the question that begins a chat says how long to think in it.
                val picked = if (level == Kinds.AUTO) {
                    val kind = Kinds.of(clean, with.isNotEmpty())
                    testLog.add("thinking_by_question", "kind" to kind)
                    Kinds.level(kind, model.thinking)
                } else {
                    level
                }
                val worked = Sums.forQuestion(clean, with, dayTold = settings.internet && model.tools)
                if (worked.isNotEmpty()) testLog.add("worked_by_code", "facts" to worked.size)
                val question = ChatMessage(true, clean, with, worked = worked)
                chats.save(it.copy(messages = it.messages + question, thinking = picked))
            }
            chatFlow.value = ChatState(asked, draft = "")
            refreshDrawer()
            reply(asked)
        }
    }

    /** Writes the reply. With tools it may take a few rounds: the model asks for one, gets the answer and goes on. */
    private suspend fun reply(asked: Chat) {
        var chat = asked
        var steps = emptyList<ToolStep>()
        var parts = emptyList<AnswerPart>()
        // How much of the chat's room the reply had used after its last part; 0: it has to be guessed.
        var used = 0
        // How often the reply made room for itself, and whether the person wants no more thinking.
        var made = 0
        var hurry = false
        var firstWords = 0.0
        stopped = false
        allowedAll = false
        // The model asked for one more look after its last: it was told to answer.
        var late = false
        val tools = toolbox(chat.id, chat)
        val begun = SystemClock.elapsedRealtime()
        var times = ReplyTimes()
        askedMs = 0
        while (true) {
            val p = currentProfile()
            // A project fetched on the way brings its own tools. The model is told after the call that fetched it.
            val now = told(chat)
            if (steps.isEmpty() || chat.told == null || chat.toldFrom != chat.contextStart) {
                chat = chat.briefed(now)
                steps = steps.map { if (it.shown.isEmpty()) it else it.copy(after = null) }
            } else {
                val (said, knows) = Briefing.change(chat.told, now)
                chat = chat.copy(told = knows)
                if (said != null) steps = steps.dropLast(1) + steps.last().let { it.copy(after = it.with(said)) }
            }
            val hasTools = chat.told?.hasTools == true
            val level = model.level(chat.thinking)
            val context = context()
            val room = (roomToAsk(level, p) / chat.density).toInt()
            val soFar = chat.visibleToModel + ChatMessage(false, "", steps = steps, parts = parts)
            // Between two parts nothing may change, or the model would read all of it again.
            val seen = if (parts.isEmpty()) Room.fit(soFar, room) else soFar
            if ((level != null || keepsRoom(p)) && steps.isEmpty() && parts.isEmpty() && Room.size(seen) > room) {
                // Better one long reading now than a little more left out, and all read again, before every answer.
                shorter(chat, if (level != null) "room to think" else "room to answer")?.let { chat = it }
                if (chat.toldFrom != chat.contextStart) continue
            }
            steps = seen.last().steps
            chat = chat.copy(messages = chat.messages.take(chat.contextStart) + seen.dropLast(1))
            val meter = ThoughtMeter()
            val read = if (model.tools) seen else seen.onlyWords()
            val usual = model.ways(p, level, values().drawing(level != null))
            val chosen = values()
            val able = keepsRoom(p)
            val untilDone = able && chosen.untilDone
            // Without some room at the end, nothing could be noted once the chat is full.
            val roomy = GoOn.canMakeRoom(chat, context)
            val spare = able && (untilDone || chosen.compact)
            val end = if (spare) context - GoOn.RESERVE else context
            val way = if (level == null || hasTools || hurry || !able) ThinkOn.Way.OFF else chosen.thinkOn
            fun round(number: Int, left: Int): ThinkOn.Round? {
                val most = Room.most(level!!, context)
                if (untilDone) return GoOn.round(number, most, left, way)
                return ThinkOn.round(number, most, left, way, parts.sumOf { it.thoughts?.tokens ?: 0 })
            }
            val guessed = (Room.size(seen) * chat.density).toInt()
            val taken = if (used > 0) used + ThinkOn.TELLING else guessed
            val left = GoOn.left(end, taken)
            val round = if (way == ThinkOn.Way.OFF) {
                null
            } else if (untilDone) {
                round(parts.size, left)
            } else if (parts.isEmpty()) {
                round(0, Room.tokens(end) - guessed)
            } else {
                round(parts.size, ThinkOn.left(end, used))
            }
            val reply = p.env["TF_VK_CHAT_MAX_TOKENS"]?.toIntOrNull() ?: MOST_REPLY
            val env = usual.env + round?.env(reply, context).orEmpty()
            val usually = env["TF_VK_CHAT_MAX_TOKENS"]?.toIntOrNull() ?: left
            val most = when {
                untilDone -> left
                spare -> minOf(left, usually)
                else -> usually
            }
            // Whatever is thought, a third stays for the answer.
            val think = (if (hurry) NO_THOUGHT else env["TF_VK_THINK_BUDGET"]?.toIntOrNull() ?: 0)
                .coerceAtMost(most * 2 / 3)
            val limits = buildMap {
                put("TF_VK_CHAT_MAX_TOKENS", "$most")
                if (level != null) put("TF_VK_THINK_BUDGET", "$think")
            }
            val ways = if (able) usual.copy(env = env + limits) else usual
            chatFlow.update { it.copy(thinksOn = false, limit = round?.budget ?: 0, doing = null) }
            val verse = Loops.mayRepeat(read.filter { it.fromUser }.map { it.text })
            val repeats = RepeatGuard(host::answerNow, host::stop, patient = verse)
            val done = ask("chat", ways, read, chat.id) { reply ->
                val (thoughts, t) = meter.read(reply)
                val kept = repeats.keep(thoughts?.text, t)
                val draft = if (hasTools) ToolCall.visible(kept) else kept
                if (firstWords == 0.0 &&
                    draft.isNotBlank()
                ) {
                    firstWords = (SystemClock.elapsedRealtime() - begun) / 1000.0
                }
                // Only a thought that was cut short goes on later. Until then the text comes as it is written.
                val thinksOn = round?.last == false && draft.isNotEmpty() && GoOn.thinksOnAfter(thoughts?.text)
                chatFlow.update { it.copy(draft = draft, thoughts = thoughts, reading = null, thinksOn = thinksOn) }
            }
            var thoughts: Thoughts? = null
            var cutShort: ReplyEnd? = null
            val o = if (done is Outcome.Done) {
                val (thought, answer) = meter.finish(done.text, done.stats)
                thoughts = if (repeats.thinking) thought?.copy(ended = Thoughts.Ended.REPEATED) else thought
                val limit = ways.env["TF_VK_CHAT_MAX_TOKENS"]?.toIntOrNull() ?: Int.MAX_VALUE
                cutShort = when {
                    repeats.cutAt != null -> ReplyEnd.REPEATED
                    !stopped && done.stats?.cutOff(limit, context) == true -> ReplyEnd.LIMIT
                    else -> null
                }
                if (repeats.thinking || repeats.cutAt != null) {
                    testLog.add("repeated", "thinking" to repeats.thinking, "answer_cut_at" to repeats.cutAt)
                }
                // What the engine read last is not what the chat says now, so its file must not be written from it.
                if (repeats.cutAt != null) host.forgetReply()
                done.copy(text = repeats.cutAt?.let { answer.take(it).trimEnd() } ?: answer)
            } else {
                done
            }
            when (o) {
                is Outcome.Done -> {
                    o.stats?.let { s ->
                        times = times.with(s).copy(firstWords = firstWords)
                        Room.density(Room.size(read), s.promptTokens + s.reusedTokens)?.let {
                            chat = chat.copy(density = it)
                        }
                    }
                    // One that went round in circles would do so again.
                    if (thoughts?.ended in listOf(Thoughts.Ended.ASKED, Thoughts.Ended.REPEATED)) hurry = true
                    val thinksOn = round?.last == false && thoughts?.ended == Thoughts.Ended.BUDGET
                    val full = untilDone && !hasTools && steps.isEmpty() && cutShort == ReplyEnd.LIMIT
                    val thinksMore = level != null && !hurry
                    if (o.stats != null && !stopped && repeats.cutAt == null && o.text.isNotBlank() &&
                        (thinksOn || full)
                    ) {
                        used = o.stats.run { promptTokens + reusedTokens + tokens }
                        // Worked out while the model has nothing to do but wait for its next order.
                        val after = ThinkOn.after(o.text)
                        testLog.add(
                            "part_of_answer",
                            "number" to parts.size + 1,
                            "used" to used,
                            "tokens" to o.stats.tokens,
                            "first_words_s" to firstWords,
                            "sums_wrong" to (after != ThinkOn.AFTER),
                            "cut" to full
                        )
                        // Only where another round has room. Without "until it is done" the first made sure of that.
                        val room = if (untilDone) GoOn.left(end, used + ThinkOn.TELLING) else ThinkOn.left(end, used)
                        // Cut short with room to spare: the guess of what the chat takes was on the high side.
                        if (if (full) GoOn.hasRoom(room) else round(parts.size + 1, room) != null) {
                            val told = if (full) GoOn.order(thinksMore, noted = false) else after
                            parts = parts + AnswerPart(o.text, thoughts, told, cut = full)
                            chatFlow.update { it.copy(draft = "", parts = parts, thoughts = null) }
                            engineFlow.update { it.copy(stats = o.stats, note = null) }
                            keepSoFar(chat, parts)
                            continue
                        }
                        if (untilDone) {
                            // As it was written, or the model would read the whole chat again for its notes.
                            val all = parts + AnswerPart(o.text, thoughts, GoOn.REQUEST, cut = full)
                            keepSoFar(chat, all.dropLast(1) + all.last().copy(after = GoOn.order(false, noted = false)))
                            engineFlow.update { it.copy(stats = o.stats, note = null) }
                            val able = roomy && made < GoOn.MOST
                            val new = if (able) makeRoom(chat, all, p, level, thinksMore, made + 1) else null
                            if (new != null && !stopped) {
                                chat = new.chat
                                parts = new.parts
                                used = 0
                                made++
                                keepSoFar(chat, parts)
                                chatFlow.update { it.copy(chat = new.chat, parts = new.parts) }
                                guardMemory(p, finished = false)
                                continue
                            }
                            // It isn't finished, so the person can still ask for the rest.
                            if (!stopped) cutShort = ReplyEnd.LIMIT
                        }
                    }
                    val call = if (!hasTools || stopped || repeats.cutAt != null) null else ToolCall.find(o.text)
                    val garbled = hasTools && !stopped && call == null && ToolCall.visible(o.text) != o.text
                    if (garbled) testLog.add("call_not_understood", "shape" to ToolCall.shape(o.text))
                    val box = tools(projects.find(chat.project))
                    val ended = steps.size >= Toolbox.MAX_STEPS || box.stuck
                    if (call != null && ended && !late && ToolCall.visible(o.text).isBlank()) {
                        testLog.add("told_to_answer", "steps" to steps.size)
                        late = true
                        steps = steps + ToolStep(o.text, "", NO_MORE, after = ANSWER_NOW, thoughts = thoughts)
                        chatFlow.update { it.copy(draft = "", steps = steps, thoughts = null) }
                        continue
                    }
                    if (call != null && !ended) {
                        val from = SystemClock.elapsedRealtime()
                        val asked = askedMs
                        val step = use(box, call, o.text, last = steps.size == Toolbox.MAX_STEPS - 1)
                        val waited = (askedMs - asked) / 1000.0
                        val took = (SystemClock.elapsedRealtime() - from) / 1000.0
                        times =
                            times.copy(searching = times.searching + took - waited, waiting = times.waiting + waited)
                        if (step != null && !stopped) {
                            steps = steps + step.copy(thoughts = thoughts)
                            chatFlow.value.chat.project?.let { chat = chat.copy(project = it) }
                            chatFlow.update {
                                it.copy(draft = "", steps = steps, doing = null, asking = null, thoughts = null)
                            }
                            engineFlow.update { it.copy(stats = o.stats, note = null) }
                            guardMemory(p, finished = false)
                            continue
                        }
                    }
                    val text = when {
                        !hasTools -> o.text

                        garbled -> ToolCall.visible(o.text).ifBlank { GARBLED }

                        call != null && !stopped -> ToolCall.visible(o.text).ifBlank {
                            box.problem?.let { "I couldn't look this up. $it" } ?: OUT_OF_STEPS
                        }

                        else -> ToolCall.visible(o.text)
                    }
                    if (text.isNotEmpty() || steps.isNotEmpty() || thoughts != null || parts.isNotEmpty()) {
                        val trail = tools(projects.find(chat.project)).trail
                        val evidence = if (trail.used && text.isNotEmpty()) Evidence.of(trail, text) else null
                        evidence?.let { logEvidence(it, text) }
                        chat =
                            chat.copy(
                                messages =
                                    chat.messages + ChatMessage(
                                        false,
                                        text,
                                        steps = steps,
                                        evidence = evidence,
                                        thoughts = thoughts,
                                        ended = cutShort.takeIf { text.isNotEmpty() },
                                        parts = parts
                                    )
                            )
                    }
                    chat = chats.save(chat)
                    times = times.copy(total = (SystemClock.elapsedRealtime() - begun) / 1000.0)
                    testLog.add(
                        "reply_times",
                        "seconds" to times,
                        "other" to times.other,
                        "parts" to parts.size + 1,
                        "corrections" to parts.isNotEmpty().let { if (it) ThinkOn.corrections(text) else null }
                    )
                    // Files picked while the reply was being written wait for the next message.
                    chatFlow.update { ChatState(chat, files = it.files) }
                    refreshDrawer()
                    engineFlow.update { it.copy(stats = o.stats?.copy(times = times), note = null) }
                    guardMemory(p, leastFreeMb = o.stats?.leastFreeMb)
                    checkLater()
                    getReady(misread = repeats.cutAt != null)
                }

                Outcome.TooLong -> {
                    // The guess was not on the high side after all.
                    chat = shorter(chat.copy(density = 1.0), "too long") ?: run {
                        // What an answer had by then is worth keeping.
                        if (parts.isNotEmpty()) {
                            val left = ChatMessage(false, "", steps = steps, parts = parts, ended = ReplyEnd.LIMIT)
                            chat = chats.save(chat.copy(messages = chat.messages + left))
                        }
                        chatFlow.value = ChatState(chat, error = "That message is too long for the model.")
                        return
                    }
                    continue
                }

                is Outcome.Failed -> {
                    profile = null
                    // What it had written by then is worth keeping, as when the phone got too hot.
                    val text = chatFlow.value.draft.orEmpty()
                    if (steps.isNotEmpty() || parts.isNotEmpty() || text.isNotBlank()) {
                        val ended = ReplyEnd.LIMIT.takeIf { parts.isNotEmpty() || text.isNotBlank() }
                        val thought = chatFlow.value.thoughts.takeIf { text.isNotBlank() }
                        val left = ChatMessage(
                            false,
                            text,
                            steps = steps,
                            thoughts = thought,
                            parts = parts,
                            ended = ended
                        )
                        chat = chats.save(chat.copy(messages = chat.messages + left))
                    }
                    chatFlow.value = ChatState(chat, error = o.reason)
                }
            }
            return
        }
    }

    /** If the app is closed in the middle of a long answer, what there is of it can be read, and gone on with. */
    private fun keepSoFar(chat: Chat, parts: List<AnswerPart>) {
        chats.save(chat.copy(messages = chat.messages + ChatMessage(false, "", parts = parts, ended = ReplyEnd.LIMIT)))
    }

    /**
     * The chat is full in the middle of an answer: has the model note how far it has come, and leaves only what it
     * needs to go on. [parts] end with the request for the notes. Null: it can't go on, or shouldn't.
     */
    private suspend fun makeRoom(
        chat: Chat,
        parts: List<AnswerPart>,
        p: EngineProfile,
        level: ThinkLevel?,
        thinksMore: Boolean,
        time: Int
    ): GoOn.Roomier? {
        if (meter.batterySaver()) return null
        val from = SystemClock.elapsedRealtime()
        chatFlow.update { it.copy(draft = "", parts = parts, thoughts = null, thinksOn = false, doing = NOTES_WORK) }
        val usual = model.ways(p, level, values().drawing(level != null))
        val ways = usual.copy(env = usual.env + GoOn.env(level != null))
        val read = chat.visibleToModel + ChatMessage(false, "", parts = parts)
        val o = host.generate(store.dir.path, ways, read, chat.id, aside = true) {}
        if (o is Outcome.Failed || stopped) return null
        val s = (o as? Outcome.Done)?.stats
        val cut = s?.cutOff(GoOn.limit(level != null), context()) == true
        val own = (o as? Outcome.Done)?.text?.let { GoOn.notes(it, chat, parts, cut) }
        val notes = own ?: GoOn.withoutNotes(chat, parts)
        val new = GoOn.makeRoom(chat, parts, notes, thinksMore, context())
        testLog.add(
            "made_room",
            "time" to time,
            "worked" to (new != null),
            "own_notes" to (own != null),
            "read" to s?.promptTokens,
            "tokens" to s?.tokens,
            "letters" to notes.length,
            "ms" to SystemClock.elapsedRealtime() - from
        )
        return new
    }

    /** The typing animation came to its end [seconds] after the model did, and [stood] still so long at most. */
    fun shown(seconds: Double, stood: Double) {
        engineFlow.update { e ->
            val times = e.stats?.times ?: return@update e
            e.copy(stats = e.stats.copy(times = times.copy(showing = seconds, stood = stood)))
        }
        testLog.add("shown", "after_s" to seconds, "stood_s" to stood)
    }

    private fun told(chat: Chat): Told {
        val internet = settings.internet && model.tools
        return Told(
            internet,
            projects.find(chat.project)?.name.takeIf { model.tools },
            if (internet) LocalDate.now().format(DAY) else "",
            wishes = settings.wishes,
            level = model.level(chat.thinking)?.id,
            model = model.id
        )
    }

    /** Ends the thinking, not the reply. */
    fun answerNow() {
        testLog.add("answer_now")
        host.answerNow()
    }

    /** How long the model thinks, in this chat and in new ones. */
    fun setThinking(id: String?) {
        if (chatFlow.value.writing) return
        settings.thinking = id
        testLog.add("thinking", "level" to (id ?: "off"))
        // Antar picks only where a chat begins: one that has begun keeps its level.
        chatFlow.update {
            val keep = it.writing || (id == Kinds.AUTO && it.chat.messages.isNotEmpty())
            if (keep) it else it.copy(chat = it.chat.copy(thinking = id))
        }
        refreshAnswers()
    }

    fun setStyle(id: String) {
        settings.style = id
        testLog.add("answer_style", "is" to id)
        refreshAnswers()
    }

    fun setWishes(text: String) {
        settings.wishes = text.trim().take(MAX_WISHES)
        testLog.add("wishes", "letters" to settings.wishes.length)
        refreshAnswers()
    }

    private fun refreshAnswers() {
        val context = context()
        answerFlow.value = AnswerState(
            model.shortName,
            // As much as a level can really use, so that the time shown for it is true.
            model.thinking.map { it.copy(tokens = Room.most(it, context)) },
            settings.thinking.takeIf { it == Kinds.AUTO && model.thinking.isNotEmpty() }
                ?: model.level(settings.thinking)?.id,
            model.styles,
            model.style(settings.style)?.id,
            settings.wishes,
            model.contexts,
            context
        )
        refreshControls()
    }

    // --- Controls ---

    /** What the profiles say, without the person's own choices. */
    private fun profileValues() = ControlValues(
        tuning = modelSettings?.tuning ?: model.tuningOn(Build.MODEL),
        phone = phoneProfile,
        // The full test was about this one model.
        engine = settings.engine?.takeIf { model.keepsChats } ?: Engine.E3,
        changes = modelSettings?.engine.orEmpty(),
        drawing = model.styles.firstOrNull()?.settings.orEmpty()
    )

    private fun own() = settings.own(model) + buildMap {
        settings.thinking?.let { put(Controls.THINKING, it) }
        settings.style?.let { put(Controls.STYLE, it) }
        if (settings.context > 0) put(Controls.CONTEXT, "${settings.context}")
        if (settings.internet) put(Controls.INTERNET, Controls.ON)
        if (settings.allowMobileData) put(Controls.MOBILE_DATA, Controls.ON)
    }

    private fun means() = Means(
        store.slimmed,
        Profiles.hasNpu(phone.facts()),
        finer = store.finerMade,
        room = model.finer?.let { it.bytes + ModelStore.SPARE_BYTES < phone.freeStorage() + store.finerBytes } == true
    )

    /** What holds in chats: the profiles, with the person's own choices on top. */
    private fun values() = controls.apply(profileValues(), own(), means())

    /** The same for the phone alone. A test runs on the profile as it is, so that two runs are alike. */
    private fun phoneNow() = if (tuneFlow.value.running || full.state.value.running) phoneProfile else values().phone

    /** The person's choice for a control; null goes back to what the profile says. */
    fun setControl(id: String, option: String?) {
        if (job?.isActive == true) return refreshControls(BUSY)
        val control = controls.all.find { it.id == id } ?: return
        val before = values().loading
        when (id) {
            Controls.THINKING -> setThinking(option?.ifEmpty { null })
            Controls.STYLE -> settings.style = option
            Controls.CONTEXT -> settings.context = option?.toIntOrNull() ?: 0
            Controls.INTERNET -> setInternet(option == Controls.ON)
            Controls.MOBILE_DATA -> settings.allowMobileData = option == Controls.ON
            else -> settings.setOwn(model.takeIf { control.isOfModel }, id, option)
        }
        testLog.add("control", "id" to id, "is" to (option?.ifEmpty { "off" } ?: "as the profile says"))
        if (values().loading != before) {
            forgetMemory()
            scope.launch { release() }
        }
        // Whether the finer experts lie there for nothing now.
        if (id == Controls.EXPERTS) scope.launch(Dispatchers.IO) { refreshStorage() }
        refreshAnswers()
    }

    private val graphics by lazy { NativeEngine.graphics()?.lines().orEmpty() }

    /** Fills the About page. Asking the graphics driver for its name takes a moment, so not before it is wanted. */
    fun readAbout() {
        scope.launch(Dispatchers.IO) {
            aboutFlow.value = About.of(phone.appFacts(), values().engine, phone.system(graphics), running())
        }
    }

    private fun running() = listOf(
        "Model" to model.name,
        "Model's files" to (model.source.page ?: "From this phone"),
        "${model.shortName} profile" to (modelSettings?.name ?: PhoneProfile.BUILT_IN),
        "Phone profile" to phoneProfile.name,
        "Model upgrade" to (slot.info()?.let { "${it.name}, ${if (it.on) "on" else "off"}" } ?: "None")
    )

    /** Takes back everything the person has set by hand. */
    fun resetControls() = own().keys.forEach { setControl(it, null) }

    private fun refreshControls(message: String? = null) {
        controlsFlow.value = ControlsState(
            controls.rows(profileValues(), own(), means(), ::whoSet),
            listOf(
                "${model.shortName} profile" to (modelSettings?.name ?: PhoneProfile.BUILT_IN),
                "Phone profile" to phoneProfile.name
            ),
            values().numbers,
            message
        )
    }

    private fun whoSet(c: Control) = when (c.owner) {
        Owner.MODEL -> "${model.shortName} profile"
        Owner.PHONE -> "Phone profile"
        Owner.APP -> if (c.isOfModel && settings.engine != null) "Full test" else "Antar"
    }

    /** What the person has set by hand, for the report. */
    private fun setByHand() = controls.rows(profileValues(), own(), means(), ::whoSet).filter { it.yours }
        .joinToString("; ") { "${it.title}: ${it.value} (${it.instead})" }.ifEmpty { "nothing" }

    /** How long a chat may get, for a model that offers a choice. The engine loads again for it. */
    fun setContext(tokens: Int) {
        if (job?.isActive == true || tokens == context() || tokens !in model.contexts) return
        settings.context = tokens
        testLog.add("chat_length", "tokens" to tokens)
        refreshAnswers()
        scope.launch { release() }
    }

    fun stopReply() {
        stopped = true
        answer?.complete(false)
        host.stop()
    }

    /** One use of a tool. Null when the person stopped it. */
    private suspend fun use(tools: Toolbox, call: ToolCall, text: String, last: Boolean): ToolStep? {
        chatFlow.update { it.copy(doing = "Working with ${call.name.replace('_', ' ')}") }
        val start = SystemClock.elapsedRealtime()
        val step = try {
            tools.run(call, text)
        } catch (_: StoppedException) {
            return null
        }
        testLog.add(
            "tool",
            "name" to call.name,
            "seconds" to (SystemClock.elapsedRealtime() - start) / 1000.0,
            "letters" to step.result.length,
            "worked" to step.worked,
            "args" to call.args.keys.joinToString("+").take(60),
            // Why the model sometimes reads the whole chat again after a call: did it write anything around it?
            "around" to "${text.length - text.trimStart().length}+${step.said.length}+" +
                (text.length - text.trimEnd().length)
        )
        if (!step.worked || call.args.isEmpty() || "" in call.args) {
            // How the call was written, without its words: enough to teach Antar a way of writing it doesn't know.
            testLog.add("call_shape", "shape" to ToolCall.shape(text))
        }
        return if (last || tools.stuck) {
            step.copy(
                result =
                    step.result + "\n(That was the last tool use for this question. Answer now.)"
            )
        } else {
            step
        }
    }

    /** Numbers only, to see over time whether the model's own ratings mean anything. */
    private fun logEvidence(e: Evidence, text: String) {
        val r = Rating.split(text).second
        testLog.add(
            "web_reply",
            "own_confidence" to (r?.sure ?: "none"),
            "own_sources" to (r?.sources ?: "none"),
            "sites" to e.sites.size,
            "links" to "${e.realLinks}/${e.links}",
            "facts" to "${e.foundFacts}/${e.facts}"
        )
    }

    private fun logSearch(g: WebSearch.Go) = testLog.add(
        "web_search",
        "service" to g.service.title,
        "seconds" to "%.1f".format(Locale.ENGLISH, g.seconds),
        "result" to g.what
    )

    /** Tries the search services with a harmless word, so a problem shows at once, without the model. */
    fun trySearch() {
        if (!settings.internet || drawerFlow.value.searchTest == TRYING) return
        drawerFlow.update { it.copy(searchTest = TRYING) }
        scope.launch(Dispatchers.IO) {
            val said = mutableListOf<String>()
            val works = try {
                WebSearch.search(web, "sitar", settings.searchKey, { true }) {
                    logSearch(it)
                    said += if (it.what == "ok") {
                        "${it.service.title} answered in ${"%.1f".format(Locale.ENGLISH, it.seconds)} seconds."
                    } else if (it.what == "limit") {
                        "${it.service.title} is busy."
                    } else {
                        "${it.service.title} did not answer (${it.what})."
                    }
                }
                "Web search works."
            } catch (e: NoSearchException) {
                if (e.offline) "The phone has no internet connection." else "Only Wikipedia can be searched right now."
            } catch (e: IOException) {
                e.message ?: "Web search did not work."
            }
            drawerFlow.update { it.copy(searchTest = (listOf(works) + said).joinToString("\n")) }
        }
    }

    private fun toolbox(id: String, chat: Chat): (Project?) -> Toolbox {
        val said = chat.messages.filter { it.fromUser }.map { it.text }
        // One box for the whole question, so that its limits count across a project that arrives half-way.
        var box: Toolbox? = null
        var of: Project? = null
        return { p ->
            val b = box?.takeIf { of?.id == p?.id } ?: Toolbox(
                web = web,
                project = p?.let(projects::code),
                said = said,
                allow = { mayGo(id, it) },
                getRepo = { link ->
                    val got = projects.find(link) ?: fetch(link) { m -> chatFlow.update { it.copy(doing = m) } }
                    chatFlow.update { it.copy(chat = it.chat.copy(project = got.id)) }
                    refreshDrawer()
                    "${got.name} is open now, with ${textFiles(got.files)}. Its top folder:\n" +
                        projects.code(got).list(null)
                },
                keepGoing = { !stopped },
                searchKey = settings.searchKey,
                onSearch = ::logSearch,
                before = box
            )
            box = b
            of = p
            b
        }
    }

    /** Asks the person, unless they allowed this site for this chat. No answer in five minutes means no. */
    private suspend fun mayGo(chat: String, what: Asking): Boolean {
        if (!settings.internet) throw IOException("Internet is switched off in Antar.")
        val allowed = (allowedAll && what.known) || what.site in allowedSites[chat].orEmpty()
        if (allowed && !what.always) return true
        val a = CompletableDeferred<Boolean>()
        answer = a
        chatFlow.update { it.copy(asking = what) }
        WorkService.update(context, "Qwen asks to go online")
        val from = SystemClock.elapsedRealtime()
        val yes = withTimeoutOrNull(ANSWER_MS) { a.await() } ?: false
        askedMs += SystemClock.elapsedRealtime() - from
        answer = null
        chatFlow.update { it.copy(asking = null) }
        testLog.add("asked_to_go_online", "allowed" to yes)
        return yes
    }

    /** The person's answer to [ChatState.asking]. */
    fun answerAsking(allow: Allow) {
        val s = chatFlow.value
        val site = s.asking?.site ?: return
        when (allow) {
            Allow.SITE -> allowedSites[s.chat.id] = allowedSites[s.chat.id].orEmpty() + site
            Allow.QUESTION -> allowedAll = true
            Allow.ONCE, Allow.NO -> Unit
        }
        answer?.complete(allow != Allow.NO)
    }

    fun setSearchKey(key: String?) {
        settings.searchKey = key?.trim()?.ifEmpty { null }
        drawerFlow.update { it.copy(ownSearchKey = settings.searchKey != null) }
    }

    fun setInternet(on: Boolean) {
        settings.internet = on
        if (!on) {
            allowedSites.clear()
            allowedAll = false
            answer?.complete(false)
        }
        testLog.add("internet_switch", "on" to on)
        drawerFlow.update { it.copy(internet = on, message = null) }
        refreshControls()
    }

    // --- GitHub projects ---

    private fun fetch(link: RepoLink, onMessage: (String) -> Unit): Project {
        val zip = File.createTempFile("repo", ".zip", context.cacheDir)
        try {
            onMessage("Downloading ${link.name}")
            var last = 0L
            web.download(link.zip, zip, MAX_REPO_BYTES, { !stopped }) {
                if (it - last > 500_000) onMessage("Downloading ${link.name}: %.1f MB".format(it / 1e6))
                if (it - last > 500_000) last = it
            }
            onMessage("Unpacking ${link.name}")
            return projects.add(link, zip) { !stopped }
        } finally {
            zip.delete()
        }
    }

    /** The person asked for this one themselves, so there is nothing more to allow. */
    fun addProject(text: String) = project {
        if (!settings.internet) throw IOException("Turn on Internet first.")
        stopped = false
        val link = RepoLink.parse(text)
        val p = fetch(link) { m -> drawerFlow.update { it.copy(message = m) } }
        testLog.add("project_added", "files" to p.files, "bytes" to p.bytes)
        chatFlow.update { if (it.writing) it else it.copy(chat = it.chat.copy(project = p.id)) }
        "${p.name} is here, with ${textFiles(p.files)}. It is open in this chat."
    }

    fun openProject(id: String) = chatFlow.update { if (it.writing) it else it.copy(chat = it.chat.copy(project = id)) }

    fun closeProject() = chatFlow.update { if (it.writing) it else it.copy(chat = it.chat.copy(project = null)) }

    fun deleteProject(id: String) = project {
        projects.delete(id)
        chatFlow.update { if (it.chat.project == id) it.copy(chat = it.chat.copy(project = null)) else it }
        null
    }

    fun exportProject(id: String, to: Uri) = project {
        val out =
            context.contentResolver.openOutputStream(to, "wt") ?: throw IOException("That place can't be written to.")
        out.use { projects.export(id, it) }
        "The project is saved as a zip file."
    }

    private fun project(work: () -> String?) = begin("GitHub project") {
        val message = try {
            work()
        } catch (_: StoppedException) {
            "Stopped."
        } catch (e: IOException) {
            e.message
        }
        refreshDrawer()
        drawerFlow.update { it.copy(message = message) }
    }

    /** Makes, refuses or takes back a change the model offered. */
    fun decide(message: Int, step: Int, to: Change.State) = store {
        val s = chatFlow.value
        val m = s.chat.messages.getOrNull(message) ?: return@store
        val c = m.steps.getOrNull(step)?.change ?: return@store
        if (s.writing || c.state == to) return@store
        val p = projects.find(s.chat.project) ?: throw IOException("Open the project again first.")
        if (to == Change.State.MADE) projects.code(p).apply(c)
        if (c.state == Change.State.MADE) projects.code(p).undo(c)
        val steps = m.steps.mapIndexed { i, x -> if (i == step) x.copy(change = c.copy(state = to)) else x }
        val chat = s.chat.copy(
            messages = s.chat.messages.mapIndexed { i, x ->
                if (i ==
                    message
                ) {
                    x.copy(steps = steps)
                } else {
                    x
                }
            }
        )
        val saved = chats.save(chat)
        chatFlow.update { if (it.chat.id == saved.id && !it.writing) it.copy(chat = saved, error = null) else it }
    }

    fun newChat() {
        if (chatFlow.value.writing) return
        chatFlow.update { ChatState(files = it.files) }
    }

    fun openChat(id: String) = store {
        val chat = chats.load(id)
        chatFlow.update { if (it.writing || chat == null) it else ChatState(chat, files = it.files) }
    }

    fun deleteChat(id: String) = store {
        if (chatFlow.value.chat.id == id && chatFlow.value.writing) return@store
        chats.delete(id)
        states.delete(id)
        chatFlow.update { if (it.chat.id == id) ChatState(files = it.files) else it }
    }

    /** Keeps the picked file's text and attaches what fits of it to the next message. */
    fun attach(uri: Uri) = store {
        val name = pickedName(context, uri) ?: "file"
        attach(library.save(name, reader.read(uri)).id)
    }

    fun attachSaved(id: String) = store { attach(id) }

    private fun attach(id: String) {
        val (name, text) = library.read(id) ?: throw IOException("That file is gone.")
        val others = chatFlow.value.files.filter { it.name != name }
        val room = Room.tokens(context()) - FILE_SPARE - others.sumOf { it.tokens }
        if (room < MIN_FILE_TOKENS) throw IOException("There is no room for another file in this message.")
        val file = ChatFile.fitting(name, text, room)
        testLog.add("attached", "letters" to file.text.length, "of" to file.letters, "tokens_about" to file.tokens)
        chatFlow.update { it.copy(files = others + file, error = null) }
    }

    fun detach(name: String) = chatFlow.update { s -> s.copy(files = s.files.filter { it.name != name }) }

    fun deleteFile(id: String) = store { library.delete(id) }

    /** Work on the saved conversations and files; the engine isn't needed, so it may go on beside a reply. */
    private fun store(work: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                work()
            } catch (e: IOException) {
                chatFlow.update { it.copy(error = e.message) }
            }
            refreshDrawer()
        }
    }

    private fun refreshDrawer() {
        drawerFlow.update {
            it.copy(
                without = model.shortName.takeIf { !model.tools },
                chats = chats.list(),
                files = library.list(),
                projects = projects.list(),
                internet = settings.internet,
                ownSearchKey = settings.searchKey != null
            )
        }
    }

    fun clearError() = chatFlow.update { it.copy(error = null) }

    // --- Speed test ---

    /** [chosen]: the ids of the tests to run. */
    fun startTests(chosen: Set<String>) = begin("Testing") {
        try {
            test(chosen)
        } catch (e: IOException) {
            tuneFlow.update { it.copy(error = e.message) }
        } finally {
            // Stopped halfway or not: a chat must never run on the settings of a test.
            withContext(NonCancellable) { release() }
            tuneFlow.update { it.copy(running = false) }
        }
    }

    private suspend fun test(chosen: Set<String>) {
        val runs = testRuns()
        tuneFlow.value = TuneState(runs.choices, running = true, label = "Storage")
        testResults.add("tests", "version" to phone.appVersion(), "of" to chosen.joinToString("+"))
        testStorage()
        release()
        settle()
        tuneFreeMb = phone.facts().availableMb
        writeResult("start", listOf("free_mb" to tuneFreeMb, "heat" to phone.thermalStatus()))
        runs.run(chosen, tuning()) { result, keep ->
            // At once and not at the very end, so that a test stopped later loses nothing.
            if (keep != null) {
                modelSettings = files.saveSpeedTest(model, modelSettings, keep)
                settings.chooseProfile(model, Uploads.SPEED_TEST)
                refreshUploads()
            }
            tuneFlow.update { it.copy(results = it.results + result) }
        }
    }

    private fun testRuns() = TestRuns(
        model,
        Profiles.tests(model, phone.facts()),
        longText = ::longText,
        rig = Rig(),
        write = ::writeResult,
        onStep = { label, fraction, left ->
            tuneFlow.update { it.copy(label = label, fraction = fraction, secondsLeft = left) }
        }
    )

    private fun longText() = context.assets.open("long-text.txt").use { it.readBytes().decodeToString() }

    private fun writeResult(what: String, facts: List<Pair<String, Any?>>) = testResults.add(what, facts)

    private inner class Rig : TestRig {
        /** Made once a round: with the engine loaded there is less free memory to plan with. */
        private var plan: EngineProfile? = null

        override suspend fun <T : Any> fresh(work: suspend () -> T?): T? {
            repeat(TEST_TRIES) {
                // From a clean start each time: what an earlier run left in the cache would flatter the next one. It
                // also gives the memory back while the person is in another app.
                release()
                while (!visible) delay(SHOW_EVERY_MS)
                left = false
                settle()
                plan = null
                val result = work()
                if (!left) return result
                writeResult("again", listOf("why" to "the app was left"))
            }
            return null
        }

        override suspend fun ask(tuning: Tuning, messages: List<ChatMessage>, more: Map<String, String>): Answer? {
            val planned = plan ?: testPlan(tuning).also { plan = it }
            val p = planned.copy(env = planned.env + more)
            profile = p
            val o = ask("test", p, messages)
            if (o is Outcome.Failed) writeResult("failed", listOf("why" to o.reason))
            return (o as? Outcome.Done)?.stats?.let { Answer(o.text, it) }
        }

        override fun notInUse(tuning: Tuning): String? {
            val on = log.loaded ?: return "the engine did not say how it runs"
            val cache = plan?.cacheMb
            val memory = phone.memory()
            return when {
                tuning.npu && (!on.npu || log.npuProblem != null) -> log.npuProblem?.let { "NPU: $it" }
                    ?: "the NPU was not in use"

                tuning.grouped && !tuning.npu && !on.grouped -> "reading in groups was not in use"

                on.readAhead != tuning.readAhead || on.learnAhead != tuning.learnAhead ->
                    "the engine fetched ahead in another way"

                on.lookBack != tuning.lookBack -> "the engine looked back in its usual way"

                on.cacheMb != cache -> "the cache was ${on.cacheMb} MB, not $cache"

                memory.low || memory.swappedMb > phoneProfile.swapLimitMb -> "memory ran short"

                else -> null
            }
        }

        override fun obstacle(tuning: Tuning, now: Tuning, stats: ReplyStats): String? {
            val with = testPlan(tuning, loaded = true)
            val asNow = testPlan(now, loaded = true)
            if (with == asNow) return "the same as now on this phone"
            val room = MemoryGuard.largestCache(
                stats.cacheMb,
                stats.leastFreeMb,
                phone.facts().lowMemoryMb,
                phoneProfile
            )
            val more = with.cacheMb > asNow.cacheMb
            return if (more && with.cacheMb > room) "not tried, there is room for $room MB" else null
        }

        override fun heat() = phone.thermalStatus()

        override fun climate() = meter.climate()

        override fun traceFile() = traceFile.takeIf { model.reports }

        override fun cacheSlots() = log.loaded?.let { it.slots to it.cacheMb }

        override fun easeEarly(on: Boolean) {
            easeForTest = on
        }

        override suspend fun pause(ms: Long) = delay(ms)
    }

    /**
     * The same memory for every try, or a different cache size would pass for the setting's effect. A cache size that
     * is tried on purpose is used in full: [Rig.obstacle] has seen before that it fits. [loaded]: the engine is in
     * memory, so what is free now says nothing.
     */
    private fun testPlan(t: Tuning, loaded: Boolean = false): EngineProfile {
        val now = phone.facts()
        val usual = loaded || now.availableMb > tuneFreeMb - FREE_SLACK_MB
        val tried = t.cacheMb > 0 && t.cacheMb != tuning().cacheMb
        val facts = if (usual) now.copy(availableMb = tuneFreeMb) else now
        return build(facts, ofProfile(t), extraMb = if (tried) t.cacheMb else 0)
    }

    /** Memory the engine gave back counts as free only after a few seconds. */
    private suspend fun settle() {
        var last = phone.memory().availableMb
        var quiet = 0
        repeat(SETTLE_TRIES) {
            delay(SHOW_EVERY_MS)
            val now = phone.memory().availableMb
            quiet = if (now - last < SETTLED_MB) quiet + 1 else 0
            if (quiet == 3) return
            last = now
        }
    }

    /** How fast this phone's storage gives up experts, with few and many readers. */
    private fun testStorage() {
        val file = store.speedTestFile ?: return
        for (threads in listOf(1, 4, 8)) {
            val speed = NativeEngine.readSpeed(file.path, threads, STORAGE_BLOCK, STORAGE_BYTES)
            writeResult("storage", listOf("readers" to threads, "mb_per_second" to speed))
        }
    }

    // --- The full test ---

    /** The last run of the full test, which may still be on its way out after a pause. */
    private var fullJob: Job? = null

    /** Starts it, or goes on where it was paused. */
    fun goOnWithFullTest() {
        if (full.goOn()) return
        scope.launch {
            fullJob?.join()
            begin("Testing") {
                try {
                    engineHangs = !full.run()
                } finally {
                    // Stopped halfway or not: a chat must never run on the settings of a test.
                    if (!engineHangs) withContext(NonCancellable) { release() }
                }
            }
            fullJob = job
        }
    }

    fun pauseFullTest() = full.pause()

    fun startFullTestOver() = full.startOver()

    private fun fullTestEnded(newEngineDidWell: Boolean) {
        settings.engine = if (newEngineDidWell) Engine.E3 else Engine.E2
        refreshControls()
    }

    private inner class FullTestRig : FullRig {
        @Volatile
        private var written = 0

        /** Asked for ten times a second, but the phone changes more slowly than that. */
        private var climate = Climate()
        private var climateAt = 0L

        override val slimmed get() = store.slimmed

        override val finer get() = store.finerMade

        override val addOn get() = slot.info()?.takeIf { it.on }?.name

        /** What was measured to fit on this phone, if it has the memory; otherwise what the plan gives. */
        override fun cacheMb() = build(
            phone.facts(),
            ofProfile(model.tuning.copy(cacheMb = FULL_CACHE_MB, cacheCapMb = FULL_CACHE_MB)),
            MemoryGuard.MAX_EXTRA_MB
        ).cacheMb

        override fun profile(piece: FullPiece, cacheMb: Int) = Profiles.build(
            model,
            phone.facts(),
            testTuning(piece, (cacheMb - piece.extraMb).coerceAtLeast(Profiles.FINE_CACHE_MB)),
            store.slimmed,
            phoneProfile,
            // The test decides, not the memory that happens to be free at this moment.
            extraMb = FULL_CACHE_MB + piece.extraMb + ALL_THERE_IS_MB,
            engine = piece.engine,
            programs = programs()
        )

        /** Antar's own settings, whatever the person has chosen: two runs of the test must be alike. */
        private fun testTuning(piece: FullPiece, cacheMb: Int) =
            (if (piece.asInChats) model.tuningOn(Build.MODEL) else model.tuning)
                .copy(cacheMb = cacheMb, cacheCapMb = cacheMb)

        override suspend fun fresh() {
            this@Core.release()
            settle()
        }

        override suspend fun ask(p: EngineProfile, messages: List<ChatMessage>, tend: () -> Unit): Outcome {
            profile = p
            written = 0
            // On its own, so that a hanging engine doesn't keep the test from saying so.
            val call = scope.async(Dispatchers.IO) {
                this@Core.ask("full test", p, messages) { written = it.length }
            }
            try {
                while (!call.isCompleted) {
                    tend()
                    withTimeoutOrNull(TEND_MS) { call.join() }
                }
                return call.await()
            } finally {
                if (!call.isCompleted) host.stop()
            }
        }

        override fun standStill(on: Boolean) = host.standStill(on)

        override fun standing() = host.standing()

        override fun stop() = host.stop()

        override suspend fun save(to: File) = host.saveTo(to.path)

        override suspend fun release() = this@Core.release()

        override fun signs() = log.heard + written

        override fun doing(): String {
            val scoring = log.scoring
            val reading = log.reading
            return when {
                scoring != null -> "Word ${scoring.first} of ${scoring.second}"
                written > 0 -> "Writing, $written letters so far"
                reading != null && reading.done < reading.total -> "Reading, ${reading.done} of ${reading.total} tokens"
                reading != null -> "Writing"
                else -> "Loading the model"
            }
        }

        override fun climate(): Climate {
            val now = clock()
            if (now - climateAt > CLIMATE_MS) {
                climateAt = now
                climate = meter.climate()
            }
            return climate
        }

        override fun sample() = meter.sample()

        override fun clock() = SystemClock.elapsedRealtime()

        override suspend fun rest(ms: Long) = delay(ms)
    }

    // --- Memory ---

    fun onVisible(now: Boolean) {
        if (visible != now) testLog.add(if (now) "opened" else "left", meter.sample())
        visible = now
        if (now) {
            stopKeeping()
        } else {
            // First, as Android may freeze the app within seconds.
            scope.launch {
                stopAhead()
                host.keep()
            }
            keepReady()
        }
        if (!now) left = true
        // Android slows an app that is out of sight, which would spoil every number.
        if (!now) full.leave()
        idleSince = SystemClock.elapsedRealtime()
    }

    /** Android asks for memory back; [level] is its own scale. */
    fun onTrim(level: Int, release: Boolean) {
        testLog.add("android_wants_memory", "level" to level)
        if (release) releaseIfIdle()
    }

    fun releaseIfIdle() {
        if (job?.isActive != true && profile != null) scope.launch { if (job?.isActive != true) release() }
    }

    /** The person is typing: gets the model and this chat into memory, so that the reply starts sooner. */
    fun prepare() {
        if (!model.keepsChats) return
        if (preparing || job?.isActive == true || profile != null || !setupFlow.value.ready) return
        if (phone.memory().low) return
        preparing = true
        scope.launch {
            try {
                val chat = chatFlow.value.chat
                val start = SystemClock.elapsedRealtime()
                val loaded = host.prepare(store.dir.path, currentProfile(), chat)
                if (!loaded && job?.isActive != true) profile = null
                testLog.add("prepared", "worked" to loaded, "ms" to SystemClock.elapsedRealtime() - start)
            } finally {
                idleSince = SystemClock.elapsedRealtime()
                preparing = false
                // The person may have left in the meantime.
                keepReady()
            }
        }
    }

    private fun chatFiles(): ChatFilesState {
        val tag = stateTag()
        val proven = if (trust.proven(tag)) {
            true
        } else if (trust.refused(tag)) {
            false
        } else {
            null
        }
        return ChatFilesState(states.chats(), states.bytes(), proven, log.kept)
    }

    /** What a chat's file depends on. */
    private fun stateTag() = listOf(
        // Not the app's version: with the same engine the files stay good.
        values().engine.build.code,
        model.id,
        store.slimmed,
        slot.activePath?.let { File(it).lastModified() } ?: "plain",
        values().precision
    ).joinToString("-")

    /**
     * A moment after a reply, while the person reads it: if the next question would need room, the chat is shortened
     * and read again now, not when they wait. Then the chat's file is written, so that nothing is lost if Android
     * closes the app. [misread]: the engine read more than the chat says now.
     */
    private fun getReady(misread: Boolean) {
        if (!model.keepsChats) return
        ahead = scope.launch(Dispatchers.IO) {
            delay(AHEAD_AFTER_MS)
            val p = profile
            if (p == null || job?.isActive == true || tuneFlow.value.running) return@launch
            val chat = chatFlow.value.chat
            val next = roomForNext(chat)
            val cool = phone.thermalStatus() < TOO_WARM
            if (p.engine == Engine.E3 && cool && goOnFromNotes(chat, p, next != null, misread)) return@launch
            if ((next != null || misread) && p.engine == Engine.E3 && cool) {
                val new = next?.let(chats::save) ?: chat
                chatFlow.update { if (it.chat.id == new.id && !it.writing) it.copy(chat = new) else it }
                val all = new.visibleToModel + ChatMessage(true, "?")
                val level = model.level(new.thinking)
                val start = SystemClock.elapsedRealtime()
                val done = host.readAhead(
                    store.dir.path,
                    model.ways(p, level, values().drawing(level != null)),
                    if (model.tools) all else all.onlyWords(),
                    new.id
                )
                val ms = SystemClock.elapsedRealtime() - start
                testLog.add("read_ahead", "done" to done, "shortened" to (next != null), "ms" to ms)
                idleSince = SystemClock.elapsedRealtime()
            }
            host.keep()
        }
    }

    /** Notes on the messages of [chat] from [from] on, which let it go on from message [start]. */
    private class Noted(val chat: String, val from: Int, val start: Int, val text: String)

    /** Notes that the chat doesn't go on from yet, because the person asked before it was read again. */
    @Volatile
    private var noted: Noted? = null

    private fun notedFor(chat: Chat) = noted?.takeIf {
        values().compact && it.chat == chat.id && it.from == chat.contextStart && it.start < chat.messages.size
    }

    /** The chat whose notes were no use, and from how many messages on it is worth another try. */
    @Volatile
    private var notesAgain: Pair<String, Int>? = null

    /** A chat that has no room left goes on from notes, if there are any; otherwise it loses its older half. */
    private fun shorter(chat: Chat, why: String): Chat? {
        val notes = notedFor(chat)
        testLog.add(if (notes == null) "forgot_older_half" else "goes_on_from_notes", "why" to why)
        noted = null
        return notes?.let { Compaction.apply(chat, it.start, it.text) } ?: chat.forgetOlderHalf()
    }

    /**
     * Has the model write notes on a long chat, and read them with the newest messages, so that the next question finds
     * a short chat. Until all that is done the chat stays as it is, in its file too: a question that comes in between
     * loses nothing. False when there is nothing to gain or the notes are no use.
     */
    private suspend fun goOnFromNotes(chat: Chat, p: EngineProfile, full: Boolean, misread: Boolean): Boolean {
        if (!values().compact || meter.batterySaver()) return false
        // A question may come in between, now as well: then the chat goes on from its file.
        val notes = notedFor(chat)?.also { host.keep() } ?: run {
            if (!full &&
                notesAgain?.let { (id, size) -> id == chat.id && chat.messages.size < size } == true
            ) {
                return false
            }
            val start = Compaction.due(chat, context(), full) ?: return false
            // Without that file all would be read again, which only a chat that has to be shortened anyway may risk.
            val safe = host.keep() || (full && !misread && !keeper.needsCheck)
            if (!safe) return false
            writeNotes(chat, start, p)
        }
        if (notes == null) {
            notesAgain = chat.id to chat.messages.size + TRY_AGAIN
            return false
        }
        noted = notes
        val new = Compaction.apply(chat, notes.start, notes.text).let { it.briefed(told(it)) }
        val level = model.level(new.thinking)
        val all = new.visibleToModel + ChatMessage(true, "?")
        val from = SystemClock.elapsedRealtime()
        val ways = model.ways(p, level, values().drawing(level != null))
        var same = false
        val done = try {
            val done = host.readAhead(store.dir.path, ways, if (model.tools) all else all.onlyWords(), new.id)
            // The person may have changed or left it meanwhile.
            same = chatFlow.value.let { it.chat == chat && !it.writing }
            done
        } finally {
            // The chat's file must not be written from what the chat doesn't say yet.
            if (!same) host.forgetReply()
        }
        testLog.add(
            "goes_on_from_notes",
            "done" to (done && same),
            "read_ms" to SystemClock.elapsedRealtime() - from,
            "size" to Room.size(chat.visibleToModel),
            "now" to Room.size(new.visibleToModel)
        )
        if (done && same) {
            noted = null
            val saved = chats.save(new)
            chatFlow.update { if (it.chat == chat && !it.writing) it.copy(chat = saved) else it }
        }
        idleSince = SystemClock.elapsedRealtime()
        host.keep()
        return true
    }

    private suspend fun writeNotes(chat: Chat, start: Int, p: EngineProfile): Noted? {
        val from = SystemClock.elapsedRealtime()
        val level = model.level(chat.thinking)
        val usual = model.ways(p, level, values().drawing(level != null))
        val ways = usual.copy(env = usual.env + Compaction.env(level != null))
        val all = chat.visibleToModel + ChatMessage(true, Compaction.REQUEST)
        val o = host.generate(store.dir.path, ways, if (model.tools) all else all.onlyWords(), chat.id, aside = true) {}
        val s = (o as? Outcome.Done)?.stats
        val cut = s?.cutOff(Compaction.limit(level != null), context()) == true
        val text = (o as? Outcome.Done)?.let { Compaction.clean(it.text, chat.visibleToModel, cut) }
        testLog.add(
            "notes",
            "worked" to (text != null),
            "letters" to text?.length,
            "tokens" to s?.tokens,
            "read" to s?.promptTokens,
            "ms" to SystemClock.elapsedRealtime() - from
        )
        return text?.let { Noted(chat.id, chat.contextStart, start, it) }
    }

    private fun keepsRoom(p: EngineProfile) = model.keepsChats && p.engine == Engine.E3

    /** What a chat may hold before the model answers. What is kept free for notes at its end doesn't count. */
    private fun roomToAsk(level: ThinkLevel?, p: EngineProfile): Int {
        val spare = keepsRoom(p) && values().run { untilDone || compact }
        return Room.tokens(context() - if (spare) GoOn.RESERVE else 0) - Room.thinking(level, context())
    }

    /** The chat with room for one more question, or null when it has that as it is. */
    private fun roomForNext(chat: Chat): Chat? {
        if (chat.messages.isEmpty()) return null
        val level = model.level(chat.thinking)
        val room = ((roomToAsk(level, currentProfile()) - NEXT_QUESTION) / chat.density).toInt()
        if (Room.size(chat.visibleToModel) <= room) return null
        fun fitted(c: Chat): Chat {
            val seen = Room.fit(c.visibleToModel + ChatMessage(true, ""), room).dropLast(1)
            return c.copy(messages = c.messages.take(c.contextStart) + seen)
        }
        val fit = fitted(chat)
        if (Room.size(fit.visibleToModel) <= room) return fit
        return (fit.forgetOlderHalf() ?: return fit.takeIf { it != chat }).let { fitted(it.briefed(told(it))) }
    }

    /** What [getReady] does gives way to whatever the person wants. */
    private suspend fun stopAhead() {
        val now = ahead?.takeIf { it.isActive } ?: return
        now.cancel()
        while (now.isActive || !now.isCompleted) {
            host.stop()
            withTimeoutOrNull(STOP_AGAIN_MS) { now.join() }
        }
    }

    /** A moment after the first reply, when nobody waits: may this phone's files be used? */
    private fun checkLater() {
        if (!keeper.needsCheck) return
        scope.launch {
            delay(CHECK_AFTER_MS)
            if (visible && job?.isActive != true && !tuneFlow.value.running) host.check()
        }
    }

    private suspend fun release() {
        stopAhead()
        host.unload()
        profile = null
        stopKeeping()
    }

    /**
     * Out of sight, Android freezes the app within seconds. Frozen, it can't let go of the model later, and is closed
     * for holding so much memory. So it asks to stay awake for the short while the model is kept, or lets go at once.
     */
    @Synchronized
    private fun keepReady() {
        if (keeping || visible || profile == null) return
        keeping = true
        if (!WorkService.begin(context, "Keeping the model ready for a moment")) releaseIfIdle()
    }

    @Synchronized
    private fun stopKeeping() {
        if (!keeping) return
        keeping = false
        WorkService.end(context)
    }

    private fun currentProfile(): EngineProfile = profile ?: run {
        val v = values()
        val capped = v.tuning.copy(cacheCapMb = minOf(v.tuning.cacheCapMb, pressureCapMb))
        build(phone.facts(), v.copy(tuning = capped), settings.extraCacheMb).also { profile = it }
    }

    /** What was learnt about memory belongs to the settings it was learnt with. */
    private fun forgetMemory() {
        pressureCapMb = Int.MAX_VALUE
        settings.extraCacheMb = 0
    }

    /** What the tests start from: the profile, and the length of chat that the person has chosen. */
    private fun tuning() = (modelSettings?.tuning ?: model.tuningOn(Build.MODEL)).copy(context = context())

    private fun ofProfile(tuning: Tuning) = profileValues().copy(tuning = tuning)

    /** Tokens a chat may hold with the model in use. */
    private fun context() = settings.context.takeIf { it in model.contexts }
        ?: (modelSettings?.tuning ?: model.tuningOn(Build.MODEL)).context.takeIf { it in model.contexts }
        ?: Profiles.USUAL_CONTEXT

    private fun build(facts: DeviceFacts, v: ControlValues, extraMb: Int = 0) = Profiles.build(
        model,
        facts,
        v.tuning,
        store.slimmed,
        v.phone,
        modelSettings,
        slot.activePath,
        extraMb,
        v.engine,
        programs(),
        v.changes,
        v.extraMb
    )

    private fun programs() = File(context.cacheDir, "engine-programs.bin").path

    /** [finished]: the reply is complete, not only a step on the way to it. */
    private suspend fun guardMemory(p: EngineProfile, finished: Boolean = true, leastFreeMb: Int? = null) {
        val memory = phone.memory()
        val limits = phoneNow()
        val decision = MemoryGuard.decide(memory, p.cacheMb, modelSettings?.minCacheMb ?: model.minCacheMb, limits)
        if (decision is MemoryDecision.Shrink) {
            forgetMemory()
            pressureCapMb = decision.capMb
            testLog.add("smaller_cache", "cap_mb" to decision.capMb, "why" to decision.why)
            release()
            note("Using a smaller cache next time: ${decision.why}.")
            return
        }
        // Not twice for one load: the memory it leaves free says nothing yet about the larger cache.
        if (!finished || p.cacheMb == 0 || p === grownAfter || pressureCapMb != Int.MAX_VALUE) return
        val low = phone.facts().lowMemoryMb
        if (!MemoryGuard.hasSpare(memory, low, limits)) return
        // The least that was free while it wrote says more than what is free now, a moment after.
        val least = minOf(memory.availableMb, leastFreeMb?.takeIf { it > 0 } ?: memory.availableMb)
        val extra = minOf(
            MemoryGuard.MAX_EXTRA_MB,
            settings.extraCacheMb + MemoryGuard.spareMb(p.cacheMb, least, low, limits)
        )
        if (extra <= settings.extraCacheMb) return
        settings.extraCacheMb = extra
        grownAfter = p
        testLog.add("larger_cache", "extra_mb" to extra, "free_mb" to memory.availableMb, "least_free_mb" to least)
    }

    private suspend fun watch() {
        while (true) {
            val memory = phone.memory()
            val p = profile
            val facts = phone.facts()
            engineFlow.update {
                it.copy(
                    model = choice(),
                    phone = Profiles.phoneName(facts.model),
                    cacheMb = p?.cacheMb ?: 0,
                    loaded = p != null,
                    memory = memory,
                    totalMb = facts.totalMb,
                    thermalStatus = phone.thermalStatus(),
                    directReads = log.directReads,
                    npu = log.loaded?.npu == true && log.npuProblem == null && p != null,
                    grouped = log.loaded?.grouped == true && p != null,
                    batterySaver = meter.batterySaver(),
                    chatFiles = chatFiles(),
                    screenFirst = log.screenFirst,
                    engine = values().engine,
                    batteryPercent = meter.climate().batteryPercent
                )
            }
            val idle = SystemClock.elapsedRealtime() - idleSince
            if (p != null && MemoryGuard.shouldRelease(visible, memory.low, idle, phoneNow())) {
                testLog.add("let_go", "low_memory" to memory.low, "visible" to visible, "idle_s" to idle / 1000)
                releaseIfIdle()
            }
            delay(if (visible) WATCH_MS else WATCH_MS * 5)
        }
    }

    // --- Uploads ---

    fun uploadModelProfile(uri: Uri) = upload("Reading the profile") {
        useModelProfile(files.models(model).save(files.readProfile(uri)))
    }

    fun uploadPhoneProfile(uri: Uri) = upload("Reading the profile") {
        usePhoneProfile(files.phones.save(files.readProfile(uri)))
    }

    /** Switches to a saved profile by its name; an unknown one, such as "Built in", means the built-in one. */
    fun chooseModelProfile(name: String) = upload("Changing the profile") {
        useModelProfile(files.models(model).find(name))
    }

    fun choosePhoneProfile(name: String) = upload("Changing the profile") {
        usePhoneProfile(files.phones.find(name))
    }

    /** Deletes the profile in use and goes back to the built-in one. */
    fun removeModelProfile() = upload("Removing the profile") {
        modelSettings?.let { files.models(model).delete(it.name) }
        useModelProfile(null)
    }

    fun removePhoneProfile() = upload("Removing the profile") {
        files.phones.delete(phoneProfile.name)
        usePhoneProfile(null)
    }

    private fun useModelProfile(s: ModelSettings?): String {
        modelSettings = s
        settings.chooseProfile(model, s?.name)
        forgetMemory()
        testLog.add("model_profile", "is" to (s ?: PhoneProfile.BUILT_IN))
        return "${model.name} now uses \"${s?.name ?: PhoneProfile.BUILT_IN}\"."
    }

    private fun usePhoneProfile(p: PhoneProfile?): String {
        phoneProfile = p ?: PhoneProfile.builtIn(Build.MODEL)
        settings.chooseProfile(null, p?.name)
        forgetMemory()
        testLog.add("phone_profile", "is" to phoneProfile)
        return "This phone now uses \"${phoneProfile.name}\"."
    }

    private fun chosenPhone() = files.phones.find(settings.profile(null)) ?: PhoneProfile.builtIn(Build.MODEL)

    /** Works an add-on into the model, then asks the test question with it switched on. */
    fun uploadAddOn(uri: Uri) = upload("Copying the upgrade") {
        val s = slot
        s.prepare()
        try {
            val name = files.name(uri)
            files.copy(uri, s.incoming) { isActive }
            testLog.add("upgrade_picked", "name" to name, "mb" to s.incoming.length() / 1_000_000)
            val start = SystemClock.elapsedRealtime()
            val target = model.addOnTarget ?: throw IOException("${model.name} has no place for an upgrade.")
            s.build(name, store.dir, target) { done, total ->
                showUpload("Working it into the model: $done of $total", done.toFloat() / total)
                isActive
            }
            testLog.add(
                "upgrade_built",
                "seconds" to (SystemClock.elapsedRealtime() - start) / 1000.0,
                "is" to s.info()
            )
        } finally {
            s.cleanUp()
        }
        checkAddOn(s)
    }

    fun switchAddOn(on: Boolean) = upload("Switching the upgrade") {
        slot.turn(on)
        testLog.add("upgrade_switched", "on" to on)
        if (on) checkAddOn(slot) else "The upgrade is off. This is the plain model again."
    }

    fun removeAddOn() = upload("Removing the upgrade") {
        slot.remove()
        testLog.add("upgrade_removed")
        "The upgrade is removed. This is the plain model again."
    }

    private suspend fun checkAddOn(s: AddOnSlot): String {
        refreshUploads()
        showUpload("Loading the model with the upgrade, then asking a test question", 1f)
        try {
            selfCheck()
        } catch (e: IOException) {
            s.turn(false)
            release()
            throw IOException("The upgrade is switched off again. ${e.message}", e)
        }
        return "The upgrade is on, and the test question came back right."
    }

    /** Runs [work] with the engine unloaded, so that the next question loads it with what changed. */
    private fun upload(what: String, work: suspend CoroutineScope.() -> String) {
        if (job?.isActive == true) {
            uploadFlow.update { it.copy(message = BUSY) }
            return
        }
        begin(what) {
            showUpload(what, 0f)
            val message = try {
                release()
                work()
            } catch (_: StoppedException) {
                "Stopped."
            } catch (e: IOException) {
                testLog.add("upload_error", "why" to e.message)
                e.message ?: "That didn't work."
            }
            refreshUploads(message)
        }
    }

    private fun showUpload(message: String, fraction: Float) {
        uploadFlow.update { it.copy(message = message, fraction = fraction) }
        WorkService.update(context, message)
    }

    private fun refreshUploads(message: String? = null) {
        val s = slot
        uploadFlow.value = UploadState(
            model = files.models(model).choice(modelSettings),
            phone = files.phones.choice(phoneProfile.takeIf { it.name != PhoneProfile.BUILT_IN }),
            upgradable = model.addOnTarget != null,
            addOn = s.info(),
            addOnBytes = s.usedBytes,
            message = message
        )
        refreshControls()
    }

    // --- Shared ---

    /** Saves the test report in the phone's Downloads folder. */
    fun saveReport(noticed: String, withChat: Boolean) {
        scope.launch(Dispatchers.IO) {
            val name = Report.fileName()
            reportFlow.value = try {
                Report.saveToDownloads(context, name, report(noticed, withChat).text())
                "Saved in Downloads as $name"
            } catch (e: Exception) {
                Log.w(TAG, "report", e)
                "The report could not be saved: ${e.message}"
            }
        }
    }

    /** What the model's makers put in its folder, to check Antar's styles against. */
    private fun ownWordSettings(): String? = try {
        File(store.dir, "generation_config.json").takeIf { it.length() in 1..MOST_OWN_SETTINGS }
            ?.readText()?.replace(Regex("\\s+"), " ")
    } catch (e: IOException) {
        null
    }

    private fun report(noticed: String, withChat: Boolean): Report {
        val f = phone.facts()
        val app = phone.appFacts()
        val s = phone.system(graphics)
        val facts = listOf(
            "App version" to "${app.version} (${app.number}), made ${app.made}, installed ${app.installed}",
            "Engines" to Engine.entries.joinToString { "${it.build.code} (${it.build.fingerprint})" },
            "Phone" to "${s.phone}, ${s.chip}, Android ${s.android}, build ${s.build}, security ${s.securityUpdate}",
            "Kernel" to "${s.kernel} ${s.kernelBuilt}",
            "Graphics" to s.graphics.joinToString(),
            "Memory" to "${f.totalMb} MB, Android closes apps below ${f.lowMemoryMb} MB free",
            "Storage" to "${gb(phone.freeStorage())} free of ${gb(phone.totalStorage())}",
            "Model" to "${model.id}, ready ${store.ready}, slimmed ${store.slimmed}, takes ${gb(store.usedBytes())}",
            "Model from" to "${model.source.page ?: "this phone"}, settings of " +
                if (model.source.added) model.source.settingsOf ?: "none, basic" else "its own",
            "Model profile" to (modelSettings?.name ?: PhoneProfile.BUILT_IN),
            "Phone profile" to phoneProfile,
            "Upgrade" to (slot.info() ?: "none"),
            "Tuning" to tuning(),
            "Cache cap after low memory" to pressureCapMb.takeIf { it != Int.MAX_VALUE }.let { it ?: "none" },
            "Extra cache earned" to "${settings.extraCacheMb} MB",
            "Direct storage reads" to log.directReads,
            "Chat files" to "${settings.stateTrust ?: "not checked yet"}, ${states.bytes() shr 20} MB",
            "Reading prompts" to readBy(log.loaded?.npu == true, log.loaded?.grouped == true),
            "Thinking" to (settings.thinking ?: "off"),
            "Answer style" to model.style(settings.style)?.name,
            "The model's own settings for choosing words" to ownWordSettings(),
            "NPU" to (log.npuProblem ?: if (log.loaded?.npu == true) "on" else "not in use"),
            "Engine for chats" to "${values().engine.build.name}, " +
                "found by the full test: ${settings.engine?.build?.name ?: "not yet"}",
            "Set by hand" to setByHand(),
            "Stand-in engine" to standIn
        ) + meter.batterySaving() + meter.sample()
        val said = chatFlow.value.chat.messages.takeIf { withChat }
        return Report(
            noticed = noticed,
            facts = facts,
            exits = phone.recentExits(),
            log = testLog.text(),
            tests = testResults.text(),
            conversation = said,
            crashTrace = meter.crashTrace(),
            systemLog = meter.systemLog(),
            recording = traceFile.takeIf { it.length() in 1..MOST_TRACE_BYTES }?.readBytes(),
            fullTest = fullTestText(),
            fullFiles = FullResults.files(fullBook)
        )
    }

    private fun fullTestText() = fullBook.text() + fullBook.dir.listFiles().orEmpty()
        .filter { it.name.startsWith("answer-") }.sortedBy { it.name }
        .joinToString("") { "\n[${it.nameWithoutExtension}]\n${it.readText()}\n" }

    /** One question to the engine, with what it did to the phone written in the test log. */
    private suspend fun ask(
        why: String,
        p: EngineProfile,
        messages: List<ChatMessage>,
        chat: String? = null,
        onText: (String) -> Unit = {}
    ): Outcome = coroutineScope {
        if (p.env != loggedSettings) {
            loggedSettings = p.env
            testLog.add("settings", p.env.toList())
        }
        val size = listOf("for" to why, "messages" to messages.size, "letters" to messages.sumOf { it.prompt.length })
        testLog.add("ask", size + ("cache_mb" to p.cacheMb) + meter.sample())
        val start = SystemClock.elapsedRealtime()
        var firstText = 0L
        val reader = launch {
            while (chat != null && firstText == 0L) {
                delay(SHOW_EVERY_MS)
                chatFlow.update { it.copy(reading = log.reading) }
            }
        }
        val sampler = launch {
            while (true) {
                delay(SAMPLE_MS)
                testLog.add("during", meter.sample())
            }
        }
        val packing = launch { if (chat != null) showPacking(p) }
        var leastFree = Int.MAX_VALUE
        var swapped = 0
        val memory = launch {
            while (true) {
                delay(MEMORY_MS)
                val m = phone.memory()
                leastFree = minOf(leastFree, m.availableMb)
                swapped = maxOf(swapped, m.swappedMb)
            }
        }
        val o = try {
            host.generate(store.dir.path, p, messages, chat) {
                if (firstText == 0L && it.isNotEmpty()) firstText = SystemClock.elapsedRealtime() - start
                onText(it)
            }
        } finally {
            reader.cancel()
            packing.cancel()
            sampler.cancel()
            memory.cancel()
        }
        val total = (SystemClock.elapsedRealtime() - start) / 1000.0
        val s = (o as? Outcome.Done)?.stats?.copy(
            firstTextSeconds = firstText / 1000.0,
            totalSeconds = total,
            cacheMb = p.cacheMb,
            heat = phone.thermalStatus(),
            leastFreeMb = if (leastFree == Int.MAX_VALUE) phone.memory().availableMb else leastFree,
            swappedMb = swapped
        )
        val result = listOf(
            "result" to when (o) {
                is Outcome.Done -> "ok"
                is Outcome.Failed -> o.reason
                Outcome.TooLong -> "too_long"
            },
            "first_text_s" to firstText / 1000.0,
            "total_s" to total,
            "tokens" to s?.tokens,
            "writing" to s?.tokensPerSecond,
            "reading" to s?.promptPerSecond,
            "prompt_tokens" to s?.promptTokens,
            "reused" to s?.reusedTokens,
            "thought" to s?.thoughtEnded?.let { "${s.thoughtTokens} tokens, ended by $it" },
            "load_ms" to s?.loadMs,
            "from_memory" to s?.let { "${it.cacheHitPercent}%" },
            "drafts_kept" to s?.let { "${it.draftPercent}%" }
        )
        testLog.add("answer", result + meter.sample())
        if (o is Outcome.Done) o.copy(stats = s) else o
    }

    /** The engine packs the finer experts when it first opens them, and only the growing file tells how far it is. */
    private suspend fun showPacking(p: EngineProfile) {
        val file = model.finer ?: return
        if (p.env["TF_VK_EXP_BITS"] != "3" || p.env["TF_VK_Q2_PACK"] != "1" || store.finerMade) return
        try {
            while (!store.finerMade) {
                val how = "Packing the finer experts, once: ${gb(store.finerBytes)} of ${gb(file.bytes)}"
                chatFlow.update { it.copy(doing = how) }
                delay(SHOW_EVERY_MS)
            }
            withContext(Dispatchers.IO) { refreshStorage() }
        } finally {
            chatFlow.update { it.copy(doing = null) }
        }
    }

    private fun note(text: String?) = engineFlow.update { it.copy(note = text) }

    /** One job at a time: they all need the engine. */
    private fun begin(what: String, work: suspend CoroutineScope.() -> Unit) {
        if (job?.isActive == true) return
        if (engineHangs) {
            chatFlow.update { it.copy(error = HANGS) }
            return note(HANGS)
        }
        WorkService.begin(context, what)
        job = scope.launch(Dispatchers.IO) {
            try {
                stopAhead()
                work()
            } finally {
                idleSince = SystemClock.elapsedRealtime()
                keepReady()
                WorkService.end(context)
            }
        }
    }

    private fun logCrashes() {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            testLog.add("crash", "thread" to t.name, "trace" to e.stackTraceToString().take(TRACE_CHARS))
            next?.uncaughtException(t, e)
        }
    }

    private fun startLogReader() {
        val fd = (api as? NativeEngine)?.captureStderr() ?: return
        if (fd < 0) return
        thread(name = "antar-log", isDaemon = true) {
            ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.adoptFd(fd)).bufferedReader().forEachLine {
                log.add(it)
                // Of the reading, only where it started from: the rest would fill the log.
                val more = it.startsWith("VK_CHAT_SCORING") ||
                    (it.startsWith("VK_CHAT_READING") && log.reading?.let { r -> r.done > r.skipped } == true)
                if (!more) testLog.add("engine: $it")
                Log.i(TAG, it)
            }
        }
    }

    companion object {
        private const val TAG = "Antar"
        private const val SHOW_EVERY_MS = 500L
        private const val WAIT_MS = 3000L
        private const val TRACE_CHARS = 3000
        private const val WATCH_MS = 2000L
        private const val SAMPLE_MS = 15_000L
        private const val MEMORY_MS = 1000L

        /** The engine takes about 3,800 tokens at once; this leaves room for the question and the reply. */
        private const val FILE_SPARE = 1000
        private const val MIN_FILE_TOKENS = 100
        private const val MOST_TRACE_BYTES = 6L * 1024 * 1024
        private const val MOST_OWN_SETTINGS = 2000L
        private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
        private const val OUT_OF_STEPS = "I used all my looks for this question without finishing. Ask me to go on."
        private const val NO_MORE = "No tool can be used any more for this question."
        private const val GARBLED = "I wanted to look something up, but wrote the request in a way Antar can't read. " +
            "Please ask me again."
        private const val CHECK_AFTER_MS = 4000L
        private const val MOST_REPLY = 1024

        /** What a model that has to answer may still think, in tokens. */
        private const val NO_THOUGHT = 64
        private const val NOTES_WORK = "Noting how far it is, to make room"

        /** So many messages later, notes that were no use are tried again. */
        const val TRY_AGAIN = 6

        private const val AHEAD_AFTER_MS = 1500L
        private const val STOP_AGAIN_MS = 300L

        /** Room for a question, in tokens. */
        private const val NEXT_QUESTION = 400

        /** Android's "moderate": reading ahead would only heat the phone further. */
        private const val TOO_WARM = 2
        private const val ANSWER_NOW = "Answer the person now in plain words, from what you have. " +
            "Don't call a tool. If you could not look it up, say so first."
        private const val TRYING = "Trying..."
        private const val BUSY = "Antar is busy. Try again when it has finished."
        const val MAX_WISHES = 400
        private const val ANSWER_MS = 5 * 60_000L
        private const val MAX_REPO_BYTES = 150_000_000L
        private const val SETTLE_TRIES = 16
        private const val SETTLED_MB = 32
        private const val FREE_SLACK_MB = 512
        private const val STORAGE_BLOCK = 1 shl 20
        private const val STORAGE_BYTES = 1L shl 30

        /** Marks a model made for tests on the laptop, which lacks most of its layers. Only a debug build takes it. */
        private const val TEST_MODEL = ".test-model"

        private const val HANGS = "The engine stopped answering. Close Antar completely and open it again."

        /** On a Galaxy S26 Ultra 2,048 MB were 19% faster than 1,024, and 2,304 no faster than that. */
        private const val FULL_CACHE_MB = 2048

        private const val ALL_THERE_IS_MB = 1 shl 16
        private const val TEND_MS = 100L
        private const val CLIMATE_MS = 1000L

        /** A round is given up when the person has left Antar in the middle of it this often. */
        private const val TEST_TRIES = 3

        fun gb(bytes: Long) = "%.1f GB".format(bytes / 1e9)
    }
}

/** Download time left, from the last half minute rather than the whole run. */
class SpeedMeter {
    private val points = ArrayDeque<Pair<Long, Long>>()

    fun timeLeft(now: Long, done: Long, total: Long): String {
        points.addLast(now to done)
        while (now - points.first().first > WINDOW_MS) points.removeFirst()
        val (t0, b0) = points.first()
        if (now - t0 < MIN_MS || done <= b0) return ""
        val seconds = (total - done) / ((done - b0) * 1000.0 / (now - t0))
        val minutes = (seconds / 60).toInt()
        return when {
            minutes >= 60 -> ", about ${minutes / 60} h ${minutes % 60} min left"
            minutes >= 1 -> ", about $minutes min left"
            else -> ", under a minute left"
        }
    }

    private companion object {
        const val WINDOW_MS = 30_000L
        const val MIN_MS = 4000L
    }
}
