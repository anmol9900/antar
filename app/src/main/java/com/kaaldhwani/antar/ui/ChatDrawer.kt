package com.kaaldhwani.antar.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.DrawerState

class DrawerActions(
    val onNewChat: () -> Unit = {},
    val onOpenChat: (String) -> Unit = {},
    val onDeleteChat: (String) -> Unit = {},
    val onAttachFile: (String) -> Unit = {},
    val onDeleteFile: (String) -> Unit = {},
    val onInternet: (Boolean) -> Unit = {},
    val onSearchKey: (String?) -> Unit = {},
    val onTrySearch: () -> Unit = {},
    val onAddProject: (String) -> Unit = {},
    val onOpenProject: (String) -> Unit = {},
    val onSaveProject: (String, Uri) -> Unit = { _, _ -> },
    val onDeleteProject: (String) -> Unit = {}
)

private class Deleting(val name: String, val what: String, val action: () -> Unit)

/** Saved conversations, and the files that were attached before. A tap opens the one and attaches the other. */
@Composable
fun ChatDrawer(
    state: DrawerState,
    openId: String,
    openProject: String?,
    enabled: Boolean,
    actions: DrawerActions,
    modifier: Modifier = Modifier
) {
    var deleting by remember { mutableStateOf<Deleting?>(null) }
    ModalDrawerSheet(modifier) {
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Row(
                    Modifier.fillMaxWidth().clickable(enabled, onClick = actions.onNewChat).padding(20.dp, 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, null, Modifier.padding(end = 12.dp))
                    Text("New chat", style = MaterialTheme.typography.titleMedium)
                }
            }
            item { InternetSwitch(state.internet, actions.onInternet, without = state.without) }
            if (state.internet && state.without == null) {
                item {
                    SearchButton(
                        state.ownSearchKey,
                        state.searchTest,
                        actions.onSearchKey,
                        actions.onTrySearch,
                        Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
            item { Heading("Conversations") }
            if (state.chats.isEmpty()) item { Nothing("Your conversations will be kept here.") }
            items(state.chats, key = { "chat-${it.id}" }) { c ->
                Entry(c.title, ago(c.updated), c.id == openId, enabled, { actions.onOpenChat(c.id) }) {
                    deleting = Deleting(c.title, "conversation") { actions.onDeleteChat(c.id) }
                }
            }
            item { Heading("GitHub projects") }
            items(state.projects, key = { "project-${it.id}" }) { p ->
                ProjectRow(
                    p,
                    open = p.id == openProject,
                    enabled = enabled,
                    onOpen = { actions.onOpenProject(p.id) },
                    onSave = { actions.onSaveProject(p.id, it) },
                    onDelete = {
                        deleting = Deleting(p.name, "project") { actions.onDeleteProject(p.id) }
                    }
                )
            }
            state.message?.let { item { Nothing(it) } }
            item {
                AddProjectButton(enabled, state.internet, actions.onAddProject, Modifier.padding(horizontal = 8.dp))
            }
            item { Heading("Files") }
            if (state.files.isEmpty()) item { Nothing("Files you attach will be kept here, to use again.") }
            items(state.files, key = { "file-${it.id}" }) { f ->
                Entry(f.name, "${size(f.bytes)}, ${ago(f.added)}", false, enabled, { actions.onAttachFile(f.id) }) {
                    deleting = Deleting(f.name, "file") { actions.onDeleteFile(f.id) }
                }
            }
        }
    }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this ${d.what}?") },
            text = { Text("\"${d.name}\" will be deleted from Antar. This can't be undone.") },
            confirmButton = {
                TextButton({
                    d.action()
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Entry(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled, onClick = onClick).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onDelete, enabled = enabled) {
            Icon(Icons.Default.Delete, "Delete $title", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun Nothing(text: String) {
    Text(
        text,
        Modifier.padding(20.dp, 6.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private fun ago(time: Long): String {
    val now = System.currentTimeMillis()
    if (now - time < DateUtils.MINUTE_IN_MILLIS) return "just now"
    return DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

private fun size(bytes: Long) = if (bytes < 1000) "$bytes bytes" else "%,d KB".format(bytes / 1000)
