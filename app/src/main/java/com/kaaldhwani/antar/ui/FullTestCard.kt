package com.kaaldhwani.antar.ui

import android.os.Process
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.bench.FullState
import com.kaaldhwani.antar.bench.FullState.Phase
import com.kaaldhwani.antar.bench.FullTest

class FullTestActions(val onGoOn: () -> Unit, val onPause: () -> Unit, val onStartOver: () -> Unit)

/**
 * The one long test, with its pause button. [obstacle]: why it can't start now, in words for the person.
 * [addOn]: one is on, which the test leaves out.
 */
@Composable
internal fun FullTestCard(
    s: FullState,
    minutes: Int,
    obstacle: String?,
    actions: FullTestActions,
    modifier: Modifier = Modifier,
    addOn: Boolean = false,
    /** The experts at 3 bits could have a file of their own, and have none yet. */
    unpacked: Boolean = false
) {
    var askAgain by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Full test", style = MaterialTheme.typography.titleMedium)
        when (s.phase) {
            Phase.NEW -> {
                Quiet(
                    "Speed, answers, thinking, long chats and heat in one round of about $minutes minutes. Pause " +
                        "whenever you like: it stops at that word and goes on from there later, even if you close " +
                        "Antar in between. So you can do it in short spans."
                )
                Quiet("Best with 50% battery or more, off the charger, and the phone lying free.")
                if (unpacked) {
                    Quiet(
                        "To test the experts at 3 bits at their full speed, first choose \"3 bits, careful\" under " +
                            "Controls and send one message, so that Antar can pack them. That is up to you: without " +
                            "it the test still finds how good they are."
                    )
                }
                if (addOn) Quiet("It leaves your add-on out, to test the model itself. Your chats keep it.")
            }

            Phase.DONE -> Quiet("Finished. Save the test report below and send it.")

            Phase.HUNG -> Quiet(
                "The engine stopped answering. Close Antar and open it again. Then press Go on: the test leaves that " +
                    "part out."
            )

            else -> Progress(s)
        }
        s.note?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Buttons(s.phase, minutes, obstacle, actions) { askAgain = true }
        s.results.forEach { Result(it) }
    }
    if (askAgain) {
        AlertDialog(
            onDismissRequest = { askAgain = false },
            title = { Text("Start over?") },
            text = { Text("This throws away what the full test has found so far.") },
            confirmButton = {
                TextButton({
                    askAgain = false
                    actions.onStartOver()
                }) { Text("Start over") }
            },
            dismissButton = { TextButton({ askAgain = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Progress(s: FullState) {
    val left = minutesLeft(s.secondsLeft)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
        if (s.label.isNotEmpty()) Text(s.label, style = MaterialTheme.typography.bodyMedium)
        Quiet(
            when (s.phase) {
                Phase.RUNNING -> listOf(s.doing, left).filter { it.isNotEmpty() }.joinToString(". ")
                Phase.PAUSING -> "Pausing. It keeps everything it has so far."
                Phase.COOLING -> "Cooling down. $left"
                else -> "Paused. $left"
            }
        )
        if (s.phase == Phase.RUNNING) Quiet("Stay on this screen. If you leave, the test pauses by itself.")
    }
}

@Composable
private fun Buttons(phase: Phase, minutes: Int, obstacle: String?, actions: FullTestActions, onAskAgain: () -> Unit) {
    val activity = LocalActivity.current
    when (phase) {
        Phase.NEW -> Button(actions.onGoOn, enabled = obstacle == null) { Text("Start, about $minutes min") }

        Phase.RUNNING, Phase.COOLING -> Button(actions.onPause) { Text("Pause") }

        Phase.PAUSING -> Button({}, enabled = false) { Text("Pausing") }

        Phase.PAUSED -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(actions.onGoOn, enabled = obstacle == null) { Text("Go on") }
            OutlinedButton(onAskAgain) { Text("Start over") }
        }

        Phase.DONE -> OutlinedButton(onAskAgain) { Text("Start over") }

        Phase.HUNG -> Button({
            activity?.finishAndRemoveTask()
            Process.killProcess(Process.myPid())
        }) { Text("Close Antar") }
    }
    if (obstacle != null && (phase == Phase.NEW || phase == Phase.PAUSED)) Quiet(obstacle)
}

/** Why the full test can't start now. */
internal fun fullTestObstacle(busy: Boolean, batteryPercent: Int?, batterySaver: Boolean): String? = when {
    busy -> "Antar is busy with something else. Wait until it has finished."

    batterySaver -> "Turn off Android's battery saver first. It slows the phone."

    batteryPercent != null && batteryPercent < FullTest.CHARGED ->
        "The battery is at $batteryPercent%. Charge it to ${FullTest.CHARGED}% or more, then take the phone off the charger."

    else -> null
}
