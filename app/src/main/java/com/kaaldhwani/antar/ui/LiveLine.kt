package com.kaaldhwani.antar.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.ChatState
import kotlinx.coroutines.delay

/** What goes on in a chat right now. [detail]: a number or two about it. */
data class Live(val what: String, val detail: String = "")

/**
 * [typing]: letters still come up on screen. That goes on for a while after the model wrote them, and while it thinks
 * on. [loaded]: the model is in memory. Null: nothing goes on.
 */
fun live(state: ChatState, typing: Boolean, loaded: Boolean): Live? {
    val thought = state.thoughts?.let { "%,d tokens thought".format(it.tokens) }.orEmpty()
    val reading = state.reading
    return when {
        !state.writing -> Live("Typing").takeIf { typing }
        state.asking != null -> Live("Waiting for your answer")
        state.resting && typing -> Live(if (state.doing == null) "Typing, and thinking on" else "Typing", thought)
        state.doing != null -> Live(state.doing)
        !state.draft.isNullOrBlank() -> Live("Typing")
        state.thoughts != null -> Live(if (state.parts.isEmpty()) "Thinking" else "Thinking on", thought)
        state.parts.isNotEmpty() -> Live("Thinking on")
        reading != null && reading.percent < 100 -> Live("Reading", "${reading.percent}%")
        reading != null -> Live("Finding the first word")
        state.steps.isNotEmpty() -> Live("Reading what it found")
        loaded -> Live("Reading")
        else -> Live("Loading the model")
    }
}

/** Under the conversation for as long as something goes on. Slow steps: the graphics chip is busy with the model. */
@Composable
fun LiveLine(now: Live, modifier: Modifier = Modifier) {
    val since = remember { SystemClock.elapsedRealtime() }
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(STEP_MS)
            step++
        }
    }
    // Read with every step, so that the time goes on when nothing else changes.
    val seconds = if (step == 0) 0 else (SystemClock.elapsedRealtime() - since) / 1000
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(8.dp).alpha(if (step % 2 == 0) 1f else 0.35f)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
        )
        Text(
            now.what + ".".repeat(step % 3 + 1),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val beside = listOf(now.detail, if (seconds > 0) took(seconds) else "").filter { it.isNotEmpty() }
        Text(
            beside.joinToString(", "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

internal fun took(seconds: Long) = if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"

private const val STEP_MS = 450L
