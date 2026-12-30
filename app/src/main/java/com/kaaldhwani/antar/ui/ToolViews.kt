package com.kaaldhwani.antar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaaldhwani.antar.agent.Allow
import com.kaaldhwani.antar.agent.Asking
import com.kaaldhwani.antar.agent.Change
import com.kaaldhwani.antar.agent.ToolStep

/** What the model did before it answered: a line for each tool, and the changes it offers. */
@Composable
fun Steps(steps: List<ToolStep>, onDecide: ((Int, Change.State) -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        steps.forEachIndexed { i, s ->
            s.thoughts?.let { ThoughtCard(it) }
            if (s.said.isNotEmpty()) Reply(s.said)
            if (s.shown.isNotEmpty()) {
                Text(
                    s.shown,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            s.change?.let { c -> ChangeCard(c, onDecide?.let { decide -> { to -> decide(i, to) } }) }
        }
    }
}

/** The old lines, the new ones, and the person's choice. Without [onDecide] the reply is still being written. */
@Composable
private fun ChangeCard(c: Change, onDecide: ((Change.State) -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(vertical = 14.dp)
    ) {
        Text(
            if (c.old.isBlank()) "New file: ${c.path}" else "Change to ${c.path}",
            Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            style = MaterialTheme.typography.bodyMedium
        )
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 21.sp)
            Column {
                if (c.old.isNotBlank()) {
                    Text(marked(c.old, "- "), color = MaterialTheme.colorScheme.error, style = style)
                }
                Text(marked(c.new, "+ "), color = CODE, style = style)
            }
        }
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), Arrangement.spacedBy(8.dp)) {
            when (c.state) {
                Change.State.OFFERED -> {
                    Button({
                        onDecide?.invoke(Change.State.MADE)
                    }, enabled = onDecide != null) { Text("Make this change") }
                    TextButton({ onDecide?.invoke(Change.State.REFUSED) }, enabled = onDecide != null) { Text("No") }
                }

                Change.State.MADE -> {
                    Text("Made", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    if (c.old.isBlank() || c.new.isNotBlank()) {
                        TextButton({
                            onDecide?.invoke(Change.State.OFFERED)
                        }, enabled = onDecide != null) { Text("Undo") }
                    }
                }

                Change.State.REFUSED -> Text("Not made", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun marked(text: String, mark: String) = text.lines().joinToString("\n") { mark + it }

/** Qwen wants to go online: what for, exactly where, and the person's answer. */
@Composable
fun AskingCard(asking: Asking, onAnswer: (Allow) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(asking.what, style = MaterialTheme.typography.titleMedium)
        Text(asking.detail, style = MaterialTheme.typography.bodyMedium)
        if (asking.through.isNotEmpty()) {
            Text(
                asking.through,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onAnswer(Allow.ONCE) }) { Text("Allow once") }
            OutlinedButton({ onAnswer(Allow.NO) }) { Text("Don't allow") }
        }
        Column {
            TextButton({ onAnswer(Allow.QUESTION) }) { Text("Allow all for this question") }
            TextButton({ onAnswer(Allow.SITE) }) { Text("Allow ${asking.site} in this chat") }
        }
    }
}
