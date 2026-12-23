package com.watchhub.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A monochrome palette with a single red accent, in the spirit of Nothing's design language
 * (black, white, greys, red; dots and thin outlines). No Nothing fonts or artwork are used.
 */
object Palette {
    val Bg = Color(0xFF000000)
    val Card = Color(0xFF131315)
    val CardHigh = Color(0xFF1A1A1B)
    val Border = Color(0xFF303034)
    val Text = Color(0xFFF5F5F5)
    val Muted = Color(0xFFB5B5BA)
    val Track = Color(0xFF2A2A2C)
    val Accent = Color(0xFFE1242B)

    // Metric colours: mostly white and greys, red where it matters.
    val Steps = Color(0xFFF5F5F5)
    val Heart = Accent
    val Sleep = Color(0xFFB8B8BC)
    val Oxygen = Color(0xFFD0D0D4)
    val Fitness = Color(0xFFE8E8EA)

    val Deep = Color(0xFF5E5E64)
    val Light = Color(0xFF929298)
    val Rem = Color(0xFFD2D2D6)
    val Awake = Accent
}

/** Monospaced type for small labels and units. */
val Mono = FontFamily.Monospace

@Composable
fun WatchHubTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Color.White,
            secondary = Palette.Text,
            onSecondary = Palette.Bg,
            secondaryContainer = Palette.CardHigh,
            onSecondaryContainer = Palette.Text,
            background = Palette.Bg,
            onBackground = Palette.Text,
            surface = Palette.Card,
            onSurface = Palette.Text,
            surfaceVariant = Palette.CardHigh,
            onSurfaceVariant = Palette.Muted,
            surfaceContainerHigh = Palette.CardHigh,
            outline = Palette.Border,
        ),
        content = content,
    )
}

/** A pill-shaped option switch. The white pill slides to the selected option. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(50)).background(Palette.Card)
            .padding(4.dp).slidingPill(selected, options.size, Palette.Text),
    ) {
        options.forEachIndexed { i, o ->
            val fg by animateColorAsState(if (i == selected) Palette.Bg else Palette.Muted, tween(220), label = "segText")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(50))
                    .clickable(remember { MutableInteractionSource() }, null) {
                        if (i != selected) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                        onSelect(i)
                    }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(o.uppercase(), color = fg, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = Mono, letterSpacing = 0.7.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/**
 * Text drawn as a 5x7 dot matrix (digits, A–Z and a few symbols). Drawn in code; characters it
 * doesn't know are left as a gap.
 */
@Composable
fun DotText(text: String, dot: Dp, color: Color = Palette.Text, modifier: Modifier = Modifier) {
    val glyphs = text.uppercase().map { DOT_GLYPHS[it] }
    val cols = glyphs.sumOf { (it?.first()?.length ?: 3) + 1 } - 1
    Canvas(modifier.semantics { contentDescription = text }.size(width = dot * cols.coerceAtLeast(1), height = dot * 7)) {
        val d = minOf(dot.toPx(), size.width / cols.coerceAtLeast(1), size.height / 7)
        var x = (size.width - d * cols) / 2f
        for (g in glyphs) {
            if (g == null) { x += 4 * d; continue }
            for ((row, line) in g.withIndex()) for ((col, ch) in line.withIndex()) {
                if (ch == '#') drawCircle(color, d * 0.42f, Offset(x + col * d + d / 2, (size.height - 7*d)/2 + row * d + d / 2))
            }
            x += (g.first().length + 1) * d
        }
    }
}

internal val DOT_GLYPHS: Map<Char, List<String>> = mapOf(
    '0' to listOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
    '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
    '2' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
    '3' to listOf("####.", "....#", "....#", ".###.", "....#", "....#", "####."),
    '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
    '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
    '6' to listOf(".###.", "#....", "#....", "####.", "#...#", "#...#", ".###."),
    '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
    '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
    '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."),
    'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    'B' to listOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
    'C' to listOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
    'D' to listOf("####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."),
    'E' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
    'F' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
    'G' to listOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####"),
    'H' to listOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    'I' to listOf("###", ".#.", ".#.", ".#.", ".#.", ".#.", "###"),
    'J' to listOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
    'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
    'L' to listOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
    'M' to listOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
    'N' to listOf("#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#"),
    'O' to listOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    'P' to listOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
    'Q' to listOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
    'R' to listOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
    'S' to listOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
    'T' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
    'U' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    'V' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
    'W' to listOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#."),
    'X' to listOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
    'Y' to listOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
    'Z' to listOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
    ':' to listOf(".", ".", "#", ".", "#", ".", "."),
    '.' to listOf(".", ".", ".", ".", ".", ".", "#"),
    ',' to listOf("..", "..", "..", "..", "..", ".#", "#."),
    '%' to listOf("##..#", "##..#", "...#.", "..#..", ".#...", "#..##", "#..##"),
    '-' to listOf("...", "...", "...", "###", "...", "...", "..."),
    '/' to listOf("....#", "....#", "...#.", "..#..", ".#...", "#....", "#...."),
    '°' to listOf(".#.", "#.#", ".#.", "...", "...", "...", "..."),
    '\'' to listOf("#", "#", ".", ".", ".", ".", "."),
)
