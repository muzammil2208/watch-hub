package com.watchhub.app.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.watchhub.app.MainActivity
import com.watchhub.app.R
import com.watchhub.app.sync.Refresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** What the always-on watch connection is doing, for the app's screens. */
object WatchLink {
    data class Status(
        val running: Boolean = false,
        val connected: Boolean = false,
        val text: String = "Off",
        val battery: Int? = null,
        val lastSync: Long? = null,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    internal fun update(f: (Status) -> Status) { _status.value = f(_status.value) }

    /** The open connection, for features that talk to the watch directly (watch faces). */
    @Volatile var session: WatchSession? = null
        internal set

    private const val PREFS = "watch_link"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    /** Turns the always-on connection on: the watch stays connected and syncs every 5 minutes. */
    fun start(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply()
        ContextCompat.startForegroundService(context, Intent(context, WatchLinkService::class.java))
    }

    fun stop(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
        context.stopService(Intent(context, WatchLinkService::class.java))
    }

    /** Asks the running connection to sync now (starts it if it is enabled but not running). */
    fun syncNow(context: Context) {
        ContextCompat.startForegroundService(
            context, Intent(context, WatchLinkService::class.java).setAction(WatchLinkService.ACTION_SYNC_NOW)
        )
    }
}

/**
 * Keeps Watch Hub connected to the watch, like Nothing X did: reconnects when the link drops,
 * syncs every 5 minutes and on request, and saves everything to Health Connect.
 */
class WatchLinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private val syncRequests = Channel<Unit>(Channel.CONFLATED)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) startForegroundCompat("Connecting to your watch…")
        Workouts.init(this)
        Workouts.restoreNotification(this)
        when (intent?.action) {
            ACTION_SYNC_NOW -> syncRequests.trySend(Unit)
            ACTION_STOP_FIND_PHONE -> FindPhone.stop(this)
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        WatchLink.update { it.copy(running = true) }
        val sync = WatchSync(this)
        var backoff = 10_000L
        while (scope.isActive) {
            var session: WatchSession? = null
            try {
                status(false, "Connecting to your watch…")
                session = sync.open()
                session.onWatchRequestsSync = { syncRequests.trySend(Unit) }
                session.onWatchEvent = { m -> onWatchEvent(m) }
                backoff = 10_000L
                // Re-apply watch settings changed in Watch Hub, then deliver queued commands.
                val s = session
                for ((cmd, payload) in WatchSettings(this).commands()) runCatching { s.command(cmd, payload) }
                WatchAlarms(this).takeIf { it.managed() }?.let { a -> runCatching { s.command(CmfCommand.ALARMS_SET, a.payload()) } }
                WatchMusic.sendNowPlaying()
                WatchContacts(this).takeIf { it.managed() }?.let { c -> runCatching { s.command(CmfCommand.CONTACTS_SET, c.payload()) } }
                val sports = WatchSports(this)
                if (sports.managed()) runCatching { s.command(CmfCommand.SPORTS_SET, sports.payload()) }
                else runCatching { s.command(Outgoing(WatchSports.GET_CMD1, WatchSports.GET_CMD2, true, byteArrayOf())) }
                val sender = scope.launch {
                    for (o in WatchFeatures.outbox) {
                        if (System.currentTimeMillis() > o.expiresAt) continue
                        try {
                            s.command(o)
                        } catch (e: Exception) {
                            WatchFeatures.outbox.trySend(o) // keep it for the next connection
                            break
                        }
                    }
                }
                // Weather: on connect, then every hour while connected.
                val weather = scope.launch {
                    while (isActive) {
                        WatchWeather.refresh(this@WatchLinkService)
                        delay(60 * 60_000L)
                    }
                }
                session.closed.invokeOnCompletion { sender.cancel(); weather.cancel() }
                WatchLink.session = session
                status(true, "Connected to ${session.name}", session.battery)
                while (scope.isActive) {
                    // A newly opened session already services requests queued while connecting.
                    syncRequests.tryReceive()
                    doSync(session)
                    // Wait for the next sync: a request, 5 minutes, or the link dropping.
                    val dropped = select<Boolean> {
                        syncRequests.onReceive { false }
                        session.closed.onAwait { true }
                        onTimeout(SYNC_EVERY_MS) { false }
                    }
                    if (dropped) break
                }
            } catch (e: Exception) {
                Log.w(WatchSync.TAG, "Watch connection: ${e.message}")
            } finally {
                WatchLink.session = null
                session?.close()
            }
            status(false, "Watch disconnected · retrying")
            // Wait before retrying, unless a sync is asked for (Sync button, manual pairing).
            select<Unit> {
                syncRequests.onReceive { }
                onTimeout(backoff) { }
            }
            backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
        }
    }

    /** Things the watch starts itself. */
    private fun onWatchEvent(m: CmfMessage) {
        when (m.command) {
            CmfCommand.FIND_PHONE ->
                if (m.payload.firstOrNull()?.toInt() == 1) FindPhone.start(this) else FindPhone.stop(this)
            CmfCommand.MUSIC_BUTTON -> WatchMusic.onWatchButton(this, m.payload)
            // Reply to reading the workout list (it comes back as SPORTS_SET).
            CmfCommand.SPORTS_SET -> if (m.payload.size > 1) WatchSports(this).fromWatch(m.payload)
            null -> if (m.cmd1 == 0xffff && m.cmd2 == 0xa06a) {
                // The watch asks for fresh weather/location now and then: answer at most every 10 minutes.
                val now = System.currentTimeMillis()
                if (now - lastWeatherAsk > 10 * 60_000) {
                    lastWeatherAsk = now
                    scope.launch { WatchWeather.refresh(this@WatchLinkService) }
                }
            }
            else -> {}
        }
    }
    private var lastWeatherAsk = 0L

    private suspend fun doSync(session: WatchSession) {
        try {
            val r = session.sync()
            val now = System.currentTimeMillis()
            Refresher.refresh(this) // Publish completion once the saved snapshot is ready.
            status(true, "Connected · synced ${LocalTime.now().format(timeFmt)}", r.records.battery ?: session.battery)
            WatchLink.update { it.copy(lastSync = now) }
        } catch (e: Exception) {
            Log.w(WatchSync.TAG, "Sync failed: ${e.message}")
        }
    }

    private fun status(connected: Boolean, text: String, battery: Int? = null) {
        WatchLink.update { it.copy(running = true, connected = connected, text = text, battery = battery ?: it.battery) }
        com.watchhub.app.widget.StatusWidgets.changed(this)
        val b = battery ?: WatchLink.status.value.battery
        notify(if (b != null) "$text · battery $b%" else text)
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Watch connection", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Keeps your watch connected so it can sync"
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_watch_notification)
            .setContentTitle("CMF Watch Pro 2")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun startForegroundCompat(text: String) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification(text))
        }
    }

    private fun notify(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    override fun onDestroy() {
        FindPhone.stop(this)
        scope.cancel()
        WatchLink.update { WatchLink.Status() }
        com.watchhub.app.widget.StatusWidgets.changed(this)
        super.onDestroy()
    }

    companion object {
        const val ACTION_SYNC_NOW = "com.watchhub.app.action.WATCH_SYNC_NOW"
        const val ACTION_STOP_FIND_PHONE = "com.watchhub.app.action.STOP_FIND_PHONE"
        private const val CHANNEL = "watch_link"
        private const val NOTIFICATION_ID = 42
        private const val SYNC_EVERY_MS = 5 * 60_000L
    }
}

/** Restarts the watch connection after the phone reboots or the app updates, if it was on. */
class WatchLinkBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (WatchLink.isEnabled(context)) {
            runCatching { WatchLink.start(context) }
        }
    }
}
