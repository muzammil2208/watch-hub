package com.watchhub.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One day's bucket of steps, for the weekly chart. */
data class DaySteps(val label: String, val steps: Long)

/** One heart-rate point (epoch millis, bpm), for the daily chart. */
data class HrPoint(val time: Long, val bpm: Long)

/**
 * Everything the dashboard and widgets show, read from Health Connect in one go.
 * Null means "no data for this metric yet".
 */
data class HealthSnapshot(
    val fetchedAt: Long = 0L,
    /** Time of the newest record written by the watch app, i.e. the last watch sync we can see. */
    val lastWatchData: Long? = null,
    val stepsToday: Long? = null,
    /** Part of [stepsToday] that was added by hand. */
    val manualStepsToday: Long = 0,
    /** Today's steps by source (see StepSources). */
    val stepsWatchToday: Long? = null,
    val stepsPhoneToday: Long? = null,
    val stepsPhoneCounted: Long? = null,
    val stepsGoal: Long = DEFAULT_STEPS_GOAL,
    val distanceKm: Double? = null,
    val totalKcal: Double? = null,
    val activeKcal: Double? = null,
    val hrLatest: Long? = null,
    val hrLatestTime: Long? = null,
    val hrMin: Long? = null,
    val hrMax: Long? = null,
    val hrAvg: Long? = null,
    val restingHr: Long? = null,
    val spo2: Double? = null,
    val spo2Time: Long? = null,
    val sleepMinutes: Long? = null,
    val sleepStart: Long? = null,
    val sleepEnd: Long? = null,
    val deepMinutes: Long? = null,
    val lightMinutes: Long? = null,
    val remMinutes: Long? = null,
    val awakeMinutes: Long? = null,
    val vo2Max: Double? = null,
    /** Height used for the stride estimate; null means the 170 cm default. */
    val heightCm: Double? = null,
    val weekSteps: List<DaySteps> = emptyList(),
    val hrToday: List<HrPoint> = emptyList(),
) {
    val hasAnyData: Boolean
        get() = stepsToday != null || hrLatest != null || sleepMinutes != null || spo2 != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("fetchedAt", fetchedAt)
        putOpt("lastWatchData", lastWatchData)
        putOpt("stepsToday", stepsToday)
        put("manualStepsToday", manualStepsToday)
        stepsWatchToday?.let { put("stepsWatchToday", it) }
        stepsPhoneToday?.let { put("stepsPhoneToday", it) }
        stepsPhoneCounted?.let { put("stepsPhoneCounted", it) }
        put("stepsGoal", stepsGoal)
        putOpt("distanceKm", distanceKm)
        putOpt("totalKcal", totalKcal)
        putOpt("activeKcal", activeKcal)
        putOpt("hrLatest", hrLatest)
        putOpt("hrLatestTime", hrLatestTime)
        putOpt("hrMin", hrMin)
        putOpt("hrMax", hrMax)
        putOpt("hrAvg", hrAvg)
        putOpt("restingHr", restingHr)
        putOpt("spo2", spo2)
        putOpt("spo2Time", spo2Time)
        putOpt("sleepMinutes", sleepMinutes)
        putOpt("sleepStart", sleepStart)
        putOpt("sleepEnd", sleepEnd)
        putOpt("deepMinutes", deepMinutes)
        putOpt("lightMinutes", lightMinutes)
        putOpt("remMinutes", remMinutes)
        putOpt("awakeMinutes", awakeMinutes)
        putOpt("vo2Max", vo2Max)
        putOpt("heightCm", heightCm)
        put("weekSteps", JSONArray().apply {
            weekSteps.forEach { put(JSONObject().put("l", it.label).put("s", it.steps)) }
        })
        put("hrToday", JSONArray().apply {
            hrToday.forEach { put(JSONArray().put(it.time).put(it.bpm)) }
        })
    }

    companion object {
        const val DEFAULT_STEPS_GOAL = 10_000L

        fun fromJson(o: JSONObject): HealthSnapshot {
            fun long(k: String): Long? = if (o.has(k) && !o.isNull(k)) o.getLong(k) else null
            fun dbl(k: String): Double? = if (o.has(k) && !o.isNull(k)) o.getDouble(k) else null
            val week = o.optJSONArray("weekSteps")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val d = arr.getJSONObject(i); DaySteps(d.getString("l"), d.getLong("s"))
                }
            } ?: emptyList()
            val hr = o.optJSONArray("hrToday")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val p = arr.getJSONArray(i); HrPoint(p.getLong(0), p.getLong(1))
                }
            } ?: emptyList()
            return HealthSnapshot(
                fetchedAt = o.optLong("fetchedAt"),
                lastWatchData = long("lastWatchData"),
                stepsToday = long("stepsToday"),
                manualStepsToday = o.optLong("manualStepsToday", 0L),
                stepsWatchToday = if (o.has("stepsWatchToday")) o.getLong("stepsWatchToday") else null,
                stepsPhoneToday = if (o.has("stepsPhoneToday")) o.getLong("stepsPhoneToday") else null,
                stepsPhoneCounted = if (o.has("stepsPhoneCounted")) o.getLong("stepsPhoneCounted") else null,
                stepsGoal = o.optLong("stepsGoal", DEFAULT_STEPS_GOAL),
                distanceKm = dbl("distanceKm"),
                totalKcal = dbl("totalKcal"),
                activeKcal = dbl("activeKcal"),
                hrLatest = long("hrLatest"),
                hrLatestTime = long("hrLatestTime"),
                hrMin = long("hrMin"),
                hrMax = long("hrMax"),
                hrAvg = long("hrAvg"),
                restingHr = long("restingHr"),
                spo2 = dbl("spo2"),
                spo2Time = long("spo2Time"),
                sleepMinutes = long("sleepMinutes"),
                sleepStart = long("sleepStart"),
                sleepEnd = long("sleepEnd"),
                deepMinutes = long("deepMinutes"),
                lightMinutes = long("lightMinutes"),
                remMinutes = long("remMinutes"),
                awakeMinutes = long("awakeMinutes"),
                vo2Max = dbl("vo2Max"),
                heightCm = dbl("heightCm"),
                weekSteps = week,
                hrToday = hr,
            )
        }
    }
}

/** Last snapshot plus user settings, kept in SharedPreferences so widgets can draw without querying. */
object SnapshotStore {
    private const val PREFS = "watch_hub"
    private const val KEY_SNAPSHOT = "snapshot"
    private const val KEY_WATCH_ONLY = "watch_only"
    private const val KEY_STEPS_GOAL = "steps_goal"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): HealthSnapshot {
        val raw = prefs(context).getString(KEY_SNAPSHOT, null) ?: return HealthSnapshot()
        return runCatching { HealthSnapshot.fromJson(JSONObject(raw)) }.getOrDefault(HealthSnapshot())
    }

    fun save(context: Context, snapshot: HealthSnapshot) {
        prefs(context).edit().putString(KEY_SNAPSHOT, snapshot.toJson().toString()).apply()
    }

    /** true: only count data written by the watch app; false: everything in Health Connect. */
    fun watchOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_WATCH_ONLY, true)

    fun setWatchOnly(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_WATCH_ONLY, value).apply()
    }

    fun stepsGoal(context: Context): Long =
        prefs(context).getLong(KEY_STEPS_GOAL, HealthSnapshot.DEFAULT_STEPS_GOAL)

    fun setStepsGoal(context: Context, value: Long) {
        prefs(context).edit().putLong(KEY_STEPS_GOAL, value).apply()
    }
}
