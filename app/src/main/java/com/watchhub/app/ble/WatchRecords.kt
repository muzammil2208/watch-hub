package com.watchhub.app.ble

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One activity record: the watch's running totals for the local day (they reset at midnight). */
data class ActivityRec(val time: Long, val steps: Int, val distance: Int, val calories: Int)
data class ValueRec(val time: Long, val value: Int)
/** Sleep stage: [duration] in seconds; stage 1 deep, 2 light, 3 REM, 4 awake. */
data class SleepStage(val time: Long, val duration: Int, val stage: Int)

/** A workout recorded on the watch (or tracked by the phone: [fromPhone]). Times in epoch seconds. */
data class WorkoutRec(
    val start: Long, val end: Long, val durationSec: Int, val type: Int,
    val avgHr: Int, val kcal: Int, val steps: Int, val distanceM: Int, val paceSecPerKm: Int,
    val fromPhone: Boolean = false,
    val extra: WorkoutExtra? = null,
)

/** Training figures the Watch Pro 2 adds to a workout. Zero or empty means the watch didn't send it. */
data class WorkoutExtra(
    val trainingLoad: Int = 0, val aerobic: Double = 0.0, val anaerobic: Double = 0.0,
    /** Recovery time as sent. Its unit isn't confirmed (a 49-minute walk gave 5), so it isn't shown. */
    val recovery: Int = 0,
    /** Minutes in each heart rate zone: warm-up, fat burn, aerobic, anaerobic, maximum. */
    val zoneMin: List<Int> = emptyList(),
    val maxPaceSecPerKm: Int = 0, val cadence: Int = 0, val strideCm: Int = 0,
)

/** One GPS point of a workout route. */
data class RoutePoint(val time: Long, val lat: Double, val lon: Double)
data class SleepRec(val start: Long, val wake: Long, val stages: List<SleepStage>)

/** Parsed health records. Times are the watch's raw epoch seconds. */
class WatchRecords {
    val activity = mutableListOf<ActivityRec>()
    val heartRate = mutableListOf<ValueRec>()
    /** The readings taken every 5 seconds during a workout (also part of [heartRate]). */
    val workoutHeartRate = mutableListOf<ValueRec>()
    /** False readings dropped by [deduped]. */
    val droppedHeartRate = mutableListOf<ValueRec>()
    val restingHeartRate = mutableListOf<ValueRec>()
    val spo2 = mutableListOf<ValueRec>()
    val stress = mutableListOf<ValueRec>()
    val sleep = mutableListOf<SleepRec>()
    val workouts = mutableListOf<WorkoutRec>()
    val route = mutableListOf<RoutePoint>()
    val unparsed = mutableListOf<String>()
    var battery: Int? = null
    var charging = false

    /** The watch repeats some readings in one sync; keep one per timestamp. */
    fun deduped() {
        fun MutableList<ValueRec>.unique() { val u = distinctBy { it.time }.sortedBy { it.time }; clear(); addAll(u) }
        heartRate.unique(); workoutHeartRate.unique(); restingHeartRate.unique(); spo2.unique(); stress.unique()
        // As a workout stops, the watch adds one last reading that falls far below the one a few
        // seconds before (122, then 57). Drop it.
        val w0 = workoutHeartRate.toList()
        w0.forEachIndexed { i, v ->
            val before = w0.getOrNull(i - 1) ?: return@forEachIndexed
            val isLast = (w0.getOrNull(i + 1)?.time ?: Long.MAX_VALUE) - v.time > 60
            if (isLast && v.time - before.time <= 10 && before.value - v.value > 20) droppedHeartRate += v
        }
        workoutHeartRate.removeAll(droppedHeartRate); heartRate.removeAll(droppedHeartRate)
        val a = activity.distinctBy { it.time }.sortedBy { it.time }; activity.clear(); activity.addAll(a)
        val w = workouts.distinctBy { it.start }.sortedBy { it.start }; workouts.clear(); workouts.addAll(w)
        val g = route.distinctBy { it.time }.sortedBy { it.time }; route.clear(); route.addAll(g)
        val sl = sleep.distinctBy { it.start }.sortedBy { it.start }; sleep.clear(); sleep.addAll(sl)
    }

    fun add(m: CmfMessage) {
        val buf = ByteBuffer.wrap(m.payload).order(ByteOrder.LITTLE_ENDIAN)
        when (m.command) {
            CmfCommand.ACTIVITY_DATA -> if (m.payload.size % 32 == 0) {
                while (buf.remaining() >= 32) {
                    activity += ActivityRec(buf.int.toLong(), buf.int, buf.int, buf.int)
                    buf.position(buf.position() + 16)
                }
            } else unparsed += "${m.name}: ${m.payload.size} bytes"
            CmfCommand.HEART_RATE_MANUAL_AUTO -> pairs(m, buf, heartRate)
            CmfCommand.HEART_RATE_WORKOUT -> {
                pairs(m, buf, workoutHeartRate)
                buf.rewind()
                if (m.payload.size % 8 == 0) pairs(m, buf, heartRate)
            }
            // Resting heart rate on firmware 1.0.0.73: 5-byte records (time int32 + bpm byte).
            CmfCommand.HEART_RATE_RESTING -> if (m.payload.size % 5 == 0) {
                while (buf.remaining() >= 5) restingHeartRate += ValueRec(buf.int.toLong(), buf.get().toInt() and 0xff)
            } else pairs(m, buf, restingHeartRate)
            CmfCommand.BATTERY -> if (m.payload.isNotEmpty()) {
                battery = m.payload[0].toInt() and 0xff
                charging = m.payload.getOrNull(1)?.toInt() == 1
            }
            CmfCommand.SPO2 -> pairs(m, buf, spo2)
            CmfCommand.STRESS -> pairs(m, buf, stress)
            CmfCommand.SLEEP_DATA -> if (m.payload.size >= 18) {
                val start = buf.int.toLong()
                val wake = buf.int.toLong()
                buf.position(buf.position() + 10)
                val stages = mutableListOf<SleepStage>()
                while (buf.remaining() >= 8) stages += SleepStage(buf.int.toLong(), buf.short.toInt(), buf.short.toInt())
                sleep += SleepRec(start, wake, stages)
            } else unparsed += "${m.name}: ${m.payload.size} bytes"
            // Workouts: 32-byte records (54 with the Watch Pro 2's training extras).
            CmfCommand.WORKOUT_SUMMARY -> {
                val size = when { m.payload.size % 32 == 0 -> 32; m.payload.size % 54 == 0 -> 54; else -> 0 }
                if (size == 0) unparsed += "${m.name}: ${m.payload.size} bytes"
                else for (off in 0 until m.payload.size step size) {
                    val r = ByteBuffer.wrap(m.payload, off, size).order(ByteOrder.LITTLE_ENDIAN)
                    val start = r.int.toLong()
                    val dur = r.short.toInt() and 0xffff
                    val type = r.get().toInt() and 0xff
                    val hr = r.get().toInt() and 0xff
                    val kcal = r.short.toInt() and 0xffff
                    val steps = r.int
                    val dist = r.int
                    val pace = r.short.toInt() and 0xffff
                    r.position(r.position() + 6)
                    val end = r.int.toLong()
                    val extra = if (size < 54) null else {
                        r.position(off + 32)
                        fun u16() = r.short.toInt() and 0xffff
                        WorkoutExtra(u16(), u16() / 100.0, u16() / 100.0, u16(), List(5) { u16() })
                    }
                    workouts += WorkoutRec(start, if (end > start) end else start + dur, dur, type, hr, kcal, steps, dist, pace, extra = extra)
                }
            }
            CmfCommand.WORKOUT_SUMMARY_V3 -> if (m.payload.size >= 16) {
                val start = buf.int.toLong()
                val end = buf.int.toLong()
                val dur = buf.int
                val type = buf.get().toInt() and 0xff
                val hr = buf.get().toInt() and 0xff
                val kcal = buf.short.toInt() and 0xffff
                var steps = 0; var dist = 0; var pace = 0
                var extra: WorkoutExtra? = null
                if (m.payload.size >= 76) {
                    buf.position(56)
                    steps = buf.int; dist = buf.int; buf.int
                    val best = buf.int
                    pace = buf.int
                    var cadence = 0; var stride = 0
                    if (m.payload.size >= 88) { buf.int; cadence = buf.int; stride = buf.int }
                    extra = WorkoutExtra(maxPaceSecPerKm = best, cadence = cadence, strideCm = stride)
                }
                workouts += WorkoutRec(start, end, dur, type, hr, kcal, steps, dist, pace, extra = extra)
            } else unparsed += "${m.name}: ${m.payload.size} bytes"
            // Route: time, longitude, latitude (degrees x 10^7), 12 bytes per point.
            CmfCommand.WORKOUT_GPS -> if (m.payload.size % 12 == 0) {
                while (buf.remaining() >= 12) {
                    val t = buf.int.toLong()
                    val lon = buf.int / 1e7
                    val lat = buf.int / 1e7
                    if ((lat != 0.0 || lon != 0.0) && lat in -90.0..90.0 && lon in -180.0..180.0) route += RoutePoint(t, lat, lon)
                }
            } else unparsed += "${m.name}: ${m.payload.size} bytes"
            else -> unparsed += "${m.name}: ${m.payload.size} bytes"
        }
    }

    private fun pairs(m: CmfMessage, buf: ByteBuffer, into: MutableList<ValueRec>) {
        if (m.payload.size % 8 != 0) { unparsed += "${m.name}: ${m.payload.size} bytes"; return }
        while (buf.remaining() >= 8) into += ValueRec(buf.int.toLong(), buf.int)
    }

    /** Human-readable check of what came back, to compare against Nothing X before saving anything. */
    fun summary(): List<String> {
        val zone = ZoneId.systemDefault()
        fun t(sec: Long) = Instant.ofEpochSecond(sec).atZone(zone).toLocalDateTime().toString().replace('T', ' ')
        fun range(times: List<Long>) = if (times.isEmpty()) "" else " · ${t(times.min())} → ${t(times.max())}"
        val out = mutableListOf<String>()
        battery?.let { out += "Watch battery: $it%${if (charging) ", charging" else ""}" }
        out += "Activity records: ${activity.size}${range(activity.map { it.time })}"
        if (activity.size >= 2) {
            val gaps = activity.map { it.time }.sorted().zipWithNext { a, b -> b - a }.filter { it > 0 }
            out += "  Typical gap between activity records: ${gaps.groupingBy { it }.eachCount().maxBy { it.value }.key} s"
        }
        activity.groupBy { Instant.ofEpochSecond(it.time).atZone(zone).toLocalDate() }.toSortedMap().forEach { (day: LocalDate, recs) ->
            out += "  $day: ${recs.sumOf { it.steps }} steps, distance ${recs.sumOf { it.distance }}, calories ${recs.sumOf { it.calories }}"
        }
        out += "Heart rate: ${heartRate.size}${range(heartRate.map { it.time })}"
        heartRate.maxByOrNull { it.time }?.let { out += "  Latest: ${it.value} bpm at ${t(it.time)}" }
        out += "Resting heart rate: ${restingHeartRate.size}"
        out += "SpO2: ${spo2.size}${range(spo2.map { it.time })}"
        out += "Stress: ${stress.size}"
        out += "Sleep sessions: ${sleep.size}"
        sleep.forEach { s -> out += "  ${t(s.start)} → ${t(s.wake)}, ${s.stages.size} stages, stage codes ${s.stages.map { it.stage }.distinct().sorted()}" }
        if (unparsed.isNotEmpty()) out += "Not parsed: ${unparsed.joinToString()}"
        return out
    }
}

/**
 * Every health message from the watch, saved as it arrives (one JSON line each), before parsing.
 * The watch hands each record over only once, so this is what lets data be re-read if parsing
 * turns out to be wrong.
 */
class RawStore(context: Context) {
    private val dir = File(context.filesDir, "watch-raw").apply { mkdirs() }

    fun append(m: CmfMessage) {
        val line = JSONObject()
            .put("received", System.currentTimeMillis())
            .put("cmd1", m.cmd1)
            .put("cmd2", m.cmd2)
            .put("name", m.name)
            .put("hex", m.payload.joinToString("") { "%02x".format(it) })
            .toString()
        File(dir, "${LocalDate.now()}.jsonl").appendText(line + "\n")
    }

    fun files(): List<File> = dir.listFiles()?.sortedBy { it.name } ?: emptyList()

    /** Re-reads every saved message. */
    fun readAll(): List<CmfMessage> = files().flatMap { f ->
        f.readLines().mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                val hex = o.getString("hex")
                CmfMessage(o.getInt("cmd1"), o.getInt("cmd2"), ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
            }.getOrNull()
        }
    }
}
