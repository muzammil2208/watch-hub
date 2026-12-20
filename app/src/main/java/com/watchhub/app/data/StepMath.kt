package com.watchhub.app.data

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.StepsRecord
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Removes Nothing X's duplicate records and sums interval records over a time window.
 *
 * Nothing X writes some stretches twice into Health Connect: when it re-syncs (two 15-minute step
 * records a minute apart, e.g. 14:12–14:27 and 14:13–14:28) and as long summary records that repeat
 * the short ones (e.g. active calories 00:00–20:00 on top of the 15-minute records). Health
 * Connect's own aggregate only partly removes these. Walking the records in start order and
 * dropping any that starts before the previous kept one ends gives the same totals Nothing X shows.
 */
object Intervals {
    fun <T> dedupe(records: List<T>, start: (T) -> Instant, end: (T) -> Instant, modified: (T) -> Instant): List<T> {
        val sorted = records.sortedWith(compareBy<T>({ start(it) }, { modified(it) }))
        val kept = mutableListOf<T>()
        var lastEnd: Instant? = null
        for (r in sorted) {
            if (lastEnd == null || !start(r).isBefore(lastEnd)) {
                kept += r
                lastEnd = end(r)
            }
        }
        return kept
    }

    /** Sum of [value] inside [from, to). A record crossing a boundary counts in proportion to its overlap. */
    fun <T> sum(records: List<T>, start: (T) -> Instant, end: (T) -> Instant, value: (T) -> Double, from: Instant, to: Instant): Double =
        records.sumOf { share(start(it), end(it), value(it), from, to) }

    fun share(start: Instant, end: Instant, value: Double, from: Instant, to: Instant): Double {
        val s = maxOf(start, from)
        val e = minOf(end, to)
        if (!e.isAfter(s)) return 0.0
        val total = Duration.between(start, end).toMillis()
        if (total <= 0) return value
        return value * Duration.between(s, e).toMillis().toDouble() / total
    }

    /** Calls [f] for each calendar day from [first] to [last] with that day's [start, end). */
    inline fun <R> perDay(first: LocalDate, last: LocalDate, zone: ZoneId, f: (Instant, Instant) -> R): Map<LocalDate, R> {
        val out = LinkedHashMap<LocalDate, R>()
        var d = first
        while (!d.isAfter(last)) {
            out[d] = f(d.atStartOfDay(zone).toInstant(), d.plusDays(1).atStartOfDay(zone).toInstant())
            d = d.plusDays(1)
        }
        return out
    }
}

object StepMath {
    fun dedupe(records: List<StepsRecord>): List<StepsRecord> =
        Intervals.dedupe(records, { it.startTime }, { it.endTime }, { it.metadata.lastModifiedTime })

    fun sum(records: List<StepsRecord>, from: Instant, to: Instant): Long =
        Intervals.sum(records, { it.startTime }, { it.endTime }, { it.count.toDouble() }, from, to).toLong()

    fun perDay(records: List<StepsRecord>, first: LocalDate, last: LocalDate, zone: ZoneId): Map<LocalDate, Long> =
        Intervals.perDay(first, last, zone) { from, to -> sum(records, from, to) }
}

/**
 * Distance and calories that match what the watch actually measured.
 *
 * - Distance: Nothing X only writes distance for workouts. Walking outside workouts is estimated
 *   from steps × stride length (from height); measured workout distance is used as is.
 * - Calories: active calories from the watch, with duplicate summary records removed. "Total"
 *   adds a resting burn estimate and is shown separately.
 */
object ActivityMath {
    const val DEFAULT_HEIGHT_CM = 170.0

    /** Typical walking stride is about 41.5% of height. */
    fun strideMeters(heightCm: Double): Double = heightCm * 0.415 / 100.0

    fun dedupeActive(records: List<ActiveCaloriesBurnedRecord>): List<ActiveCaloriesBurnedRecord> =
        Intervals.dedupe(records, { it.startTime }, { it.endTime }, { it.metadata.lastModifiedTime })

    fun dedupeDistance(records: List<DistanceRecord>): List<DistanceRecord> =
        Intervals.dedupe(records, { it.startTime }, { it.endTime }, { it.metadata.lastModifiedTime })

    fun activeKcal(records: List<ActiveCaloriesBurnedRecord>, from: Instant, to: Instant): Double =
        Intervals.sum(records, { it.startTime }, { it.endTime }, { it.energy.inKilocalories }, from, to)

    /**
     * Kilometres in [from, to): measured workout distance, plus steps taken outside those
     * workouts × stride.
     */
    fun distanceKm(
        steps: List<StepsRecord>,
        workouts: List<DistanceRecord>,
        strideM: Double,
        from: Instant,
        to: Instant,
    ): Double {
        var measuredM = 0.0
        var stepsInWorkouts = 0.0
        for (w in workouts) {
            val s = maxOf(w.startTime, from)
            val e = minOf(w.endTime, to)
            if (!e.isAfter(s)) continue
            measuredM += Intervals.share(w.startTime, w.endTime, w.distance.inMeters, from, to)
            stepsInWorkouts += StepMath.sum(steps, s, e).toDouble()
        }
        val walkingSteps = (StepMath.sum(steps, from, to) - stepsInWorkouts).coerceAtLeast(0.0)
        return (measuredM + walkingSteps * strideM) / 1000.0
    }
}

/**
 * Steps split by where they came from, and combined the way Watch Hub counts them:
 * - **watch**: Watch Hub's own records synced from the watch; on days without those, Nothing X's.
 * - **manual**: steps added by hand in Watch Hub.
 * - **phone**: every other app (the phone's step counter, Google Fit, ...), duplicates removed.
 * - **phoneWhileIdle**: phone steps from times the watch recorded no steps (e.g. not worn). Only
 *   these are added to the watch's count, so a walk is never counted twice.
 */
class StepSources(
    val watch: List<StepsRecord>,
    val manual: List<StepsRecord>,
    val phone: List<StepsRecord>,
    val phoneWhileIdle: List<StepsRecord>,
) {
    fun counted(includePhone: Boolean): List<StepsRecord> = watch + manual + if (includePhone) phoneWhileIdle else emptyList()

    companion object {
        fun split(all: List<StepsRecord>, myPackage: String, zone: ZoneId): StepSources {
            fun origin(r: StepsRecord) = r.metadata.dataOrigin.packageName
            fun day(r: StepsRecord) = r.startTime.atZone(zone).toLocalDate()
            val mine = all.filter { origin(it) == myPackage }
            val manual = mine.filter(ManualSteps::isManual)
            val hub = mine.filterNot(ManualSteps::isManual)
            val hubDays = hub.map(::day).toSet()
            val nothingX = StepMath.dedupe(all.filter { origin(it) == HealthRepository.WATCH_PACKAGE && day(it) !in hubDays })
            val watch = hub + nothingX
            val phone = StepMath.dedupe(all.filter { origin(it) != myPackage && origin(it) != HealthRepository.WATCH_PACKAGE })
            val moving = watch.filter { it.count > 0 }
            val idle = phone.filter { p -> moving.none { w -> w.startTime < p.endTime && p.startTime < w.endTime } }
            return StepSources(watch, manual, phone, idle)
        }
    }
}
