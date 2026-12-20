package com.watchhub.app.ble

import android.content.Context
import kotlinx.coroutines.channels.Channel
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A command waiting to go to the watch. Notifications expire so stale ones aren't shown late. */
class Outgoing(
    val cmd1: Int, val cmd2: Int, val encrypted: Boolean,
    val payload: ByteArray, val expiresAt: Long = Long.MAX_VALUE,
) {
    constructor(cmd: CmfCommand, payload: ByteArray, expiresAt: Long = Long.MAX_VALUE) :
        this(cmd.cmd1, cmd.cmd2, cmd.encrypted, payload, expiresAt)
}

/** Payloads for watch features. Formats as documented by Gadgetbridge's CMF Watch Pro work. */
object WatchFeatures {
    internal val outbox = Channel<Outgoing>(Channel.UNLIMITED)

    /** Queues [cmd]; it goes out as soon as the always-on connection is up. False if that is off. */
    fun send(context: Context, cmd: CmfCommand, payload: ByteArray = byteArrayOf(), ttlMs: Long? = null): Boolean {
        if (!WatchLink.isEnabled(context)) return false
        outbox.trySend(Outgoing(cmd, payload, ttlMs?.let { System.currentTimeMillis() + it } ?: Long.MAX_VALUE))
        return true
    }

    /** Queues a raw (cmd1, cmd2) command, for probing parts of the protocol nobody has documented. */
    fun sendRaw(context: Context, cmd1: Int, cmd2: Int, payload: ByteArray): Boolean {
        if (!WatchLink.isEnabled(context)) return false
        outbox.trySend(Outgoing(cmd1, cmd2, true, payload))
        return true
    }

    // ---------- notifications ----------

    /** Icon codes the watch knows, by Android package. */
    private val ICONS = mapOf(
        "com.whatsapp" to 8, "com.snapchat.android" to 9, "com.whatsapp.w4b" to 10, "com.truecaller" to 11,
        "org.telegram.messenger" to 12, "org.thunderdog.challegram" to 12, "com.facebook.orca" to 13, "com.imo.android.imoim" to 14,
        "com.callapp.contacts" to 15, "com.facebook.katana" to 17, "com.instagram.android" to 18,
        "com.zhiliaoapp.musically" to 19, "com.ss.android.ugc.trill" to 19, "jp.naver.line.android" to 20,
        "com.discord" to 21, "com.google.android.apps.googlevoice" to 22, "com.google.android.gm" to 27,
        "com.microsoft.office.outlook" to 29,
        "com.google.android.apps.messaging" to 0, "com.android.mms" to 0, "com.samsung.android.messaging" to 0,
        "com.google.android.dialer" to 11, "com.android.dialer" to 11,
    )

    fun notificationPayload(pkg: String, sender: String, body: String, whenMs: Long): ByteArray {
        val icon = ICONS[pkg] ?: 255
        val s = utf8Truncated(sender, 20)
        val b = utf8Truncated(body, 128)
        return ByteBuffer.allocate(7 + s.size + b.size).order(ByteOrder.BIG_ENDIAN)
            .put(icon.toByte()).put(0)
            .putInt((whenMs / 1000).toInt())
            .put(s.size.toByte()).put(s).put(b)
            .array()
    }

    /** UTF-8 bytes of [text], cut to at most [max] bytes without splitting a character. */
    fun utf8Truncated(text: String, max: Int): ByteArray {
        val out = StringBuilder()
        var size = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val n = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (size + n > max) break
            out.appendCodePoint(cp)
            size += n
            i += Character.charCount(cp)
        }
        return out.toString().toByteArray(Charsets.UTF_8)
    }
}

/**
 * Watch settings changed in Watch Hub. The watch can't report its current settings, so only the
 * ones the user changed here are sent (on change, and again on every reconnect).
 */
class WatchSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_settings", Context.MODE_PRIVATE)

    fun has(key: String) = prefs.contains(key)
    fun bool(key: String, def: Boolean) = prefs.getBoolean(key, def)
    fun int(key: String, def: Int) = prefs.getInt(key, def)
    fun set(key: String, v: Boolean) = prefs.edit().putBoolean(key, v).apply()
    fun set(key: String, v: Int) = prefs.edit().putInt(key, v).apply()

    var notificationsOn: Boolean
        get() = prefs.getBoolean(NOTIFICATIONS, true)
        set(v) = prefs.edit().putBoolean(NOTIFICATIONS, v).apply()

    /** Commands for every setting the user changed, to (re)apply to the watch. */
    fun commands(): List<Pair<CmfCommand, ByteArray>> {
        val out = mutableListOf<Pair<CmfCommand, ByteArray>>()
        fun on(k: String) = if (prefs.getBoolean(k, false)) 1.toByte() else 0.toByte()
        if (has(HR_ALL_DAY)) out += CmfCommand.HEART_MONITORING_ENABLED_SET to byteArrayOf(0x01, on(HR_ALL_DAY))
        if (has(SPO2_ALL_DAY)) out += CmfCommand.HEART_MONITORING_ENABLED_SET to byteArrayOf(0x02, on(SPO2_ALL_DAY))
        if (has(STRESS_ALL_DAY)) out += CmfCommand.HEART_MONITORING_ENABLED_SET to byteArrayOf(0x04, on(STRESS_ALL_DAY))
        if (has(WRIST_RAISE)) out += CmfCommand.WAKE_ON_WRIST_RAISE to byteArrayOf(on(WRIST_RAISE))
        if (has(CALL_ALERTS)) out += CmfCommand.CALL_REMINDER_REQUEST to byteArrayOf(0x01, on(CALL_ALERTS))
        if (has(MOVE_REMINDER)) out += CmfCommand.STANDING_REMINDER_SET to reminder(on(MOVE_REMINDER) == 1.toByte(), int(MOVE_MINUTES, 60))
        if (has(DRINK_REMINDER)) out += CmfCommand.WATER_REMINDER_SET to reminder(on(DRINK_REMINDER) == 1.toByte(), int(DRINK_MINUTES, 60))
        if (has(GOAL_STEPS)) {
            out += CmfCommand.GOALS_SET to ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
                .put(0).put(0).putShort(int(GOAL_STEPS, 8000).toShort())
                .put(0).put(0).putShort(int(GOAL_DISTANCE_M, 5000).toShort())
                .putShort(int(GOAL_KCAL, 400).toShort())
                .array()
        }
        if (has(METRIC)) {
            val v: Byte = if (bool(METRIC, true)) 0 else 1
            out += CmfCommand.UNIT_LENGTH to byteArrayOf(0x01, v)
            out += CmfCommand.UNIT_TEMPERATURE to byteArrayOf(0x01, v)
        }
        if (has(HR_HIGH)) {
            val low = int(HR_LOW, 0)
            val high = int(HR_HIGH, 0)
            val spo2 = int(SPO2_LOW, 0)
            out += CmfCommand.HEART_MONITORING_ALERTS to if (low == 0 && high == 0 && spo2 == 0) byteArrayOf(0x00)
            else byteArrayOf(0x01, low.toByte(), (if (high == 0) 255 else high).toByte(), (if (high == 0) 255 else high).toByte(), spo2.toByte(), 0, 0, 0, 0)
        }
        return out
    }

    private fun reminder(enabled: Boolean, minutes: Int): ByteArray =
        ByteBuffer.allocate(11).order(ByteOrder.BIG_ENDIAN)
            .put((if (enabled) 1 else 0).toByte())
            .putShort(minutes.coerceIn(0, 180).toShort())
            .putInt(0).putInt(0) // no quiet hours
            .array()

    companion object {
        const val NOTIFICATIONS = "notifications"
        const val HR_ALL_DAY = "hr_all_day"
        const val SPO2_ALL_DAY = "spo2_all_day"
        const val STRESS_ALL_DAY = "stress_all_day"
        const val WRIST_RAISE = "wrist_raise"
        const val CALL_ALERTS = "call_alerts"
        const val MOVE_REMINDER = "move_reminder"
        const val MOVE_MINUTES = "move_minutes"
        const val DRINK_REMINDER = "drink_reminder"
        const val DRINK_MINUTES = "drink_minutes"
        const val GOAL_STEPS = "goal_steps"
        const val GOAL_DISTANCE_M = "goal_distance_m"
        const val GOAL_KCAL = "goal_kcal"
        const val METRIC = "metric"
        const val HR_LOW = "hr_low"
        const val HR_HIGH = "hr_high"
        const val SPO2_LOW = "spo2_low"
    }
}
