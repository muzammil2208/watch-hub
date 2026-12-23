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
                        intent.getIntExtra("remove", 0).takeIf { it > 0 }?.let { s.removeWatchFace(it); Log.i(TAG, "Debug faces: removed $it, now ${s.watchFaces()}") }
                        if (intent.hasExtra("called")) com.watchhub.app.ble.FaceIds(context).set(intent.getIntExtra("id", 0), intent.getStringExtra("called")!!)
                        if (select >= 0) { s.selectWatchFace(select); Log.i(TAG, "Debug faces: selected $select") }
                        if (name != null) {
                            val f = com.watchhub.app.ble.FaceLibrary(context).list().first { it.name == name }
                            val bytes = f.file.readBytes()
                            s.installWatchFace(bytes, intent.getIntExtra("id", 0).takeIf { it > 0 }?.also { id -> check(id !in s.watchFaces().ids) { "id in use" } } ?: (0xB0..0xFE).first { it !in s.watchFaces().ids }) { p -> Log.i(TAG, "Debug faces: $name $p%") }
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
            // --es feature days: what the Today detail pages work out
            "days" -> {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val t = { x: Long -> java.time.Instant.ofEpochSecond(x).atZone(java.time.ZoneId.systemDefault()).toLocalTime() }
                    try {
                        val t0 = System.currentTimeMillis()
                        val r = com.watchhub.app.data.DayReader(context, com.watchhub.app.data.SnapshotStore.watchOnly(context))
                        for (d in r.steps(7)) {
                            Log.i(TAG, "DAY ${d.date} total=${d.total} watch=${d.watch} phone=${d.phone} hand=${d.manual} hours=${d.hourly.sum()} km=${"%.2f".format(d.km)} kcal=${d.activeKcal}")
                            for (w in d.walks) Log.i(TAG, "DAY   ${w.timing} ${t(w.start)}-${t(w.end)} ${w.steps} ${"%.2f".format(w.km)}km ${w.name}")
                        }
                        Log.i(TAG, "DAY steps read in ${System.currentTimeMillis() - t0} ms; Today card=${com.watchhub.app.data.SnapshotStore.load(context).stepsToday}")
                        val t1 = System.currentTimeMillis()
                        for (d in r.heart(7)) Log.i(TAG, "DAY hr ${d.date} n=${d.readings.size} low=${d.low?.value} avg=${d.average} high=${d.high?.value}")
                        for (d in r.oxygen(7)) Log.i(TAG, "DAY spo2 ${d.date} n=${d.readings.size} low=${d.low?.value} avg=${d.average} high=${d.high?.value}")
                        Log.i(TAG, "DAY resting=${r.resting(30).map { it.value.toInt() }} vo2=${r.vo2(90).map { it.value to it.source }.takeLast(4)} in ${System.currentTimeMillis() - t1} ms")
                    } catch (e: Exception) { Log.w(TAG, "DAY failed: ${e.message}", e) }
                }
                return
            }
            // --es feature makefaces: build one face per style into cache/faces, for checking
            "makefaces" -> {
                Thread {
                    val dir = java.io.File(context.cacheDir, "faces").apply { deleteRecursively(); mkdirs() }
                    val photo = android.graphics.Bitmap.createBitmap(700, 500, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                        for (x in 0 until 700) for (y in 0 until 500) b.setPixel(x, y, android.graphics.Color.rgb((x * 7 + y * 3) % 256, (x * y / 50) % 256, (y * 11) % 256))
                    }
                    for (l in com.watchhub.app.ble.FaceLayout.entries) com.watchhub.app.ble.FaceFont.entries.forEachIndexed { i, f ->
                        val bg = com.watchhub.app.ble.FaceBackground.entries[(i + 1 + l.ordinal * 2) % 5]
                        val d = com.watchhub.app.ble.FaceDesign("$f $l".take(14), l, f, bg, photo, data = com.watchhub.app.ble.FaceData.entries.drop(i % 3).take(3 - i % 2))
                        val t = System.currentTimeMillis()
                        runCatching { java.io.File(dir, "${l}_$f.bin").writeBytes(com.watchhub.app.ble.FaceBuilder.build(d)) }
                            .onSuccess { Log.i(TAG, "FACE $l $f $bg ${java.io.File(dir, "${l}_$f.bin").length()} bytes in ${System.currentTimeMillis() - t} ms") }
                            .onFailure { Log.w(TAG, "FACE failed $l $f", it) }
                    }
                    val shots = java.io.File(context.cacheDir, "shots").apply { deleteRecursively(); mkdirs() }
                    for (e in com.watchhub.app.ble.FaceGallery.all) runCatching {
                        val t = System.currentTimeMillis()
                        val f = e.make()
                        java.io.File(dir, "NEW_${e.name}.bin").writeBytes(f.build())
                        for ((k, parts) in listOf("main" to f.main, "still" to f.still)) java.io.File(shots, "${e.name}_$k.png").outputStream().use {
                            f.render(java.time.LocalDateTime.of(2026, 1, 6, 10, 9, 36), parts).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                        }
                        Log.i(TAG, "FACE ${e.name} ${java.io.File(dir, "NEW_${e.name}.bin").length()} bytes in ${System.currentTimeMillis() - t} ms")
                    }.onFailure { Log.w(TAG, "FACE failed ${e.name}", it) }
                    Log.i(TAG, "FACE done")
                }.start()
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
