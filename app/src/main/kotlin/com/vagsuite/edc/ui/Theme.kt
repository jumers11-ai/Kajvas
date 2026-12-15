package com.vagsuite.edc.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB300),
    onPrimary = Color(0xFF1A1200),
    secondary = Color(0xFF4FC3F7),
    background = Color(0xFF0F1720),
    surface = Color(0xFF15202B),
    onBackground = Color(0xFFE6EDF3),
    onSurface = Color(0xFFE6EDF3),
    error = Color(0xFFFF6B6B),
)

private val Light = lightColorScheme(
    primary = Color(0xFF9A6700),
    secondary = Color(0xFF0B6EA8),
)

@Composable
fun VagTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

/** Blue (low) → green → yellow → red (high) heat colour for a map cell; [t] in 0..1. */
fun heatColor(t: Double): Color {
    val x = t.coerceIn(0.0, 1.0)
    // 0 = deep blue, 0.33 = cyan/green, 0.66 = yellow, 1 = red
    val r: Double
    val g: Double
    val b: Double
    when {
        x < 0.25 -> { val k = x / 0.25; r = 0.10; g = 0.25 + 0.45 * k; b = 0.85 - 0.15 * k }
        x < 0.5 -> { val k = (x - 0.25) / 0.25; r = 0.10 + 0.20 * k; g = 0.70 + 0.10 * k; b = 0.70 - 0.50 * k }
        x < 0.75 -> { val k = (x - 0.5) / 0.25; r = 0.30 + 0.60 * k; g = 0.80 - 0.05 * k; b = 0.20 - 0.10 * k }
        else -> { val k = (x - 0.75) / 0.25; r = 0.90 + 0.05 * k; g = 0.75 - 0.55 * k; b = 0.10 }
    }
    return Color(r.toFloat().coerceIn(0f, 1f), g.toFloat().coerceIn(0f, 1f), b.toFloat().coerceIn(0f, 1f))
}
