package com.watchhub.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Workouts the phone can start. */
private val QUICK_TYPES = listOf(0x02, 0x01, 0x03, 0x05, 0x72, 0x13, 0x0F, 0x5C, 0x1A, 0x06, 0x07, 0x0B)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkoutsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val active by Workouts.active.collectAsState()
    val link by WatchLink.status.collectAsState()
    var list by remember { mutableStateOf<List<WorkoutRec>>(emptyList()) }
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
        list = withContext(Dispatchers.IO) { Workouts.all(context) }
        canSave = runCatching {
            HealthWriter.EXERCISE in androidx.health.connect.client.HealthConnectClient.getOrCreate(context)
                .permissionController.getGrantedPermissions()
        }.getOrDefault(true)
    }
    LaunchedEffect(active) {
        while (active != null) { now = System.currentTimeMillis(); delay(1000) }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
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
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            "The watch shows a Workout started message. Steps, distance, calories and heart rate " +
                                "come from what the watch records during the workout. For GPS routes and live " +
                                "workout heart rate, start the workout on the watch instead: it appears here after the next sync.",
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

        if (list.isEmpty()) item {
            Text(
                "No workouts yet. Workouts recorded on the watch appear here after it syncs.",
                color = Palette.Muted, fontSize = 13.sp, modifier = Modifier.padding(4.dp),
            )
        }
        items(list, key = { "${it.fromPhone}-${it.start}" }) { w -> WorkoutRow(w) { open = w } }
    }

    open?.let { w ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = null },
            containerColor = Palette.Card,
            title = { Text(WorkoutTypes.name(w.type), color = Palette.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${day(w.start)} · ${time(w.start)}–${time(w.end)}", color = Palette.Muted)
                    details(w).forEach { (k, v) ->
                        Row { Text(k, color = Palette.Muted, modifier = Modifier.weight(1f)); Text(v, color = Palette.Text) }
                    }
                    Text(if (w.fromPhone) "Started in Watch Hub" else "Recorded on the watch", color = Palette.Muted, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
            dismissButton = if (w.fromPhone) ({
                TextButton(onClick = { Workouts.deletePhoneWorkout(context, w.start); open = null; reload++ }) { Text("Delete") }
            }) else null,
        )
    }
}

@Composable
private fun WorkoutRow(w: WorkoutRec, onClick: () -> Unit) {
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
        }
    }
}

private fun details(w: WorkoutRec): List<Pair<String, String>> = listOfNotNull(
    "Duration" to clock(w.durationSec.toLong()),
    w.distanceM.takeIf { it > 0 }?.let { "Distance" to "%.2f km".format(it / 1000.0) },
    w.steps.takeIf { it > 0 }?.let { "Steps" to "%,d".format(it) },
    w.kcal.takeIf { it > 0 }?.let { "Calories" to "$it kcal" },
    w.avgHr.takeIf { it > 0 }?.let { "Average heart rate" to "$it bpm" },
    w.paceSecPerKm.takeIf { it in 1..3599 }?.let { "Pace" to "%d:%02d /km".format(it / 60, it % 60) },
)

private fun clock(sec: Long): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

private val zone get() = ZoneId.systemDefault()
private fun time(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
private fun day(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).format(DateTimeFormatter.ofPattern("EEE d MMM"))
