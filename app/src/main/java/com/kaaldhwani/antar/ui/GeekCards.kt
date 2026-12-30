package com.kaaldhwani.antar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.engine.EngineLog
import com.kaaldhwani.antar.engine.HeatPacer
import com.kaaldhwani.antar.engine.Reading
import com.kaaldhwani.antar.engine.ReplyStats
import com.kaaldhwani.antar.engine.ReplyTimes
import com.kaaldhwani.antar.engine.Spent
import com.kaaldhwani.antar.engine.readBy
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * The model at work on what it was given. The engine reports only every few hundred tokens, so in between the bar
 * moves on at the speed measured so far. Ten steps a second: more would take graphics time from the model itself.
 */
@Composable
fun ReadingCard(reading: Reading, usualSpeed: Double, modifier: Modifier = Modifier) {
    var beat by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(BEAT_MS)
            beat++
        }
    }
    val read = beat.let { reading.estimate(EngineLog.clock(), usualSpeed) }
    ReadingBar(reading, read, reading.perSecond ?: usualSpeed, beat, modifier)
}

/** [read]: tokens read so far, as well as it can be told. [beat] moves the animation. */
@Composable
internal fun ReadingBar(reading: Reading, read: Int, speed: Double, beat: Int, modifier: Modifier = Modifier) {
    val fresh = (reading.total - reading.skipped).coerceAtLeast(1)
    val part = ((read - reading.skipped).toFloat() / fresh).coerceIn(0f, 1f)
    val percent = (part * 100).toInt()
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .clearAndSetSemantics { contentDescription = "Reading, $percent percent" },
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Reading", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("$percent%", style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        }
        val on = MaterialTheme.colorScheme.primary
        val off = MaterialTheme.colorScheme.outlineVariant
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val gap = 3.dp.toPx()
            val w = (size.width - gap * (CELLS - 1)) / CELLS
            val at = part * CELLS
            for (i in 0 until CELLS) {
                val filled = (at - i).coerceIn(0f, 1f)
                // A soft wave runs over what has been read; the cell being read now beats.
                val wave = 0.8f + 0.2f * sin((beat * 0.35 - i * 0.55) % (2 * PI)).toFloat()
                val pulse = 0.35f + 0.65f * (0.5f + 0.5f * sin(beat * 0.6).toFloat())
                val shade = if (filled == 1f) wave else pulse
                val corner = CornerRadius(2.dp.toPx())
                val place = Offset(i * (w + gap), 0f)
                drawRoundRect(off, place, Size(w, size.height), corner)
                if (filled > 0f) drawRoundRect(on, place, Size(w, size.height), corner, alpha = shade)
            }
        }
        val left = (reading.total - read) / speed
        Geek("${count(read)} of ${count(reading.total)} tokens, %.0f a second, ${timeLeft(left)}".format(speed))
        if (reading.skipped > 0) Geek("${count(reading.skipped)} known already, ${from(reading.from)}")
    }
}

/** The speed of the last reply, and on a tap everything the engine measured while making it. */
@Composable
fun StatsCard(s: ReplyStats, modifier: Modifier = Modifier, startOpen: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Column(
        // Closed, it has no background, and round corners would only cut into the letters.
        modifier.fillMaxWidth().clip(if (open) RoundedCornerShape(14.dp) else RectangleShape)
            .clickable(onClickLabel = if (open) "Hide details" else "Show details") { open = !open }
            .then(if (open) Modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp) else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Geek(speedLine(s))
        if (!open) {
            Text(
                "Tap for the engine's numbers",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            return@Column
        }
        statRows(s).forEach { (name, value) -> Fact(name, value) }
    }
}

/** Where the seconds of the whole reply went, over all its rounds, and then what the last round looked like. */
internal fun statRows(s: ReplyStats) = timeRows(s) + listOfNotNull(
    "First word after" to seconds(s.firstTextSeconds),
    "Tokens read" to "${count(s.promptTokens)} of ${count(s.promptTokens + s.reusedTokens)}",
    ("Not read again" to "${count(s.reusedTokens)}, ${from(s.from)}").takeIf { s.reusedTokens > 0 },
    ("Reading speed" to "%.0f tokens a second".format(s.promptPerSecond)).takeIf { s.promptPerSecond > 0 },
    "Read by" to readBy(s.npu, s.grouped),
    ("Thought with" to "${count(s.thoughtTokens)} of ${count(s.tokens)} tokens").takeIf { s.thoughtTokens > 0 },
    ("Guessed words that fit" to "${s.draftPercent}%").takeIf { s.draftPercent > 0 },
    // A small model sits in memory whole and has no experts.
    ("Experts from memory" to "${s.cacheHitPercent}%").takeIf { s.cacheMb > 0 },
    ("Expert cache" to "${count(s.cacheMb)} MB").takeIf { s.cacheMb > 0 },
    "Heat" to HeatPacer.label(s.heat)
) + s.spent?.let(::stepRows).orEmpty()

private fun timeRows(s: ReplyStats): List<Pair<String, String>> {
    val t = s.times ?: ReplyTimes(total = s.totalSeconds).with(s)
    return listOfNotNull(
        "Whole reply took" to seconds(t.total),
        ("First words of the answer after" to seconds(t.firstWords)).takeIf { t.firstWords > 0 },
        ("Longest pause in the text" to seconds(t.stood)).takeIf { t.stood >= 1 },
        "Loading the model" to if (t.loading * 1000 < ALREADY_MS) "was in memory" else seconds(t.loading),
        ("Searching" to seconds(t.searching)).takeIf { t.searching > 0 },
        ("Waiting for your yes" to seconds(t.waiting)).takeIf { t.waiting > 0 },
        "Reading" to seconds(t.reading),
        "Writing" to seconds(t.writing),
        "Everything else" to seconds(t.other),
        ("Showing the last lines" to "${seconds(t.showing)} more").takeIf { t.showing > 0 }
    )
}

/** What one step of writing waited for. A step gives one word, or two when a guess was right. */
private fun stepRows(s: Spent): List<Pair<String, String>> {
    fun ms(of: Double) = "%.0f ms".format(Locale.ENGLISH, of / s.steps)
    return listOfNotNull(
        "One step of writing" to ms(s.total + s.guessing),
        "Of it, storage" to ms(s.storage),
        "Of it, graphics chip" to ms(s.chip),
        "Of it, guessing ahead" to ms(s.guessing),
        ("Fetched ahead and used" to "${count(s.aheadUsed)} of ${count(s.ahead)} experts").takeIf { s.ahead > 0 }
    )
}

private fun from(where: String) = when (where) {
    "memory" -> "from memory"
    "file" -> "from a saved file"
    else -> "kept"
}

private fun seconds(s: Double) = "%.1f s".format(Locale.ENGLISH, s)

private fun count(n: Int) = "%,d".format(Locale.ENGLISH, n)

internal fun timeLeft(seconds: Double) = when {
    seconds < 2 -> "nearly done"
    seconds < 90 -> "about ${seconds.toInt()} s left"
    else -> "about ${(seconds / 60).toInt()} min ${(seconds % 60).toInt()} s left"
}

@Composable
private fun Geek(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

private const val CELLS = 28
private const val BEAT_MS = 100L
private const val ALREADY_MS = 50
