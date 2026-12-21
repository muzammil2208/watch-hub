package com.watchhub.app.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.watchhub.app.ble.ValueRec
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.reflect.KClass

enum class SleepKind { AWAKE, REM, LIGHT, DEEP }

/** One stretch in a stage. Times in epoch seconds. */
data class SleepSpan(val start: Long, val end: Long, val kind: SleepKind)

/** One night, dated by the morning it ended. */
data class SleepNight(val date: LocalDate, val start: Long, val end: Long, val spans: List<SleepSpan>) {
    val inBedSec get() = end - start
    fun seconds(k: SleepKind) = spans.filter { it.kind == k }.sumOf { it.end - it.start }
    /** Without stages, the whole session counts as sleep. */
    val asleepSec get() = if (spans.isEmpty()) inBedSec else spans.filter { it.kind != SleepKind.AWAKE }.sumOf { it.end - it.start }
    val efficiency get() = if (inBedSec <= 0) 0 else (asleepSec * 100 / inBedSec).toInt().coerceIn(0, 100)
    /** Times awake between falling asleep and the final waking. */
    val awakenings: Int get() {
        val first = spans.firstOrNull { it.kind != SleepKind.AWAKE }?.start ?: return 0
        val last = spans.last { it.kind != SleepKind.AWAKE }.end
        return spans.count { it.kind == SleepKind.AWAKE && it.start >= first && it.end <= last }
    }
}

/** Reads nights and their heart rate from Health Connect for the Sleep page. */
class SleepReader(context: Context, watchOnly: Boolean) {
    private val client = HealthConnectClient.getOrCreate(context.applicationContext)
    private val origins: Set<DataOrigin> = if (watchOnly) HealthRepository.watchOrigins(context) else emptySet()
    private val zone = ZoneId.systemDefault()

    /** One main sleep per morning over the last [days] days, oldest first. Naps are left out. */
    suspend fun nights(days: Int): List<SleepNight> {
        val first = LocalDate.now(zone).minusDays(days - 1L)
        val from = first.minusDays(1).atStartOfDay(zone).toInstant()
        return readAll(SleepSessionRecord::class, from, Instant.now())
            .map(::night)
            .filter { it.date >= first && it.inBedSec > 0 }
            .groupBy { it.date }
            // The same night can be saved by two apps: take the longest, and one with stages if it is close.
            .map { (_, all) ->
                val longest = all.maxBy { it.asleepSec }
                all.filter { it.spans.isNotEmpty() && it.asleepSec >= longest.asleepSec * 0.8 }.maxByOrNull { it.asleepSec } ?: longest
            }
            .sortedBy { it.date }
    }

    suspend fun heartRate(n: SleepNight): List<ValueRec> =
        readAll(HeartRateRecord::class, Instant.ofEpochSecond(n.start), Instant.ofEpochSecond(n.end))
            .flatMap { r -> r.samples.map { ValueRec(it.time.epochSecond, it.beatsPerMinute.toInt()) } }
            .filter { it.time in n.start..n.end }.distinctBy { it.time }.sortedBy { it.time }

    private fun night(s: SleepSessionRecord): SleepNight {
        val spans = s.stages.sortedBy { it.startTime }.mapNotNull { st ->
            val kind = when (st.stage) {
                SleepSessionRecord.STAGE_TYPE_DEEP -> SleepKind.DEEP
                SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> SleepKind.LIGHT
                SleepSessionRecord.STAGE_TYPE_REM -> SleepKind.REM
                SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> SleepKind.AWAKE
                else -> return@mapNotNull null
            }
            SleepSpan(st.startTime.epochSecond, st.endTime.epochSecond, kind)
        }
        // Join neighbours in the same stage, so each block is one stretch.
        val joined = mutableListOf<SleepSpan>()
        for (sp in spans) {
            val last = joined.lastOrNull()
            if (last != null && last.kind == sp.kind && sp.start - last.end <= 60) joined[joined.lastIndex] = last.copy(end = sp.end) else joined += sp
        }
        return SleepNight(s.endTime.atZone(zone).toLocalDate(), s.startTime.epochSecond, s.endTime.epochSecond, joined)
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, from: Instant, to: Instant): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from, to), origins, pageToken = token))
            out += r.records
            token = r.pageToken
        } while (token != null)
        return out
    }
}
