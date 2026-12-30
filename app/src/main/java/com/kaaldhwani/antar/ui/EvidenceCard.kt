package com.kaaldhwani.antar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.agent.Evidence
import com.kaaldhwani.antar.agent.Rating
import java.util.Locale

/** Under a reply that used the internet: Qwen's own rating, then what Antar checked itself. A tap opens the rest. */
@Composable
fun EvidenceCard(e: Evidence, rating: Rating?, modifier: Modifier = Modifier, startOpen: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = if (open) "Hide details" else "Show details") { open = !open }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (rating == null) {
            Small("Qwen gave no rating of its own")
        } else {
            Bar("Qwen's confidence", rating.sure)
            Bar("Rests on sources", rating.sources)
        }
        e.warning?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        if (open) {
            Small("Checked by Antar")
            Detail("Sites", if (e.sites.isEmpty()) "none" else e.sites.joinToString("\n"))
            Detail("Searches, pages opened", "${e.searches}, ${e.pages}")
            Detail("Newest source", e.newest ?: "no date given")
            Detail("Links really found", if (e.links == 0) "no links in the reply" else "${e.realLinks} of ${e.links}")
            Detail(
                "Names and numbers in sources",
                if (e.facts == 0) "none to check" else "${e.foundFacts} of ${e.facts}"
            )
            Detail("Text read", "${"%,d".format(Locale.ENGLISH, e.letters)} letters")
            Detail("Time online", "%.1f s".format(Locale.ENGLISH, e.onlineSeconds))
            if (rating != null) Small("The two bars are Qwen's own opinion. It can be sure and still be wrong.")
        } else {
            Text(
                "${if (e.sites.size == 1) "1 site" else "${e.sites.size} sites"}, tap for details",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun Bar(name: String, of10: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.width(140.dp), style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(
            progress = { of10 / 10f },
            Modifier.weight(1f).height(6.dp),
            trackColor = MaterialTheme.colorScheme.outlineVariant,
            drawStopIndicator = {}
        )
        Text("$of10/10", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Detail(name: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Small(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
