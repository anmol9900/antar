package com.kaaldhwani.antar.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF0B0D10)
private val Paper = Color(0xFFECE7DD)
private val Marigold = Color(0xFFF0A63A)

/** One dark theme. Near-black pixels cost an OLED screen almost nothing, which leaves more power and coolness. */
private val Colors = darkColorScheme(
    primary = Marigold,
    onPrimary = Color(0xFF2A1A00),
    secondary = Color(0xFF9CB7B0),
    background = Ink,
    onBackground = Paper,
    surface = Ink,
    onSurface = Paper,
    secondaryContainer = Color(0xFF3A2A10),
    onSecondaryContainer = Paper,
    surfaceContainerHighest = Color(0xFF242930),
    surfaceVariant = Color(0xFF181C21),
    onSurfaceVariant = Color(0xFFA7ABB0),
    outline = Color(0xFF6B727B),
    outlineVariant = Color(0xFF3A4048),
    error = Color(0xFFFF9B85)
)

private val Type = Typography(
    headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
)

@Composable
fun AntarTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Type, content = content)
}
