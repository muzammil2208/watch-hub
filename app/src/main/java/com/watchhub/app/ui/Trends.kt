package com.watchhub.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.data.Analytics
import com.watchhub.app.data.AnalyticsReader
import com.watchhub.app.data.DayStat
import com.watchhub.app.data.Format
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val RANGES = listOf(7, 30, 90)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrendsScreen(watchOnly: Boolean, goal: Long, reloadKey: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val reader = remember { AnalyticsReader(context) }
    var range by rememberSaveable { mutableIntStateOf(7) }
    var data by remember { mutableStateOf<Analytics?>(null) }
    var loading by remember { mutableStateOf(true) }
    // The day tapped in any chart; the same day is highlighted in all of them.
    val selected = remember(range) { mutableStateOf<Int?>(null) }
    val selectedHour = remember(range) { mutableStateOf<Int?>(null) }

    LaunchedEffect(range, watchOnly, goal, reloadKey) {
        loading = true
        data = runCatching { reader.read(range, watchOnly, goal) }.getOrNull()
        loading = false
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(top = 8.dp)) {
                Text("Trends", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
                Text("Your watch data over time", color = Palette.Muted, fontSize = 13.sp)
            }
        }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                RANGES.forEachIndexed { i, days ->
                    SegmentedButton(
                        selected = range == days,
                        onClick = { range = days },
                        shape = SegmentedButtonDefaults.itemShape(i, RANGES.size),
                    ) { Text("$days days") }
                }
            }
        }
        val a = data
        if (a == null) {
            item {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    if (loading) CircularProgressIndicator(color = Palette.Heart)
                    else Text("Couldn't read your history. Pull down on Today to refresh, then try again.", color = Palette.Muted)
                }
            }
            return@LazyColumn
        }
        if (loading) {
            item { Text("Updating…", color = Palette.Muted, fontSize = 12.sp) }
        }
        if (!a.hasData) {
            item {
                Card {
                    Text(
                        "No history for this period yet. Keep wearing your watch and syncing with Nothing X.",
                        color = Palette.Muted, fontSize = 14.sp,
                    )
                }
            }
            return@LazyColumn
        }
        item { InsightsCard(a.insights()) }
        item { StepsTrendCard(a, selected) }
        if (a.peakHour != null) item { HourlyCard(a.hourlySteps, a.peakHour!!, a.rangeDays, selectedHour) }
        item { HeartTrendCard(a, selected) }
        item { SleepTrendCard(a, selected) }
        item {
            Card {
                Column {
                    Label("Activity and SpO2", Palette.Oxygen)
                    Spacer(Modifier.height(10.dp))
                    StatGrid {
                        MiniValue(Modifier.weight(1f), Format.oneDecimal(a.distanceTotal), "km total")
                        MiniValue(Modifier.weight(1f), Format.whole(a.kcalAvg), "active kcal / day")
                        MiniValue(Modifier.weight(1f), a.spo2Avg?.let { Format.whole(it) + "%" } ?: "--", "avg SpO2")
                        MiniValue(Modifier.weight(1f), a.spo2Low?.let { Format.whole(it) + "%" } ?: "--", "lowest SpO2")
                    }
                }
            }
        }
        item {
            Text(
                "These figures describe your own data. They aren't medical advice.",
                color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun InsightsCard(lines: List<String>) {
    if (lines.isEmpty()) return
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Insights", Palette.Fitness)
            lines.forEach { line ->
                Row {
                    Box(Modifier.padding(top = 7.dp).size(5.dp).clip(CircleShape).background(Palette.Muted))
                    Spacer(Modifier.width(10.dp))
                    Text(line, color = Palette.Text, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
    }
}

private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

@Composable
private fun AxisLabels(days: List<DayStat>) {
    if (days.isEmpty()) return
    Row(Modifier.fillMaxWidth()) {
        Text(shortDay.format(days.first().date), color = Palette.Muted, fontSize = 11.sp)
        Spacer(Modifier.weight(1f))
        if (days.size > 2) Text(shortDay.format(days[days.size / 2].date), color = Palette.Muted, fontSize = 11.sp)
        Spacer(Modifier.weight(1f))
        Text("Today", color = Palette.Muted, fontSize = 11.sp)
    }
}

/**
 * Tap (or drag across) a chart to pick one of [count] slots. Tapping the picked slot again clears it.
 * [centered]: slots are points spread edge to edge (line chart) rather than equal-width bars.
 */
private fun Modifier.pickSlot(count: Int, state: MutableState<Int?>, centered: Boolean = false): Modifier =
    pointerInput(count, centered) {
        fun slot(x: Float): Int {
            val w = size.width.toFloat().coerceAtLeast(1f)
            val i = if (centered) (x / w * (count - 1)).roundToInt() else (x / w * count).toInt()
            return i.coerceIn(0, (count - 1).coerceAtLeast(0))
        }
        detectTapGestures { pos ->
            val i = slot(pos.x)
            state.value = if (state.value == i) null else i
        }
    }.pointerInput(count, centered) {
        detectHorizontalDragGestures { change, _ ->
            change.consume()
            val w = size.width.toFloat().coerceAtLeast(1f)
            val x = change.position.x.coerceIn(0f, w - 1f)
            state.value = (if (centered) (x / w * (count - 1)).roundToInt() else (x / w * count).toInt())
                .coerceIn(0, (count - 1).coerceAtLeast(0))
        }
    }

private fun dayName(d: DayStat): String {
    val today = java.time.LocalDate.now()
    return when (d.date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> Analytics.fmtDay(d.date)
    }
}

/** Exact numbers for the picked day, or a hint when nothing is picked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayDetail(title: String?, color: Color, values: List<Pair<String, String>>, hint: String = "Tap a bar to see that day's exact numbers") {
    Spacer(Modifier.height(12.dp))
    if (title == null) {
        Text(hint, color = Palette.Muted, fontSize = 12.sp)
        return
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.CardHigh).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        StatGrid {
            values.forEach { (v, unit) -> MiniValue(Modifier.weight(1f), v, unit) }
        }
    }
}

/** Light column behind the picked bar. */
private fun DrawScope.highlightSlot(index: Int?, count: Int) {
    if (index == null || count <= 0) return
    val w = size.width / count
    drawRoundRect(
        Palette.Text.copy(alpha = 0.10f),
        topLeft = Offset(index * w, 0f),
        size = Size(w, size.height),
        cornerRadius = CornerRadius(4.dp.toPx()),
    )
}

@Composable
private fun StepsTrendCard(a: Analytics, selected: MutableState<Int?>) {
    Card {
        Column {
            Label("Steps", Palette.Steps)
            Spacer(Modifier.height(10.dp))
            StatGrid {
                MiniValue(Modifier.weight(1f), Format.number(a.stepsAvg), "avg / day")
                MiniValue(Modifier.weight(1f), Format.number(a.stepsTotal), "total")
                MiniValue(Modifier.weight(1f), "${a.goalDays}/${a.daysWithSteps}", "goal days")
                MiniValue(Modifier.weight(1f), a.streak.toString(), "day streak")
            }
            Spacer(Modifier.height(14.dp))
            val values = a.days.map { (it.steps ?: 0L).toFloat() }
            val max = maxOf(values.maxOrNull() ?: 0f, a.goal.toFloat()).coerceAtLeast(1f)
            val sel = selected.value?.takeIf { it < values.size }
            Canvas(Modifier.fillMaxWidth().height(120.dp).pickSlot(values.size, selected)) {
                val n = values.size
                highlightSlot(sel, n)
                val gap = if (n > 40) 1.dp.toPx() else 3.dp.toPx()
                val w = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
                values.forEachIndexed { i, v ->
                    val h = size.height * (v / max)
                    drawRoundRect(
                        color = if (v >= a.goal) Palette.Steps else Palette.Steps.copy(alpha = 0.35f),
                        topLeft = Offset(i * (w + gap), size.height - h),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(minOf(w / 2, 4.dp.toPx())),
                    )
                }
                val goalY = size.height - size.height * (a.goal / max)
                drawLine(Palette.Muted.copy(alpha = 0.5f), Offset(0f, goalY), Offset(size.width, goalY), 1.dp.toPx())
            }
            Spacer(Modifier.height(6.dp))
            AxisLabels(a.days)
            val d = sel?.let { a.days[it] }
            DayDetail(
                d?.let(::dayName), Palette.Steps,
                if (d == null) emptyList() else listOf(
                    Format.number(d.steps ?: 0) to "steps",
                    "${((d.steps ?: 0) * 100 / a.goal.coerceAtLeast(1))}%" to "of ${Format.number(a.goal)} goal",
                    Format.oneDecimal(d.distanceKm) to "km",
                    Format.whole(d.kcal) to "active kcal",
                ),
            )
            val wd = a.weekdayAvg
            val we = a.weekendAvg
            if (wd != null && we != null && a.rangeDays >= 14) {
                Spacer(Modifier.height(12.dp))
                StatGrid {
                    MiniValue(Modifier.weight(1f), Format.number(wd), "weekday avg")
                    MiniValue(Modifier.weight(1f), Format.number(we), "weekend avg")
                    a.bestDay?.let { MiniValue(Modifier.weight(1f), Format.number(it.steps), "best · ${shortDay.format(it.date)}") }
                }
            }
        }
    }
}

@Composable
private fun HourlyCard(hourly: List<Double>, peak: Int, rangeDays: Int, selectedHour: MutableState<Int?>) {
    Card {
        Column {
            Label("When you move", Palette.Steps)
            Spacer(Modifier.height(6.dp))
            Text(
                "Average steps by hour, last ${minOf(rangeDays, 30)} days · peak ${Analytics.hourLabel(peak)}",
                color = Palette.Muted, fontSize = 12.sp,
            )
            Spacer(Modifier.height(12.dp))
            val max = (hourly.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
            val selH = selectedHour.value?.takeIf { it < hourly.size }
            Canvas(Modifier.fillMaxWidth().height(90.dp).pickSlot(hourly.size, selectedHour)) {
                highlightSlot(selH, hourly.size)
                val gap = 2.dp.toPx()
                val w = (size.width - gap * 23) / 24
                hourly.forEachIndexed { h, v ->
                    val bh = (size.height * (v / max)).toFloat()
                    drawRoundRect(
                        color = if (h == peak) Palette.Steps else Palette.Steps.copy(alpha = 0.3f),
                        topLeft = Offset(h * (w + gap), size.height - bh),
                        size = Size(w, bh),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                listOf("12 AM", "6 AM", "12 PM", "6 PM").forEach {
                    Text(it, color = Palette.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                }
            }
            DayDetail(
                selH?.let { "${Analytics.hourLabel(it)} – ${Analytics.hourLabel((it + 1) % 24)}" }, Palette.Steps,
                selH?.let { listOf(Format.number(hourly[it].roundToInt().toLong()) to "steps on average") } ?: emptyList(),
                hint = "Tap a bar to see that hour's average",
            )
        }
    }
}

@Composable
private fun HeartTrendCard(a: Analytics, selected: MutableState<Int?>) {
    Card {
        Column {
            Label("Heart rate", Palette.Heart)
            Spacer(Modifier.height(10.dp))
            StatGrid {
                MiniValue(Modifier.weight(1f), a.restingAvg?.roundToInt()?.toString() ?: "--", "avg resting")
                val change = a.restingAvg?.let { r -> a.prevRestingAvg?.let { (r - it).roundToInt() } }
                MiniValue(Modifier.weight(1f), change?.let { if (it > 0) "+$it" else "$it" } ?: "--", "vs before")
                MiniValue(Modifier.weight(1f), a.hrMinAll?.toString() ?: "--", "lowest")
                MiniValue(Modifier.weight(1f), a.hrMaxAll?.toString() ?: "--", "highest")
            }
            Spacer(Modifier.height(14.dp))
            val resting = a.days.map { it.restingHr?.toFloat() }
            val avg = a.days.map { it.hrAvg?.toFloat() }
            val all = (resting + avg).filterNotNull()
            if (all.size < 2) {
                Text("Not enough heart-rate history yet", color = Palette.Muted, fontSize = 13.sp)
            } else {
                val lo = all.min() - 4
                val hi = all.max() + 4
                val sel = selected.value?.takeIf { it < a.days.size }
                Canvas(Modifier.fillMaxWidth().height(110.dp).pickSlot(a.days.size, selected, centered = true)) {
                    fun x(i: Int) = if (a.days.size <= 1) 0f else i * size.width / (a.days.size - 1)
                    if (sel != null) drawLine(Palette.Text.copy(alpha = 0.35f), Offset(x(sel), 0f), Offset(x(sel), size.height), 1.5.dp.toPx())
                    fun y(v: Float) = size.height - (v - lo) / (hi - lo) * size.height
                    fun line(values: List<Float?>, color: Color, width: Float) {
                        val p = Path()
                        var started = false
                        values.forEachIndexed { i, v ->
                            if (v == null) return@forEachIndexed
                            if (!started) { p.moveTo(x(i), y(v)); started = true } else p.lineTo(x(i), y(v))
                        }
                        drawPath(p, color, style = Stroke(width, cap = StrokeCap.Round))
                        values.forEachIndexed { i, v -> if (v != null && values.size <= 31) drawCircle(color, width * 1.3f, Offset(x(i), y(v))) }
                    }
                    line(avg, Palette.Heart.copy(alpha = 0.35f), 2.dp.toPx())
                    line(resting, Palette.Heart, 2.5.dp.toPx())
                }
                Spacer(Modifier.height(6.dp))
                AxisLabels(a.days)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Legend(Palette.Heart, "Resting")
                    Spacer(Modifier.width(16.dp))
                    Legend(Palette.Heart.copy(alpha = 0.35f), "Daily average")
                }
                val d = sel?.let { a.days[it] }
                DayDetail(
                    d?.let(::dayName), Palette.Heart,
                    if (d == null) emptyList() else listOf(
                        (d.restingHr?.toString() ?: "--") to "resting bpm",
                        (d.hrAvg?.toString() ?: "--") to "average bpm",
                        (d.hrMin?.toString() ?: "--") to "lowest bpm",
                        (d.hrMax?.toString() ?: "--") to "highest bpm",
                        (d.spo2?.let { Format.whole(it) + "%" } ?: "--") to "SpO2",
                    ),
                    hint = "Tap the chart to see that day's exact numbers",
                )
            }
        }
    }
}

@Composable
private fun SleepTrendCard(a: Analytics, selected: MutableState<Int?>) {
    Card {
        Column {
            Label("Sleep", Palette.Sleep)
            Spacer(Modifier.height(10.dp))
            StatGrid {
                MiniValue(Modifier.weight(1f), Format.hm(a.sleepAvg), "avg / night")
                MiniValue(Modifier.weight(1f), a.bedtimeAvg?.let { Analytics.bedtimeLabel(it) } ?: "--", "avg bedtime")
                MiniValue(Modifier.weight(1f), a.wakeAvg?.let { Analytics.clockLabel(it) } ?: "--", "avg wake")
                MiniValue(Modifier.weight(1f), a.bedtimeSpread?.let { "±${it}m" } ?: "--", "regularity")
            }
            Spacer(Modifier.height(14.dp))
            if (a.nightsTracked == 0) {
                Text("No sleep tracked in this period", color = Palette.Muted, fontSize = 13.sp)
                return@Column
            }
            val maxMin = (a.days.maxOf { d ->
                maxOf(d.sleepMinutes ?: 0L, d.deepMinutes + d.lightMinutes + d.remMinutes + d.awakeMinutes)
            }).coerceAtLeast(60).toFloat()
            val sel = selected.value?.takeIf { it < a.days.size }
            Canvas(Modifier.fillMaxWidth().height(120.dp).pickSlot(a.days.size, selected)) {
                val n = a.days.size
                highlightSlot(sel, n)
                val gap = if (n > 40) 1.dp.toPx() else 3.dp.toPx()
                val w = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
                a.days.forEachIndexed { i, d ->
                    val x = i * (w + gap)
                    val parts = listOf(
                        d.deepMinutes to Palette.Deep,
                        d.lightMinutes to Palette.Light,
                        d.remMinutes to Palette.Rem,
                        d.awakeMinutes to Palette.Awake,
                    )
                    if (parts.sumOf { it.first } > 0) {
                        var top = size.height
                        parts.forEach { (m, c) ->
                            if (m <= 0) return@forEach
                            val h = size.height * (m / maxMin)
                            top -= h
                            drawRect(c, Offset(x, top), Size(w, h))
                        }
                    } else if ((d.sleepMinutes ?: 0) > 0) {
                        val h = size.height * (d.sleepMinutes!! / maxMin)
                        drawRect(Palette.Sleep, Offset(x, size.height - h), Size(w, h))
                    }
                }
                val eightH = size.height - size.height * (480f / maxMin)
                if (eightH > 0) drawLine(Palette.Muted.copy(alpha = 0.5f), Offset(0f, eightH), Offset(size.width, eightH), 1.dp.toPx())
            }
            Spacer(Modifier.height(6.dp))
            AxisLabels(a.days)
            val d = sel?.let { a.days[it] }
            DayDetail(
                d?.let { if (it.date == java.time.LocalDate.now()) "Last night" else "Night ending " + Analytics.fmtDay(it.date) }, Palette.Sleep,
                if (d == null) emptyList() else buildList {
                    add(Format.hm(d.sleepMinutes) to "asleep")
                    add(
                        (if (d.bedtimeOffset != null && d.wakeMinutes != null)
                            "${Analytics.bedtimeLabel(d.bedtimeOffset)}–${Analytics.clockLabel(d.wakeMinutes)}" else "--") to "in bed",
                    )
                    if (d.deepMinutes + d.lightMinutes + d.remMinutes + d.awakeMinutes > 0) {
                        add(Format.hm(d.deepMinutes) to "deep")
                        add(Format.hm(d.lightMinutes) to "light")
                        add(Format.hm(d.remMinutes) to "REM")
                        add(Format.hm(d.awakeMinutes) to "awake")
                    }
                },
            )
            val shares = a.stageShares
            if (shares.size == 4) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                    listOf(Palette.Deep, Palette.Light, Palette.Rem, Palette.Awake).forEachIndexed { i, c ->
                        if (shares[i] > 0) Box(Modifier.weight(shares[i].toFloat()).fillMaxHeight().background(c))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf("Deep" to Palette.Deep, "Light" to Palette.Light, "REM" to Palette.Rem, "Awake" to Palette.Awake)
                        .forEachIndexed { i, (name, c) -> Legend(c, "$name ${(shares[i] * 100).roundToInt()}%") }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("Line marks 8 hours · ${a.nightsTracked} nights tracked", color = Palette.Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(text, color = Palette.Muted, fontSize = 11.sp)
    }
}

@Composable
private fun StatTile(title: String, value: String, sub: String, color: Color, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Palette.Card).padding(14.dp)) {
        Column {
            Label(title, color)
            Spacer(Modifier.height(8.dp))
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
            Text(sub, color = Palette.Muted, fontSize = 11.sp)
        }
    }
}
