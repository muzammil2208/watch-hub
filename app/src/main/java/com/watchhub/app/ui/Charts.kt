package com.watchhub.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** One reading on a time chart: [x] in epoch seconds. */
class ChartPoint(val x: Long, val y: Float)

private val AxisStyle = TextStyle(color = Palette.Muted, fontSize = 10.sp, fontFamily = Mono)

fun clockTime(sec: Long): String =
    Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

/** 1:05:09 or 12:30. */
fun elapsed(sec: Long): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

/** Tapping or dragging sideways reports the finger's x; vertical drags still scroll the page. */
fun Modifier.scrub(key: Any?, onX: (Float) -> Unit): Modifier = this
    .pointerInput(key) { detectTapGestures { onX(it.x) } }
    .pointerInput(key) {
        detectHorizontalDragGestures(onDragStart = { onX(it.x) }) { change, _ -> change.consume(); onX(change.position.x) }
    }

/** The line above a chart: the value under the finger, or a hint. */
@Composable
fun Readout(value: String?, detail: String?, hint: String) {
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.height(26.dp)) {
        if (value == null) Text(hint, color = Palette.Muted, fontSize = 12.sp)
        else {
            Text(value, color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (detail != null) Text("  $detail", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

private fun DrawScope.label(m: TextMeasurer, text: String, x: Float, y: Float, align: Float = 0f, color: Color = Palette.Muted) {
    val t = m.measure(text, AxisStyle.copy(color = color))
    drawText(t, topLeft = Offset((x - t.size.width * align).coerceIn(0f, (size.width - t.size.width).coerceAtLeast(0f)), y))
}

/** Round axis steps, giving at most four intervals. */
private fun niceStep(range: Float): Float = listOf(5f, 10f, 20f, 25f, 50f, 100f).firstOrNull { range / it <= 4f } ?: 200f

/**
 * A single-series line over time. The line breaks where readings are more than [maxGap] seconds
 * apart, so missing data isn't drawn as if it were measured. [average] adds a dashed reference
 * line; [mark] labels one point (the highest or lowest).
 */
@Composable
fun TimeLineChart(
    points: List<ChartPoint>, xStart: Long, xEnd: Long, unit: String, maxGap: Long,
    xLabel: (Long) -> String, average: Float? = null, mark: Pair<ChartPoint, String>? = null,
    color: Color = Palette.Heart, height: Dp = 170.dp, hint: String = "Drag across the chart to read values",
) {
    if (points.isEmpty() || xEnd <= xStart) return
    val measurer = rememberTextMeasurer()
    val drawn by rememberDrawIn(900)
    var picked by remember(points) { mutableStateOf<ChartPoint?>(null) }
    var width by remember { mutableStateOf(1f) }
    var left by remember { mutableStateOf(0f) }
    val step = niceStep((points.maxOf { it.y } - points.minOf { it.y }).coerceAtLeast(10f))
    val min = points.minOf { it.y }
    val markLow = mark != null && mark.first.y <= min // its label goes below the line, so leave room there
    val lo = floor((if (markLow) min - step * 0.6f else min) / step) * step
    val headroom = if (mark != null && !markLow) step * 0.6f else 0f
    val hi = (ceil((points.maxOf { it.y } + headroom) / step) * step).coerceAtLeast(lo + step)

    Column {
        Readout(picked?.let { "${it.y.toInt()} $unit" }, picked?.let { xLabel(it.x) }, hint)
        Canvas(
            Modifier.fillMaxWidth().height(height).scrub(points) { px ->
                val t = xStart + ((px - left) / width * (xEnd - xStart)).toLong()
                picked = points.minByOrNull { abs(it.x - t) }
            },
        ) {
            val axisW = measurer.measure(hi.toInt().toString(), AxisStyle).size.width + 8.dp.toPx()
            val axisH = measurer.measure("0", AxisStyle).size.height.toFloat()
            val top = axisH
            val bottom = size.height - axisH - 6.dp.toPx()
            val right = size.width - 4.dp.toPx()
            left = axisW; width = right - axisW
            fun px(t: Long) = axisW + (right - axisW) * (t - xStart).toFloat() / (xEnd - xStart)
            fun py(v: Float) = bottom - (bottom - top) * (v - lo) / (hi - lo)

            var v = lo
            while (v <= hi + 0.1f) {
                drawLine(Palette.Border, Offset(axisW, py(v)), Offset(right, py(v)), 1.dp.toPx())
                label(measurer, v.toInt().toString(), 0f, py(v) - axisH / 2)
                v += step
            }
            for (i in 0..3) {
                val t = xStart + (xEnd - xStart) * i / 3
                label(measurer, xLabel(t), px(t), size.height - axisH, align = if (i == 0) 0f else if (i == 3) 1f else 0.5f)
            }

            // Split at gaps, then draw a light wash and a 2 dp line for each stretch.
            val runs = mutableListOf(mutableListOf<ChartPoint>())
            for (p in points) {
                val last = runs.last().lastOrNull()
                if (last != null && p.x - last.x > maxGap) runs += mutableListOf<ChartPoint>()
                runs.last() += p
            }
            clipRect(right = axisW + (size.width - axisW) * drawn) { for (run in runs) {
                if (run.size == 1) { drawCircle(color, 2.dp.toPx(), Offset(px(run[0].x), py(run[0].y))); continue }
                val line = Path().apply { run.forEachIndexed { i, p -> if (i == 0) moveTo(px(p.x), py(p.y)) else lineTo(px(p.x), py(p.y)) } }
                val area = Path().apply { addPath(line); lineTo(px(run.last().x), bottom); lineTo(px(run.first().x), bottom); close() }
                drawPath(area, color.copy(alpha = 0.10f))
                drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            } }
            if (average != null && average in lo..hi) {
                val y = py(average)
                drawLine(Palette.Muted, Offset(axisW, y), Offset(right, y), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
            if (mark != null && picked == null && drawn == 1f) {
                val c = Offset(px(mark.first.x), py(mark.first.y))
                drawCircle(Palette.Card, 6.dp.toPx(), c); drawCircle(color, 4.dp.toPx(), c)
                val above = c.y - axisH - 8.dp.toPx()
                label(measurer, mark.second, c.x, if (above >= 0f && !markLow) above else c.y + 8.dp.toPx(), align = 0.5f, color = Palette.Text)
            }
            picked?.let { p ->
                val c = Offset(px(p.x), py(p.y))
                drawLine(Palette.Text.copy(alpha = 0.5f), Offset(c.x, top), Offset(c.x, bottom), 1.dp.toPx())
                drawCircle(Palette.Card, 7.dp.toPx(), c); drawCircle(color, 5.dp.toPx(), c)
            }
        }
        if (average != null) Text("- - -  Average ${average.toInt()} $unit", color = Palette.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A labelled horizontal bar that grows in: name on the left, value on the right. */
@Composable
fun BarRow(name: String, note: String?, fraction: Float, value: String, color: Color) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val f by animateFloatAsState(if (shown) fraction.coerceIn(0f, 1f) else 0f, tween(700, easing = FastOutSlowInEasing), label = "bar")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Palette.Text, fontSize = 14.sp)
            if (note != null) Text("  $note", color = Palette.Muted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text(value, color = Palette.Text, fontSize = 13.sp, fontFamily = Mono)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Palette.Track)) {
            if (f > 0f) Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(color))
        }
    }
}

/** A small bare line for list rows. */
@Composable
fun Sparkline(values: List<Int>, modifier: Modifier, color: Color = Palette.Heart) {
    if (values.size < 2) return
    val step = (values.size / 60).coerceAtLeast(1)
    val v = remember(values) { values.chunked(step).map { it.average().toFloat() } }
    if (v.size < 2) return
    Canvas(modifier) {
        val lo = v.min(); val span = (v.max() - lo).coerceAtLeast(1f)
        val pad = 2.dp.toPx()
        val path = Path()
        v.forEachIndexed { i, y ->
            val x = size.width * i / (v.size - 1)
            val py = size.height - pad - (size.height - pad * 2) * (y - lo) / span
            if (i == 0) path.moveTo(x, py) else path.lineTo(x, py)
        }
        drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** A figure with its label, two per row. */
@Composable
fun StatPair(a: Pair<String, String>, b: Pair<String, String>?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (s in listOf(a, b)) Column(Modifier.weight(1f)) {
            if (s != null) {
                Text(s.second, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(s.first, color = Palette.Muted, fontSize = 12.sp)
            }
        }
    }
}

/** Colour key for charts with more than one series. */
@Composable
fun Legend(items: List<Pair<String, Color>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items.forEach { (name, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(c))
                Spacer(Modifier.width(5.dp))
                Text(name, color = Palette.Muted, fontSize = 11.sp)
            }
        }
    }
}
