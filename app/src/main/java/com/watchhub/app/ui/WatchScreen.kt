package com.watchhub.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.watchhub.app.ble.CmfCommand
import com.watchhub.app.ble.WatchFeatures
import com.watchhub.app.ble.WatchLink
import com.watchhub.app.ble.WatchNotificationListener
import com.watchhub.app.ble.WatchSettings

/** Pages of watch settings, opened from the Device home screen. */
enum class WatchPage(val title: String) {
    CONNECTION("Connection"), FACES("Watch faces"), WIDGETS("Widgets"), SPORTS("Workouts on the watch"),
    NOTIFICATIONS("Notifications"), CALLS("Calls and contacts"), QUICK_REPLIES("Quick replies"), ALARMS("Alarms"),
    WEATHER("Weather"), HEALTH("Health monitoring"), REMINDERS("Reminders"), GOALS("Goals"),
}

/** One page of the watch's own settings and features. */
@Composable
fun WatchPageContent(page: WatchPage, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = remember { WatchSettings(context) }
    val link by WatchLink.status.collectAsState()
    var notifAccess by remember { mutableStateOf(WatchNotificationListener.hasAccess(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notifAccess = WatchNotificationListener.hasAccess(context) }

    /** Saves a setting and sends all changed settings to the watch. */
    fun apply() {
        val sent = settings.commands().all { (cmd, payload) -> WatchFeatures.send(context, cmd, payload) }
        message = if (sent) {
            if (link.connected) "Sent to your watch" else "Will be sent when your watch connects"
        } else "Turn on Keep watch connected to change watch settings"
    }

    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (page in setOf(WatchPage.CONNECTION)) item { WatchConnectionCard() }

        if (page in setOf(WatchPage.WEATHER)) item { WeatherCard { message = it } }

        if (page in setOf(WatchPage.FACES)) item { WatchFacesCard { message = it } }

        if (page in setOf(WatchPage.WIDGETS)) item { WidgetsCard { message = it } }

        if (page in setOf(WatchPage.NOTIFICATIONS)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Notifications", Palette.Oxygen)
                    var on by remember { mutableStateOf(settings.notificationsOn) }
                    ToggleRow("Show phone notifications on the watch", "Messages, email and other apps", on) {
                        on = it; settings.notificationsOn = it
                    }
                    var choosing by remember { mutableStateOf(false) }
                    if (on) FilledTonalButton(onClick = { choosing = true }) { Text("Choose apps") }
                    if (choosing) NotificationAppsDialog { choosing = false }
                    DoNotDisturbRow { message = it }
                    if (!notifAccess) {
                        Text("Watch Hub needs notification access to read them.", color = Palette.Muted, fontSize = 13.sp)
                        FilledTonalButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Allow notification access") }
                    }
                }
            }
        }

        if (page in setOf(WatchPage.CALLS)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Calls", Palette.Heart)
                    var calls by remember { mutableStateOf(settings.bool(WatchSettings.CALL_ALERTS, true)) }
                    ToggleRow("Incoming call alerts on the watch", "Ring, answer or reject from the watch", calls) {
                        calls = it; settings.set(WatchSettings.CALL_ALERTS, it); apply()
                    }
                    Text(
                        "Calls reach the watch through Android's Bluetooth calling, like a headset. " +
                            "In Bluetooth settings, open CMF Watch Pro 2 and turn on Phone calls.",
                        color = Palette.Muted, fontSize = 13.sp,
                    )
                    FilledTonalButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Open Bluetooth settings") }
                }
            }
        }

        if (page in setOf(WatchPage.CALLS)) item { ContactsCard { message = it } }

        if (page in setOf(WatchPage.QUICK_REPLIES)) item { QuickRepliesCard { message = it } }

        if (page in setOf(WatchPage.ALARMS)) item { AlarmsCard { message = it } }

        if (page in setOf(WatchPage.SPORTS)) item { WatchSportsCard { message = it } }

        if (page in setOf(WatchPage.NOTIFICATIONS)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Music controls", Palette.Rem)
                    Text(
                        if (notifAccess) "Play, pause, skip and change volume of the phone's music from the watch's music screen."
                        else "Needs notification access (above) to see and control the phone's music.",
                        color = Palette.Muted, fontSize = 13.sp,
                    )
                }
            }
        }

        if (page in setOf(WatchPage.HEALTH)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Health monitoring", Palette.Heart)
                    SettingToggle(settings, WatchSettings.HR_ALL_DAY, "All-day heart rate", "Measures regularly through the day", true, ::apply)
                    SettingToggle(settings, WatchSettings.SPO2_ALL_DAY, "All-day blood oxygen", "Uses more battery", false, ::apply)
                    SettingToggle(settings, WatchSettings.STRESS_ALL_DAY, "All-day stress", "Uses more battery", false, ::apply)
                    SettingToggle(settings, WatchSettings.WRIST_RAISE, "Raise to wake", "Screen turns on when you lift your wrist", true, ::apply)
                }
            }
        }

        if (page in setOf(WatchPage.REMINDERS)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Reminders", Palette.Steps)
                    SettingToggle(settings, WatchSettings.MOVE_REMINDER, "Move reminder", "When you've been sitting a while", false, ::apply)
                    Stepper("Remind after", WatchSettings.MOVE_MINUTES, settings, 60, 30, 180, 15, " min", ::apply)
                    SettingToggle(settings, WatchSettings.DRINK_REMINDER, "Drink water reminder", "Regular reminders to drink", false, ::apply)
                    Stepper("Every", WatchSettings.DRINK_MINUTES, settings, 60, 30, 180, 15, " min", ::apply)
                }
            }
        }

        if (page in setOf(WatchPage.GOALS)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Daily goals on the watch", Palette.Fitness)
                    Stepper("Steps", WatchSettings.GOAL_STEPS, settings, 8000, 1000, 30000, 500, "", ::apply)
                    Stepper("Distance", WatchSettings.GOAL_DISTANCE_M, settings, 5000, 1000, 30000, 500, " m", ::apply)
                    Stepper("Active calories", WatchSettings.GOAL_KCAL, settings, 400, 100, 2000, 50, " kcal", ::apply)
                }
            }
        }

        if (page in setOf(WatchPage.HEALTH)) item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("Heart alerts and units", Palette.Heart)
                    Stepper("Alert above", WatchSettings.HR_HIGH, settings, 0, 0, 200, 5, " bpm", ::apply, offLabel = "Off")
                    Stepper("Alert below", WatchSettings.HR_LOW, settings, 0, 0, 80, 5, " bpm", ::apply, offLabel = "Off")
                    SettingToggle(settings, WatchSettings.METRIC, "Metric units", "Kilometres and °C", true, ::apply)
                }
            }
        }

    }
    FloatingMessage(message, Modifier.align(Alignment.BottomCenter)) { message = null }
    }
}

/** A short message that floats over the bottom of the page and leaves by itself. */
@Composable
private fun FloatingMessage(message: String?, modifier: Modifier, onDone: () -> Unit) {
    var last by remember { mutableStateOf("") } // keeps the words while it slides away
    if (message != null) last = message
    androidx.compose.runtime.LaunchedEffect(message) { if (message != null) { kotlinx.coroutines.delay(4_000); onDone() } }
    androidx.compose.animation.AnimatedVisibility(
        message != null, modifier.padding(16.dp),
        enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f)) { it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
    ) {
        androidx.compose.material3.Surface(color = Palette.Text, shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
            Text(last, color = Palette.Bg, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Text, fontSize = 15.sp)
            Text(subtitle, color = Palette.Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Steps, checkedThumbColor = Palette.Bg),
        )
    }
}

@Composable
private fun SettingToggle(settings: WatchSettings, key: String, title: String, subtitle: String, def: Boolean, apply: () -> Unit) {
    var on by remember { mutableStateOf(settings.bool(key, def)) }
    ToggleRow(title, subtitle, on) { on = it; settings.set(key, it); apply() }
}

@Composable
private fun Stepper(
    title: String, key: String, settings: WatchSettings, def: Int, min: Int, max: Int, step: Int, unit: String,
    apply: () -> Unit, offLabel: String? = null,
) {
    var v by remember { mutableIntStateOf(settings.int(key, def)) }
    fun change(n: Int) {
        v = n.coerceIn(min, max); settings.set(key, v)
        // Alerts: the high threshold being set marks the alert settings as changed.
        if (key == WatchSettings.HR_LOW && !settings.has(WatchSettings.HR_HIGH)) settings.set(WatchSettings.HR_HIGH, 0)
        apply()
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Text, fontSize = 15.sp)
            Text(if (v == 0 && offLabel != null) offLabel else "$v$unit", color = Palette.Muted, fontSize = 12.sp)
        }
        FilledTonalButton(onClick = { change(v - step) }) { Text("−") }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(onClick = { change(v + step) }) { Text("+") }
    }
}

/** Alarms on the watch. Saving sends the whole list, replacing alarms set on the watch itself. */
@Composable
internal fun AlarmsCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val store = remember { com.watchhub.app.ble.WatchAlarms(context) }
    var alarms by remember { mutableStateOf(store.load()) }

    fun save(list: List<com.watchhub.app.ble.WatchAlarm>) {
        alarms = list
        store.save(list)
        val ok = WatchFeatures.send(context, CmfCommand.ALARMS_SET, store.payload(list))
        onMessage(if (ok) "Alarms sent to your watch" else "Turn on Keep watch connected to set alarms")
    }

    fun pickTime(h: Int, m: Int, onPicked: (Int, Int) -> Unit) {
        android.app.TimePickerDialog(context, { _, hh, mm -> onPicked(hh, mm) }, h, m,
            android.text.format.DateFormat.is24HourFormat(context)).show()
    }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("Alarms", Palette.Fitness)
            Text(
                "Alarms ring on the watch (up to 5). Saving here replaces alarms set on the watch itself.",
                color = Palette.Muted, fontSize = 13.sp,
            )
            alarms.forEachIndexed { i, a ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "%02d:%02d".format(a.hour, a.minute),
                            color = if (a.enabled) Palette.Text else Palette.Muted,
                            fontSize = 28.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f).clickableNoRipple {
                                pickTime(a.hour, a.minute) { h, m -> save(alarms.toMutableList().also { it[i] = a.copy(hour = h, minute = m) }) }
                            },
                        )
                        Switch(
                            checked = a.enabled,
                            onCheckedChange = { on -> save(alarms.toMutableList().also { it[i] = a.copy(enabled = on) }) },
                            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Steps, checkedThumbColor = Palette.Bg),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        com.watchhub.app.ble.WatchAlarms.DAY_NAMES.forEachIndexed { d, name ->
                            val bit = 1 shl d
                            androidx.compose.material3.FilterChip(
                                selected = a.days and bit != 0,
                                onClick = { save(alarms.toMutableList().also { it[i] = a.copy(days = a.days xor bit) }) },
                                label = { Text(name, fontSize = 12.sp) },
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (a.days == 0) "Once" else if (a.days == 127) "Every day" else "Repeats on the selected days",
                            color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.TextButton(onClick = { save(alarms.toMutableList().also { it.removeAt(i) }) }) {
                            Text("Delete")
                        }
                    }
                }
            }
            if (alarms.size < 5) {
                FilledTonalButton(onClick = {
                    pickTime(7, 0) { h, m -> save(alarms + com.watchhub.app.ble.WatchAlarm(h, m)) }
                }) { Text("Add alarm") }
            }
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))
