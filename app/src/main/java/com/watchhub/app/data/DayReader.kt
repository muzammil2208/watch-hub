package com.watchhub.app.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.watchhub.app.ble.ValueRec
import com.watchhub.app.ble.WorkoutRec
import com.watchhub.app.ble.WorkoutTypes
import com.watchhub.app.ble.Workouts
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/** How a walk's times are known. */
enum class WalkTiming { WORKOUT, PHONE, WITHIN }

/**
 * One walk. For [WalkTiming.WITHIN] the watch only saved a total for the period, so the walk
 * happened some time between [start] and [end]. Times in epoch seconds.
 */
data class Walk(val start: Long, val end: Long, val steps: Int, val km: Double, val name: String, val timing: WalkTiming)

data class StepDay(
    val date: LocalDate, val total: Int, val watch: Int, val phone: Int, val manual: Int,
    val hourly: List<Int>, val walks: List<Walk>, val km: Double, val activeKcal: Int,
)

/** All readings of one kind on one day. */
data class ReadingDay(val date: LocalDate, val readings: List<ValueRec>) {
    val low get() = readings.minByOrNull { it.value }
    val high get() = readings.maxByOrNull { it.value }

    /** Average of 10-minute averages, so a workout's many readings don't outweigh the rest of the day. */
    val average: Int? get() = readings.takeIf { it.isNotEmpty() }
        ?.groupBy { it.time / 600 }?.values?.map { b -> b.map { it.value }.average() }?.average()?.roundToInt()
}

class DatedValue(val time: Long, val value: Double, val source: String)

/** Reads the days behind the Today cards from Health Connect. */
class DayReader(context: Context, private val watchOnly: Boolean) {
    private val app = context.applicationContext
    private val client = HealthConnectClient.getOrCreate(app)
    private val zone = ZoneId.systemDefault()
    private val origins: Set<DataOrigin> = if (watchOnly) HealthRepository.watchOrigins(app) else emptySet()

    /** The last [n] days, oldest first. */
    fun days(n: Int): List<LocalDate> = LocalDate.now(zone).let { t -> (n - 1L downTo 0L).map { t.minusDays(it) } }
    private fun begin(d: LocalDate): Instant = d.atStartOfDay(zone).toInstant()

    suspend fun steps(n: Int): List<StepDay> {
        val days = days(n)
        val from = begin(days.first())
        val now = Instant.now()
        val src = StepSources.split(readAll(StepsRecord::class, from.minus(Duration.ofDays(1)), now, emptySet()), app.packageName, zone)
        val counted = src.counted(includePhone = !watchOnly)
        val active = runCatching { ActivityMath.dedupeActive(readAll(ActiveCaloriesBurnedRecord::class, from, now, origins)) }.getOrDefault(emptyList())
        val workouts = runCatching { Workouts.all(app) }.getOrDefault(emptyList())
        val strideM = ActivityMath.strideMeters(SnapshotStore.load(app).heightCm ?: ActivityMath.DEFAULT_HEIGHT_CM)
        return days.map { d ->
            val a = begin(d)
            val b = begin(d.plusDays(1))
            fun sum(r: List<StepsRecord>, x: Instant = a, y: Instant = b) =
                Intervals.sum(r, { it.startTime }, { it.endTime }, { it.count.toDouble() }, x, y)
            val total = sum(counted).toInt() // same rounding as the Today card
            val walks = walks(a.epochSecond, b.epochSecond, src, workouts, strideM)
            val exact = walks.filter { it.timing == WalkTiming.WORKOUT }
            StepDay(
                d, total, sum(src.watch).toInt(), if (watchOnly) 0 else sum(src.phoneWhileIdle).toInt(), sum(src.manual).toInt(),
                (0..23).map { h -> a.plusSeconds(h * 3600L).let { sum(counted, it, it.plusSeconds(3600)).roundToInt() } },
                walks,
                exact.sumOf { it.km } + (total - exact.sumOf { it.steps }).coerceAtLeast(0) * strideM / 1000,
                ActivityMath.activeKcal(active, a, b).roundToInt(),
            )
        }
    }

    /**
     * Walks between [a] and [b]:
     * 1. walking and running workouts, with exact times;
     * 2. stretches of steady steps from the phone's counter, timed to the minute;
     * 3. what is left of the watch's steps, which are only known to fall inside a period.
     */
    private fun walks(a: Long, b: Long, src: StepSources, workouts: List<WorkoutRec>, strideM: Double): List<Walk> {
        val out = workouts.filter { it.start in a until b && it.type in WALKING && it.steps >= MIN_WALK }.map {
            Walk(it.start, it.end, it.steps, if (it.distanceM > 0) it.distanceM / 1000.0 else it.steps * strideM / 1000, WorkoutTypes.name(it.type), WalkTiming.WORKOUT)
        }.toMutableList()
        fun shared(w: Walk, s: Long, e: Long) = (minOf(w.end, e) - maxOf(w.start, s)).coerceAtLeast(0)
        val moving = src.watch.filter { it.startTime.epochSecond in a until b && it.count >= 20 }.sortedBy { it.startTime }

        // Phone: join steady records less than 2 minutes apart.
        class Run(val s: Long, var e: Long, var n: Int)
        val runs = mutableListOf<Run>()
        for (r in src.phone.filter { it.startTime.epochSecond in a until b }.sortedBy { it.startTime }) {
            val s = r.startTime.epochSecond
            val e = r.endTime.epochSecond
            val secs = (e - s).coerceAtLeast(1)
            if (secs > 10 && r.count * 60.0 / secs < 40) continue
            val last = runs.lastOrNull()
            if (last != null && s - last.e <= 120) {
                last.e = maxOf(last.e, e)
                last.n += r.count.toInt()
            } else runs += Run(s, e, r.count.toInt())
        }
        for (r in runs) {
            if (r.n < MIN_WALK) continue
            if (out.any { shared(it, r.s, r.e) * 4 > r.e - r.s }) continue // already listed as a workout
            if (watchOnly && moving.none { it.startTime.epochSecond < r.e && r.s < it.endTime.epochSecond }) continue
            out += Walk(r.s, r.e, r.n, r.n * strideM / 1000, "Walk", WalkTiming.PHONE)
        }

        // Watch: busy periods, less the walks already found in them. Quieter records split a period,
        // so steps scattered over hours don't look like one long walk.
        val known = out.toList()
        val periods = mutableListOf<Run>()
        for (m in moving.filter { it.count >= MIN_LEFT }) {
            val s = m.startTime.epochSecond
            val e = m.endTime.epochSecond
            val last = periods.lastOrNull()
            if (last != null && s - last.e <= 60) {
                last.e = e
                last.n += m.count.toInt()
            } else periods += Run(s, e, m.count.toInt())
        }
        for (p in periods) {
            val explained = known.sumOf { w -> w.steps * shared(w, p.s, p.e).toDouble() / (w.end - w.start).coerceAtLeast(1) }
            val left = (p.n - explained).roundToInt()
            if (left >= MIN_LEFT) out += Walk(p.s, p.e, left, left * strideM / 1000, if (explained > 0) "More walking" else "Walking", WalkTiming.WITHIN)
        }
        return out.sortedBy { it.start }
    }

    suspend fun heart(n: Int): List<ReadingDay> = perDay(
        n,
        readAll(HeartRateRecord::class, begin(days(n).first()), Instant.now(), origins)
            .flatMap { r -> r.samples.map { ValueRec(it.time.epochSecond, it.beatsPerMinute.toInt()) } },
    )

    suspend fun oxygen(n: Int): List<ReadingDay> = perDay(
        n,
        readAll(OxygenSaturationRecord::class, begin(days(n).first()), Instant.now(), origins)
            .map { ValueRec(it.time.epochSecond, it.percentage.value.roundToInt()) },
    )

    /** One resting heart rate per day: the day's last. */
    suspend fun resting(n: Int): List<DatedValue> =
        readAll(RestingHeartRateRecord::class, begin(days(n).first()), Instant.now(), origins)
            .groupBy { it.time.atZone(zone).toLocalDate() }.values.map { d -> d.maxBy { it.time } }.sortedBy { it.time }
            .map { DatedValue(it.time.epochSecond, it.beatsPerMinute.toDouble(), it.metadata.dataOrigin.packageName) }

    suspend fun vo2(n: Int): List<DatedValue> =
        readAll(Vo2MaxRecord::class, begin(days(n).first()), Instant.now(), origins).sortedBy { it.time }
            .map { DatedValue(it.time.epochSecond, it.vo2MillilitersPerMinuteKilogram, it.metadata.dataOrigin.packageName) }

    private fun perDay(n: Int, all: List<ValueRec>): List<ReadingDay> {
        val by = all.distinctBy { it.time }.sortedBy { it.time }.groupBy { Instant.ofEpochSecond(it.time).atZone(zone).toLocalDate() }
        return days(n).map { ReadingDay(it, by[it].orEmpty()) }
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, from: Instant, to: Instant, origins: Set<DataOrigin>): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from, to), origins, pageToken = token))
            out += r.records
            token = r.pageToken
        } while (token != null)
        return out
    }

    private companion object {
        const val MIN_WALK = 100
        const val MIN_LEFT = 300

        /** Outdoor and indoor walks and runs, treadmill, hikes, cross-country. */
        val WALKING = setOf(0x01, 0x02, 0x03, 0x04, 0x19, 0x1A, 0x1B, 0x26)
    }
}
