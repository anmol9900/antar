package com.kaaldhwani.antar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.controls.ControlRow
import com.kaaldhwani.antar.controls.ControlsState
import com.kaaldhwani.antar.controls.OptionRow

/** Every setting of the model, the phone and the app: what it is set to, and who set it. */
@Composable
fun ControlsScreen(
    state: ControlsState,
    model: String,
    /** Nothing can change while the model works. */
    enabled: Boolean,
    onBack: () -> Unit,
    /** A control and the option chosen for it, or null to go back to what the profile says. */
    onSet: (String, String?) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, "Back") }
            Text("Controls", style = MaterialTheme.typography.titleMedium)
        }
        ControlList(state, model, enabled, { open = it }, onReset, Modifier.verticalScroll(rememberScrollState()))
    }
    state.rows.find { it.id == open }?.let { row ->
        ControlSheet(row, onDismiss = { open = null }) {
            onSet(row.id, it)
            open = null
        }
    }
}

@Composable
internal fun ControlList(
    state: ControlsState,
    model: String,
    enabled: Boolean,
    onOpen: (String) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Quiet(
                if (enabled) {
                    "Each setting says who set it. Tap one to change it, or to go back to what the profile says. " +
                        "After some changes $model loads again with your next question."
                } else {
                    "$model is at work. You can change these when it has finished."
                }
            )
            state.message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            WhoSets(state, enabled, onReset)
        }
        state.rows.groupBy { it.section }.forEach { (section, rows) ->
            Column {
                Text(
                    section.title,
                    Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium
                )
                rows.forEach { Control(it, enabled) { onOpen(it.id) } }
            }
        }
    }
}

/** The profiles in use, and how much of the page is the person's own. */
@Composable
private fun WhoSets(state: ControlsState, enabled: Boolean, onReset: () -> Unit) {
    var ask by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        state.profiles.forEach { (who, name) -> Fact(who, name) }
        Fact("You", settingsCount(state.yours))
        if (state.yours > 0) {
            TextButton({ ask = true }, enabled = enabled, contentPadding = PaddingValues(0.dp)) {
                Text("Take back all of mine")
            }
        }
    }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("Take back ${settingsCount(state.yours)}?") },
            text = { Text("Everything on this page then follows the profiles again.") },
            confirmButton = {
                TextButton({
                    ask = false
                    onReset()
                }) { Text("Take back") }
            },
            dismissButton = { TextButton({ ask = false }) { Text("Cancel") } }
        )
    }
}

internal fun settingsCount(n: Int) = when (n) {
    0 -> "No settings"
    1 -> "1 setting"
    else -> "$n settings"
}

@Composable
private fun Control(row: ControlRow, enabled: Boolean, onOpen: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                row.why ?: listOfNotNull(row.by, row.instead).joinToString(". "),
                color = if (row.yours) MaterialTheme.colorScheme.primary else quiet,
                style = MaterialTheme.typography.labelMedium
            )
        }
        if (row.why == null) {
            Text(
                row.value,
                Modifier.widthIn(max = 150.dp),
                color = if (row.yours) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.End
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlSheet(row: ControlRow, onDismiss: () -> Unit, onChoose: (String?) -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ControlOptions(row, onChoose, Modifier.verticalScroll(rememberScrollState()))
    }
}

/** What a control does, and what it can be set to. The profile's own value is among the choices, with its name. */
@Composable
internal fun ControlOptions(row: ControlRow, onChoose: (String?) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Quiet(row.about)
            row.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        Column(Modifier.selectableGroup().padding(top = 12.dp)) {
            row.options.forEach { o ->
                OptionLine(o, enabled = row.why == null && o.why == null) { onChoose(o.id.takeIf { o.of == null }) }
            }
        }
    }
}

@Composable
private fun OptionLine(o: OptionRow, enabled: Boolean, onChoose: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().selectable(o.chosen, enabled = enabled, role = Role.RadioButton, onClick = onChoose)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(o.chosen, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(
                o.label,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else quiet,
                style = MaterialTheme.typography.bodyLarge
            )
            val more = listOfNotNull(o.about.ifEmpty { null }, o.why).joinToString(" ")
            if (more.isNotEmpty()) Text(more, color = quiet, style = MaterialTheme.typography.labelMedium)
        }
        o.of?.let { Text(it, color = quiet, style = MaterialTheme.typography.labelMedium) }
    }
}

/** The way from the Engine page to the controls. */
@Composable
internal fun ControlsEntry(state: ControlsState, enabled: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) =
    PageEntry(
        "Controls",
        "${state.rows.size} settings for the model, the phone and the app. " +
            if (state.yours == 0) "All as the profiles say." else "${state.yours} set by you.",
        enabled,
        onOpen,
        modifier
    )

/** The way to a page of its own: its name and one line about it. */
@Composable
internal fun PageEntry(
    title: String,
    line: String,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onOpen,
        modifier.fillMaxWidth(),
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Quiet(line)
            }
            Icon(
                Icons.AutoMirrored.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
