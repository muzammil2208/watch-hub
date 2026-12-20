package com.watchhub.app.data

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.reflect.KClass

/**
 * Reads the CMF Watch Pro 2's data from Health Connect.
 *
 * The watch syncs over Bluetooth to the Nothing X app, which writes the data into Health Connect.
 * This class only reads; it never writes or deletes anything.
 */
class HealthRepository(context: Context) {

    private val appContext = context.applicationContext
    private val client by lazy { HealthConnectClient.getOrCreate(appContext) }

    suspend fun grantedPermissions(): Set<String> =
        client.permissionController.getGrantedPermissions()

    suspend fun hasAllPermissions(): Boolean = grantedPermissions().containsAll(ALL_PERMISSIONS)

    suspend fun canReadInBackground(): Boolean = grantedPermissions().contains(BACKGROUND_PERMISSION)

    /** Reads every metric. A metric that fails (e.g. permission removed) is left null. */
    suspend fun readSnapshot(watchOnly: Boolean, stepsGoal: Long): HealthSnapshot {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val startOfDay = today.atStartOfDay(zone).toInstant()
        val origins = if (watchOnly) watchOrigins(appContext) else emptySet()
        val todayRange = TimeRangeFilter.between(startOfDay, now)

        suspend fun <T : Any> aggregate(metric: AggregateMetric<T>): T? = safe(metric.toString()) {
            client.aggregate(
                AggregateRequest(metrics = setOf(metric), timeRangeFilter = todayRange, dataOriginFilter = origins)
            )[metric]
        }

        // Watch-only: count from the watch's own records with re-sync duplicates removed (matches Nothing X).
        // All apps: let Health Connect merge sources by its priority order.
        val weekStart = today.minusDays(6)
        val stepsFrom = weekStart.atStartOfDay(zone).minusDays(1).toInstant()
        // Steps: the watch's, plus steps added by hand, plus (unless "Only watch data") phone steps
        // from times the watch recorded none. See StepSources.
        val sources = safe("steps") {
            StepSources.split(readAll(StepsRecord::class, TimeRangeFilter.between(stepsFrom, now), emptySet()), appContext.packageName, zone)
        }
        val watchSteps: List<StepsRecord>? = sources?.counted(includePhone = !watchOnly)
        val steps = watchSteps?.let { StepMath.sum(it, startOfDay, now) }
        val manualToday = sources?.let { StepMath.sum(it.manual, startOfDay, now) } ?: 0L
        val watchToday = sources?.let { StepMath.sum(it.watch, startOfDay, now) }
        val phoneToday = sources?.let { StepMath.sum(it.phone, startOfDay, now) }
        val phoneCountedToday = sources?.let { if (watchOnly) 0L else StepMath.sum(it.phoneWhileIdle, startOfDay, now) }
        // Height sets the stride used to turn steps into distance.
        val heightCm = safe("height") {
            latest(HeightRecord::class, now.minus(Duration.ofDays(3650)), now, emptySet())?.height?.inMeters?.times(100)
        }
        val stride = ActivityMath.strideMeters(heightCm ?: ActivityMath.DEFAULT_HEIGHT_CM)

        val distanceKm: Double?
        val activeKcal: Double?
        if (watchSteps != null) {
            val bufferRange = TimeRangeFilter.between(startOfDay.minus(Duration.ofDays(1)), now)
            val workouts = safe("distance") {
                ActivityMath.dedupeDistance(readAll(DistanceRecord::class, bufferRange, origins))
            } ?: emptyList()
            distanceKm = ActivityMath.distanceKm(watchSteps, workouts, stride, startOfDay, now)
            activeKcal = safe("active kcal") {
                ActivityMath.activeKcal(
                    ActivityMath.dedupeActive(readAll(ActiveCaloriesBurnedRecord::class, bufferRange, origins)),
                    startOfDay, now,
                )
            }
        } else {
            distanceKm = aggregate(DistanceRecord.DISTANCE_TOTAL)?.inKilometers
            activeKcal = aggregate(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)?.inKilocalories
        }
        // Health Connect's total adds an estimated resting burn to the active calories.
        val totalKcal = aggregate(TotalCaloriesBurnedRecord.ENERGY_TOTAL)?.inKilocalories

        // Heart rate: every sample in the last 24 hours.
        val hrSamples = safe("heart rate") {
            readAll(HeartRateRecord::class, TimeRangeFilter.between(now.minus(Duration.ofHours(24)), now), origins)
                .flatMap { r -> r.samples.map { HrPoint(it.time.toEpochMilli(), it.beatsPerMinute) } }
                .sortedBy { it.time }
        } ?: emptyList()
        val latestHr = hrSamples.lastOrNull()

        val resting = safe("resting hr") {
            latest(RestingHeartRateRecord::class, now.minus(Duration.ofDays(7)), now, origins)
        }
        val spo2 = safe("spo2") {
            latest(OxygenSaturationRecord::class, now.minus(Duration.ofDays(7)), now, origins)
        }
        val vo2 = safe("vo2") {
            latest(Vo2MaxRecord::class, now.minus(Duration.ofDays(30)), now, origins)
        }

        // Sleep: the most recent session that ended in the last 36 hours.
        val sleep = safe("sleep") {
            readAll(SleepSessionRecord::class, TimeRangeFilter.between(now.minus(Duration.ofHours(36)), now), origins)
                .maxByOrNull { it.endTime }
        }
        val stageMinutes = sleep?.stages?.groupBy { it.stage }?.mapValues { (_, list) ->
            list.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
        } ?: emptyMap()
        val awakeTypes = setOf(
            SleepSessionRecord.STAGE_TYPE_AWAKE,
            SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
            SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
        )
        val sleepMinutes = sleep?.let { s ->
            if (s.stages.isNotEmpty()) {
                stageMinutes.filterKeys { it !in awakeTypes }.values.sum()
            } else {
                Duration.between(s.startTime, s.endTime).toMinutes()
            }
        }

        val week = if (watchSteps != null) {
            StepMath.perDay(watchSteps, weekStart, today, zone).map { (date, n) -> DaySteps(dayLabel(date), n) }
        } else {
            safe("week steps") { weekSteps(today, origins) } ?: emptyList()
        }

        // When did the watch app last write anything? Tells the user how fresh the data is.
        val lastWatchData = safe("last sync") {
            val watch = watchOrigins(appContext)
            val from = now.minus(Duration.ofDays(3))
            listOfNotNull(
                latest(HeartRateRecord::class, from, now, watch)?.endTime,
                latest(StepsRecord::class, from, now, watch)?.endTime,
            ).maxOrNull()?.toEpochMilli()
        }

        return HealthSnapshot(
            fetchedAt = System.currentTimeMillis(),
            lastWatchData = lastWatchData,
            stepsToday = steps,
            manualStepsToday = manualToday,
            stepsGoal = stepsGoal,
            distanceKm = distanceKm,
            totalKcal = totalKcal,
            activeKcal = activeKcal,
            heightCm = heightCm,
            hrLatest = latestHr?.bpm,
            hrLatestTime = latestHr?.time,
            hrMin = hrSamples.minOfOrNull { it.bpm },
            hrMax = hrSamples.maxOfOrNull { it.bpm },
            // Time-weighted: average 10-minute buckets so dense workout sampling does not skew it.
            hrAvg = downsample(hrSamples, bucketMinutes = 10).takeIf { it.isNotEmpty() }?.map { it.bpm }?.average()?.toLong(),
            restingHr = resting?.beatsPerMinute,
            spo2 = spo2?.percentage?.value,
            spo2Time = spo2?.time?.toEpochMilli(),
            sleepMinutes = sleepMinutes,
            sleepStart = sleep?.startTime?.toEpochMilli(),
            sleepEnd = sleep?.endTime?.toEpochMilli(),
            deepMinutes = stageMinutes[SleepSessionRecord.STAGE_TYPE_DEEP],
            lightMinutes = stageMinutes[SleepSessionRecord.STAGE_TYPE_LIGHT],
            remMinutes = stageMinutes[SleepSessionRecord.STAGE_TYPE_REM],
            awakeMinutes = if (sleep == null) null else awakeTypes.sumOf { stageMinutes[it] ?: 0L },
            vo2Max = vo2?.vo2MillilitersPerMinuteKilogram,
            weekSteps = week,
            stepsWatchToday = watchToday,
            stepsPhoneToday = phoneToday,
            stepsPhoneCounted = phoneCountedToday,
            hrToday = downsample(hrSamples, bucketMinutes = 10),
        )
    }

    private suspend fun weekSteps(today: LocalDate, origins: Set<DataOrigin>): List<DaySteps> {
        val first = today.minusDays(6)
        val groups = client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                timeRangeFilter = TimeRangeFilter.between(first.atStartOfDay(), LocalDateTime.now()),
                timeRangeSlicer = Period.ofDays(1),
                dataOriginFilter = origins,
            )
        )
        val byDate = groups.associate { it.startTime.toLocalDate() to (it.result[StepsRecord.COUNT_TOTAL] ?: 0L) }
        return (0..6).map { i ->
            val date = first.plusDays(i.toLong())
            DaySteps(label = dayLabel(date), steps = byDate[date] ?: 0L)
        }
    }

    private fun dayLabel(date: LocalDate): String =
        date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3)

    private suspend fun <T : Record> readAll(
        type: KClass<T>,
        range: TimeRangeFilter,
        origins: Set<DataOrigin>,
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(type, range, origins, ascendingOrder = true, pageSize = 1000, pageToken = token)
            )
            out += response.records
            token = response.pageToken
        } while (token != null && out.size < 20_000)
        return out
    }

    private suspend fun <T : Record> latest(
        type: KClass<T>,
        from: Instant,
        to: Instant,
        origins: Set<DataOrigin>,
    ): T? = client.readRecords(
        ReadRecordsRequest(type, TimeRangeFilter.between(from, to), origins, ascendingOrder = false, pageSize = 1)
    ).records.firstOrNull()

    private inline fun <T> safe(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "Could not read $what", e)
        null
    }

    companion object {
        private const val TAG = "WatchHub"

        /** Nothing X: the app the CMF Watch Pro 2 syncs through. */
        const val WATCH_PACKAGE = "com.nothing.smartcenter"

        /**
         * Apps whose records count as "watch data": Nothing X, and Watch Hub itself for data synced
         * straight from the watch. Watch Hub's manual step entries are told apart by recording method.
         */
        fun watchOrigins(context: Context): Set<DataOrigin> =
            setOf(DataOrigin(WATCH_PACKAGE), DataOrigin(context.packageName))

        const val BACKGROUND_PERMISSION = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        const val HISTORY_PERMISSION = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

        val READ_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
            HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(DistanceRecord::class),
            HealthPermission.getReadPermission(Vo2MaxRecord::class),
            HealthPermission.getReadPermission(HeightRecord::class),
        )

        val ALL_PERMISSIONS: Set<String> = READ_PERMISSIONS + BACKGROUND_PERMISSION + HISTORY_PERMISSION

        fun isAvailable(context: Context): Boolean =
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

        /** Averages samples into fixed buckets so the chart and stored snapshot stay small. */
        fun downsample(points: List<HrPoint>, bucketMinutes: Int): List<HrPoint> {
            if (points.isEmpty()) return points
            val bucketMs = bucketMinutes * 60_000L
            return points.groupBy { it.time / bucketMs }
                .toSortedMap()
                .map { (bucket, list) -> HrPoint(bucket * bucketMs + bucketMs / 2, list.map { it.bpm }.average().toLong()) }
        }
    }
}
