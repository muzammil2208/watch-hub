package com.watchhub.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.data.StepDay
import com.watchhub.app.data.WalkTiming
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor

private val Small = TextStyle(color = Palette.Muted, fontSize = 10.sp, fontFamily = Mono)
private fun n(v: Int) = "%,d".format(v)

private val STEPS = listOf(1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000, 2500, 5000, 10000, 20000)
private fun axisStep(range: Float) = STEPS.firstOrNull { range / it <= 4f } ?: 50000

/** Steps in each hour, with a lane underneath marking when the walks were. */
@Composable
internal fun HourChart(d: StepDay) {
    val m = rememberTextMeasurer()
    var picked by remember(d) { mutableStateOf<Int?>(null) }
    var left by remember { mutableStateOf(0f) }
    var width by remember { mutableStateOf(1f) }
    val drawn by rememberDrawIn()
    val max = d.hourly.max().coerceAtLeast(20)
    val step = axisStep(max.toFloat())
    val top = (ceil(max / step.toDouble()) * step).toInt()
    Readout(picked?.let { "${n(d.hourly[it])} steps" }, picked?.let { "%02d:00 to %02d:00".format(it, (it + 1) % 24) }, "Drag across the day to read each hour")
    Canvas(Modifier.fillMaxWidth().height(210.dp).scrub(d) { x -> picked = ((x - left) / width * 24).toInt().coerceIn(0, 23) }) {
        val axisW = m.measure(n(top), Small).size.width + 8.dp.toPx()
        val axisH = m.measure("0", Small).size.height.toFloat()
        val y0 = axisH / 2
        val laneH = 10.dp.toPx()
        val bottom = size.height - axisH - 8.dp.toPx() - laneH - 12.dp.toPx()
        left = axisW
        width = size.width - axisW
        val slot = width / 24
        for (g in 0..top step step) {
            val y = bottom - (bottom - y0) * g / top
            drawLine(Palette.Border, Offset(axisW, y), Offset(size.width, y), 1.dp.toPx())
            drawText(m.measure(n(g), Small), topLeft = Offset(0f, y - axisH / 2))
        }
        val w = slot - 3.dp.toPx()
        d.hourly.forEachIndexed { h, v ->
            if (v < max / 100f) return@forEachIndexed // too small to see: read it by dragging
            val bh = ((bottom - y0) * v / top * stagger(drawn, h, 24)).coerceAtLeast(2.dp.toPx())
            val x = axisW + slot * h + (slot - w) / 2
            val c = if (picked == h) Palette.Accent else Palette.Text
            val r = minOf(4.dp.toPx(), bh / 2, w / 2)
            drawRoundRect(c, Offset(x, bottom - bh), Size(w, bh), CornerRadius(r))
            drawRect(c, Offset(x, bottom - r), Size(w, r)) // square at the baseline
        }
        // Walk lane: filled = known times, outlined = somewhere in this period.
        val ly = bottom + 12.dp.toPx()
        val day0 = d.date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        drawLine(Palette.Border, Offset(axisW, ly + laneH / 2), Offset(size.width, ly + laneH / 2), 1.dp.toPx())
        for (k in d.walks.sortedBy { it.timing != WalkTiming.WITHIN }) {
            val x1 = axisW + width * ((k.start - day0) / 86400f).coerceIn(0f, 1f)
            val x2 = axisW + width * ((k.end - day0) / 86400f).coerceIn(0f, 1f)
            val at = Offset(x1, ly)
            val sz = Size((x2 - x1).coerceAtLeast(3.dp.toPx()), laneH)
            if (k.timing == WalkTiming.WITHIN) {
                drawRoundRect(Palette.Card, at, sz, CornerRadius(3.dp.toPx()))
                drawRoundRect(Palette.Muted, at, sz, CornerRadius(3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            } else drawRoundRect(Palette.Accent, at, sz, CornerRadius(minOf(3.dp.toPx(), sz.width / 2)))
        }
        for (h in 0..24 step 6) {
            val t = m.measure("%02d:00".format(h % 24), Small)
            val x = axisW + slot * h - t.size.width * (if (h == 0) 0f else if (h == 24) 1f else 0.5f)
            drawText(t, topLeft = Offset(x, size.height - axisH))
        }
    }
    if (d.walks.isNotEmpty()) Legend(listOf("Walk, known times" to Palette.Accent, "Within this period" to Palette.Muted))
}

/**
 * One column per day, each from a low to a high value ([range]; null when there is no data).
 * With [base] the columns stand on it; without, they float. Tap a day to open it. [line] adds a
 * dashed reference line named by [lineLabel].
 */
@Composable
internal fun WeekChart(
    days: List<LocalDate>, selected: LocalDate, line: Float?, lineLabel: String?, base: Float?, onPick: (LocalDate) -> Unit,
    range: (Int) -> Pair<Float, Float>?,
) {
    val m = rememberTextMeasurer()
    var left by remember { mutableStateOf(0f) }
    var width by remember { mutableStateOf(1f) }
    val drawn by rememberDrawIn()
    val vals = days.indices.map(range)
    val hiV = maxOf(vals.maxOf { it?.second ?: 0f }, line ?: 0f)
    val loV = base ?: vals.mapNotNull { it?.first }.minOrNull() ?: 0f
    val step = axisStep((hiV - loV).coerceAtLeast(4f))
    val lo = floor(loV / step) * step
    val hi = (ceil(hiV / step) * step).coerceAtLeast(lo + step)
    Canvas(
        Modifier.fillMaxWidth().height(160.dp).scrub(days) { x ->
            onPick(days[((x - left) / width * days.size).toInt().coerceIn(0, days.lastIndex)])
        },
    ) {
        val axisW = m.measure(n(hi.toInt()), Small).size.width + 8.dp.toPx()
        val axisH = m.measure("0", Small).size.height.toFloat()
        val top = axisH / 2
        val bottom = size.height - axisH - 16.dp.toPx()
        left = axisW
        width = size.width - axisW
        val slot = width / days.size
        fun y(v: Float) = bottom - (bottom - top) * (v - lo) / (hi - lo)
        var g = lo
        while (g <= hi + 0.01f) {
            drawLine(Palette.Border, Offset(axisW, y(g)), Offset(size.width, y(g)), 1.dp.toPx())
            drawText(m.measure(n(g.toInt()), Small), topLeft = Offset(0f, y(g) - axisH / 2))
            g += step
        }
        val w = minOf(if (base != null) 22.dp.toPx() else 10.dp.toPx(), slot * 0.6f)
        days.forEachIndexed { i, d ->
            val on = d == selected
            val cx = axisW + slot * (i + 0.5f)
            val t = m.measure(d.format(DateTimeFormatter.ofPattern("EEE")), Small.copy(color = if (on) Palette.Text else Palette.Muted))
            drawText(t, topLeft = Offset(cx - t.size.width / 2, bottom + 6.dp.toPx()))
            if (on) drawCircle(Palette.Accent, 2.5.dp.toPx(), Offset(cx, size.height - 3.dp.toPx()))
            val (a, b) = vals[i] ?: return@forEachIndexed
            if (base != null && b <= base) return@forEachIndexed
            val c = if (on) Palette.Text else Palette.Light
            if (base != null) {
                val h = ((y(a) - y(b)) * stagger(drawn, i, days.size)).coerceAtLeast(2.dp.toPx())
                val r = minOf(4.dp.toPx(), h / 2)
                drawRoundRect(c, Offset(cx - w / 2, y(a) - h), Size(w, h), CornerRadius(r))
                drawRect(c, Offset(cx - w / 2, y(a) - r), Size(w, r))
            } else {
                val h = ((y(a) - y(b)) * stagger(drawn, i, days.size)).coerceAtLeast(w)
                drawRoundRect(c, Offset(cx - w / 2, (y(a) + y(b)) / 2 - h / 2), Size(w, h), CornerRadius(w / 2))
            }
        }
        if (line != null) drawLine(
            Palette.Muted, Offset(axisW, y(line)), Offset(size.width, y(line)), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
        )
    }
    if (lineLabel != null) Text("- - -  $lineLabel", color = Palette.Muted, fontSize = 11.sp)
}
