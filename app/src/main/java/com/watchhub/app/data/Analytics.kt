package com.watchhub.app.data

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.reflect.KClass

/** Everything known about one calendar day. Sleep belongs to the day you woke up. */
data class DayStat(
    val date: LocalDate,
    val steps: Long? = null,
    val distanceKm: Double? = null,
    val kcal: Double? = null,
    val hrAvg: Long? = null,
    val hrMin: Long? = null,
    val hrMax: Long? = null,
    val restingHr: Long? = null,
    val sleepMinutes: Long? = null,
    val deepMinutes: Long = 0,
    val lightMinutes: Long = 0,
    val remMinutes: Long = 0,
    val awakeMinutes: Long = 0,
    /** Bedtime as minutes after 18:00 the evening before (so 23:30 = 330, 01:00 = 420). */
    val bedtimeOffset: Int? = null,
    /** Wake time as minutes after midnight. */
    val wakeMinutes: Int? = null,
    val spo2: Double? = null,
)

/** Analytics for the last [rangeDays] days, plus the same span before it for comparison. */
data class Analytics(
    val rangeDays: Int,
    val goal: Long,
    val days: List<DayStat>,
    val previous: List<DayStat>,
    /** Average steps for each hour of the day (24 values). Empty if unknown. */
    val hourlySteps: List<Double>,
) {
    private fun List<DayStat>.stepDays() = mapNotNull { it.steps }.filter { it > 0 }

    val stepsAvg: Long? get() = days.stepDays().average().takeIf { !it.isNaN() }?.roundToLong()
    val prevStepsAvg: Long? get() = previous.stepDays().average().takeIf { !it.isNaN() }?.roundToLong()
    val stepsTotal: Long get() = days.stepDays().sum()
    val bestDay: DayStat? get() = days.filter { (it.steps ?: 0) > 0 }.maxByOrNull { it.steps ?: 0 }
    val goalDays: Int get() = days.count { (it.steps ?: 0) >= goal }
    val daysWithSteps: Int get() = days.stepDays().size

    /** Consecutive days meeting the goal, counting back from today (today counts only if already met). */
    val streak: Int
        get() {
            var n = 0
            val list = days.reversed().toMutableList()
            if (list.isNotEmpty() && (list.first().steps ?: 0) < goal) list.removeAt(0)
            for (d in list) if ((d.steps ?: 0) >= goal) n++ else break
            return n
        }

    val weekdayAvg: Long?
        get() = days.filter { it.date.dayOfWeek.value <= 5 }.stepDays().average().takeIf { !it.isNaN() }?.roundToLong()
    val weekendAvg: Long?
        get() = days.filter { it.date.dayOfWeek.value >= 6 }.stepDays().average().takeIf { !it.isNaN() }?.roundToLong()

    val distanceTotal: Double get() = days.sumOf { it.distanceKm ?: 0.0 }
    val kcalAvg: Double? get() = days.mapNotNull { it.kcal }.filter { it > 0 }.average().takeIf { !it.isNaN() }

    val peakHour: Int?
        get() = hourlySteps.takeIf { it.size == 24 && it.any { v -> v > 0 } }?.let { h -> h.indices.maxBy { h[it] } }

    private fun List<DayStat>.restingAvg() = mapNotNull { it.restingHr }.average().takeIf { !it.isNaN() }
    val restingAvg: Double? get() = days.restingAvg()
    val prevRestingAvg: Double? get() = previous.restingAvg()
    val hrMinAll: Long? get() = days.mapNotNull { it.hrMin }.minOrNull()
    val hrMaxAll: Long? get() = days.mapNotNull { it.hrMax }.maxOrNull()

    private fun List<DayStat>.sleepNights() = mapNotNull { it.sleepMinutes }.filter { it > 0 }
    val sleepAvg: Long? get() = days.sleepNights().average().takeIf { !it.isNaN() }?.roundToLong()
    val prevSleepAvg: Long? get() = previous.sleepNights().average().takeIf { !it.isNaN() }?.roundToLong()
    val nightsTracked: Int get() = days.sleepNights().size
    val bedtimeAvg: Int? get() = days.mapNotNull { it.bedtimeOffset }.average().takeIf { !it.isNaN() }?.roundToInt()
    val wakeAvg: Int? get() = days.mapNotNull { it.wakeMinutes }.average().takeIf { !it.isNaN() }?.roundToInt()

    /** Standard deviation of bedtime in minutes: lower means a more regular schedule. */
    val bedtimeSpread: Int?
        get() {
            val v = days.mapNotNull { it.bedtimeOffset }
            if (v.size < 2) return null
            val mean = v.average()
            return sqrt(v.sumOf { (it - mean) * (it - mean) } / v.size).roundToInt()
        }

    /** Average share of each stage across tracked nights: deep, light, REM, awake (0..1). */
    val stageShares: List<Double>
        get() {
            val d = days.sumOf { it.deepMinutes }.toDouble()
            val l = days.sumOf { it.lightMinutes }.toDouble()
            val r = days.sumOf { it.remMinutes }.toDouble()
            val a = days.sumOf { it.awakeMinutes }.toDouble()
            val t = d + l + r + a
            return if (t <= 0) emptyList() else listOf(d / t, l / t, r / t, a / t)
        }

    val spo2Avg: Double? get() = days.mapNotNull { it.spo2 }.average().takeIf { !it.isNaN() }
    val spo2Low: Double? get() = days.mapNotNull { it.spo2 }.minOrNull()

    val hasData: Boolean get() = daysWithSteps > 0 || nightsTracked > 0 || restingAvg != null || days.any { it.hrAvg != null }

    /** Short plain-language findings, most useful first. Descriptive only, not medical advice. */
    fun insights(): List<String> {
        val out = mutableListOf<String>()
        val span = "previous $rangeDays days"
        stepsAvg?.let { avg ->
            val prev = prevStepsAvg
            out += if (prev != null && prev > 0) {
                val pct = ((avg - prev) * 100.0 / prev).roundToInt()
                when {
                    pct > 0 -> "You averaged ${Format.number(avg)} steps a day, $pct% more than the $span."
                    pct < 0 -> "You averaged ${Format.number(avg)} steps a day, ${abs(pct)}% fewer than the $span."
                    else -> "You averaged ${Format.number(avg)} steps a day, the same as the $span."
                }
            } else "You averaged ${Format.number(avg)} steps a day."
        }
        if (daysWithSteps > 0) {
            out += "You reached your ${Format.number(goal)}-step goal on $goalDays of $daysWithSteps days" +
                if (streak > 1) ", and you're on a $streak-day streak." else "."
        }
        bestDay?.let { out += "Most active day: ${fmtDay(it.date)} with ${Format.number(it.steps)} steps." }
        peakHour?.let { out += "You usually move the most around ${hourLabel(it)}." }
        val wd = weekdayAvg
        val we = weekendAvg
        if (wd != null && we != null && wd > 0 && rangeDays >= 14) {
            val diff = ((we - wd) * 100.0 / wd).roundToInt()
            if (abs(diff) >= 10) {
                out += if (diff > 0) "You walk $diff% more on weekends than on weekdays."
                else "You walk ${abs(diff)}% less on weekends than on weekdays."
            }
        }
        sleepAvg?.let { s ->
            var line = "You slept ${Format.hm(s)} a night on average"
            val prev = prevSleepAvg
            if (prev != null) {
                val d = s - prev
                if (abs(d) >= 10) line += if (d > 0) ", ${Format.hm(d)} more than the $span" else ", ${Format.hm(-d)} less than the $span"
            }
            out += "$line."
        }
        bedtimeSpread?.let { spread ->
            val bed = bedtimeAvg?.let { bedtimeLabel(it) } ?: "--"
            out += "Average bedtime $bed, give or take $spread minutes."
        }
        restingAvg?.let { r ->
            var line = "Resting heart rate averaged ${r.roundToInt()} bpm"
            val prev = prevRestingAvg
            if (prev != null) {
                val d = (r - prev).roundToInt()
                if (d != 0) line += if (d > 0) ", up $d from the $span" else ", down ${-d} from the $span"
            }
            out += "$line."
        }
        spo2Avg?.let { out += "Blood oxygen averaged ${Format.whole(it)}%, lowest reading ${Format.whole(spo2Low)}%." }
        return out
    }

    companion object {
        private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
        fun fmtDay(d: LocalDate): String = dayFmt.format(d)
        fun hourLabel(h: Int): String = when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
        fun bedtimeLabel(offset: Int): String {
            val m = ((18 * 60 + offset) % (24 * 60) + 24 * 60) % (24 * 60)
            return String.format("%02d:%02d", m / 60, m % 60)
        }
        fun clockLabel(minutes: Int): String = String.format("%02d:%02d", (minutes / 60) % 24, minutes % 60)
    }
}

/** Reads history from Health Connect for the Trends screen. Read-only. */
class AnalyticsReader(context: Context) {
    private val packageName = context.packageName
    private val client by lazy { HealthConnectClient.getOrCreate(context.applicationContext) }
    private val zone: ZoneId = ZoneId.systemDefault()

    suspend fun read(rangeDays: Int, watchOnly: Boolean, goal: Long): Analytics {
        val origins = if (watchOnly) setOf(DataOrigin(HealthRepository.WATCH_PACKAGE), DataOrigin(packageName)) else emptySet()
        val today = LocalDate.now(zone)
        val first = today.minusDays(rangeDays * 2L - 1) // current span + previous span
        // Watch-only: count steps from the watch records with re-sync duplicates removed (see StepMath).
        // Manual steps added in Watch Hub are counted on top of the watch's.
        val stepsRange = TimeRangeFilter.between(first.atStartOfDay(zone).minusDays(1).toInstant(), Instant.now())
        val watchSteps = if (watchOnly) safe("steps") {
            val manual = safe("manual steps") {
                ManualSteps.readRecords(client, first.atStartOfDay(zone).minusDays(1).toInstant(), Instant.now(), packageName)
            } ?: emptyList()
            StepMath.dedupe(readAll(StepsRecord::class, stepsRange, origins).filterNot(ManualSteps::isManual)) + manual
        } else null
        val all = readDays(first, today, origins, watchSteps)
        val split = all.size - rangeDays
        val hourly = safe("hourly") { hourly(today.minusDays(minOf(rangeDays, 30) - 1L), origins, watchSteps) } ?: emptyList()
        return Analytics(
            rangeDays = rangeDays,
            goal = goal,
            days = all.drop(split),
            previous = all.take(split),
            hourlySteps = hourly,
        )
    }

    private suspend fun readDays(
        first: LocalDate,
        last: LocalDate,
        origins: Set<DataOrigin>,
        watchSteps: List<StepsRecord>?,
    ): List<DayStat> {
        val start = first.atStartOfDay()
        val end = LocalDateTime.now(zone)

        suspend fun <T : Any> daily(metric: AggregateMetric<T>): Map<LocalDate, T> = safe(metric.toString()) {
            client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(
                    metrics = setOf(metric),
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    timeRangeSlicer = Period.ofDays(1),
                    dataOriginFilter = origins,
                )
            ).mapNotNull { g -> g.result[metric]?.let { g.startTime.toLocalDate() to it } }.toMap()
        } ?: emptyMap()

        val steps: Map<LocalDate, Long> =
            if (watchSteps != null) StepMath.perDay(watchSteps, first, last, zone) else daily(StepsRecord.COUNT_TOTAL)
        // Distance and active calories: same corrected logic as the Today screen (see ActivityMath).
        val distanceByDay: Map<LocalDate, Double>
        val kcalByDay: Map<LocalDate, Double>
        if (watchSteps != null) {
            val range = TimeRangeFilter.between(first.atStartOfDay(zone).minusDays(1).toInstant(), Instant.now())
            val workouts = safe("distance") { ActivityMath.dedupeDistance(readAll(DistanceRecord::class, range, origins)) } ?: emptyList()
            val active = safe("active kcal") { ActivityMath.dedupeActive(readAll(ActiveCaloriesBurnedRecord::class, range, origins)) }
            val heightCm = safe("height") {
                client.readRecords(
                    ReadRecordsRequest(
                        HeightRecord::class,
                        TimeRangeFilter.between(Instant.now().minus(Duration.ofDays(3650)), Instant.now()),
                        ascendingOrder = false, pageSize = 1,
                    )
                ).records.firstOrNull()?.height?.inMeters?.times(100)
            }
            val stride = ActivityMath.strideMeters(heightCm ?: ActivityMath.DEFAULT_HEIGHT_CM)
            distanceByDay = Intervals.perDay(first, last, zone) { from, to -> ActivityMath.distanceKm(watchSteps, workouts, stride, from, to) }
            kcalByDay = if (active == null) emptyMap() else Intervals.perDay(first, last, zone) { from, to -> ActivityMath.activeKcal(active, from, to) }
        } else {
            distanceByDay = daily(DistanceRecord.DISTANCE_TOTAL).mapValues { it.value.inKilometers }
            kcalByDay = daily(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL).mapValues { it.value.inKilocalories }
        }
        val hrAvg = daily(HeartRateRecord.BPM_AVG)
        val hrMin = daily(HeartRateRecord.BPM_MIN)
        val hrMax = daily(HeartRateRecord.BPM_MAX)
        val resting = daily(RestingHeartRateRecord.BPM_AVG)

        val startInstant = first.atStartOfDay(zone).minusHours(12).toInstant()
        val nowInstant = Instant.now()

        val sleepByDay = safe("sleep") {
            readAll(SleepSessionRecord::class, TimeRangeFilter.between(startInstant, nowInstant), origins)
                .groupBy { it.endTime.atZone(zone).toLocalDate() }
        } ?: emptyMap()

        val spo2ByDay = safe("spo2") {
            readAll(OxygenSaturationRecord::class, TimeRangeFilter.between(startInstant, nowInstant), origins)
                .groupBy { it.time.atZone(zone).toLocalDate() }
                .mapValues { (_, list) -> list.map { it.percentage.value }.average() }
        } ?: emptyMap()

        val awakeTypes = setOf(
            SleepSessionRecord.STAGE_TYPE_AWAKE,
            SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
            SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
        )

        val count = (last.toEpochDay() - first.toEpochDay() + 1).toInt()
        return (0 until count).map { i ->
            val date = first.plusDays(i.toLong())
            val sessions = sleepByDay[date].orEmpty()
            val main = sessions.maxByOrNull { Duration.between(it.startTime, it.endTime) }
            val stages = sessions.flatMap { it.stages }
            fun mins(type: Int) = stages.filter { it.stage == type }
                .sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            val asleep = if (sessions.isEmpty()) null else if (stages.isNotEmpty()) {
                stages.filter { it.stage !in awakeTypes }.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            } else sessions.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }

            val bed = main?.startTime?.atZone(zone)
            val wake = main?.endTime?.atZone(zone)
            DayStat(
                date = date,
                steps = steps[date],
                distanceKm = distanceByDay[date],
                kcal = kcalByDay[date],
                hrAvg = hrAvg[date],
                hrMin = hrMin[date],
                hrMax = hrMax[date],
                restingHr = resting[date],
                sleepMinutes = asleep,
                deepMinutes = mins(SleepSessionRecord.STAGE_TYPE_DEEP),
                lightMinutes = mins(SleepSessionRecord.STAGE_TYPE_LIGHT),
                remMinutes = mins(SleepSessionRecord.STAGE_TYPE_REM),
                awakeMinutes = awakeTypes.sumOf { mins(it) },
                bedtimeOffset = bed?.let { ((it.hour * 60 + it.minute) - 18 * 60 + 24 * 60) % (24 * 60) },
                wakeMinutes = wake?.let { it.hour * 60 + it.minute },
                spo2 = spo2ByDay[date],
            )
        }
    }

    /** Average steps per hour of day over the given days. */
    private suspend fun hourly(from: LocalDate, origins: Set<DataOrigin>, watchSteps: List<StepsRecord>?): List<Double> {
        if (watchSteps != null) {
            val totals = DoubleArray(24)
            val days = mutableSetOf<LocalDate>()
            var hour = from.atStartOfDay(zone)
            val end = java.time.ZonedDateTime.now(zone)
            while (hour.isBefore(end)) {
                val n = StepMath.sum(watchSteps, hour.toInstant(), hour.plusHours(1).toInstant())
                if (n > 0) {
                    totals[hour.hour] += n.toDouble()
                    days += hour.toLocalDate()
                }
                hour = hour.plusHours(1)
            }
            val count = days.size.coerceAtLeast(1)
            return totals.map { it / count }
        }
        val groups = client.aggregateGroupByDuration(
            AggregateGroupByDurationRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                timeRangeFilter = TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), Instant.now()),
                timeRangeSlicer = Duration.ofHours(1),
                dataOriginFilter = origins,
            )
        )
        val totals = DoubleArray(24)
        val days = mutableSetOf<LocalDate>()
        for (g in groups) {
            val steps = g.result[StepsRecord.COUNT_TOTAL] ?: continue
            val t = g.startTime.atZone(zone)
            totals[t.hour] += steps.toDouble()
            days += t.toLocalDate()
        }
        val n = days.size.coerceAtLeast(1)
        return totals.map { it / n }
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter, origins: Set<DataOrigin>): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(type, range, origins, pageSize = 1000, pageToken = token))
            out += r.records
            token = r.pageToken
        } while (token != null && out.size < 50_000)
        return out
    }

    private inline fun <T> safe(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w("WatchHub", "Analytics: could not read $what", e)
        null
    }
}
