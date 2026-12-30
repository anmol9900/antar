package com.kaaldhwani.antar.ui

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The colour of code inside a line. */
internal val CODE = Color(0xFF9CB7B0)

/** A reply that is all there. */
@Composable
fun Reply(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { Markdown.parse(text) }
    SelectionContainer(modifier) { Blocks(blocks, Double.MAX_VALUE) }
}

/** The person's own words. Lists and code get their shape; a plain question is only as wide as it needs to be. */
@Composable
fun Said(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { Markdown.typed(text) }
    SelectionContainer(modifier) {
        val only = blocks.singleOrNull() as? Block.Paragraph
        if (only != null) {
            Text(only.text, style = MaterialTheme.typography.bodyLarge)
        } else {
            // Code stands out from the bubble the way it does from the page.
            val colors = MaterialTheme.colorScheme
            MaterialTheme(colors.copy(surfaceVariant = colors.background)) { Blocks(blocks, Double.MAX_VALUE) }
        }
    }
}

/** The part of a reply that the typing animation has reached; see [Typist]. */
@Composable
fun GrowingReply(blocks: List<Block>, shown: Double, modifier: Modifier = Modifier) = Blocks(blocks, shown, modifier)

@Composable
private fun Blocks(blocks: List<Block>, shown: Double, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        var start = 0
        blocks.forEachIndexed { i, b ->
            if (shown > start || shown == Double.MAX_VALUE) {
                if (i > 0) Box(Modifier.height(gap(blocks[i - 1], b).dp))
                // Capped, so that finished blocks get the same value each time and are not drawn again.
                OneBlock(b, (shown - start).coerceAtMost(b.length + Typist.FADE.toDouble()))
            }
            start += b.length
        }
    }
}

private fun gap(above: Block, b: Block) = when {
    b is Block.Heading -> 24
    above is Block.Heading -> 6
    above is Block.Item && b is Block.Item -> if (b.depth > above.depth) 6 else 8
    above is Block.Rule || b is Block.Rule -> 18
    else -> 14
}

@Composable
private fun OneBlock(b: Block, shown: Double) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    when (b) {
        is Block.Paragraph -> Words(b.text, shown, type.bodyLarge)

        is Block.Heading -> Words(
            b.text,
            shown,
            when (b.level) {
                // Close to the size of the text: on a phone, weight and space show the order better than size.
                1 -> type.titleMedium.copy(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)

                2 -> type.titleMedium.copy(fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)

                else -> type.titleMedium.copy(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
            }
        )

        is Block.Item -> Row(Modifier.padding(start = (b.depth * 18).dp)) {
            Text(
                b.mark,
                Modifier.widthIn(min = 22.dp).padding(end = 6.dp),
                color = colors.primary.copy(alpha = Typist.alpha(shown, 0)),
                style = type.bodyLarge
            )
            Words(b.text, shown, type.bodyLarge)
        }

        is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(colors.outline, RoundedCornerShape(2.dp)))
            Words(b.text, shown, type.bodyLarge, Modifier.padding(start = 14.dp), colors.onSurfaceVariant)
        }

        is Block.Code -> CodeBlock(b, shown)

        is Block.Table -> TableBlock(b, shown)

        Block.Rule -> HorizontalDivider(color = colors.outlineVariant)
    }
}

@Composable
private fun CodeBlock(b: Block.Code, shown: Double) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                b.language.ifEmpty { "Code" },
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton({
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Code", b.text))) }
            }) { Text("Copy") }
        }
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 21.sp)
            Words(AnnotatedString(b.text), shown, style)
        }
    }
}

/** Columns share the width when they are few; more of them scroll sideways. */
@Composable
private fun TableBlock(b: Block.Table, shown: Double) {
    val wide = b.rows.first().size > 3
    val scroll = if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
    Column(scroll) {
        var start = 0
        b.rows.forEachIndexed { r, row ->
            if (shown <= start && r > 0) return@forEachIndexed
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { cell ->
                    val head = r == 0
                    Words(
                        cell,
                        shown - start,
                        MaterialTheme.typography.bodyMedium.copy(fontWeight = if (head) FontWeight.SemiBold else null),
                        (if (wide) Modifier.width(140.dp) else Modifier.weight(1f)).padding(vertical = 8.dp)
                    )
                    start += cell.length
                }
            }
            val line = if (wide) Modifier.width((row.size * 154 - 14).dp) else Modifier
            HorizontalDivider(line, color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** Text of which only the words up to [shown] are there, the newest still coming up. */
@Composable
private fun Words(
    text: AnnotatedString,
    shown: Double,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Text(if (shown >= text.length + Typist.FADE) text else arriving(text, shown, color), modifier, color, style = style)
}

/**
 * Cuts [text] after the newest word and makes the last words see-through. Whole words only: a word that grew letter
 * by letter at the end of a line would jump to the next one.
 */
internal fun arriving(text: AnnotatedString, shown: Double, color: Color): AnnotatedString {
    var end = shown.toInt().coerceIn(0, text.length)
    while (end < text.length && end > 0 && !text[end - 1].isWhitespace()) end++
    return buildAnnotatedString {
        append(text.subSequence(0, end))
        var i = (shown.toInt() - Typist.FADE).coerceIn(0, end)
        while (i in 1 until end && !text[i - 1].isWhitespace()) i--
        while (i < end) {
            var next = i
            while (next < end && !text[next].isWhitespace()) next++
            while (next < end && text[next].isWhitespace()) next++
            val own = text.spanStyles.lastOrNull { it.start <= i && it.end > i && it.item.color != Color.Unspecified }
            addStyle(SpanStyle((own?.item?.color ?: color).copy(alpha = Typist.alpha(shown, i))), i, next)
            i = next
        }
    }
}
