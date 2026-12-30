package com.kaaldhwani.antar.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.Core.Companion.gb
import com.kaaldhwani.antar.ProfileChoice
import com.kaaldhwani.antar.UploadState
import com.kaaldhwani.antar.engine.PhoneProfile.Companion.BUILT_IN

/** What the upload buttons do. */
class UploadActions(
    val onModelProfile: (Uri) -> Unit = {},
    val onPhoneProfile: (Uri) -> Unit = {},
    val onAddOn: (Uri) -> Unit = {},
    val onSwitchAddOn: (Boolean) -> Unit = {},
    val onRemoveAddOn: () -> Unit = {},
    val onChooseModel: (String) -> Unit = {},
    val onChoosePhone: (String) -> Unit = {},
    val onRemoveModel: () -> Unit = {},
    val onRemovePhone: () -> Unit = {}
)

/** Profiles for the model and the phone, to upload and choose between, and an upgrade (add-on) for the model. */
@Composable
fun UploadSection(
    modelName: String,
    state: UploadState,
    enabled: Boolean,
    actions: UploadActions,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (state.upgradable) "Profiles and upgrade" else "Profiles", style = MaterialTheme.typography.titleMedium)
        Quiet("$modelName profile")
        Profiles(state.model, enabled, actions.onChooseModel, actions.onRemoveModel)
        PickButton("Upload $modelName profile", enabled, actions.onModelProfile)
        Quiet("Phone profile")
        Profiles(state.phone, enabled, actions.onChoosePhone, actions.onRemovePhone)
        PickButton("Upload phone profile", enabled, actions.onPhoneProfile)
        if (state.upgradable) Fact("Model upgrade", state.addOn?.let { if (it.on) "On" else "Off" } ?: "None")
        state.addOn?.let { a ->
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(a.on, enabled = enabled, role = Role.Switch, onValueChange = actions.onSwitchAddOn),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(a.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(a.on, onCheckedChange = null, enabled = enabled)
            }
            Quiet(
                "Changes ${a.parts} parts of the model; %.1f%% of their weights come out different. Takes ${gb(
                    state.addOnBytes
                )}.".format(a.changedPercent)
            )
            TextButton(actions.onRemoveAddOn, enabled = enabled) { Text("Remove the upgrade") }
        }
        if (state.upgradable) PickButton("Upload model upgrade", enabled, actions.onAddOn)
        state.fraction?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        state.message?.let {
            // The button pressed may be far above, or the message pushed off the screen by a new chip.
            val view = remember { BringIntoViewRequester() }
            LaunchedEffect(it) { view.bringIntoView() }
            Text(it, Modifier.bringIntoViewRequester(view), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A chip for each saved profile, the one in use marked. */
@Composable
private fun Profiles(choice: ProfileChoice, enabled: Boolean, onChoose: (String) -> Unit, onRemove: () -> Unit) {
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choice.names.forEach {
                val selected = it == choice.selected
                FilterChip(selected, { if (!selected) onChoose(it) }, { Text(it) }, enabled = enabled)
            }
        }
        if (choice.selected != BUILT_IN) {
            TextButton(onRemove, enabled = enabled) { Text("Remove \"${choice.selected}\"") }
        }
    }
}

/** Opens Android's file picker. Any type: phones rarely know .safetensors, and some call .json plain text. */
@Composable
private fun PickButton(label: String, enabled: Boolean, onPick: (Uri) -> Unit) {
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let(onPick) }
    OutlinedButton({ picker.launch(arrayOf("*/*")) }, enabled = enabled) { Text(label) }
}
