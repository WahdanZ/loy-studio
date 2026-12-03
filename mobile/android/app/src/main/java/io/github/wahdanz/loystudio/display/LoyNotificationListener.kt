package io.github.wahdanz.loystudio.display

import android.app.Notification
import android.content.pm.ApplicationInfo
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.wahdanz.deskpanel.hub.NotificationBridge

/**
 * Shows the phone's notifications on the panel (Android only: iOS does not let apps read other
 * apps' notifications). Needs the user to allow Notification access for LOY Studio in Settings.
 *
 * Only the app name and, if allowed, the sender go to the panel (the message text never does).
 * Nothing leaves the phone. The panel must already be connected: a notification never starts a
 * Bluetooth connection on its own.
 */
class LoyNotificationListener : NotificationListenerService() {
    /** key -> last text we showed, so a re-posted notification does not flash twice. */
    private val lastShown = LinkedHashMap<String, Pair<String, Long>>()

    override fun onListenerConnected() {
        NotificationBridge.listenerConnected = true
        NotificationBridge.attachCancelHandler { key ->
            cancelNotification(key)
            true
        }
    }

    override fun onListenerDisconnected() {
        NotificationBridge.listenerConnected = false
        NotificationBridge.attachCancelHandler(null)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val label = appLabel(sbn)
        NotificationBridge.emitFromAndroidListener(
            action = "removed",
            packageName = sbn.packageName,
            appName = label,
            sourceKey = sbn.key,
            groupKey = sbn.groupKey,
            postedAtMs = sbn.postTime,
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val category = n.category
        val isCall = category == Notification.CATEGORY_CALL || category == Notification.CATEGORY_MISSED_CALL
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0 && !isCall) return // music, timers, uploads, our own link
        if (category in SKIP_CATEGORIES) return

        val label = appLabel(sbn)
        DisplayHub.init(this)
        DisplayHub.alertSettings.recordSeen(sbn.packageName, label)

        val extras = n.extras
        val sender = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

        // Same notification re-posted with the same content within 20 s: already shown.
        val now = System.currentTimeMillis()
        val fingerprint = "$sender|$text"
        val prev = lastShown[sbn.key]
        if (prev != null && prev.first == fingerprint && now - prev.second < 20_000) return
        lastShown[sbn.key] = fingerprint to now
        if (lastShown.size > 100) lastShown.remove(lastShown.keys.first())

        val style = when (category) {
            Notification.CATEGORY_CALL, Notification.CATEGORY_MISSED_CALL -> "meeting"
            Notification.CATEGORY_ALARM, Notification.CATEGORY_REMINDER, Notification.CATEGORY_EVENT -> "warning"
            else -> "info"
        }
        DisplayHub.onPhoneNotification(sbn.packageName, label, sender, style)
        NotificationBridge.emitFromAndroidListener(
            action = "posted",
            packageName = sbn.packageName,
            appName = label,
            sourceKey = sbn.key,
            groupKey = sbn.groupKey,
            category = category ?: "notification",
            priority = if (isCall) "high" else "normal",
            title = sender,
            preview = text,
            postedAtMs = sbn.postTime,
        )
    }

    private fun appLabel(sbn: StatusBarNotification): String {
        val info: ApplicationInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sbn.notification.extras.getParcelable("android.appInfo", ApplicationInfo::class.java)
        } else {
            @Suppress("DEPRECATION")
            sbn.notification.extras.getParcelable("android.appInfo")
        }
        return runCatching { (info ?: packageManager.getApplicationInfo(sbn.packageName, 0)).loadLabel(packageManager).toString() }
            .getOrDefault(sbn.packageName.substringAfterLast('.'))
    }

    companion object {
        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_SERVICE, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS, Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_WORKOUT, Notification.CATEGORY_LOCATION_SHARING, Notification.CATEGORY_STOPWATCH,
        )
    }
}
