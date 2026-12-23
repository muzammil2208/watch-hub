package com.watchhub.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ble.ValueRec
import com.watchhub.app.data.SleepKind
import com.watchhub.app.data.SleepNight
import com.watchhub.app.data.SleepReader
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

private fun kindLabel(k: SleepKind) = when (k) { SleepKind.AWAKE -> "Awake"; SleepKind.REM -> "REM"; SleepKind.LIGHT -> "Light"; SleepKind.DEEP -> "Deep" }

/** Deeper sleep is darker; time awake is red. */
private fun kindColor(k: SleepKind) = when (k) {
    SleepKind.AWAKE -> Color(0xFFDC3A3C); SleepKind.REM -> Color(0xFFD2D2D6)
    SleepKind.LIGHT -> Color(0xFF929298); SleepKind.DEEP -> Color(0xFF5E5E64)
}

private fun hm(sec: Long) = ((sec + 30) / 60).let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" }

/** The Sleep page: loads the last 7 nights and the chosen night's heart rate. */
@Composable
fun SleepScreen(watchOnly: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var nights by remember { mutableStateOf<List<SleepNight>?>(null) }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var hr by remember { mutableStateOf<List<ValueRec>>(emptyList()) }
    val reader = remember(watchOnly) { SleepReader(context, watchOnly) }
    LaunchedEffect(reader) {
        nights = runCatching { reader.nights(7) }.getOrDefault(emptyList())
        date = nights?.lastOrNull()?.date
    }
    LaunchedEffect(date) {
        hr = emptyList()
        nights?.firstOrNull { it.date == date }?.let { hr = runCatching { reader.heartRate(it) }.getOrDefault(emptyList()) }
    }
    SleepContent(nights, date, hr, onPick = { date = it }, onBack = onBack)
}

@Composable
fun SleepContent(nights: List<SleepNight>?, date: LocalDate?, hr: List<ValueRec>, onPick: (LocalDate) -> Unit, onBack: () -> Unit) {
    val n = nights?.firstOrNull { it.date == date }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Text) }
            Text("Sleep", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        }
        LazyColumn(
            Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (n == null) {
                if (nights == null) item("loading") { LoadingCards() }
                else item {
                    Text("No sleep recorded in the last 7 nights. Wear the watch to bed and it appears here after a sync.",
                        color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.padding(4.dp))
                }
                return@LazyColumn
            }
            item { WeekCard(nights, n.date, onPick) }
            item {
                Card {
                    Column {
                        Label(n.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), Palette.Sleep)
                        Spacer(Modifier.height(14.dp))
                        val m = (n.asleepSec + 30) / 60
                        DotText("${m / 60}H ${m % 60}M", dot = 6.dp)
                        Spacer(Modifier.height(8.dp))
                        Text("asleep · ${clockTime(n.start)} to ${clockTime(n.end)}", color = Palette.Muted, fontSize = 13.sp)
                        if (n.spans.isNotEmpty()) {
                            Spacer(Modifier.height(16.dp))
                            StatPair("Time in bed" to hm(n.inBedSec), "Of it asleep" to "${n.efficiency}%")
                            Spacer(Modifier.height(12.dp))
                            StatPair("Times awake" to "${n.awakenings}", "Time awake" to hm(n.seconds(SleepKind.AWAKE)))
                        }
                    }
                }
            }
            if (n.spans.isEmpty()) item {
                Card { Text("This night was saved without sleep stages.", color = Palette.Muted, fontSize = 13.sp) }
            } else {
                item {
                    Card {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Label("Through the night", Palette.Sleep)
                            Hypnogram(n)
                        }
                    }
                }
                item {
                    Card {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Label("Stages", Palette.Sleep)
                            val total = n.spans.sumOf { it.end - it.start }.coerceAtLeast(1)
                            for (k in listOf(SleepKind.DEEP, SleepKind.LIGHT, SleepKind.REM, SleepKind.AWAKE)) {
                                val s = n.seconds(k)
                                BarRow(kindLabel(k), "${(s * 100.0 / total + 0.5).toInt()}%", s.toFloat() / total, hm(s), kindColor(k))
                            }
                        }
                    }
                }
            }
            if (hr.size >= 5) item {
                val low = hr.minBy { it.value }
                val avg = hr.map { it.value }.average().toInt()
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Label("Heart rate while asleep", Palette.Heart)
                        StatPair("Lowest" to "${low.value} bpm", "Average" to "$avg bpm")
                        TimeLineChart(
                            remember(hr) { hr.map { ChartPoint(it.time, it.value.toFloat()) } }, n.start, n.end, "bpm", maxGap = 2400,
                            xLabel = ::clockTime, average = avg.toFloat(), mark = ChartPoint(low.time, low.value.toFloat()) to "${low.value}",
                        )
                    }
                }
            }
        }
    }
}

/** Sleep stages as steps between four lanes, from awake at the top to deep at the bottom. */
@Composable
private fun Hypnogram(n: SleepNight) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Palette.Muted, fontSize = 10.sp, fontFamily = Mono)
    var picked by remember(n) { mutableStateOf<Int?>(null) }
    var left by remember { mutableStateOf(0f) }
    var width by remember { mutableStateOf(1f) }
    val p = picked?.let { n.spans.getOrNull(it) }
    Readout(p?.let { kindLabel(it.kind) }, p?.let { "${clockTime(it.start)} to ${clockTime(it.end)} · ${hm(it.end - it.start)}" }, "Drag across the night to read each stage")
    Canvas(Modifier.fillMaxWidth().height(190.dp).scrub(n) { x ->
        val t = n.start + ((x - left) / width * n.inBedSec).toLong()
        picked = n.spans.indices.minByOrNull { i -> n.spans[i].let { if (t < it.start) it.start - t else if (t > it.end) t - it.end else 0L } }
    }) {
        val lanes = SleepKind.entries
        val axisW = lanes.maxOf { measurer.measure(kindLabel(it), style).size.width } + 10.dp.toPx()
        val axisH = measurer.measure("0", style).size.height.toFloat()
        val bottom = size.height - axisH - 8.dp.toPx()
        left = axisW; width = size.width - axisW
        val lane = bottom / lanes.size
        val bar = lane * 0.46f
        fun x(t: Long) = axisW + width * (t - n.start).toFloat() / n.inBedSec
        fun mid(k: SleepKind) = lane * (k.ordinal + 0.5f)
        for (k in lanes) {
            val t = measurer.measure(kindLabel(k), style)
            drawText(t, topLeft = Offset(0f, mid(k) - t.size.height / 2))
            drawLine(Palette.Border, Offset(axisW, mid(k)), Offset(size.width, mid(k)), 1.dp.toPx())
        }
        // Thin risers show the order of the night; blocks sit on top.
        n.spans.zipWithNext().forEach { (a, b) -> drawLine(Palette.Track, Offset(x(b.start), mid(a.kind)), Offset(x(b.start), mid(b.kind)), 1.5.dp.toPx()) }
        n.spans.forEachIndexed { i, s ->
            val w = (x(s.end) - x(s.start)).coerceAtLeast(2.dp.toPx())
            val alpha = if (picked == null || picked == i) 1f else 0.45f
            drawRoundRect(kindColor(s.kind).copy(alpha = alpha), Offset(x(s.start), mid(s.kind) - bar / 2), Size(w, bar), CornerRadius(minOf(4.dp.toPx(), w / 2)))
        }
        for (i in 0..3) {
            val t = measurer.measure(clockTime(n.start + n.inBedSec * i / 3), style)
            val cx = axisW + width * i / 3f - t.size.width * (if (i == 0) 0f else if (i == 3) 1f else 0.5f)
            drawText(t, topLeft = Offset(cx, size.height - axisH))
        }
    }
}

/** Time asleep on each of the last 7 nights, split into stages. Tap a night to open it. */
@Composable
private fun WeekCard(nights: List<SleepNight>, selected: LocalDate, onPick: (LocalDate) -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Palette.Muted, fontSize = 10.sp, fontFamily = Mono)
    val days = (6L downTo 0L).map { LocalDate.now().minusDays(it) }
    val avg = nights.map { it.asleepSec }.average().toLong()
    val topH = (ceil(nights.maxOf { it.asleepSec } / 7200.0) * 2).toInt().coerceAtLeast(4)
    var left by remember { mutableStateOf(0f) }
    var width by remember { mutableStateOf(1f) }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("Last 7 nights", Palette.Sleep)
            Text("Average ${hm(avg)} asleep, from ${nights.size} night${if (nights.size == 1) "" else "s"}. Tap a night to open it.", color = Palette.Muted, fontSize = 12.sp)
            Canvas(Modifier.fillMaxWidth().height(170.dp).scrub(nights) { x ->
                val i = ((x - left) / width * 7).toInt().coerceIn(0, 6)
                if (nights.any { it.date == days[i] }) onPick(days[i])
            }) {
                val axisW = measurer.measure("${topH}h", style).size.width + 8.dp.toPx()
                val axisH = measurer.measure("0", style).size.height.toFloat()
                val top = axisH / 2
                val bottom = size.height - axisH - 16.dp.toPx()
                left = axisW; width = size.width - axisW
                val slot = width / 7
                fun h(sec: Long) = (bottom - top) * sec / (topH * 3600f)
                for (g in 0..topH step 2) {
                    val y = bottom - h(g * 3600L)
                    drawLine(Palette.Border, Offset(axisW, y), Offset(size.width, y), 1.dp.toPx())
                    drawText(measurer.measure("${g}h", style), topLeft = Offset(0f, y - axisH / 2))
                }
                days.forEachIndexed { i, d ->
                    val cx = axisW + slot * (i + 0.5f)
                    val on = d == selected
                    val t = measurer.measure(d.format(DateTimeFormatter.ofPattern("EEE")), style.copy(color = if (on) Palette.Text else Palette.Muted))
                    drawText(t, topLeft = Offset(cx - t.size.width / 2, bottom + 6.dp.toPx()))
                    if (on) drawCircle(Palette.Accent, 2.5.dp.toPx(), Offset(cx, size.height - 3.dp.toPx()))
                    val night = nights.firstOrNull { it.date == d } ?: return@forEachIndexed
                    val w = minOf(22.dp.toPx(), slot * 0.6f)
                    val gap = 2.dp.toPx()
                    val parts = if (night.spans.isEmpty()) listOf(kindColor(SleepKind.LIGHT) to night.asleepSec)
                    else listOf(SleepKind.DEEP, SleepKind.LIGHT, SleepKind.REM).map { kindColor(it) to night.seconds(it) }.filter { it.second > 0 }
                    var y = bottom
                    parts.forEachIndexed { k, (c, sec) ->
                        val ph = h(sec)
                        val last = k == parts.lastIndex
                        val bh = (ph - if (k == 0) 0f else gap).coerceAtLeast(1f)
                        drawRoundRect(c, Offset(cx - w / 2, y - ph), Size(w, bh), CornerRadius(if (last) 4.dp.toPx() else 0f))
                        if (last && bh > 8.dp.toPx()) drawRect(c, Offset(cx - w / 2, y - ph + bh - 4.dp.toPx()), Size(w, 4.dp.toPx()))
                        y -= ph
                    }
                }
                val ay = bottom - h(avg)
                drawLine(Palette.Muted, Offset(axisW, ay), Offset(size.width, ay), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
            Legend(listOf(SleepKind.DEEP, SleepKind.LIGHT, SleepKind.REM).map { kindLabel(it) to kindColor(it) })
        }
    }
}
