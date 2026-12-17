package com.watchhub.app.ui

import androidx.compose.foundation.Canvas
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
        item { StepsTrendCard(a) }
        if (a.peakHour != null) item { HourlyCard(a.hourlySteps, a.peakHour!!, a.rangeDays) }
        item { HeartTrendCard(a) }
        item { SleepTrendCard(a) }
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

@Composable
private fun StepsTrendCard(a: Analytics) {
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
            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                val n = values.size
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
private fun HourlyCard(hourly: List<Double>, peak: Int, rangeDays: Int) {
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
            Canvas(Modifier.fillMaxWidth().height(90.dp)) {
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
        }
    }
}

@Composable
private fun HeartTrendCard(a: Analytics) {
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
                Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                    fun x(i: Int) = if (a.days.size <= 1) 0f else i * size.width / (a.days.size - 1)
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
            }
        }
    }
}

@Composable
private fun SleepTrendCard(a: Analytics) {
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
            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                val n = a.days.size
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
