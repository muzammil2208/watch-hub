package com.watchhub.app.ble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One alarm. [days] is a bitmask: Monday = 1, Tuesday = 2, … Sunday = 64; 0 means once.
 */
data class WatchAlarm(val hour: Int, val minute: Int, val enabled: Boolean = true, val days: Int = 0)

/** Alarms managed in Watch Hub. Sending them replaces the watch's whole alarm list. */
class WatchAlarms(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_alarms", Context.MODE_PRIVATE)

    fun load(): List<WatchAlarm> = runCatching {
        val arr = JSONArray(prefs.getString("alarms", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            WatchAlarm(o.getInt("h"), o.getInt("m"), o.getBoolean("on"), o.getInt("d"))
        }
    }.getOrDefault(emptyList())

    fun save(alarms: List<WatchAlarm>) {
        val arr = JSONArray()
        alarms.forEach { arr.put(JSONObject().put("h", it.hour).put("m", it.minute).put("on", it.enabled).put("d", it.days)) }
        prefs.edit().putString("alarms", arr.toString()).putBoolean("managed", true).apply()
    }

    /** True once the user has edited alarms here (only then does Watch Hub send them). */
    fun managed() = prefs.getBoolean("managed", false)

    /** ALARMS_SET payload: 40 bytes per alarm. */
    fun payload(alarms: List<WatchAlarm> = load()): ByteArray {
        val buf = ByteBuffer.allocate(40 * alarms.size).order(ByteOrder.BIG_ENDIAN)
        alarms.forEachIndexed { i, a ->
            buf.putInt(a.hour * 3600 + a.minute * 60)
            buf.put(i.toByte())
            buf.put((if (a.enabled) 1 else 0).toByte())
            buf.put(a.days.toByte())
            buf.put(0xff.toByte())
            buf.put(ByteArray(24))
            buf.put(ByteArray(8)) // label: not shown by the watch
        }
        return buf.array()
    }

    companion object {
        val DAY_NAMES = listOf("M", "T", "W", "T", "F", "S", "S")
    }
}
