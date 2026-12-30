package com.kaaldhwani.antar.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.AnswerState
import com.kaaldhwani.antar.ChatState
import com.kaaldhwani.antar.EngineState
import com.kaaldhwani.antar.R
import com.kaaldhwani.antar.agent.Allow
import com.kaaldhwani.antar.agent.Change
import com.kaaldhwani.antar.agent.Checked
import com.kaaldhwani.antar.agent.Checks
import com.kaaldhwani.antar.agent.Rating
import com.kaaldhwani.antar.engine.ChatFile
import com.kaaldhwani.antar.engine.ChatMessage
import com.kaaldhwani.antar.engine.ReplyEnd
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.Thoughts
import kotlin.math.roundToInt

@Composable
fun ChatScreen(
    state: ChatState,
    engine: EngineState,
    onSend: (String) -> Unit,
    /** The person has begun to type. */
    onTyping: () -> Unit,
    onStop: () -> Unit,
    onNewChat: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenEngine: () -> Unit,
    onAttach: (Uri) -> Unit,
    onDetach: (String) -> Unit,
    onDismissError: () -> Unit,
    /** The name of the GitHub project that is open in this chat. */
    project: String?,
    onCloseProject: () -> Unit,
    internet: Boolean,
    onAnswer: (Allow) -> Unit,
    onDecide: (message: Int, step: Int, to: Change.State) -> Unit,
    answers: AnswerState,
    answerActions: AnswerActions,
    modifier: Modifier = Modifier,
    /** The last letter came on screen this many seconds after the model wrote it; the longest pause in the text. */
    onShow: (Double, Double) -> Unit = { _, _ -> },
    /** Shows the engine's numbers under the last reply. */
    numbers: Boolean = true,
    /** Names the model in use, and opens the list of all. */
    models: @Composable () -> Unit = {}
) {
    Column(modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onOpenDrawer) { Icon(Icons.Default.Menu, "Saved chats and files") }
            Box(Modifier.weight(1f)) { models() }
            if (internet) Faint("Internet on")
            IconButton(onNewChat, enabled = !state.writing) { Icon(Icons.Default.Add, "New chat") }
            IconButton(onOpenEngine) { Icon(Icons.Default.Settings, "Engine") }
        }
        val check = { onSend(CHECK) }.takeIf { internet && !state.writing }
        val goOn = { onSend(GO_ON) }.takeIf { !state.writing }
        val fix = { c: Checked -> onSend(Checks.fix(c)) }.takeIf { !state.writing }
        val limit = state.limit.takeIf { it > 0 }
            ?: answers.levels.find { it.id == state.chat.thinking }?.tokens ?: 0
        val thinking = @Composable { t: Thoughts -> ThinkingCard(t, limit, answerActions.onAnswerNow) }
        Messages(
            state,
            engine,
            internet,
            onDecide,
            MessageActions(check, goOn, fix),
            thinking,
            onShow,
            numbers,
            Modifier.weight(1f)
        )
        state.asking?.let { AskingCard(it, onAnswer, Modifier.padding(horizontal = 12.dp)) }
        state.error?.let {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    it,
                    Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(onDismissError) { Text("OK") }
            }
        }
        project?.let {
            val about = "${engine.model.shortName} can" + if (engine.model.tools) "" else "'t"
            Removable(it, "$about look through this project", "Close $it", enabled = !state.writing, onCloseProject)
        }
        if (engine.batterySaver) {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Faint("Battery saver is on. Replies are slower and the phone may stutter.")
            }
        }
        state.files.forEach { Attached(it, engine.stats, onDetach) }
        val begun = state.chat.messages.isNotEmpty()
        AnswerButton(
            answers,
            level = if (begun) state.chat.thinking else answers.level,
            begun = begun,
            enabled = !state.writing,
            speed = engine.stats?.tokensPerSecond,
            actions = answerActions,
            modifier = Modifier.padding(start = 8.dp)
        )
        Composer(state.writing, state.files.isNotEmpty(), onSend, onTyping, onStop, onAttach)
    }
}

@Composable
private fun Messages(
    state: ChatState,
    engine: EngineState,
    internet: Boolean,
    onDecide: (Int, Int, Change.State) -> Unit,
    actions: MessageActions,
    thinking: @Composable (Thoughts) -> Unit,
    onShow: (Double, Double) -> Unit,
    numbers: Boolean,
    modifier: Modifier = Modifier
) {
    val list = rememberLazyListState()
    val messages = state.chat.messages
    // The reply being written takes the place its finished message will have, so nothing jumps when it is done.
    val rows = if (state.draft != null) {
        messages + ChatMessage(false, state.draft, steps = state.steps, thoughts = state.thoughts, parts = state.parts)
    } else {
        messages
    }
    val typing =
        rememberTyping(
            state,
            rows.lastOrNull()?.takeIf {
                !it.fromUser
            }?.let { shownText(it, state.writing) }.orEmpty(),
            onShow
        )
    if (rows.isEmpty()) {
        Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "${engine.model.name} is on this phone. " + if (internet) {
                    "Your chats stay here. When it wants to search or open a page, you decide."
                } else {
                    "Ask it anything; nothing leaves the device."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    FollowTheEnd(list, state.chat.id, messages.count { it.fromUser }, typing.active)
    val words = typing.active && typing.shown > 0 && !typing.caughtUp
    Column(modifier.fillMaxWidth()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            itemsIndexed(rows) { i, m ->
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (i > 0 && i == state.chat.contextStart) {
                        if (state.chat.notes.isEmpty()) {
                            Faint("The model no longer sees what is above. The conversation grew too long for it.")
                        } else {
                            NotesCard(state.chat.notes)
                        }
                    }
                    if (m.steps.isNotEmpty()) {
                        val decide = { step: Int, to: Change.State -> onDecide(i, step, to) }
                        Steps(m.steps, decide.takeIf { !state.writing })
                    }
                    val now = state.writing && i == rows.lastIndex
                    // What it is thinking right now has a card of its own, at the end.
                    val done = if (now && m.text.isBlank()) m.copy(thoughts = null).thinking else m.thinking
                    done?.let { ThoughtCard(it) }
                    when {
                        m.fromUser -> Question(m)

                        now && m.whole.isBlank() && m.thoughts != null -> Unit

                        m.whole.isBlank() && m.thoughts != null && !now ->
                            Faint("There is no answer: it ended while Qwen was thinking.")

                        m.whole.isEmpty() && !(typing.active && i == rows.lastIndex) -> Unit

                        i < rows.lastIndex || !typing.active -> Reply(shownText(m, false))

                        typing.shown > 0 -> GrowingReply(typing.blocks, typing.shown)

                        state.asking != null || state.doing != null || m.whole.isNotEmpty() -> Unit

                        state.reading?.let { it.percent < 100 } == true ->
                            ReadingCard(
                                state.reading,
                                engine.stats?.promptPerSecond?.takeIf { it > 1 } ?: TYPICAL_READING
                            )

                        // The line under the conversation says what goes on.
                        else -> Unit
                    }
                    // The text comes first: the thinking shows once the typing has caught up.
                    val caughtUp = m.whole.isBlank() || (state.resting && typing.caughtUp)
                    if (now && m.thoughts != null && caughtUp) thinking(m.thoughts)
                    if (m.ended != null && (i < rows.lastIndex || !typing.active)) Faint(endLine(m.ended))
                    if (!m.fromUser && m.whole.isNotEmpty() && !(now || (typing.active && i == rows.lastIndex))) {
                        checked(rows, i).line?.let { Faint(it) }
                    }
                    if (m.evidence != null && (i < rows.lastIndex || !typing.active)) {
                        EvidenceCard(m.evidence, Rating.split(m.text).second)
                    }
                }
            }
            item {
                if (!typing.active) {
                    Column {
                        if (numbers) engine.stats?.let { StatsCard(it) }
                        val last = rows.last()
                        val faulty = checked(rows, rows.lastIndex).takeIf { !last.fromUser && it.faults.isNotEmpty() }
                        // Side by side, each as wide as its words: one under the other they look like a menu.
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            if (actions.onGoOn != null && !last.fromUser && last.ended == ReplyEnd.LIMIT) {
                                ReplyAction("Go on", actions.onGoOn)
                            }
                            if (actions.onFix != null && faulty != null) {
                                ReplyAction("Have it corrected") { actions.onFix(faulty) }
                            }
                            if (actions.onCheck != null && !last.fromUser && last.whole.isNotEmpty()) {
                                ReplyAction("Check the facts", actions.onCheck)
                            }
                        }
                    }
                }
            }
        }
        live(state, words, engine.loaded)?.let { LiveLine(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
    }
}

@Composable
private fun ReplyAction(label: String, onClick: () -> Unit) {
    TextButton(onClick, Modifier.defaultMinSize(minWidth = 1.dp), contentPadding = PaddingValues(0.dp)) { Text(label) }
}

/** What the person can ask for under the last reply. Null where it can't be asked now. */
private class MessageActions(
    /** Has the last reply checked against the web. */
    val onCheck: (() -> Unit)?,
    /** Asks for the rest of a reply that was cut off. */
    val onGoOn: (() -> Unit)?,
    /** Asks the model to mend what code found wrong. */
    val onFix: ((Checked) -> Unit)?
)

/** What code makes of the reply at [i], with the question before it. Worked out once for each reply. */
@Composable
private fun checked(rows: List<ChatMessage>, i: Int): Checked {
    val reply = rows[i].whole
    val question = rows.take(i).lastOrNull { it.fromUser }?.text.orEmpty()
    return remember(question, reply) { Checks.of(question, Rating.split(reply).first) }
}

internal fun endLine(e: ReplyEnd) = when (e) {
    ReplyEnd.REPEATED -> "Antar stopped this answer: it had begun to repeat itself."
    ReplyEnd.LIMIT -> "Cut off: this answer reached its length limit."
}

/** A reply as the reader sees it: Qwen's rating of itself goes in the card below, not in the text. */
private fun shownText(m: ChatMessage, writing: Boolean) =
    if (m.evidence != null || m.steps.isNotEmpty()) Rating.split(m.whole, writing).first else m.whole

/** Where the typing animation is. [active] from the question until the last word is on screen. */
private class Typing {
    var active by mutableStateOf(false)
    var shown by mutableDoubleStateOf(0.0)
    var blocks by mutableStateOf(emptyList<Block>())

    /** All there is so far is on screen. */
    var caughtUp by mutableStateOf(false)
}

@Composable
private fun rememberTyping(state: ChatState, text: String, onShow: (Double, Double) -> Unit): Typing {
    val typing = remember(state.chat.id) { Typing() }
    // Set here and not in an effect, or the finished text would show for a moment before the animation goes on.
    if (state.writing && !typing.active) typing.active = true
    val now by rememberUpdatedState(text)
    val writing by rememberUpdatedState(state.writing)
    val steady by rememberUpdatedState(state.thinksOn)
    val resting by rememberUpdatedState(state.resting)
    val tell by rememberUpdatedState(onShow)
    LaunchedEffect(typing, typing.active) {
        if (!typing.active) return@LaunchedEffect
        // Someone who comes back to a reply half written has no use for seeing it typed again.
        var typist = Typist(Markdown.parse(now, true).sumOf { it.length }.toDouble())
        val motionless = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        var parsed: String? = null
        var wasWriting = true
        var last = withFrameNanos { it }
        var ended = 0L
        var still = 0.0
        var stood = 0.0
        while (typing.active) {
            val t = withFrameNanos { it }
            // 30 steps a second look smooth for text and leave the graphics chip to the model.
            if (t - last < STEP_NANOS) continue
            if (now != parsed || writing != wasWriting) {
                // After using a tool the model starts on a new text.
                if (parsed != null && !now.startsWith(parsed.take(NEW_TEXT))) typist = Typist()
                parsed = now
                wasWriting = writing
                typing.blocks = Markdown.parse(now, writing)
            }
            val written = typing.blocks.sumOf { it.length }
            typist.step(written, !writing, if (motionless) 60.0 else (t - last) / 1e9, steady, resting)
            still = if (writing && written > 0 && typist.shown >= written) still + (t - last) / 1e9 else 0.0
            stood = maxOf(stood, still)
            last = t
            typing.shown = typist.shown
            typing.caughtUp = typist.finished(written)
            if (!writing && ended == 0L) ended = t
            if (!writing && typist.finished(written)) {
                typing.active = false
                val seconds = (t - ended) / 1e9
                // Longer, and the person was in another app in between: no screen, no animation.
                if (seconds < AWAY_S) tell(seconds, stood)
            }
        }
    }
    return typing
}

private const val GO_ON = "Go on from exactly where you stopped. Don't repeat what you already wrote."
private const val CHECK =
    "Check the facts in your last answer on the web. Say for each important one whether it is true, " +
        "false or not settled, correct what was wrong, and name the sources."
private const val STEP_NANOS = 30_000_000L
private const val NEW_TEXT = 40
private const val AWAY_S = 20

/** Keeps the newest line in view, gliding, until the reader scrolls away; back at the end, it follows again. */
@Composable
private fun FollowTheEnd(list: LazyListState, chat: String, questions: Int, active: Boolean) {
    val held by list.interactionSource.collectIsDraggedAsState()
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(held) { if (held) follow = false }
    LaunchedEffect(list) {
        snapshotFlow { !list.isScrollInProgress && !list.canScrollForward }.collect { if (it) follow = true }
    }
    LaunchedEffect(chat, questions) {
        follow = true
        list.scrollToItem(Int.MAX_VALUE)
    }
    LaunchedEffect(follow, active) {
        var last = 0L
        while (follow && active) {
            val t = withFrameNanos { it }
            // As seldom as the text itself moves on; see STEP_NANOS.
            if (t - last < STEP_NANOS || !list.canScrollForward) continue
            last = t
            val info = list.layoutInfo
            val end = info.visibleItemsInfo.lastOrNull() ?: continue
            val below = end.offset + end.size + info.afterContentPadding - info.viewportEndOffset
            list.scrollBy((below * GLIDE).coerceAtLeast(1f))
        }
        // The last line and the speed under it appear once the animation is over.
        if (follow && list.layoutInfo.totalItemsCount > 0) list.scrollToItem(Int.MAX_VALUE)
    }
}

/** The part of the way to the end that each frame covers. */
private const val GLIDE = 0.35f

internal fun speedLine(s: ReplyStats) = "%.1f tokens a second, %d tokens".format(s.tokensPerSecond, s.tokens) +
    if (s.cacheMb > 0) ", ${s.cacheHitPercent}% of experts from memory" else ""

@Composable
private fun Question(message: ChatMessage) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier
                .widthIn(max = 320.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            message.files.forEach { Faint(if (it.cut) "File: ${it.name} (first part)" else "File: ${it.name}") }
            if (message.text.isNotEmpty()) {
                Said(message.text)
            }
            message.worked.forEach { Faint("By code: $it") }
        }
    }
}

@Composable
private fun Faint(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Removable(title: String, detail: String, action: String, enabled: Boolean, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Faint(detail)
        }
        IconButton(onRemove, enabled = enabled) { Icon(Icons.Default.Close, action) }
    }
}

/** A file waiting to be sent, with how long this phone needs to read it. */
@Composable
private fun Attached(file: ChatFile, stats: ReplyStats?, onDetach: (String) -> Unit) {
    Removable(file.name, fileLine(file, stats), "Remove ${file.name}", enabled = true) { onDetach(file.name) }
}

internal fun fileLine(file: ChatFile, stats: ReplyStats?): String {
    val speed = stats?.promptPerSecond?.takeIf { it > 1 } ?: TYPICAL_READING
    val seconds = file.tokens / speed
    val time = if (seconds < 50) "under a minute" else "about ${(seconds / 60).roundToInt().coerceAtLeast(1)} min"
    val part = if (file.cut) "Only the first ${100L * file.text.length / file.letters}% fits. " else ""
    return "${part}Takes $time to read"
}

/** Tokens a second, measured on a Galaxy S26 Ultra. */
internal const val TYPICAL_READING = 13.0

/** Tells the keyboard to leave the letters as they are typed: no capital at the start or after a full stop. */
internal val asTyped = KeyboardOptions(capitalization = KeyboardCapitalization.None)

@Composable
private fun Composer(
    writing: Boolean,
    hasFiles: Boolean,
    onSend: (String) -> Unit,
    onTyping: () -> Unit,
    onStop: () -> Unit,
    onAttach: (Uri) -> Unit
) {
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let(onAttach) }
    var text by rememberSaveable { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        IconButton({ picker.launch(arrayOf("*/*")) }, Modifier.padding(bottom = 4.dp)) {
            Icon(painterResource(R.drawable.ic_attach), "Attach a file")
        }
        OutlinedTextField(
            value = text,
            onValueChange = {
                if (text.isEmpty() && it.isNotEmpty()) onTyping()
                text = it
            },
            modifier = Modifier.weight(1f),
            placeholder = { Text("Message") },
            maxLines = 6,
            keyboardOptions = asTyped,
            shape = RoundedCornerShape(26.dp)
        )
        if (writing) {
            FilledIconButton(onStop, Modifier.size(56.dp).semantics { contentDescription = "Stop" }) {
                Box(Modifier.size(16.dp).background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(3.dp)))
            }
        } else {
            FilledIconButton(
                onClick = {
                    onSend(text)
                    text = ""
                },
                modifier = Modifier.size(56.dp),
                enabled = text.isNotBlank() || hasFiles
            ) { Icon(Icons.AutoMirrored.Default.Send, "Send") }
        }
    }
}
