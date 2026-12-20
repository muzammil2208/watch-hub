package com.watchhub.app.ble

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Which apps may send notifications to the watch. Every app is allowed until switched off. */
class NotificationApps(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("watch_notification_apps", Context.MODE_PRIVATE)

    fun isAllowed(pkg: String) = pkg !in blocked()
    fun blocked(): Set<String> = prefs.getStringSet("blocked", emptySet()) ?: emptySet()
    fun setAllowed(pkg: String, allowed: Boolean) {
        val b = blocked().toMutableSet()
        if (allowed) b -= pkg else b += pkg
        prefs.edit().putStringSet("blocked", b).apply()
    }

    /** Apps that posted a notification lately are listed first. */
    fun noteSeen(pkg: String) {
        prefs.edit().putLong("seen_$pkg", System.currentTimeMillis()).apply()
    }
    private fun seen(pkg: String) = prefs.getLong("seen_$pkg", 0)

    class App(val pkg: String, val label: String, val icon: Drawable?, val lastSeen: Long)

    /** Apps with a launcher icon, plus any that sent a notification. */
    fun apps(): List<App> {
        val pm = ctx.packageManager
        val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }
        val seenPkgs = prefs.all.keys.filter { it.startsWith("seen_") }.map { it.removePrefix("seen_") }
        return (launchable + seenPkgs).distinct().filter { it != ctx.packageName }.mapNotNull { pkg ->
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                App(pkg, pm.getApplicationLabel(info).toString(), pm.getApplicationIcon(info), seen(pkg))
            }.getOrNull()
        }.sortedWith(compareByDescending<App> { it.lastSeen > 0 }.thenBy { it.label.lowercase() })
    }
}

/** One favourite contact for the watch's contacts screen. */
data class WatchContact(val name: String, val number: String)

/** Favourite contacts on the watch (up to 20). Saving replaces the watch's list. */
class WatchContacts(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_contacts", Context.MODE_PRIVATE)

    fun managed() = prefs.contains("list")

    fun load(): List<WatchContact> = runCatching {
        val a = JSONArray(prefs.getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> WatchContact(o.getString("n"), o.getString("p")) } }
    }.getOrDefault(emptyList())

    fun save(list: List<WatchContact>) {
        val a = JSONArray()
        list.take(MAX).forEach { a.put(JSONObject().put("n", it.name).put("p", it.number)) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    /** CONTACTS_SET: 57 bytes per contact, name (32 bytes) then number (25 bytes), zero-padded. */
    fun payload(list: List<WatchContact> = load()): ByteArray {
        val b = ByteBuffer.allocate(list.take(MAX).size * 57)
        for (c in list.take(MAX)) {
            b.put(WatchFeatures.utf8Truncated(c.name, 32).copyOf(32))
            b.put(WatchFeatures.utf8Truncated(c.number.filter { it.isDigit() || it == '+' }, 25).copyOf(25))
        }
        return b.array()
    }

    companion object { const val MAX = 20 }
}

/** Workout types the watch knows, by code (from Gadgetbridge's CMF work). */
object WorkoutTypes {
    val NAMES: Map<Int, String> = linkedMapOf(
        0x02 to "Outdoor run", 0x03 to "Indoor run", 0x01 to "Outdoor walk", 0x19 to "Indoor walk",
        0x05 to "Outdoor cycling", 0x72 to "Indoor cycling", 0x04 to "Mountain hike", 0x1A to "Hiking",
        0x18 to "Cross trainer", 0x10 to "Free training", 0x13 to "Strength training", 0x0F to "Yoga",
        0x21 to "Boxing", 0x0E to "Rowing machine", 0x0D to "Dynamic cycle", 0x73 to "Stair stepper",
        0x26 to "Treadmill", 0x35 to "Kickboxing", 0x5C to "HIIT", 0x4E to "Fitness exercises",
        0x06 to "Jump rope", 0x2C to "Pilates", 0x74 to "CrossFit", 0x2E to "Functional training",
        0x2F to "Physical training", 0x25 to "Taekwondo", 0x1B to "Cross-country run", 0x29 to "Karate",
        0x54 to "Fencing", 0x4B to "Core training", 0x92 to "Cooldown", 0x11 to "Sit-ups",
        0x94 to "Aerobics", 0x31 to "Flexibility", 0x23 to "Gymnastics", 0x27 to "Track and field",
        0x67 to "Push-ups", 0x66 to "Pull-ups", 0x68 to "Plank", 0x99 to "Battle rope", 0x9F to "Dumbbell",
        0x76 to "Belly dance", 0x77 to "Jazz dance", 0x33 to "Latin dance", 0x36 to "Ballet",
        0x34 to "Street dance", 0x9B to "Zumba", 0x78 to "Dance",
        0x58 to "Roller skating", 0x38 to "Martial arts", 0x1F to "Tai chi", 0x59 to "Hula hoop",
        0x30 to "Archery", 0x1D to "Horse riding", 0x15 to "Stairs", 0x42 to "Fishing", 0x97 to "Mind and body",
        0x09 to "Badminton", 0x0A to "Table tennis", 0x0C to "Tennis", 0x7C to "Billiards", 0x3B to "Bowling",
        0x49 to "Volleyball", 0x39 to "Handball", 0x3A to "Baseball", 0x55 to "Softball", 0x0B to "Cricket",
        0x44 to "Rugby", 0x1E to "Hockey", 0x3C to "Squash", 0x07 to "Football", 0x08 to "Basketball",
        0x45 to "Golf", 0x5B to "Pickleball", 0x9C to "Kabaddi",
        0x82 to "Sailing", 0x64 to "Surfing", 0x4C to "Skating", 0x22 to "Skiing", 0x3E to "Snowboarding",
        0x60 to "Skateboarding", 0x69 to "Rock climbing", 0x62 to "Parkour",
    )

    fun name(code: Int) = NAMES[code] ?: "Workout"

    /** Health Connect exercise type for a watch code. */
    fun exerciseType(code: Int): Int {
        val e = androidx.health.connect.client.records.ExerciseSessionRecord
        return when (code) {
            0x02, 0x1B -> e.EXERCISE_TYPE_RUNNING
            0x03, 0x26 -> e.EXERCISE_TYPE_RUNNING_TREADMILL
            0x01, 0x19 -> e.EXERCISE_TYPE_WALKING
            0x05 -> e.EXERCISE_TYPE_BIKING
            0x72, 0x0D -> e.EXERCISE_TYPE_BIKING_STATIONARY
            0x04, 0x1A -> e.EXERCISE_TYPE_HIKING
            0x18 -> e.EXERCISE_TYPE_ELLIPTICAL
            0x13, 0x9F -> e.EXERCISE_TYPE_STRENGTH_TRAINING
            0x0F -> e.EXERCISE_TYPE_YOGA
            0x21, 0x35 -> e.EXERCISE_TYPE_BOXING
            0x0E -> e.EXERCISE_TYPE_ROWING_MACHINE
            0x73, 0x15 -> e.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE
            0x5C -> e.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
            0x2C -> e.EXERCISE_TYPE_PILATES
            0x09 -> e.EXERCISE_TYPE_BADMINTON
            0x0A -> e.EXERCISE_TYPE_TABLE_TENNIS
            0x0C -> e.EXERCISE_TYPE_TENNIS
            0x49 -> e.EXERCISE_TYPE_VOLLEYBALL
            0x0B -> e.EXERCISE_TYPE_CRICKET
            0x07 -> e.EXERCISE_TYPE_SOCCER
            0x08 -> e.EXERCISE_TYPE_BASKETBALL
            0x45 -> e.EXERCISE_TYPE_GOLF
            0x3C -> e.EXERCISE_TYPE_SQUASH
            0x22 -> e.EXERCISE_TYPE_SKIING
            0x3E -> e.EXERCISE_TYPE_SNOWBOARDING
            0x69 -> e.EXERCISE_TYPE_ROCK_CLIMBING
            0x76, 0x77, 0x33, 0x36, 0x34, 0x9B, 0x78 -> e.EXERCISE_TYPE_DANCING
            0x38, 0x25, 0x29 -> e.EXERCISE_TYPE_MARTIAL_ARTS
            0x31 -> e.EXERCISE_TYPE_STRETCHING
            0x23 -> e.EXERCISE_TYPE_GYMNASTICS
            0x64 -> e.EXERCISE_TYPE_SURFING
            0x4C, 0x58 -> e.EXERCISE_TYPE_SKATING
            0x82 -> e.EXERCISE_TYPE_SAILING
            else -> e.EXERCISE_TYPE_OTHER_WORKOUT
        }
    }
}

/**
 * The workout list on the watch (SPORTS_SET: count byte, then one code per workout, at most 36).
 * The watch reports its list in reply to a read, so this starts from what the watch has.
 */
class WatchSports(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_sports", Context.MODE_PRIVATE)

    fun load(): List<Int>? = prefs.getString("list", null)?.split(',')?.filter { it.isNotBlank() }?.map { it.toInt() }
    fun save(list: List<Int>) = prefs.edit().putString("list", list.take(MAX).joinToString(",")).apply()
    fun managed() = prefs.getBoolean("managed", false)
    fun setManaged() = prefs.edit().putBoolean("managed", true).apply()

    /** Stores the list the watch reported, unless the user has edited it here. */
    fun fromWatch(payload: ByteArray) {
        if (payload.isEmpty() || managed()) return
        val n = payload[0].toInt() and 0xff
        if (payload.size < 1 + n) return
        save((1..n).map { payload[it].toInt() and 0xff })
    }

    fun payload(list: List<Int> = load().orEmpty()): ByteArray {
        val l = list.take(MAX)
        return byteArrayOf(l.size.toByte()) + ByteArray(l.size) { l[it].toByte() }
    }

    companion object {
        const val MAX = 36
        /** Reading the list: SPORTS_SET's "get" variant. */
        const val GET_CMD1 = 0x00dc
        const val GET_CMD2 = 0x0002
    }
}
