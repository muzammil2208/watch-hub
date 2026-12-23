package com.watchhub.app.ui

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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.data.DatedValue
import com.watchhub.app.data.DayReader
import com.watchhub.app.data.ReadingDay
import com.watchhub.app.data.StepDay
import com.watchhub.app.data.Walk
import com.watchhub.app.data.WalkTiming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun LocalDate.long() = when (this) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
}

private fun dateOf(sec: Long) = Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).toLocalDate()
private fun shortDate(sec: Long) = dateOf(sec).format(DateTimeFormatter.ofPattern("d MMM"))
private fun n(v: Int) = "%,d".format(v)

/** A back arrow, a title and a scrolling list of cards. */
@Composable
private fun DetailPage(title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Text) }
            Text(title, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        }
        LazyColumn(
            Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
    }
}

private fun LazyListScope.note(text: String) = item {
    Text(text, color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(4.dp))
}

private fun LazyListScope.loading() = item("loading") { LoadingCards() }

private fun LazyListScope.block(label: String, content: @Composable () -> Unit) = item {
    Card(Modifier.animateItem()) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Label(label, Palette.Text); content() } }
}

/** Loads once per key, off the main thread. Null while loading. */
@Composable
private fun <T> loaded(key: Any?, load: suspend () -> List<T>): List<T>? {
    var v by remember(key) { mutableStateOf<List<T>?>(null) }
    LaunchedEffect(key) { v = withContext(Dispatchers.IO) { runCatching { load() }.getOrDefault(emptyList()) } }
    return v
}

// ---------- steps ----------

@Composable
fun StepsDetail(watchOnly: Boolean, goal: Long, day: LocalDate, onBack: () -> Unit) {
    val context = LocalContext.current
    val days = loaded(watchOnly) { DayReader(context, watchOnly).steps(7) }
    var date by remember { mutableStateOf(day) }
    StepsContent(days, date, goal.toInt(), { date = it }, onBack)
}

@Composable
private fun StepsContent(days: List<StepDay>?, date: LocalDate, goal: Int, onPick: (LocalDate) -> Unit, onBack: () -> Unit) = DetailPage("Steps", onBack) {
    val d = days?.firstOrNull { it.date == date } ?: days?.lastOrNull()
    if (days == null || d == null) {
        if (days == null) loading() else note("No steps recorded yet.")
        return@DetailPage
    }
    block("Last 7 days") {
        Text("Average ${n(days.map { it.total }.average().toInt())} a day. Tap a day to open it.", color = Palette.Muted, fontSize = 12.sp)
        WeekChart(days.map { it.date }, d.date, goal.toFloat(), "Goal ${n(goal)}", 0f, onPick) { i -> 0f to days[i].total.toFloat() }
    }
    item {
        Card {
            Column {
                Label(d.date.long(), Palette.Steps)
                Spacer(Modifier.height(14.dp))
                DotText("${d.total}", dot = 7.dp)
                Spacer(Modifier.height(10.dp))
                Text("${d.total * 100L / goal.coerceAtLeast(1)}% of your ${n(goal)} goal", color = Palette.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                StatPair("Distance" to "%.1f km".format(d.km), "Active calories" to "${n(d.activeKcal)} kcal")
                val best = d.hourly.indices.maxBy { d.hourly[it] }
                if (d.hourly[best] > 0) {
                    Spacer(Modifier.height(12.dp))
                    StatPair("Busiest hour" to "%02d:00".format(best), "Hours with 250+ steps" to "${d.hourly.count { it >= 250 }}")
                }
            }
        }
    }
    block("When you walked") { HourChart(d) }
    block("Walks") {
        if (d.walks.isEmpty()) Text("No walks of 100 steps or more.", color = Palette.Muted, fontSize = 13.sp)
        d.walks.forEachIndexed { i, w ->
            if (i > 0) HorizontalDivider(color = Palette.Border)
            WalkRow(w)
        }
        if (d.walks.any { it.timing == WalkTiming.WITHIN }) Text(
            "While the phone isn't nearby, the watch saves about one total an hour, so those walks show a period instead of exact times. " +
                "Start a workout on the watch to get exact times.",
            color = Palette.Muted, fontSize = 12.sp,
        )
    }
    block("Where the steps came from") {
        val top = maxOf(d.total, 1).toFloat()
        BarRow("Watch", null, d.watch / top, n(d.watch), Palette.Text)
        BarRow("Phone", "while the watch was idle", d.phone / top, n(d.phone), Palette.Text)
        if (d.manual > 0) BarRow("Added by hand", null, d.manual / top, n(d.manual), Palette.Text)
    }
}

@Composable
private fun WalkRow(w: Walk) {
    val mins = ((w.end - w.start + 30) / 60).coerceAtLeast(1)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                if (w.timing == WalkTiming.WITHIN) "Between ${clockTime(w.start)} and ${clockTime(w.end)}" else "${clockTime(w.start)} to ${clockTime(w.end)}",
                color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            )
            Text(
                when (w.timing) {
                    WalkTiming.WORKOUT -> "${w.name} workout · $mins min"
                    WalkTiming.PHONE -> "$mins min · timed by the phone"
                    // Steps at a usual walking pace of about 100 a minute.
                    WalkTiming.WITHIN -> "${w.name} · about ${(w.steps / 100).coerceAtLeast(1)} min at a normal pace"
                },
                color = Palette.Muted, fontSize = 12.sp,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(n(w.steps), color = Palette.Text, fontSize = 16.sp, fontFamily = Mono)
            Text("%.1f km".format(w.km), color = Palette.Muted, fontSize = 12.sp)
        }
    }
}

// ---------- heart rate ----------

@Composable
fun HeartDetail(watchOnly: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val days = loaded(watchOnly) { DayReader(context, watchOnly).heart(7) }
    val resting = loaded(watchOnly) { DayReader(context, watchOnly).resting(30) }.orEmpty()
    var date by remember { mutableStateOf<LocalDate?>(null) }
    DetailPage("Heart rate", onBack) {
        val d = days?.firstOrNull { it.date == date } ?: days?.lastOrNull { it.readings.isNotEmpty() }
        if (days == null || d == null) {
            if (days == null) loading() else note("No heart rate readings in the last 7 days.")
            return@DetailPage
        }
        block("Last 7 days") {
            Text("Each bar runs from the day's lowest to highest reading. Tap a day to open it.", color = Palette.Muted, fontSize = 12.sp)
            WeekChart(days.map { it.date }, d.date, null, null, null, { date = it }) { i -> days[i].span() }
        }
        day(d, "bpm", showLow = false, gap = 2700, resting.lastOrNull { dateOf(it.time) == d.date })
        if (resting.size >= 2) block("Resting heart rate · 30 days") {
            StatPair("Latest" to "${resting.last().value.toInt()} bpm", "Average" to "${resting.map { it.value }.average().toInt()} bpm")
            TimeLineChart(
                resting.map { ChartPoint(it.time, it.value.toFloat()) }, resting.first().time, resting.last().time, "bpm",
                maxGap = 4 * 86400, xLabel = ::shortDate,
            )
        }
        note("Resting heart rate is your pulse when you are calm and still. This isn't medical advice.")
    }
}

private fun ReadingDay.span() = low?.let { l -> l.value.toFloat() to high!!.value.toFloat() }

/** The chosen day: figures with the exact times of the extremes, and a chart. */
private fun LazyListScope.day(d: ReadingDay, unit: String, showLow: Boolean, gap: Long, resting: DatedValue?) = block(d.date.long()) {
    val low = d.low
    val high = d.high
    if (low == null || high == null) {
        Text("No readings on this day.", color = Palette.Muted, fontSize = 13.sp)
        return@block
    }
    val u = if (unit == "%") "%" else " $unit"
    StatPair("Average" to "${d.average}$u", if (resting != null) "Resting" to "${resting.value.toInt()}$u" else "Readings" to n(d.readings.size))
    StatPair("Lowest, ${clockTime(low.time)}" to "${low.value}$u", "Highest, ${clockTime(high.time)}" to "${high.value}$u")
    val a = d.date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val m = if (showLow) low else high
    TimeLineChart(
        d.readings.map { ChartPoint(it.time, it.value.toFloat()) }, a, a + 86400, unit, maxGap = gap, xLabel = ::clockTime,
        mark = ChartPoint(m.time, m.value.toFloat()) to "${m.value}",
    )
}

// ---------- blood oxygen ----------

@Composable
fun OxygenDetail(watchOnly: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val days = loaded(watchOnly) { DayReader(context, watchOnly).oxygen(7) }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    DetailPage("Blood oxygen", onBack) {
        val d = days?.firstOrNull { it.date == date } ?: days?.lastOrNull { it.readings.isNotEmpty() }
        if (days == null || d == null) {
            if (days == null) loading() else note("No SpO2 readings in the last 7 days. Turn on SpO2 monitoring in Device, Health monitoring.")
            return@DetailPage
        }
        val all = days.flatMap { it.readings }
        block("Last 7 days") {
            Text("${all.count { it.value >= 95 }} of ${all.size} readings were 95% or higher. Tap a day to open it.", color = Palette.Muted, fontSize = 12.sp)
            WeekChart(days.map { it.date }, d.date, null, null, null, { date = it }) { i -> days[i].span() }
        }
        day(d, "%", showLow = true, gap = 5400, null)
        if (d.readings.isNotEmpty()) block("Every reading") {
            d.readings.reversed().chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    for (i in 0..3) Column(Modifier.weight(1f)) {
                        row.getOrNull(i)?.let {
                            Text("${it.value}%", color = Palette.Text, fontSize = 16.sp, fontFamily = Mono)
                            Text(clockTime(it.time), color = Palette.Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        note("At sea level, 95 to 100% is typical for most healthy people. Movement, cold skin or a loose strap can give a low reading. This isn't medical advice.")
    }
}

// ---------- VO2 max ----------

@Composable
fun Vo2Detail(watchOnly: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val all = loaded(watchOnly) { DayReader(context, watchOnly).vo2(90) }
    DetailPage("VO₂ max", onBack) {
        val last = all?.lastOrNull()
        if (all == null) loading()
        else if (last == null) note("No VO₂ max in the last 90 days.")
        else {
            block("Latest") {
                DotText("%.1f".format(last.value), dot = 7.dp)
                val app = remember(last.source) {
                    runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(last.source, 0)).toString() } }.getOrDefault("another app")
                }
                Text("ml/kg/min · ${shortDate(last.time)} at ${clockTime(last.time)} · saved by $app", color = Palette.Muted, fontSize = 13.sp)
            }
            if (all.size >= 2 && all.last().time > all.first().time) block("Last 90 days") {
                StatPair("Lowest" to "%.1f".format(all.minOf { it.value }), "Highest" to "%.1f".format(all.maxOf { it.value }))
                TimeLineChart(
                    all.map { ChartPoint(it.time, it.value.toFloat()) }, all.first().time, all.last().time, "ml/kg/min",
                    maxGap = 30L * 86400, xLabel = ::shortDate, color = Palette.Text,
                )
            }
        }
        note("VO₂ max estimates how much oxygen your body can use during hard exercise. Higher usually means better endurance. Watch Hub shows values other apps saved; it doesn't get VO₂ max from the watch.")
    }
}
