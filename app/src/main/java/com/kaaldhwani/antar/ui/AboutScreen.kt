package com.kaaldhwani.antar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kaaldhwani.antar.AboutPart

/** The versions of everything: the app, its engines, the phone's kernel and driver, and the profiles. */
@Composable
fun AboutScreen(parts: List<AboutPart>, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, "Back") }
            Text("About Antar", style = MaterialTheme.typography.titleMedium)
        }
        SelectionContainer { AboutList(parts, Modifier.verticalScroll(rememberScrollState())) }
    }
}

@Composable
internal fun AboutList(parts: List<AboutPart>, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        parts.forEachIndexed { i, part ->
            if (i > 0) HorizontalDivider()
            Text(part.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            part.facts.forEach { (name, value) -> Found(name, value) }
        }
    }
}
