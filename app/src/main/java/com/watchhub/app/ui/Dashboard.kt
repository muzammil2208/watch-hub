package com.watchhub.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border

import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchhub.app.data.DaySteps
import com.watchhub.app.data.Format
import com.watchhub.app.data.HealthSnapshot
import com.watchhub.app.data.HrPoint

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Dashboard(
    snapshot: HealthSnapshot,
    refreshing: Boolean,
    watchOnly: Boolean,
    backgroundAllowed: Boolean,
    onRefresh: () -> Unit,
    syncing: Boolean,
    onSyncWatch: () -> Unit,
    onAddSteps: () -> Unit,
    onWatchOnlyChange: (Boolean) -> Unit,
    onGoalChange: (Long) -> Unit,
    onFixPermissions: () -> Unit,
    /** Opens a card's page: steps, steps:<date>, heart, sleep, spo2 or vo2. */
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header(snapshot, syncing, onSyncWatch) }
            if (!snapshot.hasAnyData && snapshot.fetchedAt > 0) {
                item { EmptyNotice(watchOnly) }
            }
            if (!backgroundAllowed) {
                item { BackgroundNotice(onFixPermissions) }
            }
            item { StepsCard(snapshot, onAddSteps) { onOpen("steps") } }
            item { HeartCard(snapshot) { onOpen("heart") } }
            item { SleepCard(snapshot) { onOpen("sleep") } }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmallStat(
                        "spo2", "SpO2", snapshot.spo2?.let { Format.whole(it) + "%" } ?: "--",
                        snapshot.spo2Time?.let { "at " + Format.clock(it) } ?: "no reading",
                        Palette.Oxygen, Modifier.weight(1f), { onOpen("spo2") },
                    )
                    SmallStat(
                        "vo2", "VO₂ max", Format.oneDecimal(snapshot.vo2Max),
                        "ml/kg/min", Palette.Fitness, Modifier.weight(1f), { onOpen("vo2") },
                    )
                }
            }
            item { WeekCard(snapshot.weekSteps, snapshot.stepsGoal) { onOpen("steps:$it") } }
            item { SettingsCard(watchOnly, snapshot.stepsGoal, onWatchOnlyChange, onGoalChange) }
            item {
                Text(
                    "Data comes from Health Connect. It updates when your watch syncs. " +
                        "Distance adds your measured workouts to walking steps × stride for " +
                        "${Format.whole(snapshot.heightCm ?: 170.0)} cm height" +
                        (if (snapshot.heightCm == null) " (default)" else "") +
                        ". Total kcal includes an estimated resting burn.",
                    color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun Header(s: HealthSnapshot, syncing: Boolean, onSyncWatch: () -> Unit) {
    Column(Modifier.fillMaxWidth().reveal().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM")), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.Text, modifier = Modifier.weight(1f))
            FilledTonalButton(onClick = onSyncWatch, enabled = !syncing) {
                if (syncing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Palette.Text)
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(if (syncing) "Syncing" else "Sync")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val fresh = s.lastWatchData != null &&
                System.currentTimeMillis() - s.lastWatchData < 2 * 60 * 60 * 1000
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (fresh) Palette.Steps else Palette.Muted))
            Spacer(Modifier.width(6.dp))
            Text(
                if (syncing) "Syncing with your watch…"
                else "CMF Watch Pro 2 · data from ${Format.ago(s.lastWatchData)}",
                color = Palette.Muted, fontSize = 13.sp,
            )
        }
    }
}

@Composable
internal fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Border, RoundedCornerShape(24.dp))

            .padding(18.dp)
    ) { content() }
}

/** Makes a whole card open its page, which grows out of the card ([key] is the page's name). */
@Composable
private fun opens(key: String, onOpen: () -> Unit) = Modifier.morph(key).pressable(onClick = onOpen)

/** The line at the bottom of a card that opens a page. */
@Composable
private fun MoreHint(text: String) {
    Text("$text ›", color = Palette.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
}

/** Section label: a red dot and small monospaced capitals. */
@Composable
internal fun Label(text: String, @Suppress("UNUSED_PARAMETER") color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Accent))
        Spacer(Modifier.width(10.dp))
        Text(
            text.uppercase(), color = Palette.Text, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 1.sp, fontFamily = Mono,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StepsCard(s: HealthSnapshot, onAddSteps: () -> Unit, onOpen: () -> Unit) {
    Card(opens("steps", onOpen).reveal(80)) {
      Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("Steps today", Palette.Steps)
                Spacer(Modifier.height(10.dp))
                // Rolls up to the new total after a sync.
                val steps by androidx.compose.animation.core.animateIntAsState((s.stepsToday ?: 0L).toInt(), androidx.compose.animation.core.tween(900), label = "steps")
                DotText(if (s.stepsToday == null) Format.number(null) else "$steps", dot = 6.dp)
                Spacer(Modifier.height(6.dp))
                Text("of ${Format.number(s.stepsGoal)} goal", color = Palette.Muted, fontSize = 13.sp)
            }
            val progress = ((s.stepsToday ?: 0L).toFloat() / s.stepsGoal.coerceAtLeast(1)).coerceIn(0f, 1f)
            Ring(progress, Palette.Steps, Modifier.size(110.dp)) {
                Text("${(progress * 100).toInt()}%", color = Palette.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        StatGrid(columns = 3) {
            MiniValue(Modifier.weight(1f), Format.oneDecimal(s.distanceKm), "km")
            MiniValue(Modifier.weight(1f), Format.whole(s.activeKcal), "Active kcal")
            MiniValue(Modifier.weight(1f), Format.whole(s.totalKcal), "Total kcal")
        }
        Spacer(Modifier.height(12.dp))
        StepSourcesBlock(s)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Missed a walk?",
                color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = onAddSteps) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add steps")
            }
        }
        MoreHint("See each hour and your walks")
      }
    }
}

/** Where today's steps came from, and which of them are counted. */
@Composable
private fun StepSourcesBlock(s: HealthSnapshot) {
    val watch = s.stepsWatchToday ?: return
    val phone = s.stepsPhoneToday ?: 0L
    val counted = s.stepsPhoneCounted ?: 0L
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, Palette.Border, RoundedCornerShape(14.dp)).padding(12.dp)) {
        val expanded = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        val turn by androidx.compose.animation.core.animateFloatAsState(if (expanded.value) 180f else 0f, label = "Source disclosure")
        Row(Modifier.fillMaxWidth().pressable(10.dp) { expanded.value = !expanded.value }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Step sources", color = Palette.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown,
                if (expanded.value) "Collapse" else "Expand", tint = Palette.Muted,
                modifier = Modifier.graphicsLayer { rotationZ = turn })
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded.value) {
            Column {
        Spacer(Modifier.height(6.dp))
        SourceRow("Watch", Format.number(watch), null)
        SourceRow(
            "Phone and other apps", Format.number(counted),
            when {
                phone == 0L -> "none today"
                counted == 0L && s.stepsPhoneCounted == 0L && phone > 0 -> "${Format.number(phone)} recorded, all while the watch was counting"
                counted < phone -> "of ${Format.number(phone)}: only while the watch was idle"
                else -> "watch was idle"
            },
        )
        if (s.manualStepsToday > 0) SourceRow("Added by hand", Format.number(s.manualStepsToday), null)
            }
        }
    }
}

@Composable
private fun SourceRow(name: String, value: String, note: String?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Palette.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(value, color = Palette.Text, fontSize = 14.sp, lineHeight = 19.sp, fontFamily = Mono)
        }
        if (note != null) Text(note, color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
internal fun MiniValue(modifier: Modifier, value: String, unit: String) {
    Column(modifier) {
        Text(value, color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(unit, color = Palette.Muted, fontSize = 13.sp, lineHeight = 17.sp)
    }
}

/** Progress drawn as a ring of dots that fill in smoothly. */
@Composable
private fun Ring(progress: Float, color: Color, modifier: Modifier, center: @Composable () -> Unit) {
    val p by androidx.compose.animation.core.animateFloatAsState(
        progress.coerceIn(0f, 1f), androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "ring",
    )
    val drawn by rememberDrawIn(1000)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val dots = 48
            val mid = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2 - 5.dp.toPx()
            val dotR = 3.dp.toPx()
            for (i in 0 until dots) {
                val a = Math.toRadians(i * 360.0 / dots - 90)
                val on = i < (p * drawn * dots).toInt() || (p > 0f && i == 0)
                drawCircle(
                    if (on && i == (p * drawn * dots).toInt() - 1) Palette.Accent else if (on) color else Palette.Track, if (on) dotR else dotR * 0.8f,
                    Offset(mid.x + (r * kotlin.math.cos(a)).toFloat(), mid.y + (r * kotlin.math.sin(a)).toFloat()),
                )
            }
        }
        center()
    }
}

@Composable
private fun HeartCard(s: HealthSnapshot, onOpen: () -> Unit) {
    Card(opens("heart", onOpen).reveal(120)) {
        Column {
            Label("Heart rate", Palette.Heart)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(s.hrLatest?.toString() ?: "--", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
                Spacer(Modifier.width(6.dp))
                Text("bpm", color = Palette.Muted, fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))
                Spacer(Modifier.weight(1f))
                Text(
                    s.hrLatestTime?.let { "at ${Format.clock(it)}" } ?: "",
                    color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            HrChart(s.hrToday, Modifier.fillMaxWidth().height(90.dp))
            Spacer(Modifier.height(12.dp))
            StatGrid {
                MiniValue(Modifier.weight(1f), s.restingHr?.toString() ?: "--", "resting")
                MiniValue(Modifier.weight(1f), s.hrMin?.toString() ?: "--", "24h low")
                MiniValue(Modifier.weight(1f), s.hrAvg?.toString() ?: "--", "24h avg")
                MiniValue(Modifier.weight(1f), s.hrMax?.toString() ?: "--", "24h high")
            }
            MoreHint("See each day and resting heart rate")
        }
    }
}

@Composable
private fun HrChart(points: List<HrPoint>, modifier: Modifier) {
    if (points.size < 2) {
        Box(modifier.clip(RoundedCornerShape(12.dp)).background(Palette.CardHigh), contentAlignment = Alignment.Center) {
            Text("No heart-rate samples in the last 24 h", color = Palette.Muted, fontSize = 12.sp)
        }
        return
    }
    val drawn by rememberDrawIn(1000)
    Canvas(modifier) {
        val minT = points.first().time.toFloat()
        val maxT = points.last().time.toFloat()
        val lo = (points.minOf { it.bpm } - 5).toFloat()
        val hi = (points.maxOf { it.bpm } + 5).toFloat()
        fun x(t: Long) = (t - minT) / (maxT - minT).coerceAtLeast(1f) * size.width
        fun y(b: Long) = size.height - (b - lo) / (hi - lo).coerceAtLeast(1f) * size.height
        val line = Path()
        points.forEachIndexed { i, p -> if (i == 0) line.moveTo(x(p.time), y(p.bpm)) else line.lineTo(x(p.time), y(p.bpm)) }
        val fill = Path().apply {
            addPath(line)
            lineTo(x(points.last().time), size.height)
            lineTo(x(points.first().time), size.height)
            close()
        }
        clipRect(right = size.width * drawn) {
            drawPath(fill, Palette.Heart.copy(alpha = 0.15f))
            drawPath(line, Palette.Heart, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun SleepCard(s: HealthSnapshot, onOpen: () -> Unit) {
    Card(opens("sleep", onOpen).reveal(100)) {
        Column {
            Label("Last sleep", Palette.Sleep)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Format.hm(s.sleepMinutes), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
                Spacer(Modifier.weight(1f))
                if (s.sleepStart != null) {
                    Text(
                        "${Format.clock(s.sleepStart)} – ${Format.clock(s.sleepEnd)}",
                        color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
            val stages = listOf(
                Triple("Deep", s.deepMinutes ?: 0L, Palette.Deep),
                Triple("Light", s.lightMinutes ?: 0L, Palette.Light),
                Triple("REM", s.remMinutes ?: 0L, Palette.Rem),
                Triple("Awake", s.awakeMinutes ?: 0L, Palette.Awake),
            )
            val total = stages.sumOf { it.second }
            if (total > 0) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
                    stages.filter { it.second > 0 }.forEach { (_, mins, color) ->
                        Box(Modifier.weight(mins.toFloat()).fillMaxHeight().background(color))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    stages.forEach { (name, mins, color) ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                                Spacer(Modifier.width(4.dp))
                                Text(name, color = Palette.Muted, fontSize = 12.sp)
                            }
                            Text(Format.hm(mins), color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (s.sleepMinutes == null) {
                Text("No sleep recorded in the last 36 h", color = Palette.Muted, fontSize = 13.sp)
            }
            MoreHint("See stages and the last 7 nights")
        }
    }
}

@Composable
private fun SmallStat(key: String, title: String, value: String, sub: String, color: Color, modifier: Modifier, onOpen: () -> Unit) {
    Box(modifier.then(opens(key, onOpen)).background(Palette.Card).border(1.dp, Palette.Border, RoundedCornerShape(24.dp)).padding(18.dp)) {
        Column {
            Label(title, color)
            Spacer(Modifier.height(10.dp))
            Text(value, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
            Text(sub, color = Palette.Muted, fontSize = 12.sp)
            MoreHint("Details")
        }
    }
}

@Composable
private fun WeekCard(days: List<DaySteps>, goal: Long, onOpen: (java.time.LocalDate) -> Unit) {
    // The bars pick a day; the rest of the card opens that day (or today).
    var picked by remember(days.size) { mutableStateOf<Int?>(null) }
    val day = java.time.LocalDate.now().minusDays((days.lastIndex - (picked ?: days.lastIndex)).toLong())
    Card(opens("week") { onOpen(day) }) {
        Column {
            Label("Steps · last 7 days", Palette.Steps)
            Spacer(Modifier.height(14.dp))
            if (days.isEmpty()) {
                Text("No step history yet", color = Palette.Muted, fontSize = 13.sp)
                return@Column
            }
            val drawn by rememberDrawIn()
            val max = maxOf(days.maxOf { it.steps }, goal).toFloat().coerceAtLeast(1f)
            Row(
                Modifier.fillMaxWidth().height(120.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                days.forEachIndexed { i, d ->
                    val isToday = i == days.lastIndex
                    val isPicked = picked == i
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isPicked) Palette.Text.copy(alpha = 0.10f) else Color.Transparent)
                            .clickable { picked = if (isPicked) null else i },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Canvas(Modifier.fillMaxWidth().height(96.dp)) {
                            val h = size.height * (d.steps / max) * stagger(drawn, i, days.size)
                            val goalY = size.height - size.height * (goal / max)
                            drawRoundRect(
                                color = if (d.steps >= goal) Palette.Steps else if (isToday) Palette.Steps.copy(alpha = 0.7f) else Palette.Track,
                                topLeft = Offset(0f, size.height - h),
                                size = Size(size.width, h),
                                cornerRadius = CornerRadius(6.dp.toPx()),
                            )
                            drawLine(Palette.Muted.copy(alpha = 0.4f), Offset(0f, goalY), Offset(size.width, goalY), 1.dp.toPx())
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(d.label, color = if (isToday || isPicked) Palette.Text else Palette.Muted, fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val p = picked?.let { days.getOrNull(it) }
            Text(
                if (p == null) "Tap a bar to see that day's exact steps"
                else "${if (picked == days.lastIndex) "Today" else if (picked == days.lastIndex - 1) "Yesterday" else p.label} · " +
                    "${Format.number(p.steps)} steps · ${p.steps * 100 / goal.coerceAtLeast(1)}% of goal",
                color = if (p == null) Palette.Muted else Palette.Text,
                fontSize = if (p == null) 12.sp else 14.sp,
                fontWeight = if (p == null) FontWeight.Normal else FontWeight.SemiBold,
            )
            MoreHint(if (p == null) "See when you walked" else "See when you walked that day")
        }
    }
}

@Composable
private fun SettingsCard(
    watchOnly: Boolean,
    goal: Long,
    onWatchOnlyChange: (Boolean) -> Unit,
    onGoalChange: (Long) -> Unit,
) {
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label("Settings", Palette.Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Only watch data", color = Palette.Text, fontSize = 15.sp)
                    Text(
                        if (watchOnly) "Steps from the watch only" else "Adds phone steps from times the watch wasn't counting",
                        color = Palette.Muted, fontSize = 12.sp,
                    )
                }
                Switch(
                    checked = watchOnly, onCheckedChange = onWatchOnlyChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = Palette.Steps, checkedThumbColor = Palette.Bg),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Daily step goal", color = Palette.Text, fontSize = 15.sp)
                    Text(Format.number(goal), color = Palette.Muted, fontSize = 12.sp)
                }
                FilledTonalButton(onClick = { onGoalChange((goal - 500).coerceAtLeast(1000)) }) { Text("−") }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { onGoalChange((goal + 500).coerceAtMost(50_000)) }) { Text("+") }
            }
        }
    }
}

@Composable
private fun EmptyNotice(watchOnly: Boolean) {
    Card {
        Column {
            Text("No watch data found yet", color = Palette.Text, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                if (watchOnly) "Open Nothing X so it syncs your watch, then pull down to refresh. " +
                    "You can also turn off \"Only watch data\" below to see data from other apps."
                else "Open Nothing X so it syncs your watch, then pull down to refresh.",
                color = Palette.Muted, fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun BackgroundNotice(onFix: () -> Unit) {
    Card {
        Column {
            Text("Some access is turned off", color = Palette.Text, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Allow background access so widgets update while the app is closed, and past data so Trends can show more than 30 days.",
                color = Palette.Muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(onClick = onFix) { Text("Allow") }
        }
    }
}

/** Lays stats out two per row so they never squeeze, even with a large system font. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StatGrid(columns: Int = 2, content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        maxItemsInEachRow = columns,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}
