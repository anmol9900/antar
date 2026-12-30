package com.kaaldhwani.antar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.AnswerState
import com.kaaldhwani.antar.Core
import com.kaaldhwani.antar.agent.Kinds
import com.kaaldhwani.antar.models.ThinkLevel
import kotlin.math.ceil

/** What the person can change about how the model answers. */
class AnswerActions(
    val onThinking: (String?) -> Unit = {},
    val onStyle: (String) -> Unit = {},
    val onWishes: (String) -> Unit = {},
    val onAnswerNow: () -> Unit = {},
    val onContext: (Int) -> Unit = {}
)

/** Says how the next question will be answered, and opens the choices. */
@Composable
fun AnswerButton(
    state: AnswerState,
    /** The level of the open chat. */
    level: String?,
    /** The chat has begun: another level means that the model reads all of it again. */
    begun: Boolean,
    enabled: Boolean,
    /** Tokens a second in the last reply. */
    speed: Double?,
    actions: AnswerActions,
    modifier: Modifier = Modifier
) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (state.model.isEmpty()) return
    TextButton(
        { open = true },
        modifier,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
    ) { Text(answerLine(state, level), style = MaterialTheme.typography.labelLarge) }
    if (open) AnswerSheet(state, level, begun, speed, actions, onDismiss = { open = false })
}

internal fun answerLine(state: AnswerState, level: String?): String {
    val style = state.styles.find { it.id == state.style }
    val thinking = "Thinking: " + when (level) {
        Kinds.AUTO -> "by the question"
        else -> state.levels.find { it.id == level }?.name?.lowercase() ?: "off"
    }
    return listOfNotNull(
        thinking.takeIf { state.levels.isNotEmpty() },
        style?.name?.takeIf { style != state.styles.first() },
        "your wishes".takeIf { state.wishes.isNotEmpty() }
    ).joinToString(", ").ifEmpty { "Your wishes" }.replaceFirstChar(Char::uppercase)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnswerSheet(
    state: AnswerState,
    level: String?,
    begun: Boolean,
    speed: Double?,
    actions: AnswerActions,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        AnswerChoices(
            state,
            level,
            begun,
            speed,
            actions,
            Modifier.verticalScroll(rememberScrollState()).imePadding()
        )
    }
}

@Composable
internal fun AnswerChoices(
    state: AnswerState,
    level: String?,
    begun: Boolean,
    speed: Double?,
    actions: AnswerActions,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (state.levels.isNotEmpty()) {
            Group("Thinking before the answer") {
                Choice("Off", "Answers at once.", level == null) { actions.onThinking(null) }
                Choice("By the question", BY_QUESTION, level == Kinds.AUTO) { actions.onThinking(Kinds.AUTO) }
                state.levels.forEach {
                    Choice(it.name, "${it.about} ${thinkingTime(it, speed)}", level == it.id) {
                        actions.onThinking(it.id)
                    }
                }
                if (begun) {
                    Note(
                        "If you change this, ${state.model} first reads this chat again, " +
                            "which can take a minute or more."
                    )
                }
            }
        }
        if (state.contexts.size > 1) {
            Group("Length of a chat") {
                state.contexts.forEachIndexed { i, tokens ->
                    Choice(if (i == 0) "Usual" else "Long", chatLength(tokens, i > 0), state.context == tokens) {
                        actions.onContext(tokens)
                    }
                }
                Note("${state.model} loads again when you change this, and reads the chat again.")
            }
        }
        if (state.styles.isNotEmpty()) {
            Group("Choice of words") {
                state.styles.forEach { Choice(it.name, it.about, state.style == it.id) { actions.onStyle(it.id) } }
            }
        }
        Wishes(state.model, state.wishes, actions.onWishes)
    }
}

private const val BY_QUESTION =
    "Antar picks when a chat begins: none for quick things, short for most, long for sums, code and plans."

/** About 0.7 words to a token, in round numbers. */
internal fun chatLength(tokens: Int, long: Boolean): String {
    val words = "About %,d words, with the thinking.".format(tokens * 7 / 10 / 500 * 500)
    return if (long) "$words Slower towards the end; the Maximum thinking gets twice the room." else words
}

/** The longest it may take, at the speed of this phone. */
internal fun thinkingTime(level: ThinkLevel, speed: Double?): String {
    val minutes = ceil(level.tokens / (speed?.takeIf { it > 1 } ?: TYPICAL_WRITING) / 30) / 2
    val n = if (minutes % 1 == 0.0) "${minutes.toInt()}" else "$minutes"
    return "Up to $n min."
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(Modifier.selectableGroup()) {
        Text(title, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun Choice(name: String, about: String, chosen: Boolean, onChoose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(chosen, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(
                about,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Wishes(model: String, saved: String, onSave: (String) -> Unit) {
    var text by rememberSaveable(saved) { mutableStateOf(saved) }
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your wishes for every answer", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            text,
            { text = it.take(Core.MAX_WISHES) },
            Modifier.fillMaxWidth(),
            placeholder = { Text("Short answers in plain words. Hindi lyrics in Devanagari.") },
            minLines = 2,
            maxLines = 5,
            keyboardOptions = asTyped
        )
        if (text.trim() != saved) {
            TextButton({ onSave(text) }, contentPadding = PaddingValues(0.dp)) {
                Text(if (text.isBlank()) "Remove" else "Save")
            }
        } else if (saved.isNotEmpty()) {
            Text(
                "Saved. $model is told with your next question.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

/** Tokens a second, measured on a Galaxy S26 Ultra. */
private const val TYPICAL_WRITING = 8.0
