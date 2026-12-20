package com.watchhub.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** What the watch was last sent, for the Watch tab. */
data class WeatherShown(val place: String, val tempC: Int, val maxC: Int, val minC: Int, val condition: String, val at: Long)

/**
 * Weather on the watch. Forecasts come from Open-Meteo (free, no account). Only a rounded
 * location (about 1 km) or a city name the user typed is sent to it.
 */
object WatchWeather {
    private const val PREFS = "watch_weather"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(c: Context) = prefs(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("enabled", on).apply()
    fun place(c: Context): String? = prefs(c).getString("place", null)
    fun hasPlace(c: Context) = prefs(c).contains("lat")

    fun lastShown(c: Context): WeatherShown? = prefs(c).getString("shown", null)?.let {
        runCatching {
            val j = JSONObject(it)
            WeatherShown(j.getString("place"), j.getInt("t"), j.getInt("max"), j.getInt("min"), j.getString("cond"), j.getLong("at"))
        }.getOrNull()
    }

    private fun savePlace(c: Context, lat: Double, lon: Double, name: String) {
        prefs(c).edit()
            .putFloat("lat", ((lat * 100).roundToInt() / 100.0).toFloat())
            .putFloat("lon", ((lon * 100).roundToInt() / 100.0).toFloat())
            .putString("place", name)
            .apply()
    }

    fun hasLocationPermission(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Takes the phone's approximate location now (call while the app is open) and remembers it. */
    @SuppressLint("MissingPermission")
    suspend fun useCurrentLocation(c: Context): String? = withContext(Dispatchers.IO) {
        if (!hasLocationPermission(c)) return@withContext null
        val lm = c.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.NETWORK_PROVIDER, "fused", LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
        var loc: Location? = providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time }
        if (loc == null && Build.VERSION.SDK_INT >= 30) {
            loc = withTimeoutOrNull(15_000) {
                suspendCancellableCoroutine { cont ->
                    lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, c.mainExecutor) { cont.resume(it) }
                }
            }
        }
        val l = loc ?: return@withContext null
        val name = runCatching {
            @Suppress("DEPRECATION")
            Geocoder(c, Locale.getDefault()).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()
                ?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
        }.getOrNull() ?: "Here"
        savePlace(c, l.latitude, l.longitude, name)
        name
    }

    /** Looks a city up by name (Open-Meteo geocoding) and remembers it. Returns its display name. */
    suspend fun useCity(c: Context, query: String): String? = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val j = runCatching { getJson("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1&format=json") }.getOrNull()
            ?: return@withContext null
        val r = j.optJSONArray("results")?.optJSONObject(0) ?: return@withContext null
        val name = r.getString("name")
        savePlace(c, r.getDouble("latitude"), r.getDouble("longitude"), name)
        name
    }

    /** Fetches the forecast and queues it for the watch. Returns false if it couldn't. */
    suspend fun refresh(c: Context): Boolean = withContext(Dispatchers.IO) {
        if (!isEnabled(c) || !hasPlace(c)) return@withContext false
        val p = prefs(c)
        val lat = p.getFloat("lat", 0f).toDouble()
        val lon = p.getFloat("lon", 0f).toDouble()
        val place = p.getString("place", "Weather") ?: "Weather"
        try {
            val f = fetch(lat, lon)
            val payload = payload(f, place, System.currentTimeMillis() / 1000)
            val ok = WatchFeatures.send(c, CmfCommand.WEATHER_SET_1, payload, ttlMs = 2 * 3600_000L)
            if (ok) {
                p.edit().putString("shown", JSONObject()
                    .put("place", place).put("t", f.currentC).put("max", f.days[0].maxC).put("min", f.days[0].minC)
                    .put("cond", describe(f.currentCode)).put("at", System.currentTimeMillis()).toString()).apply()
            }
            Log.i(WatchSync.TAG, "Weather for $place: ${f.currentC}°C ${describe(f.currentCode)} queued=$ok")
            ok
        } catch (e: Exception) {
            Log.w(WatchSync.TAG, "Weather failed: ${e.message}")
            false
        }
    }

    // ---------- Open-Meteo ----------

    class Day(val code: Int, val maxC: Int, val minC: Int, val humidity: Int, val uv: Int, val wind: Int, val sunrise: Long, val sunset: Long)
    class Hour(val time: Long, val tempC: Int, val code: Int, val humidity: Int)
    class Forecast(val currentC: Int, val currentCode: Int, val humidity: Int, val wind: Int, val days: List<Day>, val hours: List<Hour>)

    private fun fetch(lat: Double, lon: Double): Forecast {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,relative_humidity_2m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max,wind_speed_10m_max" +
            "&timezone=auto&forecast_days=7&timeformat=unixtime"
        val j = getJson(url)
        val cur = j.getJSONObject("current")
        val h = j.getJSONObject("hourly")
        val hTime = h.getJSONArray("time")
        val hours = (0 until hTime.length()).map { i ->
            Hour(hTime.getLong(i), h.getJSONArray("temperature_2m").optDouble(i, 0.0).roundToInt(),
                h.getJSONArray("weather_code").optInt(i, 0), h.getJSONArray("relative_humidity_2m").optInt(i, 0))
        }
        val d = j.getJSONObject("daily")
        val dTime = d.getJSONArray("time")
        val days = (0 until dTime.length()).map { i ->
            val start = dTime.getLong(i)
            val dayHours = hours.filter { it.time >= start && it.time < start + 86_400 }
            Day(
                code = d.getJSONArray("weather_code").optInt(i, 0),
                maxC = d.getJSONArray("temperature_2m_max").optDouble(i, 0.0).roundToInt(),
                minC = d.getJSONArray("temperature_2m_min").optDouble(i, 0.0).roundToInt(),
                humidity = if (dayHours.isEmpty()) 0 else dayHours.map { it.humidity }.average().roundToInt(),
                uv = d.getJSONArray("uv_index_max").optDouble(i, 0.0).roundToInt(),
                wind = d.getJSONArray("wind_speed_10m_max").optDouble(i, 0.0).roundToInt(),
                sunrise = d.getJSONArray("sunrise").optLong(i, 0),
                sunset = d.getJSONArray("sunset").optLong(i, 0),
            )
        }
        return Forecast(
            currentC = cur.optDouble("temperature_2m", 0.0).roundToInt(),
            currentCode = cur.optInt("weather_code", 0),
            humidity = cur.optInt("relative_humidity_2m", 0),
            wind = cur.optDouble("wind_speed_10m", 0.0).roundToInt(),
            days = days, hours = hours,
        )
    }

    private fun getJson(url: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("User-Agent", "WatchHub")
        try {
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            return JSONObject(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    // ---------- watch format ----------

    /** WMO weather code (Open-Meteo) to the watch's icon code. */
    fun cmfCondition(wmo: Int): Int = when (wmo) {
        0 -> 1                  // sunny
        1, 2 -> 26              // sun with cloud
        3 -> 3                  // overcast
        45, 48 -> 6             // fog
        56, 57, 66, 67 -> 14    // freezing drizzle / rain: sleet
        in 51..55, in 61..65, in 80..82 -> 4 // drizzle, rain, showers
        in 71..77, 85, 86 -> 11 // snow
        in 95..99 -> 9          // thunderstorm
        else -> 2               // cloudy
    }

    /** Night versions of the icons that show a sun. */
    fun night(cmf: Int): Int = when (cmf) { 1 -> 23; 26 -> 24; 25 -> 22; else -> cmf }

    fun describe(wmo: Int): String = when (wmo) {
        0 -> "Clear"; 1 -> "Mostly clear"; 2 -> "Partly cloudy"; 3 -> "Overcast"
        45, 48 -> "Fog"; in 51..57 -> "Drizzle"; in 61..67 -> "Rain"; in 71..77 -> "Snow"
        in 80..82 -> "Showers"; 85, 86 -> "Snow showers"; in 95..99 -> "Thunderstorm"; else -> "Cloudy"
    }

    private fun Int.t(): Byte = (this + 100).coerceIn(0, 255).toByte()

    /**
     * WEATHER_SET_1 for the Watch Pro 2 (199 bytes): today (9 bytes), 6 days (9 each),
     * 24 hours (2 each), place name (32), then 7 sunrise/sunset pairs, little-endian.
     */
    fun payload(f: Forecast, place: String, now: Long): ByteArray {
        val b = ByteBuffer.allocate(63 + 48 + 32 + 56).order(ByteOrder.BIG_ENDIAN)
        val today = f.days.firstOrNull() ?: Day(f.currentCode, f.currentC, f.currentC, f.humidity, 0, f.wind, 0, 0)
        val isDay = today.sunrise == 0L || (now >= today.sunrise && now < today.sunset)
        val curIcon = cmfCondition(f.currentCode).let { if (isDay) it else night(it) }
        b.put(curIcon.toByte()).put(f.currentC.t()).put(today.maxC.t()).put(today.minC.t())
            .put(f.humidity.coerceIn(0, 100).toByte()).putShort(0).put(today.uv.coerceIn(0, 20).toByte()).put(f.wind.coerceIn(0, 255).toByte())
        for (i in 1..6) {
            val d = f.days.getOrNull(i)
            if (d == null) b.put(byteArrayOf(0, 1, 1, 1, 0, 0, 0, 0, 0))
            else b.put(cmfCondition(d.code).toByte()).put(d.maxC.t()).put(d.maxC.t()).put(d.minC.t())
                .put(d.humidity.coerceIn(0, 100).toByte()).putShort(0).put(d.uv.coerceIn(0, 20).toByte()).put(d.wind.coerceIn(0, 255).toByte())
        }
        val nextHour = ((now + 3599) / 3600) * 3600
        val hours = f.hours.filter { it.time >= nextHour }.take(24)
        for (i in 0 until 24) {
            val h = hours.getOrNull(i)
            if (h == null) { b.put(1).put(0); continue }
            val day = f.days.firstOrNull { h.time >= it.sunrise - 43_200 && h.time < it.sunrise + 43_200 } ?: today
            val light = day.sunrise == 0L || (h.time >= day.sunrise && h.time < day.sunset)
            b.put(h.tempC.t()).put(cmfCondition(h.code).let { if (light) it else night(it) }.toByte())
        }
        b.put(WatchFeatures.utf8Truncated(place, 30).copyOf(32))
        b.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 7) {
            val d = f.days.getOrNull(i)
            b.putInt((d?.sunrise ?: 0L).toInt()).putInt((d?.sunset ?: 0L).toInt())
        }
        return b.array()
    }

    /**
     * Test payload for checking icons: hour i shows icon code i and i degrees, the 6 days show
     * codes 24..29 with that number as their high.
     */
    fun iconTestPayload(now: Long, first: Int = 0): ByteArray {
        val hours = (0 until 24).map { Hour(0, first + it, first + it, 50) }
        val b = ByteBuffer.allocate(63 + 48 + 32 + 56).order(ByteOrder.BIG_ENDIAN)
        b.put(1).put(25.t()).put(30.t()).put(20.t()).put(50).putShort(0).put(3).put(10)
        for (i in 1..6) { val c = first + 23 + i; b.put(c.toByte()).put(c.t()).put(c.t()).put(10.t()).put(50).putShort(0).put(3).put(10) }
        for (h in hours) b.put(h.tempC.t()).put(h.code.toByte())
        b.put(WatchFeatures.utf8Truncated("Icon test", 30).copyOf(32))
        b.order(ByteOrder.LITTLE_ENDIAN)
        val midnight = now - now % 86_400
        for (i in 0 until 7) b.putInt((midnight + i * 86_400L).toInt()).putInt((midnight + i * 86_400L + 86_399).toInt())
        return b.array()
    }
}
