package com.kaaldhwani.antar.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.AddState
import com.kaaldhwani.antar.Core.Companion.gb
import com.kaaldhwani.antar.ModelEntry
import com.kaaldhwani.antar.web.Hit
import java.util.Locale

/** What the list of models can do. */
class ModelActions(
    val onSelect: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    /** An address on Hugging Face, or words to search for. */
    val onFind: (String) -> Unit = {},
    val onFolder: (Uri) -> Unit = {},
    val onFiles: (List<Uri>) -> Unit = {},
    /** Adds the model that was looked into. */
    val onAdd: () -> Unit = {}
)

/** The name of the model in use. A tap opens the list of all. */
@Composable
fun ModelTitle(
    name: String,
    style: TextStyle,
    enabled: Boolean,
    models: List<ModelEntry>,
    selected: String,
    adding: AddState,
    actions: ModelActions,
    modifier: Modifier = Modifier
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.clickable(enabled, onClickLabel = "Choose a model", role = Role.DropdownList) { open = true }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, Modifier.weight(1f, fill = false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
    }
    if (open) ModelSheet(models, selected, adding, actions, onDismiss = { open = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(
    models: List<ModelEntry>,
    selected: String,
    adding: AddState,
    actions: ModelActions,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ModelList(
            models,
            selected,
            adding,
            ModelActions(
                onSelect = {
                    actions.onSelect(it)
                    onDismiss()
                },
                onDelete = actions.onDelete,
                onFind = actions.onFind,
                onFolder = actions.onFolder,
                onFiles = actions.onFiles,
                onAdd = {
                    actions.onAdd()
                    onDismiss()
                }
            ),
            Modifier.verticalScroll(rememberScrollState()).imePadding()
        )
    }
}

@Composable
internal fun ModelList(
    models: List<ModelEntry>,
    selected: String,
    adding: AddState,
    actions: ModelActions,
    modifier: Modifier = Modifier
) {
    var deleting by remember { mutableStateOf<ModelEntry?>(null) }
    Column(modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.selectableGroup()) {
            Text(
                "Models",
                Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                style = MaterialTheme.typography.titleMedium
            )
            models.forEach { m ->
                Entry(m, m.id == selected, { actions.onSelect(m.id) }) { deleting = m }
            }
        }
        HorizontalDivider()
        AddModel(adding, actions, Modifier.padding(horizontal = 24.dp))
    }
    deleting?.let { m ->
        DeleteDialog(m, onDismiss = { deleting = null }) {
            deleting = null
            actions.onDelete(m.id)
        }
    }
}

@Composable
private fun Entry(m: ModelEntry, chosen: Boolean, onChoose: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose)
            .padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(chosen, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge)
            Small(m.about)
            Small(whereItIs(m), if (m.ready) MaterialTheme.colorScheme.primary else null)
        }
        if (m.usedBytes > 0 || m.added) {
            IconButton(onDelete) {
                Icon(Icons.Default.Delete, "Delete ${m.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun whereItIs(m: ModelEntry) = when {
    m.ready -> "On this phone" + if (m.usedBytes > 0) ", ${gb(m.usedBytes)}" else ""
    m.haveBytes >= m.downloadBytes -> "Here, not set up yet"
    m.haveBytes > 0 -> "${gb(m.haveBytes)} of ${gb(m.downloadBytes)} here"
    else -> if (m.page != null) "${gb(m.downloadBytes)} to download" else "${gb(m.downloadBytes)} to copy"
}

@Composable
private fun AddModel(adding: AddState, actions: ModelActions, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { it?.let(actions.onFolder) }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) {
        if (it.isNotEmpty()) actions.onFiles(it)
    }
    val find = { if (text.isNotBlank()) actions.onFind(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Add another model", style = MaterialTheme.typography.titleMedium)
        Small(
            "Antar can run models built like the five above or like Llama, as .safetensors files. " +
                "It looks into each one first. GGUF files don't work. For files right in Downloads, pick the files, " +
                "because Android doesn't give out that folder."
        )
        OutlinedTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth(),
            label = { Text("Name or link on Hugging Face") },
            trailingIcon = { IconButton(find) { Icon(Icons.Default.Search, "Search Hugging Face") } },
            singleLine = true,
            keyboardOptions = asTyped.copy(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { find() })
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ folder.launch(null) }) { Text("Folder on this phone") }
            OutlinedButton({ files.launch(arrayOf("*/*")) }) { Text("Files on this phone") }
        }
        val news = remember { BringIntoViewRequester() }
        val list = remember { BringIntoViewRequester() }
        Column(Modifier.bringIntoViewRequester(news), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            adding.busy?.let {
                Small(it)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            adding.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            adding.found?.let { Found(it, actions.onAdd) }
        }
        Column(Modifier.bringIntoViewRequester(list)) {
            adding.hits?.let { Hits(it, adding.others, enabled = adding.busy == null, actions.onFind) }
        }
        // The answer comes below what fits on the screen, where nobody would look for it.
        LaunchedEffect(adding.busy != null, adding.error, adding.found, adding.hits) {
            when {
                adding.busy != null || adding.error != null || adding.found != null -> news.bringIntoView()
                adding.hits != null -> list.bringIntoView()
            }
        }
    }
}

/** The model that was looked into: what it is, before anything is downloaded. */
@Composable
private fun Found(m: ModelEntry, onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Antar can run ${m.name}", style = MaterialTheme.typography.titleSmall)
        Fact(if (m.page != null) "Download" else "To copy", gb(m.downloadBytes))
        Fact("Memory while it runs", "from ${"%.1f GB".format(Locale.ENGLISH, m.memoryMb / 1024.0)}")
        if (m.licence.isNotEmpty()) Fact("Licence", m.licence)
        Small(m.about)
        Button(onAdd) { Text("Add this model") }
    }
}

@Composable
private fun Hits(hits: List<Hit>, others: Int, enabled: Boolean, onOpen: (String) -> Unit) {
    val more = if (others > 0) " $others more were found that Antar can't run." else ""
    Small(if (hits.isEmpty()) "Nothing here fits.$more" else "These may fit. Tap one to look into it.$more")
    Column {
        hits.forEach {
            Column(Modifier.fillMaxWidth().clickable(enabled) { onOpen(it.repo) }.padding(vertical = 8.dp)) {
                Text(it.repo, style = MaterialTheme.typography.bodyMedium)
                Small("%,d downloads a month".format(Locale.ENGLISH, it.downloads))
            }
        }
    }
}

@Composable
private fun DeleteDialog(m: ModelEntry, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${m.name}?") },
        text = {
            Text(
                listOfNotNull(
                    "Its files are deleted from Antar, which frees ${gb(m.usedBytes)}.".takeIf { m.usedBytes > 0 },
                    if (m.page == null) {
                        "What you picked on this phone stays."
                    } else {
                        "To use it again you have to download it again."
                    },
                    "It also leaves this list.".takeIf { m.added },
                    "Your chats stay."
                ).joinToString(" ")
            )
        },
        confirmButton = { TextButton(onDelete) { Text("Delete") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun Small(text: String, color: Color? = null) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = color ?: MaterialTheme.colorScheme.onSurfaceVariant
)
