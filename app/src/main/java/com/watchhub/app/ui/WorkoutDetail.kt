package com.watchhub.app.ui

import android.content.Context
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.ble.RoutePoint
import com.watchhub.app.ble.ValueRec
import com.watchhub.app.ble.WorkoutRec
import com.watchhub.app.ble.WorkoutTypes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Heart rate zones, easy to hard: one red ramp, dark to light. */
val ZONES: List<Pair<String, Color>> = listOf(
    "Warm-up" to Color(0xFF8A1F26), "Fat burn" to Color(0xFFB3262D), "Aerobic" to Color(0xFFDC3A3C),
    "Anaerobic" to Color(0xFFF26E6A), "Maximum" to Color(0xFFFBA9A4),
)

/** Seconds in each zone (50, 60, 70, 80 and 90% of [maxHr] and up). Each reading counts until the next one. */
fun zoneSeconds(hr: List<ValueRec>, maxHr: Int): List<Int> {
    val out = IntArray(5)
    val gaps = hr.zipWithNext { a, b -> b.time - a.time }.sorted()
    val cap = ((gaps.getOrNull(gaps.size / 2) ?: 0L) * 3).coerceIn(15, 900)
    for ((a, b) in hr.zipWithNext()) {
        val z = ((a.value * 100.0 / maxHr - 50) / 10).let { if (it < 0) -1 else it.toInt().coerceAtMost(4) }
        if (z >= 0) out[z] += (b.time - a.time).coerceAtMost(cap).toInt()
    }
    return out.toList()
}

private fun metres(a: RoutePoint, b: RoutePoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * 6_371_000 * asin(sqrt(h))
}

/** Time for each full kilometre of the route, in seconds. */
fun splits(route: List<RoutePoint>): List<Int> {
    val out = mutableListOf<Int>()
    var dist = 0.0
    var mark = route.firstOrNull()?.time?.toDouble() ?: return out
    for ((a, b) in route.zipWithNext()) {
        val d = metres(a, b)
        while (d > 0 && dist + d >= (out.size + 1) * 1000.0) {
            val at = a.time + (b.time - a.time) * (((out.size + 1) * 1000.0 - dist) / d)
            out += (at - mark).toInt()
            mark = at
        }
        dist += d
    }
    return out
}

private fun pace(sec: Int) = "%d:%02d".format(sec / 60, sec % 60)

/** Everything recorded for one workout. */
@Composable
fun WorkoutDetail(w: WorkoutRec, hr: List<ValueRec>, route: List<RoutePoint>, onBack: () -> Unit, onDelete: (() -> Unit)?) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("workout_prefs", Context.MODE_PRIVATE) }
    var maxHr by remember { mutableIntStateOf(prefs.getInt("max_hr", 190)) }
    val x = w.extra
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochSecond(w.start).atZone(zone).format(DateTimeFormatter.ofPattern("EEEE d MMMM"))

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Text) }
            Text(WorkoutTypes.name(w.type), color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
        }
        LazyColumn(
            Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card {
                    Column {
                        Label("Duration", Palette.Fitness)
                        Spacer(Modifier.height(14.dp))
                        DotText(elapsed(w.durationSec.toLong()), dot = 7.dp)
                        Spacer(Modifier.height(12.dp))
                        Text("$date · ${clockTime(w.start)} to ${clockTime(w.end)}", color = Palette.Muted, fontSize = 13.sp)
                        Text(if (w.fromPhone) "Started in Watch Hub" else "Recorded on the watch", color = Palette.Muted, fontSize = 12.sp)
                    }
                }
            }
            val stats = listOfNotNull(
                w.distanceM.takeIf { it > 0 }?.let { "Distance" to "%.2f km".format(it / 1000.0) },
                w.paceSecPerKm.takeIf { it in 1..3599 }?.let { "Average pace" to "${pace(it)} /km" },
                w.kcal.takeIf { it > 0 }?.let { "Calories" to "$it kcal" },
                w.steps.takeIf { it > 0 }?.let { "Steps" to "%,d".format(it) },
                x?.maxPaceSecPerKm?.takeIf { it in 1..3599 }?.let { "Best pace" to "${pace(it)} /km" },
                x?.cadence?.takeIf { it > 0 }?.let { "Cadence (steps a minute)" to "$it" },
                x?.strideCm?.takeIf { it > 0 }?.let { "Stride" to "$it cm" },
            )
            if (stats.isNotEmpty()) item {
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Label("Summary", Palette.Fitness)
                        stats.chunked(2).forEach { StatPair(it[0], it.getOrNull(1)) }
                    }
                }
            }
            item {
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Label("Heart rate", Palette.Heart)
                        if (hr.size < 2) {
                            Text(if (w.avgHr > 0) "Average ${w.avgHr} bpm" else "No heart rate readings for this workout.", color = Palette.Muted, fontSize = 13.sp)
                        } else {
                            val top = hr.maxBy { it.value }
                            val avg = if (w.avgHr > 0) w.avgHr else hr.map { it.value }.average().toInt()
                            StatPair("Average" to "$avg bpm", "Highest" to "${top.value} bpm")
                            val pts = remember(hr) { hr.map { ChartPoint(it.time, it.value.toFloat()) } }
                            TimeLineChart(
                                pts, w.start, w.end, "bpm", maxGap = if (w.fromPhone) 1200 else 60,
                                xLabel = { elapsed((it - w.start).coerceAtLeast(0)) }, average = avg.toFloat(),
                                mark = ChartPoint(top.time, top.value.toFloat()) to "${top.value}",
                            )
                        }
                    }
                }
            }
            val fromWatch = x?.zoneMin?.takeIf { it.size == 5 && it.sum() > 0 }?.map { it * 60 }
            if (fromWatch != null || hr.size >= 10) item {
                val secs = fromWatch ?: remember(hr, maxHr) { zoneSeconds(hr, maxHr) }
                val total = secs.sum().coerceAtLeast(1)
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Label("Time in heart rate zones", Palette.Heart)
                        ZONES.forEachIndexed { i, (name, c) ->
                            val note = if (fromWatch != null) null else {
                                val lo = maxHr * (50 + i * 10) / 100
                                if (i == 4) "$lo+" else "$lo to ${maxHr * (60 + i * 10) / 100 - 1}"
                            }
                            BarRow(name, note, secs[i].toFloat() / total, elapsed(secs[i].toLong()), c)
                        }
                        if (fromWatch != null) Text("Measured by the watch.", color = Palette.Muted, fontSize = 12.sp)
                        else Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Worked out from your readings, using a maximum heart rate of $maxHr. Set it to yours (often 220 minus age).",
                                color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { maxHr = (maxHr - 1).coerceAtLeast(140); prefs.edit().putInt("max_hr", maxHr).apply() }) { Text("−") }
                            TextButton(onClick = { maxHr = (maxHr + 1).coerceAtMost(220); prefs.edit().putInt("max_hr", maxHr).apply() }) { Text("+") }
                        }
                    }
                }
            }
            if (x != null && (x.trainingLoad > 0 || x.aerobic > 0 || x.anaerobic > 0)) item {
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Label("Training load", Palette.Fitness)
                        StatPair("From the watch; higher means harder" to "${x.trainingLoad}", null)
                        if (x.aerobic > 0 || x.anaerobic > 0) BarRow("Aerobic", "of 5", (x.aerobic / 5).toFloat(), "%.1f".format(x.aerobic), Palette.Text)
                        if (x.aerobic > 0 || x.anaerobic > 0) BarRow("Anaerobic", "of 5", (x.anaerobic / 5).toFloat(), "%.1f".format(x.anaerobic), Palette.Text)
                    }
                }
            }
            if (route.size >= 2) {
                item {
                    Card {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Label("Route", Palette.Fitness)
                            RouteDrawing(route)
                            Text("○ Start   ● Finish · north is up. Drawn from the watch's GPS points; nothing is sent to a map service.", color = Palette.Muted, fontSize = 12.sp)
                        }
                    }
                }
                val km = splits(route)
                if (km.isNotEmpty()) item {
                    val slow = km.max().toFloat()
                    val best = km.min()
                    Card {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Label("Pace per kilometre", Palette.Fitness)
                            km.forEachIndexed { i, s ->
                                BarRow("Km ${i + 1}", if (s == best && km.size > 1) "fastest" else null, s / slow, pace(s), if (s == best) Palette.Accent else Palette.Text)
                            }
                            Text("Shorter bars are faster.", color = Palette.Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

/** The GPS track to scale, without map tiles. */
@Composable
private fun RouteDrawing(route: List<RoutePoint>) {
    Canvas(Modifier.fillMaxWidth().height(230.dp)) {
        val pad = 14.dp.toPx()
        val midLat = (route.minOf { it.lat } + route.maxOf { it.lat }) / 2
        val k = cos(Math.toRadians(midLat)) // a degree of longitude is shorter away from the equator
        val x0 = route.minOf { it.lon } * k; val x1 = route.maxOf { it.lon } * k
        val y0 = route.minOf { it.lat }; val y1 = route.maxOf { it.lat }
        val scale = minOf((size.width - 2 * pad) / max(x1 - x0, 1e-6), (size.height - 2 * pad) / max(y1 - y0, 1e-6))
        val ox = (size.width - (x1 - x0) * scale) / 2
        val oy = (size.height - (y1 - y0) * scale) / 2
        fun at(p: RoutePoint) = Offset((ox + (p.lon * k - x0) * scale).toFloat(), (oy + (y1 - p.lat) * scale).toFloat())
        val path = Path()
        route.forEachIndexed { i, p -> at(p).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
        drawPath(path, Palette.Text, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val s = at(route.first()); val e = at(route.last())
        drawCircle(Palette.Card, 8.dp.toPx(), s); drawCircle(Palette.Text, 5.dp.toPx(), s, style = Stroke(2.dp.toPx()))
        drawCircle(Palette.Card, 8.dp.toPx(), e); drawCircle(Palette.Accent, 6.dp.toPx(), e)
    }
}
