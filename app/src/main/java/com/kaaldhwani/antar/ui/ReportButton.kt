package com.kaaldhwani.antar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** [result] says where the last report went. [hasChat]: there is a conversation that could go in. */
@Composable
fun ReportButton(
    result: String?,
    hasChat: Boolean,
    onSave: (noticed: String, withChat: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ asking = true }) { Text("Download report") }
        result?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (asking) {
        ReportDialog(hasChat, onDismiss = { asking = false }) { noticed, withChat ->
            asking = false
            onSave(noticed, withChat)
        }
    }
}

@Composable
private fun ReportDialog(hasChat: Boolean, onDismiss: () -> Unit, onSave: (String, Boolean) -> Unit) {
    var noticed by rememberSaveable { mutableStateOf("") }
    var withChat by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download report") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Saves a text file in Downloads with speeds, memory, processor, heat, battery, settings and crash logs."
                )
                OutlinedTextField(
                    noticed,
                    { noticed = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("What did you notice? (optional)") },
                    keyboardOptions = asTyped,
                    minLines = 2,
                    maxLines = 5
                )
                if (hasChat) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(withChat, role = Role.Checkbox) { withChat = it },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(withChat, onCheckedChange = null, Modifier.padding(12.dp))
                        Text("Include this conversation", Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(noticed, withChat) }) { Text("Save file") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}
