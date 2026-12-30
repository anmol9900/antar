package com.kaaldhwani.antar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.ChatFilesState
import com.kaaldhwani.antar.Core.Companion.gb
import com.kaaldhwani.antar.EngineState
import com.kaaldhwani.antar.TuneState
import com.kaaldhwani.antar.bench.TestChoice
import com.kaaldhwani.antar.bench.TestResult
import com.kaaldhwani.antar.bench.TestRuns
import com.kaaldhwani.antar.engine.HeatPacer
import com.kaaldhwani.antar.engine.readBy

@Composable
fun EngineScreen(
    state: EngineState,
    tune: TuneState,
    /** Names the model in use, and opens the list of all. */
    models: @Composable () -> Unit,
    onBack: () -> Unit,
    onTest: (Set<String>) -> Unit,
    onStopTest: () -> Unit,
    onSlim: () -> Unit,
    uploads: @Composable () -> Unit,
    report: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onDeleteFiner: () -> Unit = {},
    /** The ways to the Controls page and to the versions of everything. */
    controls: @Composable () -> Unit = {},
    about: @Composable () -> Unit = {},
    /** The full test runs, so the screen has to stay on and nothing else can start. */
    fullTestRuns: Boolean = false,
    /** The full test, for a model that has it. */
    fullTest: @Composable () -> Unit = {}
) {
    var askSlim by rememberSaveable { mutableStateOf(false) }
    val awake = if (tune.running || fullTestRuns) Modifier.keepScreenOn() else Modifier
    Column(modifier.fillMaxSize().safeDrawingPadding().then(awake)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, "Back") }
            Text("Engine", style = MaterialTheme.typography.titleMedium)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            models()
            state.note?.let { Quiet(it) }
            controls()
            about()
            fullTest()
            Fact("Tuned for", state.phone)
            Fact("Model", if (state.loaded) "In memory" else "Not loaded")
            if (state.model.keepsChats) Fact("Engine for chats", state.engine.build.name)
            Fact("Antar uses", "${state.memory.residentMb} MB")
            Fact("Free memory", "${state.memory.availableMb} of ${state.totalMb} MB")
            Fact("Swapped out", "${state.memory.swappedMb} MB")
            if (state.cacheMb > 0) Fact("Expert cache", "${state.cacheMb} MB")
            Fact("Heat", HeatPacer.label(state.thermalStatus))
            Fact("Prompt reading", readBy(state.npu, state.grouped))
            state.screenFirst?.let { Fact("Phone's screen goes first", if (it) "Yes" else "Not on this phone") }
            Fact("Battery saver", if (state.batterySaver) "On (slows ${state.model.shortName})" else "Off")
            state.directReads?.let { Fact("Storage reads", if (it) "Direct" else "Through Android's cache (slower)") }
            state.stats?.let {
                Fact("Last reply", "%.1f tokens a second".format(it.tokensPerSecond))
                Fact("Last question read", "%.0f tokens a second".format(it.promptPerSecond))
            }
            if (state.model.keepsChats) {
                HorizontalDivider()
                ChatFiles(state.model.shortName, state.chatFiles)
            }
            if (!fullTestRuns) {
                HorizontalDivider()
                Tests(tune, onTest, onStopTest)
            }
            HorizontalDivider()
            uploads()
            HorizontalDivider()
            Text("Storage", style = MaterialTheme.typography.titleMedium)
            Quiet(storageLine(state))
            if (state.slimmableBytes > 0) {
                OutlinedButton({ askSlim = true }) { Text("Free ${gb(state.slimmableBytes)}") }
            }
            if (state.finerBytes > 0) {
                Quiet(
                    "The experts at 3 bits are there, but not in use. " + if (state.slimmed) {
                        "Antar can't make them again: the originals were deleted to free storage."
                    } else {
                        "Antar can make them again when you want them."
                    }
                )
                OutlinedButton(onDeleteFiner) { Text("Delete them (${gb(state.finerBytes)})") }
            }
            HorizontalDivider()
            Text("Test report", style = MaterialTheme.typography.titleMedium)
            report()
        }
    }
    if (askSlim) {
        SlimDialog(state.slimmableBytes, onDismiss = { askSlim = false }) {
            askSlim = false
            onSlim()
        }
    }
}

@Composable
private fun ChatFiles(model: String, s: ChatFilesState) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Chat memory", style = MaterialTheme.typography.titleMedium)
        Quiet("What $model has read of each chat, kept as a file, so that it doesn't read the chat again.")
        Fact("Chats kept", "${s.chats}, ${s.bytes shr 20} MB")
        Fact(
            "Check on this phone",
            when (s.proven) {
                true -> "Passed, bit for bit"
                false -> "Failed, not used"
                null -> "After the next reply"
            }
        )
        s.last?.let { Fact("Last one written", "%d tokens, %d MB in %.1f s".format(it.tokens, it.mb, it.ms / 1000.0)) }
    }
}

private fun storageLine(s: EngineState) =
    "The model takes ${gb(s.storageBytes)}." + if (s.slimmed) " Its finer experts are already emptied." else ""

/** The tests to tick, how a run is going, and what it found. */
@Composable
internal fun Tests(
    tune: TuneState,
    onTest: (Set<String>) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    first: Set<String> = setOf(TestRuns.TIMES)
) {
    var picked by rememberSaveable { mutableStateOf(first.toList()) }
    val top = remember { BringIntoViewRequester() }
    // The list closes on start, which would leave the page standing below the progress.
    LaunchedEffect(tune.running) { if (tune.running) top.bringIntoView() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Single tests", Modifier.bringIntoViewRequester(top), style = MaterialTheme.typography.titleMedium)
        if (tune.running) {
            LinearProgressIndicator(progress = { tune.fraction }, modifier = Modifier.fillMaxWidth())
            Quiet("${tune.label}. ${minutesLeft(tune.secondsLeft)}")
            Quiet("Stay on this screen. If you leave, the round you are in starts again.")
        }
        tune.results.forEach { Result(it) }
        tune.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (tune.running) {
            OutlinedButton(onStop) { Text("Stop") }
            return@Column
        }
        Quiet("They warm the phone. Let it lie free, without the charger, and keep Antar open on this screen.")
        Column {
            tune.choices.forEach { c ->
                val on = c.id in picked
                Choice(c, on) { picked = if (on) picked - c.id else picked + c.id }
            }
        }
        val seconds = tune.choices.filter { it.id in picked }.sumOf { it.seconds }
        OutlinedButton({ onTest(picked.toSet()) }, enabled = seconds > 0) {
            Text(if (seconds > 0) "Start, up to ${(seconds + 59) / 60} min" else "Pick a test")
        }
    }
}

@Composable
internal fun Result(r: TestResult) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(r.title, style = MaterialTheme.typography.titleSmall)
        r.rows.forEach { (name, value) -> Found(name, value) }
        if (r.note.isNotEmpty()) Quiet(r.note)
    }
}

/** A finding in one line, or in two when it needs words. */
@Composable
internal fun Found(name: String, value: String) {
    if (name.length + value.length <= ONE_LINE) return Fact(name, value)
    Column {
        Quiet(name)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val ONE_LINE = 42

@Composable
private fun Choice(c: TestChoice, on: Boolean, onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = { onChange() })
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(on, onCheckedChange = null)
        Column(Modifier.weight(1f)) {
            Text(c.label, style = MaterialTheme.typography.bodyMedium)
            Quiet(c.about)
        }
        Quiet("${c.minutes} min")
    }
}

internal fun minutesLeft(seconds: Int) =
    if (seconds < 60) "Under a minute left" else "About ${(seconds + 30) / 60} min left"

@Composable
private fun SlimDialog(bytes: Long, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Free ${gb(bytes)}?") },
        text = {
            Text(
                "Empties the finer experts, which the usual settings don't read. The full test and the finer " +
                    "settings on the Controls page need them, so run the full test first. To get them back you " +
                    "would have to download the model again."
            )
        },
        confirmButton = { TextButton(onConfirm) { Text("Free space") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun Fact(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            label,
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun Quiet(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
