package com.watchhub.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import com.watchhub.app.ble.HealthWriter
import com.watchhub.app.ble.WatchLink
import com.watchhub.app.ble.WorkoutRec
import com.watchhub.app.ble.WorkoutTypes
import com.watchhub.app.ble.Workouts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Workouts the phone can start. */
private val QUICK_TYPES = listOf(0x02, 0x01, 0x03, 0x05, 0x72, 0x13, 0x0F, 0x5C, 0x1A, 0x06, 0x07, 0x0B)

@Composable
fun WorkoutsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val active by Workouts.active.collectAsState()
    val link by WatchLink.status.collectAsState()
    var data by remember { mutableStateOf<Workouts.Data?>(null) }
    val list = data?.workouts.orEmpty()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var reload by remember { mutableIntStateOf(0) }
    var type by remember { mutableIntStateOf(0x02) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var canSave by remember { mutableStateOf(true) }
    var open by remember { mutableStateOf<WorkoutRec?>(null) }

    val permission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        canSave = HealthWriter.EXERCISE in it
        if (canSave) scope.launch { withContext(Dispatchers.IO) { com.watchhub.app.ble.WatchSync(context).saveToHealthConnect() } }
    }

    LaunchedEffect(reload, link.lastSync) {
        data = withContext(Dispatchers.IO) { Workouts.load(context) }
        canSave = runCatching {
            HealthWriter.EXERCISE in androidx.health.connect.client.HealthConnectClient.getOrCreate(context)
                .permissionController.getGrantedPermissions()
        }.getOrDefault(true)
    }
    LaunchedEffect(active) {
        while (active != null) { now = System.currentTimeMillis(); delay(1000) }
    }

    BackHandler(enabled = open != null) { open = null }
    val spec = tween<androidx.compose.ui.unit.IntOffset>(320, easing = FastOutSlowInEasing)
    AnimatedContent(
        targetState = open, modifier = modifier, label = "workout",
        transitionSpec = {
            if (targetState != null) (slideInHorizontally(spec) { it } + fadeIn(tween(200))).togetherWith(slideOutHorizontally(spec) { -it / 5 } + fadeOut(tween(200)))
            else (slideInHorizontally(spec) { -it / 5 } + fadeIn(tween(200))).togetherWith(slideOutHorizontally(spec) { it } + fadeOut(tween(200)))
        },
    ) { shown ->
    if (shown != null) {
        WorkoutDetail(
            shown, remember(shown, data) { data?.hr(shown).orEmpty() }, remember(shown, data) { data?.route(shown).orEmpty() },
            onBack = { open = null },
            onDelete = if (shown.fromPhone) ({ Workouts.deletePhoneWorkout(context, shown.start); open = null; reload++ }) else null,
        )
    } else LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(top = 8.dp)) {
                Text("Workouts", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
                Text("Recorded on your watch or started here", color = Palette.Muted, fontSize = 13.sp)
            }
        }

        item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val a = active
                    if (a == null) {
                        Label("Start a workout", Palette.Fitness)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            QUICK_TYPES.forEach { t ->
                                FilterChip(selected = type == t, onClick = { type = t }, label = { Text(WorkoutTypes.name(t), fontSize = 12.sp) })
                            }
                        }
                        Button(
                            onClick = { Workouts.start(context, type) },
                            colors = ButtonDefaults.buttonColors(containerColor = Palette.Fitness, contentColor = Palette.Bg),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start ${WorkoutTypes.name(type)}") }
                        Text(
                            "Timed by the phone, measured by the watch. For a route and detailed heart rate, start it on the watch instead.",
                            color = Palette.Muted, fontSize = 12.sp,
                        )
                    } else {
                        Label(WorkoutTypes.name(a.type), Palette.Fitness)
                        DotText(clock((now - a.startMs) / 1000), dot = 7.dp)
                        Text("Started ${time(a.startMs / 1000)}", color = Palette.Muted, fontSize = 13.sp)
                        Button(
                            onClick = { Workouts.stop(context); scope.launch { delay(1500); reload++ } },
                            colors = ButtonDefaults.buttonColors(containerColor = Palette.Heart, contentColor = Palette.Bg),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Finish workout") }
                    }
                }
            }
        }

        if (!canSave) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("Save workouts to Health Connect", Palette.Steps)
                    Text("So other fitness apps can see them too.", color = Palette.Muted, fontSize = 13.sp)
                    FilledTonalButton(onClick = { permission.launch(setOf(HealthWriter.EXERCISE)) }) { Text("Allow") }
                }
            }
        }

        if (list.any { it.start >= weekStart() }) item { WeekSummary(list) }

        if (list.isEmpty()) item {
            Text(
                "No workouts yet. Workouts recorded on the watch appear here after it syncs.",
                color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.padding(4.dp),
            )
        }
        items(list, key = { "${it.fromPhone}-${it.start}" }) { w ->
            WorkoutRow(w, remember(w, data) { data?.hr(w).orEmpty().map { it.value } }) { open = w }
        }
    }
    }

}

private fun weekStart() = LocalDate.now().minusDays(6).atStartOfDay(zone).toEpochSecond()

/** The last 7 days: totals and minutes per day. */
@Composable
private fun WeekSummary(list: List<WorkoutRec>) {
    val recent = list.filter { it.start >= weekStart() }
    val days = (6L downTo 0L).map { LocalDate.now().minusDays(it) }
    val mins = days.map { d -> recent.filter { Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate() == d }.sumOf { it.durationSec } / 60 }
    val top = mins.max().coerceAtLeast(1)
    var picked by remember { mutableStateOf<Int?>(null) }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("Last 7 days", Palette.Fitness)
            val total = recent.sumOf { it.durationSec }
            val km = recent.sumOf { it.distanceM } / 1000.0
            StatPair((if (recent.size == 1) "Workout" else "Workouts") to "${recent.size}", "Active time" to "${total / 3600}h ${total % 3600 / 60}m")
            if (km > 0) StatPair("Distance" to "%.1f km".format(km), "Calories" to "%,d kcal".format(recent.sumOf { it.kcal }))
            Readout(picked?.let { "${mins[it]} min" }, picked?.let { days[it].format(DateTimeFormatter.ofPattern("EEE d MMM")) }, "Tap a day for its minutes")
            Row(Modifier.fillMaxWidth().height(110.dp), verticalAlignment = Alignment.Bottom) {
                days.forEachIndexed { i, d ->
                    Column(Modifier.weight(1f).clickable { picked = i }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.width(18.dp).height((70 * mins[i] / top).coerceAtLeast(2).dp)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(if (mins[i] == 0) Palette.Track else if (picked == i) Palette.Accent else Palette.Text),
                        )
                        Text(d.format(DateTimeFormatter.ofPattern("EEE")), color = Palette.Muted, fontSize = 10.sp, fontFamily = Mono, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutRow(w: WorkoutRec, hr: List<Int>, onClick: () -> Unit) {
    Card(Modifier.clickable(onClick = onClick)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(WorkoutTypes.name(w.type), color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(day(w.start), color = Palette.Muted, fontSize = 13.sp)
            }
            Text(
                listOfNotNull(
                    clock(w.durationSec.toLong()),
                    w.distanceM.takeIf { it > 0 }?.let { "%.2f km".format(it / 1000.0) },
                    w.kcal.takeIf { it > 0 }?.let { "$it kcal" },
                    w.avgHr.takeIf { it > 0 }?.let { "$it bpm" },
                ).joinToString(" · "),
                color = Palette.Muted, fontSize = 13.sp,
            )
            if (hr.size >= 8) Sparkline(hr, Modifier.fillMaxWidth().height(30.dp).padding(top = 4.dp))
        }
    }
}

private fun clock(sec: Long): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

private val zone get() = ZoneId.systemDefault()
private fun time(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
private fun day(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).format(DateTimeFormatter.ofPattern("EEE d MMM"))
