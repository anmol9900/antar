package com.kaaldhwani.antar.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaaldhwani.antar.ChatState
import com.kaaldhwani.antar.Core
import com.kaaldhwani.antar.EngineState
import com.kaaldhwani.antar.UploadState
import com.kaaldhwani.antar.bench.FullState
import kotlinx.coroutines.launch

@Composable
fun AntarRoot(core: Core, onStartSetup: () -> Unit, modifier: Modifier = Modifier) {
    val setup by core.setup.collectAsStateWithLifecycle()
    val engine by core.engine.collectAsStateWithLifecycle()
    val chat by core.chat.collectAsStateWithLifecycle()
    val tune by core.tune.collectAsStateWithLifecycle()
    val full by core.fullTest.collectAsStateWithLifecycle()
    val reportResult by core.reportResult.collectAsStateWithLifecycle()
    val uploads by core.uploads.collectAsStateWithLifecycle()
    val models by core.models.collectAsStateWithLifecycle()
    val adding by core.adding.collectAsStateWithLifecycle()
    val controls by core.controlsState.collectAsStateWithLifecycle()
    val about by core.about.collectAsStateWithLifecycle()
    var showEngine by rememberSaveable { mutableStateOf(false) }
    var showControls by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var mobileData by remember { mutableStateOf(core.allowMobileData) }

    val report = @Composable {
        ReportButton(reportResult, hasChat = chat.chat.messages.isNotEmpty(), onSave = core::saveReport)
    }

    val uploadSection = @Composable {
        UploadSection(
            engine.model.name,
            uploads,
            enabled = !tune.running && !full.running && !chat.writing && uploads.fraction == null,
            actions = remember(core) {
                UploadActions(
                    onModelProfile = core::uploadModelProfile,
                    onPhoneProfile = core::uploadPhoneProfile,
                    onAddOn = core::uploadAddOn,
                    onSwitchAddOn = core::switchAddOn,
                    onRemoveAddOn = core::removeAddOn,
                    onChooseModel = core::chooseModelProfile,
                    onChoosePhone = core::choosePhoneProfile,
                    onRemoveModel = core::removeModelProfile,
                    onRemovePhone = core::removePhoneProfile
                )
            }
        )
    }

    val modelActions = remember(core) {
        ModelActions(
            core::selectModel,
            core::deleteModel,
            core::findModel,
            core::findInFolder,
            core::findInFiles,
            core::addFound
        )
    }
    val title = @Composable { style: TextStyle, enabled: Boolean ->
        ModelTitle(engine.model.name, style, enabled, models, engine.model.id, adding, modelActions)
    }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            !setup.ready -> SetupScreen(
                state = setup,
                models = { title(MaterialTheme.typography.titleLarge, !setup.running) },
                about = models.find { it.id == setup.model.id },
                mobileData = mobileData,
                onMobileData = {
                    mobileData = it
                    core.setAllowMobileData(it)
                },
                onStart = onStartSetup,
                onPause = core::pause,
                report = report
            )

            showControls -> {
                BackHandler { showControls = false }
                ControlsScreen(
                    controls,
                    engine.model.shortName,
                    enabled = !tune.running && !full.running && !chat.writing && uploads.fraction == null,
                    onBack = { showControls = false },
                    onSet = core::setControl,
                    onReset = core::resetControls
                )
            }

            showAbout -> {
                BackHandler { showAbout = false }
                AboutScreen(about.parts, onBack = { showAbout = false })
            }

            showEngine -> {
                BackHandler { showEngine = false }
                LaunchedEffect(engine.engine) { core.readAbout() }
                val busy = tune.running || chat.writing || uploads.fraction != null
                EngineScreen(
                    state = engine,
                    tune = tune,
                    models = { title(MaterialTheme.typography.headlineSmall, !busy && !full.running) },
                    onBack = { showEngine = false },
                    onTest = core::startTests,
                    onStopTest = core::pause,
                    onSlim = core::slim,
                    onDeleteFiner = core::deleteFiner,
                    uploads = uploadSection,
                    report = report,
                    controls = {
                        ControlsEntry(controls, enabled = !busy && !full.running, onOpen = { showControls = true })
                    },
                    about = {
                        PageEntry("About Antar", about.line, enabled = true, onOpen = { showAbout = true })
                    },
                    fullTestRuns = full.running,
                    fullTest = {
                        if (engine.model.keepsChats) FullTestPart(core, engine, full, busy, uploads)
                    }
                )
            }

            else -> ChatWithDrawer(core, chat, engine, controls.numbers, onOpenEngine = { showEngine = true }) {
                title(MaterialTheme.typography.titleMedium, !chat.writing)
            }
        }
    }
}

@Composable
private fun FullTestPart(core: Core, engine: EngineState, full: FullState, busy: Boolean, uploads: UploadState) {
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FullTestCard(
            full,
            core.fullTestMinutes,
            fullTestObstacle(busy, engine.batteryPercent, engine.batterySaver),
            remember(core) { FullTestActions(core::goOnWithFullTest, core::pauseFullTest, core::startFullTestOver) },
            addOn = uploads.addOn?.on == true,
            unpacked = core.canPackFiner
        )
        HorizontalDivider()
    }
}

@Composable
private fun ChatWithDrawer(
    core: Core,
    chat: ChatState,
    engine: EngineState,
    numbers: Boolean,
    onOpenEngine: () -> Unit,
    models: @Composable () -> Unit
) {
    val saved by core.drawer.collectAsStateWithLifecycle()
    val answers by core.answers.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // The keyboard would stay attached to the message box behind the drawer and take the Back button for itself.
    val focus = LocalFocusManager.current
    LaunchedEffect(drawer.targetValue) { if (drawer.targetValue == DrawerValue.Open) focus.clearFocus() }
    fun closeAnd(act: () -> Unit) {
        act()
        scope.launch { drawer.close() }
    }
    ModalNavigationDrawer(
        drawerContent = {
            ChatDrawer(
                saved,
                openId = chat.chat.id,
                openProject = chat.chat.project,
                enabled = !chat.writing,
                actions = DrawerActions(
                    onNewChat = { closeAnd(core::newChat) },
                    onOpenChat = { closeAnd { core.openChat(it) } },
                    onDeleteChat = core::deleteChat,
                    onAttachFile = { closeAnd { core.attachSaved(it) } },
                    onDeleteFile = core::deleteFile,
                    onInternet = core::setInternet,
                    onSearchKey = core::setSearchKey,
                    onTrySearch = core::trySearch,
                    onAddProject = core::addProject,
                    onOpenProject = { closeAnd { core.openProject(it) } },
                    onSaveProject = core::exportProject,
                    onDeleteProject = core::deleteProject
                )
            )
        },
        drawerState = drawer
    ) {
        ChatScreen(
            state = chat,
            engine = engine,
            onSend = core::send,
            onTyping = core::prepare,
            onStop = core::stopReply,
            onNewChat = core::newChat,
            onOpenDrawer = { scope.launch { drawer.open() } },
            onOpenEngine = onOpenEngine,
            onAttach = core::attach,
            onDetach = core::detach,
            onDismissError = core::clearError,
            project = saved.projects.find { it.id == chat.chat.project }?.name,
            onCloseProject = core::closeProject,
            onShow = core::shown,
            internet = saved.internet && engine.model.tools,
            onAnswer = core::answerAsking,
            onDecide = core::decide,
            answers = answers,
            answerActions = remember(core) {
                AnswerActions(core::setThinking, core::setStyle, core::setWishes, core::answerNow, core::setContext)
            },
            numbers = numbers,
            models = models
        )
    }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
}
