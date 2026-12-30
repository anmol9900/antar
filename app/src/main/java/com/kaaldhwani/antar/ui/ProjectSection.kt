package com.kaaldhwani.antar.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.agent.Project
import com.kaaldhwani.antar.agent.Toolbox
import com.kaaldhwani.antar.agent.textFiles

/** The one switch that lets Antar online, with what it does and doesn't allow. */
@Composable
fun InternetSwitch(
    on: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** The model in use, if it can't go online whatever the switch says. */
    without: String? = null
) {
    Row(
        modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(20.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text("Internet", style = MaterialTheme.typography.bodyLarge)
            Text(
                if (without != null) {
                    "$without can't use the internet or projects. For that, choose Qwen 4 35B."
                } else if (on) {
                    "Qwen can ask to search the web, open a page or get a GitHub project. You allow each one. " +
                        "In a new chat Qwen may first need up to a minute to read its tool rules."
                } else {
                    "Off. Qwen can't reach anything outside this phone."
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(on, onCheckedChange = null)
    }
}

/** Who searches the web, a try of it, and the person's own key. What is typed is hidden, and a saved key is never shown again. */
@Composable
fun SearchButton(
    own: Boolean,
    tried: String?,
    onKey: (String?) -> Unit,
    onTry: () -> Unit,
    modifier: Modifier = Modifier
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    TextButton({ asking = true }, modifier) {
        Text(if (own) "Web search: your own key" else "Web search: free")
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Web search") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        Toolbox.through(own) + " Parallel and Exa may use the words to improve " +
                            "their services, so don't allow a search with private things in it."
                    )
                    Button(onTry) { Text("Try a search") }
                    tried?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text("Searches run out often? Make a free key at dashboard.exa.ai and paste it here.")
                    OutlinedTextField(
                        key,
                        { key = it },
                        placeholder = { Text("Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                }
            },
            confirmButton = {
                TextButton({
                    asking = false
                    onKey(key)
                    key = ""
                }, enabled = key.isNotBlank()) { Text("Save") }
            },
            dismissButton = {
                if (own) {
                    TextButton({
                        asking = false
                        onKey(null)
                    }) { Text("Remove key") }
                }
                TextButton({ asking = false }) { Text("Cancel") }
            }
        )
    }
}

/** Asks for the link of a GitHub project. */
@Composable
fun AddProjectButton(enabled: Boolean, internet: Boolean, onAdd: (String) -> Unit, modifier: Modifier = Modifier) {
    var asking by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf("") }
    TextButton({ asking = true }, modifier, enabled = enabled && internet) {
        Text(if (internet) "Add a GitHub project" else "Add a GitHub project (needs Internet)")
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Add a GitHub project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Its text files are copied to this phone, where Qwen can look through them. Public projects only."
                    )
                    OutlinedTextField(
                        link,
                        { link = it },
                        placeholder = { Text("github.com/owner/name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                }
            },
            confirmButton = {
                TextButton({
                    asking = false
                    onAdd(link)
                    link = ""
                }, enabled = link.isNotBlank()) { Text("Download") }
            },
            dismissButton = { TextButton({ asking = false }) { Text("Cancel") } }
        )
    }
}

/** A project on the phone: a tap opens it in the chat. */
@Composable
fun ProjectRow(
    p: Project,
    open: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onSave: (Uri) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val saver = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri -> uri?.let(onSave) }
    Row(
        modifier.fillMaxWidth().clickable(enabled, onClick = onOpen).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                p.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                textFiles(p.files),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton({ saver.launch(p.name.substringAfter('/') + ".zip") }, enabled = enabled) { Text("Save zip") }
        IconButton(onDelete, enabled = enabled) {
            Icon(Icons.Default.Delete, "Delete ${p.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
