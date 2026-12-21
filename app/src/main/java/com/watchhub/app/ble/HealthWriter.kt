package com.watchhub.app.ble

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Saves records synced straight from the watch into Health Connect, as Watch Hub's own
 * automatically recorded data. Every record has a stable client ID, so saving the same watch
 * record again updates it instead of adding a duplicate.
 */
class HealthWriter(context: Context) {
    private val appContext = context.applicationContext
    private val client by lazy { HealthConnectClient.getOrCreate(appContext) }
    private val zone = ZoneId.systemDefault()
    private val device = Device(type = Device.TYPE_WATCH, manufacturer = "CMF", model = "Watch Pro 2")

    /** True when the core health records can be saved (workouts are optional). */
    suspend fun canWrite(): Boolean =
        client.permissionController.getGrantedPermissions().containsAll(CORE_PERMISSIONS)

    suspend fun canWriteAll(): Boolean =
        client.permissionController.getGrantedPermissions().containsAll(WRITE_PERMISSIONS)

    /** Saves workouts as exercise sessions, if that permission is granted. Returns how many. */
    suspend fun writeWorkouts(list: List<WorkoutRec>): Int {
        if (EXERCISE !in client.permissionController.getGrantedPermissions()) return 0
        val out = list.filter { it.end > it.start }.map { w ->
            val s = at(w.start)
            val e = at(w.end)
            val m = if (w.fromPhone) Metadata.activelyRecorded(device = device, clientRecordId = "cmf-phoneworkout-${w.start}")
            else meta("workout-${w.start}")
            ExerciseSessionRecord(
                startTime = s, startZoneOffset = off(s), endTime = e, endZoneOffset = off(e),
                metadata = m, exerciseType = WorkoutTypes.exerciseType(w.type), title = WorkoutTypes.name(w.type),
            )
        }
        out.chunked(500).forEach { client.insertRecords(it) }
        return out.size
    }

    private fun meta(id: String, version: Long = 1) =
        Metadata.autoRecorded(device = device, clientRecordId = "cmf-$id", clientRecordVersion = version)
    private fun off(t: Instant) = zone.rules.getOffset(t)
    private fun at(sec: Long) = Instant.ofEpochSecond(sec)

    /**
     * Writes the records in [r] dated at or after [fromSec] and returns how many Health Connect
     * records were saved. [r] should hold the whole backup so step intervals are always the same.
     */
    suspend fun write(r: WatchRecords, fromSec: Long): Int {
        val out = mutableListOf<Record>()

        // Each activity record is the watch's running total for the local day (it resets at
        // midnight). Save the increase since the previous record as one record covering that span.
        // Re-reading the whole backup always gives the same spans, so IDs stay stable.
        val unchanged = mutableListOf<String>()
        var prev: ActivityRec? = null
        for (a in r.activity.sortedBy { it.time }) {
            val day = at(a.time).atZone(zone).toLocalDate()
            val p = prev?.takeIf { at(it.time).atZone(zone).toLocalDate() == day }
            prev = a
            val startSec = p?.time ?: day.atStartOfDay(zone).toEpochSecond()
            if (a.time < fromSec || a.time <= startSec) continue
            fun delta(cur: Int, before: Int?) = if (before == null || cur < before) cur else cur - before
            val dSteps = delta(a.steps, p?.steps)
            val dDist = delta(a.distance, p?.distance)
            val dKcal = delta(a.calories, p?.calories)
            val s0 = at(startSec)
            val e = at(a.time)
            val v = System.currentTimeMillis() // newest write wins
            if (dSteps > 0) out += StepsRecord(s0, off(s0), e, off(e), dSteps.toLong(), meta("st-${a.time}", v)) else unchanged += "cmf-st-${a.time}"
            if (dDist > 0) out += DistanceRecord(s0, off(s0), e, off(e), Length.meters(dDist.toDouble()), meta("di-${a.time}", v)) else unchanged += "cmf-di-${a.time}"
            if (dKcal > 0) out += ActiveCaloriesBurnedRecord(s0, off(s0), e, off(e), Energy.kilocalories(dKcal.toDouble()), meta("kc-${a.time}", v)) else unchanged += "cmf-kc-${a.time}"
        }
        // A span that no longer has an increase (e.g. a record arrived in between) must not keep an old value.
        runCatching {
            client.deleteRecords(StepsRecord::class, emptyList(), unchanged.filter { it.startsWith("cmf-st-") })
            client.deleteRecords(DistanceRecord::class, emptyList(), unchanged.filter { it.startsWith("cmf-di-") })
            client.deleteRecords(ActiveCaloriesBurnedRecord::class, emptyList(), unchanged.filter { it.startsWith("cmf-kc-") })
        }
        removeOldHourlyRecords()

        if (r.droppedHeartRate.isNotEmpty()) runCatching {
            client.deleteRecords(HeartRateRecord::class, emptyList(), r.droppedHeartRate.map { "cmf-hr-${it.time}" })
        }
        for (h in r.heartRate) {
            if (h.time < fromSec) continue
            if (h.value !in 30..250) continue
            val t = at(h.time)
            out += HeartRateRecord(t, off(t), t.plusSeconds(1), off(t), listOf(HeartRateRecord.Sample(t, h.value.toLong())), meta("hr-${h.time}"))
        }
        for (h in r.restingHeartRate) {
            if (h.time < fromSec) continue
            if (h.value !in 25..200) continue
            val t = at(h.time)
            out += RestingHeartRateRecord(t, off(t), h.value.toLong(), meta("rhr-${h.time}"))
        }
        for (o in r.spo2) {
            if (o.time < fromSec) continue
            if (o.value !in 50..100) continue
            val t = at(o.time)
            out += OxygenSaturationRecord(t, off(t), Percentage(o.value.toDouble()), meta("spo2-${o.time}"))
        }
        // Sleep stage codes: 1 deep, 2 light, 3 REM, 4 awake (durations in seconds).
        for (sl in r.sleep) {
            if (sl.wake <= sl.start || sl.wake < fromSec) continue
            val s = at(sl.start)
            val e = at(sl.wake)
            val stages = sl.stages.mapNotNull { st ->
                val kind = when (st.stage) {
                    1 -> SleepSessionRecord.STAGE_TYPE_DEEP
                    2 -> SleepSessionRecord.STAGE_TYPE_LIGHT
                    3 -> SleepSessionRecord.STAGE_TYPE_REM
                    4 -> SleepSessionRecord.STAGE_TYPE_AWAKE
                    else -> return@mapNotNull null
                }
                val a = maxOf(st.time, sl.start)
                val b = minOf(st.time + st.duration, sl.wake)
                if (b <= a) null else SleepSessionRecord.Stage(at(a), at(b), kind)
            }.sortedBy { it.startTime }.fold(mutableListOf<SleepSessionRecord.Stage>()) { acc, st ->
                if (acc.isEmpty() || !st.startTime.isBefore(acc.last().endTime)) acc += st
                acc
            }
            out += SleepSessionRecord(
                startTime = s, startZoneOffset = off(s), endTime = e, endZoneOffset = off(e),
                metadata = meta("sleep-${sl.start}", version = sl.stages.size.toLong() + 1), stages = stages,
            )
        }

        out.chunked(500).forEach { client.insertRecords(it) }
        return out.size
    }

    /**
     * Earlier versions read the watch's values as hourly totals and saved one record per hour
     * ("cmf-steps-<hour>"), which counted the day's total again every hour. Remove those once.
     */
    private suspend fun removeOldHourlyRecords() {
        val prefs = appContext.getSharedPreferences("health_writer", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("old_hourly_removed", false)) return
        val now = Instant.now().truncatedTo(ChronoUnit.HOURS).epochSecond
        val hours = (0..60L * 24).map { now - it * 3600 }
        // Hour starts in any time zone offset are whole hours in UTC too (and half hours for some zones).
        val starts = (hours + hours.map { it - 1800 }).distinct()
        for (chunk in starts.chunked(400)) {
            client.deleteRecords(StepsRecord::class, emptyList(), chunk.map { "cmf-steps-$it" })
            client.deleteRecords(DistanceRecord::class, emptyList(), chunk.map { "cmf-dist-$it" })
            client.deleteRecords(ActiveCaloriesBurnedRecord::class, emptyList(), chunk.map { "cmf-kcal-$it" })
        }
        prefs.edit().putBoolean("old_hourly_removed", true).apply()
    }

    companion object {
        val EXERCISE = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val CORE_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(RestingHeartRateRecord::class),
            HealthPermission.getWritePermission(OxygenSaturationRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class),
        )
        val WRITE_PERMISSIONS: Set<String> = CORE_PERMISSIONS + EXERCISE
    }
}
