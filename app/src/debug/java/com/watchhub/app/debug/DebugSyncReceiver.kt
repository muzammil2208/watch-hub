package com.watchhub.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.launch
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.watchhub.app.ble.WatchSync

/** adb shell am broadcast -n com.watchhub.app/.debug.DebugSyncReceiver [--ez forget true] */
class DebugSyncReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // --es feature find | notify : test a watch feature through the always-on connection
        when (intent.getStringExtra("feature")) {
            "find" -> { Log.i(TAG, "Debug: ring watch queued=${com.watchhub.app.ble.WatchFeatures.send(context, com.watchhub.app.ble.CmfCommand.FIND_WATCH)}"); return }
            "notify" -> {
                val ok = com.watchhub.app.ble.WatchFeatures.send(
                    context, com.watchhub.app.ble.CmfCommand.APP_NOTIFICATION,
                    com.watchhub.app.ble.WatchFeatures.notificationPayload("com.whatsapp", "Watch Hub", "Test notification from Watch Hub ✓", System.currentTimeMillis()),
                )
                Log.i(TAG, "Debug: test notification queued=$ok"); return
            }
            // --es feature weathertest [--ei first N]: hour i shows icon N+i and N+i degrees
            "weathertest" -> {
                val p = com.watchhub.app.ble.WatchWeather.iconTestPayload(System.currentTimeMillis() / 1000, intent.getIntExtra("first", 0))
                Log.i(TAG, "Debug: weather icon test (${p.size} bytes) queued=${com.watchhub.app.ble.WatchFeatures.send(context, com.watchhub.app.ble.CmfCommand.WEATHER_SET_1, p)}"); return
            }
            // --es feature faces | --es feature face --es name SportPulse [--ei select N]
            "faces", "face" -> {
                val name = intent.getStringExtra("name")
                val select = intent.getIntExtra("select", -1)
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val s = com.watchhub.app.ble.WatchLink.session ?: run { Log.i(TAG, "Debug faces: not connected"); return@launch }
                    try {
                        Log.i(TAG, "Debug faces: on watch ${s.watchFaces()}")
                        Log.i(TAG, "Debug widgets: ${s.widgets()}")
                        Log.i(TAG, "Debug quick replies: ${s.quickReplies().size}, DND ${s.doNotDisturb()}")
                        if (select >= 0) { s.selectWatchFace(select); Log.i(TAG, "Debug faces: selected $select") }
                        if (name != null) {
                            val f = com.watchhub.app.ble.FaceLibrary(context).list().first { it.name == name }
                            val bytes = f.file.readBytes()
                            s.installWatchFace(bytes, (0xB0..0xFE).first { it !in s.watchFaces().ids }) { p -> Log.i(TAG, "Debug faces: $name $p%") }
                            Log.i(TAG, "Debug faces: installed $name; now ${s.watchFaces()}")
                        }
                    } catch (e: Exception) { Log.w(TAG, "Debug faces: ${e.message}", e) }
                }
                return
            }
            // --es feature steps: today's step records in Health Connect and the watch's raw activity records
            "steps" -> {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    try {
                        val zone = java.time.ZoneId.systemDefault()
                        val start = java.time.LocalDate.now().atStartOfDay(zone).toInstant()
                        val hc = androidx.health.connect.client.HealthConnectClient.getOrCreate(context)
                        val recs = hc.readRecords(androidx.health.connect.client.request.ReadRecordsRequest(
                            androidx.health.connect.client.records.StepsRecord::class,
                            androidx.health.connect.client.time.TimeRangeFilter.between(start, java.time.Instant.now()),
                        )).records.sortedBy { it.startTime }
                        for (r in recs) Log.i(TAG, "HC steps ${r.metadata.dataOrigin.packageName} ${r.startTime.atZone(zone).toLocalTime()}-${r.endTime.atZone(zone).toLocalTime()} ${r.count} method=${r.metadata.recordingMethod}")
                        Log.i(TAG, "HC steps total raw=${recs.sumOf { it.count }}")
                        val w = com.watchhub.app.ble.WatchRecords()
                        com.watchhub.app.ble.RawStore(context).readAll().forEach { runCatching { w.add(it) } }
                        w.deduped()
                        val s0 = start.epochSecond
                        for (a in w.activity.filter { it.time >= s0 }) Log.i(TAG, "RAW activity ${java.time.Instant.ofEpochSecond(a.time).atZone(zone).toLocalTime()} steps=${a.steps} dist=${a.distance} kcal=${a.calories}")
                    } catch (e: Exception) { Log.w(TAG, "steps dump: ${e.message}", e) }
                }
                return
            }
            // --es feature raw --es cmd 009f0002 [--es hex 01ff]: send any command, see the reply in logcat
            "raw" -> {
                val c = intent.getStringExtra("cmd") ?: return
                val hex = intent.getStringExtra("hex") ?: ""
                val payload = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                val ok = com.watchhub.app.ble.WatchFeatures.sendRaw(context, c.substring(0, 4).toInt(16), c.substring(4, 8).toInt(16), payload)
                Log.i(TAG, "Debug: raw $c [$hex] queued=$ok"); return
            }
        }
        val forget = intent.getBooleanExtra("forget", false)
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<DebugSyncWorker>().setInputData(workDataOf("forget" to forget)).build()
        )
        Log.i(TAG, "Debug sync queued (forget=$forget)")
    }

    companion object { const val TAG = "WatchHubBle" }
}

class DebugSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = WatchSync(applicationContext)
        if (inputData.getBoolean("forget", false)) sync.findWatch()?.let { sync.forgetKey(it); Log.i(DebugSyncReceiver.TAG, "Key forgotten") }
        return try {
            val r = sync.run { }
            r.firmware?.let { Log.i(DebugSyncReceiver.TAG, "summary: firmware $it") }
            r.records.summary().forEach { Log.i(DebugSyncReceiver.TAG, "summary: $it") }
            Result.success()
        } catch (e: Exception) {
            Log.w(DebugSyncReceiver.TAG, "Stopped: ${e.message}", e)
            Result.failure()
        }
    }
}
