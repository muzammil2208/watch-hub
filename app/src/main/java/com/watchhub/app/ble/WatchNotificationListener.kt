package com.watchhub.app.ble

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Forwards phone notifications to the watch, like Nothing X did. Needs "Notification access"
 * for Watch Hub in Android settings, and the always-on watch connection.
 */
class WatchNotificationListener : NotificationListenerService() {
    private val recent = LinkedHashMap<String, Long>()

    override fun onListenerConnected() {
        WatchMusic.start(this, ComponentName(this, WatchNotificationListener::class.java))
    }

    override fun onListenerDisconnected() {
        WatchMusic.stop(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!WatchSettings(this).notificationsOn) return
        val n = sbn.notification
        if (sbn.packageName == packageName) return
        val apps = NotificationApps(this)
        apps.noteSeen(sbn.packageName)
        if (!apps.isAllowed(sbn.packageName)) return
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category in SKIPPED_CATEGORIES) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val sender = title.ifBlank { appLabel(sbn.packageName) }

        // Apps often repost the same notification; send each one once per minute at most.
        val key = "${sbn.packageName}|$sender|$text"
        val now = System.currentTimeMillis()
        recent.entries.removeAll { now - it.value > 60_000 }
        if (recent.containsKey(key)) return
        recent[key] = now

        WatchFeatures.send(
            this, CmfCommand.APP_NOTIFICATION,
            WatchFeatures.notificationPayload(sbn.packageName, sender, text, sbn.postTime),
            ttlMs = 5 * 60_000, // don't show stale notifications after a reconnect
        )
    }

    private fun appLabel(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE, Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS,
        )

        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, WatchNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
