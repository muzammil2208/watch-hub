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

        // Each activity record is the running total for the current (local) hour at that moment:
        // 00:22 → 38 steps and 00:28 → 38 steps means no new steps. So keep the latest record per
        // hour and save it as that hour's total; the same ID updates it as the hour goes on.
        r.activity.groupBy { at(it.time).atZone(zone).truncatedTo(ChronoUnit.HOURS).toEpochSecond() }
            .forEach { (hourStart, recs) ->
                val a = recs.maxBy { it.time }
                if (a.time < fromSec) return@forEach
                val s = at(hourStart)
                val e = at(maxOf(a.time, hourStart + 1))
                val v = a.time // later readings of the same hour replace earlier ones
                if (a.steps > 0) out += StepsRecord(s, off(s), e, off(e), a.steps.toLong(), meta("steps-$hourStart", v))
                if (a.distance > 0) out += DistanceRecord(s, off(s), e, off(e), Length.meters(a.distance.toDouble()), meta("dist-$hourStart", v))
                if (a.calories > 0) out += ActiveCaloriesBurnedRecord(s, off(s), e, off(e), Energy.kilocalories(a.calories.toDouble()), meta("kcal-$hourStart", v))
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
