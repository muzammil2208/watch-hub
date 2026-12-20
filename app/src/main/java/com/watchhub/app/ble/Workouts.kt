package com.watchhub.app.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.watchhub.app.MainActivity
import com.watchhub.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** A workout running on the phone. */
data class ActiveWorkout(val type: Int, val startMs: Long)

/**
 * Workouts: those recorded on the watch (from the synced backup) and those started in Watch Hub.
 *
 * The watch has no known command to start its own workout from a phone, so a workout started
 * here is timed by the phone, announced on the watch, and its steps, distance, calories and heart
 * rate are taken from what the watch recorded during it.
 */
object Workouts {
    private const val PREFS = "workouts"
    private const val CHANNEL = "workout"
    private const val NOTIFICATION_ID = 44
    const val ACTION_STOP = "com.watchhub.app.action.STOP_WORKOUT"

    private val _active = MutableStateFlow<ActiveWorkout?>(null)
    val active: StateFlow<ActiveWorkout?> = _active
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Restores a workout still running after the app was closed. */
    fun init(c: Context) {
        val p = prefs(c)
        if (p.contains("active_start")) _active.value = ActiveWorkout(p.getInt("active_type", 0x02), p.getLong("active_start", 0))
    }

    fun start(c: Context, type: Int) {
        if (_active.value != null) return
        val w = ActiveWorkout(type, System.currentTimeMillis())
        prefs(c).edit().putInt("active_type", type).putLong("active_start", w.startMs).apply()
        _active.value = w
        WatchLink.syncNow(c) // a fresh reading to measure from
        WatchFeatures.send(c, CmfCommand.APP_NOTIFICATION,
            WatchFeatures.notificationPayload("", "Workout started", "${WorkoutTypes.name(type)} · tracking in Watch Hub", w.startMs),
            ttlMs = 60_000)
        showOngoing(c, w)
    }

    fun stop(c: Context) {
        val w = _active.value ?: return
        val end = System.currentTimeMillis()
        val p = prefs(c)
        val list = JSONArray(p.getString("phone", "[]"))
        list.put(JSONObject().put("type", w.type).put("start", w.startMs / 1000).put("end", end / 1000))
        p.edit().putString("phone", list.toString()).remove("active_type").remove("active_start").apply()
        _active.value = null
        c.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        val mins = ((end - w.startMs) / 60_000).coerceAtLeast(1)
        WatchFeatures.send(c, CmfCommand.APP_NOTIFICATION,
            WatchFeatures.notificationPayload("", "Workout finished", "${WorkoutTypes.name(w.type)} · $mins min", end),
            ttlMs = 60_000)
        WatchLink.syncNow(c) // collect the last minutes from the watch
    }

    fun deletePhoneWorkout(c: Context, start: Long) {
        val p = prefs(c)
        val list = JSONArray(p.getString("phone", "[]"))
        val keep = JSONArray()
        for (i in 0 until list.length()) list.getJSONObject(i).takeIf { it.getLong("start") != start }?.let { keep.put(it) }
        p.edit().putString("phone", keep.toString()).apply()
    }

    private fun phoneWorkouts(c: Context): List<Triple<Int, Long, Long>> = runCatching {
        val a = JSONArray(prefs(c).getString("phone", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Triple(o.getInt("type"), o.getLong("start"), o.getLong("end")) } }
    }.getOrDefault(emptyList())

    /** Every workout, newest first. Phone workouts get their numbers from the watch's records. */
    fun all(c: Context): List<WorkoutRec> {
        val r = WatchRecords()
        RawStore(c).readAll().forEach { runCatching { r.add(it) } }
        r.deduped()
        return (r.workouts + phoneWorkouts(c).map { (type, s, e) -> fromWatchData(r, type, s, e) })
            .sortedByDescending { it.start }
    }

    /** Steps, distance and calories the watch counted between [s] and [e], and the average heart rate. */
    fun fromWatchData(r: WatchRecords, type: Int, s: Long, e: Long): WorkoutRec {
        val steps = cumulative(r, s, e) { it.steps }
        val dist = cumulative(r, s, e) { it.distance }
        val kcal = cumulative(r, s, e) { it.calories }
        val hr = r.heartRate.filter { it.time in s..e && it.value in 30..250 }.map { it.value }
        val dur = (e - s).toInt()
        val pace = if (dist > 0) (dur * 1000L / dist).toInt() else 0
        return WorkoutRec(s, e, dur, type, if (hr.isEmpty()) 0 else hr.average().toInt(), kcal, steps, dist, pace, fromPhone = true)
    }

    /**
     * Activity records are running totals for the current local hour. Turn them into a running
     * total since the start of the data, and take the difference across the workout.
     */
    private fun cumulative(r: WatchRecords, s: Long, e: Long, v: (ActivityRec) -> Int): Int {
        val zone = ZoneId.systemDefault()
        fun hour(t: Long) = Instant.ofEpochSecond(t).atZone(zone).truncatedTo(ChronoUnit.HOURS).toEpochSecond()
        var doneHours = 0L
        var lastHour = Long.MIN_VALUE
        var lastHourTotal = 0
        var atStart: Long? = null
        var atEnd: Long? = null
        for (a in r.activity.sortedBy { it.time }) {
            val h = hour(a.time)
            if (h != lastHour) { doneHours += lastHourTotal; lastHourTotal = 0; lastHour = h }
            lastHourTotal = maxOf(lastHourTotal, v(a))
            val total = doneHours + lastHourTotal
            if (a.time <= s) atStart = total
            if (a.time <= e) atEnd = total
        }
        val from = atStart ?: 0L
        val to = atEnd ?: return 0
        return (to - from).coerceAtLeast(0).toInt()
    }

    private fun showOngoing(c: Context, w: ActiveWorkout) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Workout in progress", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(c, 1, Intent(c, WorkoutReceiver::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(WorkoutTypes.name(w.type))
            .setContentText("Workout in progress")
            .setWhen(w.startMs).setUsesChronometer(true).setShowWhen(true)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Finish", stop).build())
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    /** Re-shows the notification of a workout still running (e.g. after a reboot). */
    fun restoreNotification(c: Context) { _active.value?.let { showOngoing(c, it) } }

    fun launch(block: suspend () -> Unit) { scope.launch { block() } }
}

class WorkoutReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Workouts.ACTION_STOP) {
            Workouts.init(context)
            Workouts.stop(context)
        }
    }
}
