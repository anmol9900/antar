package com.kaaldhwani.antar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.Core.Companion.gb
import com.kaaldhwani.antar.ModelEntry
import com.kaaldhwani.antar.SetupState
import com.kaaldhwani.antar.models.SetupStage

@Composable
fun SetupScreen(
    state: SetupState,
    /** Names the model in use, and opens the list of all. */
    models: @Composable () -> Unit,
    about: ModelEntry?,
    mobileData: Boolean,
    onMobileData: (Boolean) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    report: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text("Put a model on this phone", style = MaterialTheme.typography.headlineSmall)
        models()
        about?.let {
            val from = it.page?.let { page -> "From $page. " }.orEmpty()
            val licence = if (it.licence.isEmpty()) "" else "Licence: ${it.licence}."
            Text("${it.about}\n\n$from$licence".trim(), style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            if (state.copying) {
                "It is copied into Antar once. The files you picked stay as they are, and you can delete them afterwards."
            } else {
                "It downloads once, over Wi-Fi. After that it runs without a connection, and your chats stay here."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        state.stages.forEach { StageRow(it, state) }
        if (state.neededBytes > 0) {
            val short = state.neededBytes > state.freeBytes
            Text(
                "Needs ${gb(state.neededBytes)} free, and this phone has ${gb(state.freeBytes)}." +
                    if (short) " Free some space first." else "",
                style = MaterialTheme.typography.bodyMedium,
                color = if (short) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!state.copying) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Also use mobile data", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = mobileData, onCheckedChange = onMobileData)
            }
        }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        SetupButton(state, onStart, onPause)
        report()
    }
}

@Composable
private fun SetupButton(state: SetupState, onStart: () -> Unit, onPause: () -> Unit) {
    val wide = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    when {
        !state.running -> Button(onStart, wide, enabled = state.neededBytes <= state.freeBytes) {
            val begun = state.fraction > 0f || state.stage != SetupStage.DOWNLOAD
            Text(
                if (begun) {
                    "Carry on"
                } else if (state.copying) {
                    "Start copying"
                } else {
                    "Start download"
                }
            )
        }

        // The engine's own packing step can't stop halfway; leaving it alone is quicker than starting it over.
        state.stage == SetupStage.PACK || state.stage == SetupStage.CHECK -> Unit

        else -> OutlinedButton(onPause, wide) { Text("Pause") }
    }
}

@Composable
private fun StageRow(stage: SetupStage, state: SetupState) {
    val current = stage == state.stage
    val done = stage < state.stage
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (done) {
            Icon(
                Icons.Default.Check,
                contentDescription = "Done",
                Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        } else {
            Spacer(Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (stage == SetupStage.DOWNLOAD && state.copying) "Copy the model" else stage.label,
                style = MaterialTheme.typography.titleMedium,
                color = if (current || done) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (current && (state.running || state.fraction > 0f)) {
                if (state.running && state.fraction == 0f) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
                }
                if (state.detail.isNotEmpty()) {
                    Text(
                        state.detail,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
