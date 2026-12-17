package com.watchhub.app.data

import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Format {
    private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")

    fun number(v: Long?): String = v?.let { NumberFormat.getIntegerInstance().format(it) } ?: "--"

    fun hm(minutes: Long?): String {
        if (minutes == null) return "--"
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun clock(epochMs: Long?): String =
        epochMs?.let { clockFmt.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) } ?: "--"

    fun ago(epochMs: Long?, now: Long = System.currentTimeMillis()): String {
        if (epochMs == null || epochMs <= 0) return "never"
        val min = (now - epochMs) / 60_000
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 24 * 60 -> "${min / 60} h ago"
            else -> "${min / (24 * 60)} d ago"
        }
    }

    fun oneDecimal(v: Double?): String = v?.let { String.format("%.1f", it) } ?: "--"

    fun whole(v: Double?): String = v?.let { String.format("%.0f", it) } ?: "--"
}
