package com.watchhub.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val Bg = Color(0xFF0B0B0C)
    val Card = Color(0xFF161618)
    val CardHigh = Color(0xFF202023)
    val Text = Color(0xFFF2F2F3)
    val Muted = Color(0xFF9A9AA0)
    val Track = Color(0xFF2A2A2E)

    val Steps = Color(0xFF7CF29A)
    val Heart = Color(0xFFFF5A5F)
    val Sleep = Color(0xFF8C9EFF)
    val Oxygen = Color(0xFF4FC3F7)
    val Fitness = Color(0xFFFFB74D)

    val Deep = Color(0xFF5C6BC0)
    val Light = Color(0xFF8C9EFF)
    val Rem = Color(0xFFCE93D8)
    val Awake = Color(0xFFFFB74D)
}

@Composable
fun WatchHubTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Heart,
            onPrimary = Color.White,
            background = Palette.Bg,
            onBackground = Palette.Text,
            surface = Palette.Card,
            onSurface = Palette.Text,
            surfaceVariant = Palette.CardHigh,
            onSurfaceVariant = Palette.Muted,
        ),
        content = content,
    )
}
