package com.kaaldhwani.antar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.engine.Thoughts

/** The model thinking: how much of its limit it has used, how fast, and the thought it is on. */
@Composable
fun ThinkingCard(thoughts: Thoughts, limit: Int, onAnswerNow: () -> Unit, modifier: Modifier = Modifier) {
    var asked by remember { mutableStateOf(false) }
    val part = (thoughts.tokens.toFloat() / limit.coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Thinking", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(
                "%d s".format(thoughts.seconds.toInt()),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace
            )
        }
        LinearProgressIndicator(progress = { part }, modifier = Modifier.fillMaxWidth())
        val speed = if (thoughts.seconds >= 2) ", %.1f a second".format(thoughts.tokens / thoughts.seconds) else ""
        Small("%,d tokens, %,d at most".format(thoughts.tokens, limit) + speed)
        val tail = thoughts.text.trim().takeLast(TAIL).let { if (it.length == TAIL) it.substringAfter(' ') else it }
        if (tail.isNotEmpty()) Text(tail, style = MaterialTheme.typography.bodySmall, minLines = 3, maxLines = 5)
        TextButton(
            {
                asked = true
                onAnswerNow()
            },
            enabled = !asked,
            contentPadding = PaddingValues(0.dp)
        ) { Text(if (asked) "Finishing the thought" else "Answer now") }
    }
}

/** What the model thought, folded away above its answer. */
@Composable
fun ThoughtCard(thoughts: Thoughts, modifier: Modifier = Modifier, startOpen: Boolean = false) =
    Folded(thoughtLine(thoughts), "the thinking", thoughts.text, modifier, startOpen)

/** Stands where the model's own notes begin to take the place of what is above. */
@Composable
fun NotesCard(notes: String, modifier: Modifier = Modifier, startOpen: Boolean = false) =
    Folded("The model now knows what is above from its notes", "the notes", notes, modifier, startOpen)

@Composable
private fun Folded(
    line: String,
    what: String,
    text: String,
    modifier: Modifier = Modifier,
    startOpen: Boolean = false
) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Column(
        modifier.fillMaxWidth()
            .clickable(onClickLabel = if (open) "Hide $what" else "Show $what") { open = !open },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            line + if (open) ". Tap to hide." else ". Tap to read.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary
        )
        if (open) {
            SelectionContainer {
                Text(
                    text.trim(),
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

internal fun thoughtLine(t: Thoughts): String {
    val how = when (t.ended) {
        Thoughts.Ended.ITSELF -> ""
        Thoughts.Ended.BUDGET -> ", up to its limit"
        Thoughts.Ended.ASKED -> ", until you asked for the answer"
        Thoughts.Ended.STOPPED -> ", then it was stopped"
        Thoughts.Ended.REPEATED -> ", until it began to repeat itself"
    }
    return "Thought for %d s, %,d tokens".format(t.seconds.toInt(), t.tokens) + how
}

@Composable
private fun Small(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

private const val TAIL = 220
