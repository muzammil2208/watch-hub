package com.watchhub.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Fixed light behind the scrolling panes. Cache the brushes so flings only move content. */
internal fun Modifier.glassBackdrop() = drawWithCache {
    val w = size.width
    val h = size.height
    val silver = Brush.radialGradient(
        0f to Color(0xFF12161D), .64f to Color(0xFF1A2029),
        .88f to Color(0xFF444F60), .98f to Color(0xFF717F91),
        .997f to Color(0xFF8D9AAA), 1f to Color.Transparent,
        center = Offset(-.36f*w, -.06f*h), radius = w * 1.24f,
    )
    val ember = Brush.radialGradient(
        0f to Color.Transparent, .68f to Color(0x145F1015),
        .77f to Color(0x77972125), .84f to Color(0xCCED4437),
        .843f to Color(0x99FF8374), .86f to Color(0x472F151C), 1f to Color.Transparent,
        center = Offset(w * 1.38f, h * .71f), radius = w * 1.02f,
    )
    val shade = Brush.verticalGradient(
        0f to Color(0xAA020305), .24f to Color(0x8C03060A),
        .43f to Color(0x4503060A), .55f to Color(0x6603060A),
        1f to Color(0xDA07090D),
    )
    onDrawBehind {
        drawRect(Color(0xFF090B10))
        drawRect(silver)
        drawRect(ember)
        drawRect(shade)
    }
}

/** Translucent graphite with opposing highlights along the curved rim. */
internal fun Modifier.glass(radius: Dp, lens: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape).drawWithCache {
        val edge = if (lens) 1.dp.toPx() else .75.dp.toPx()
        val r = minOf(radius.toPx(), size.minDimension * .5f)
        val base = Brush.linearGradient(
            0f to Color(if (lens) 0x59DBE6F5 else 0xB53F4651),
            .48f to Color(if (lens) 0x85353B46 else 0xB2191D25),
            1f to Color(if (lens) 0x7047505D else 0xAB252A33),
            end = Offset(size.width * .55f, size.height),
        )
        val rim = Brush.linearGradient(
            0f to Color(0xDDFBFFFF), .27f to Color(0x34D1DDFF),
            .64f to Color(0x13FFFFFF), 1f to Color(0x99E1EDFF),
        )
        val shine = Brush.verticalGradient(
            0f to Color(0x3AFFFFFF), .19f to Color.Transparent,
            .72f to Color.Transparent, 1f to Color(0x20CDE3FF),
        )
        val stroke = Stroke(edge)
        val bounds = Size(size.width - edge, size.height - edge)
        onDrawBehind {
            drawRect(base)
            if (lens) drawRect(shine)
            drawRoundRect(rim, Offset(edge/2, edge/2), bounds, CornerRadius((r-edge/2).coerceAtLeast(0f)), style = stroke)
        }
    }
}

/** A brief reflection at the touch point. Never consume the tap or scroll. */
@Composable
internal fun Modifier.touchLight(): Modifier {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var down by remember { mutableStateOf(false) }
    val strength by animateFloatAsState(if (down) 1f else 0f, tween(if (down) 70 else 300), label = "reflection")
    return pointerInput(Unit) {
        awaitEachGesture {
            origin = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
            down = true
            try {
                waitForUpOrCancellation()
            } finally {
                down = false
            }
        }
    }.drawWithCache {
        val light = Brush.radialGradient(listOf(Color(0x42F5FAFF), Color.Transparent), origin, 110.dp.toPx())
        onDrawBehind { if (strength > 0f) drawRect(light, alpha = strength) }
    }
}
