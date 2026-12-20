package com.watchhub.app.ble

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.VibratorManager
import com.watchhub.app.R

/** "Find my phone" from the watch: rings on the alarm volume and vibrates until stopped. */
object FindPhone {
    private var player: MediaPlayer? = null
    private const val CHANNEL = "find_phone"
    private const val NOTIFICATION_ID = 43

    fun start(context: Context) {
        if (player != null) return
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0))

        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Find my phone", NotificationManager.IMPORTANCE_HIGH))
        }
        val stop = PendingIntent.getService(
            context, 1,
            Intent(context, WatchLinkService::class.java).setAction(WatchLinkService.ACTION_STOP_FIND_PHONE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            NOTIFICATION_ID,
            android.app.Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Your watch is looking for this phone")
                .setContentText("Tap to stop the sound")
                .setContentIntent(stop)
                .addAction(android.app.Notification.Action.Builder(null, "Stop", stop).build())
                .setOngoing(true)
                .build(),
        )
    }

    fun stop(context: Context) {
        runCatching { player?.stop(); player?.release() }
        player = null
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.cancel()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
