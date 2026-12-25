package com.watchhub.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.watchhub.app.ble.WatchSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings entry for the direct Bluetooth connection (beta). */
@Composable
fun WatchConnectionCard() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val link by com.watchhub.app.ble.WatchLink.status.collectAsState()
    var keepConnected by remember { mutableStateOf(com.watchhub.app.ble.WatchLink.isEnabled(context)) }
    val scope = rememberCoroutineScope()
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Saving synced data needs Health Connect write access; checked again whenever the app resumes.
    var canSave by remember { mutableStateOf(true) }
    suspend fun recheck() {
        canSave = runCatching { com.watchhub.app.ble.HealthWriter(context).canWrite() }.getOrDefault(false)
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { scope.launch { recheck() } }
    val savePermission = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) {
        scope.launch {
            recheck()
            if (canSave) {
                // Save what has already been synced from the watch, then sync again.
                withContext(Dispatchers.IO) { runCatching { WatchSync(context).saveToHealthConnect() } }
                if (com.watchhub.app.ble.WatchLink.isEnabled(context)) com.watchhub.app.ble.WatchLink.syncNow(context)
                withContext(Dispatchers.IO) { runCatching { com.watchhub.app.sync.Refresher.refresh(context) } }
            }
        }
    }
    fun askToSave() = savePermission.launch(com.watchhub.app.ble.HealthWriter.WRITE_PERMISSIONS)

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Direct watch connection · beta", Palette.Oxygen)
            if (!canSave) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.CardHigh).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Watch data isn't being saved", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "Allow Watch Hub to save steps, heart rate, sleep and more to Health Connect, so they show in the app.",
                        color = Palette.Muted, fontSize = 13.sp,
                    )
                    FilledTonalButton(onClick = ::askToSave) { Text("Allow saving") }
                }
            }
            Text(
                if (link.running) link.text + (link.battery?.let { " · battery $it%" } ?: "")
                else "Sync straight from the watch over Bluetooth instead of through Nothing X.",
                color = if (link.connected) Palette.Text else Palette.Muted, fontSize = 13.sp,
            )
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep watch connected", color = Palette.Text, fontSize = 15.sp)
                    Text("Syncs on open and every 5 minutes while connected", color = Palette.Muted, fontSize = 12.sp)
                }
                androidx.compose.material3.Switch(
                    checked = keepConnected,
                    onCheckedChange = { on ->
                        keepConnected = on
                        if (on) {
                            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            com.watchhub.app.ble.WatchLink.start(context)
                            if (!canSave) askToSave()
                        } else {
                            com.watchhub.app.ble.WatchLink.stop(context)
                        }
                    },
                )
            }
            FilledTonalButton(onClick = { open = true }) { Text("Pair and sync manually") }
            // Android shows its own "add this widget?" sheet.
            val widgets = remember { android.appwidget.AppWidgetManager.getInstance(context) }
            if (widgets.isRequestPinAppWidgetSupported) FilledTonalButton(onClick = {
                widgets.requestPinAppWidget(
                    android.content.ComponentName(context, com.watchhub.app.widget.StatusWidgetReceiver::class.java), null, null,
                )
            }) { Text("Add connection widget to home screen") }
        }
    }
    if (open) WatchConnectionDialog(onDismiss = { open = false })
}

@Composable
private fun WatchConnectionDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sync = remember { WatchSync(context) }
    val log = remember { mutableStateListOf<String>() }
    var summary by remember { mutableStateOf<List<String>>(emptyList()) }
    var running by remember { mutableStateOf(false) }

    fun hasBtPermission() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun start() {
        running = true
        log.clear()
        summary = emptyList()
        scope.launch {
            try {
                val result = sync.run { line -> scope.launch(Dispatchers.Main) { log += line } }
                // The manual connection has closed: let the always-on connection reconnect now.
                if (com.watchhub.app.ble.WatchLink.isEnabled(context)) com.watchhub.app.ble.WatchLink.syncNow(context)
                summary = listOfNotNull(
                    result.firmware?.let { "Watch firmware: $it" },
                    result.healthConnect?.let { "Saved to Health Connect: $it records" }
                        ?: "Not saved to Health Connect (permission needed)",
                ) + result.records.summary()
                summary.forEach { android.util.Log.i("WatchHubBle", "summary: $it") }
            } catch (e: Exception) {
                log += "Stopped: ${e.message ?: e.javaClass.simpleName}"
                android.util.Log.w("WatchHubBle", "Stopped", e)
            } finally {
                running = false
            }
        }
    }

    // Health Connect write access, so synced records can be saved; the sync runs either way.
    val hcPermission = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { start() }

    fun go() {
        scope.launch {
            val canWrite = runCatching { com.watchhub.app.ble.HealthWriter(context).canWrite() }.getOrDefault(false)
            if (canWrite) start() else hcPermission.launch(com.watchhub.app.ble.HealthWriter.WRITE_PERMISSIONS)
        }
    }

    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) go() else log += "Bluetooth permission is needed to talk to the watch"
    }

    val device = remember(running) { if (hasBtPermission()) runCatching { sync.findWatch() }.getOrNull() else null }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        containerColor = Palette.Card,
        title = { Text("Direct watch connection", color = Palette.Text) },
        text = {
            Column(
                Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Before syncing, stop Nothing X: it talks to the watch on the same link. " +
                        "Each sync takes the records the watch has collected since its last sync, so Nothing X " +
                        "won't receive them. Every record is saved on this phone as it arrives.",
                    color = Palette.Muted, fontSize = 13.sp,
                )
                Text(
                    when {
                        !hasBtPermission() -> "Watch: allow Bluetooth to look for it"
                        device == null -> "Watch: no paired CMF Watch Pro found"
                        sync.hasKey(device) -> "Watch: ${device.name} · paired with Watch Hub"
                        else -> "Watch: ${device.name} · not paired with Watch Hub yet"
                    },
                    color = Palette.Text, fontSize = 14.sp,
                )
                if (log.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.CardHigh).padding(10.dp)
                    ) {
                        log.takeLast(40).forEach {
                            Text(it, color = Palette.Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                if (summary.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("What the watch sent", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    summary.forEach { Text(it, color = Palette.Text, fontSize = 13.sp) }
                }
                if (device != null && sync.hasKey(device) && !running) {
                    TextButton(onClick = { sync.forgetKey(device); log += "Pairing key removed from this phone" }) {
                        Text("Forget pairing key")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !running,
                onClick = {
                    if (hasBtPermission()) go() else btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                },
            ) { Text(if (running) "Syncing…" else "Connect and sync") }
        },
        dismissButton = {
            TextButton(enabled = !running, onClick = onDismiss) { Text("Close") }
        },
    )
}
