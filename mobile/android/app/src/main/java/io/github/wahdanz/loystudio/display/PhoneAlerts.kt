package io.github.wahdanz.loystudio.display

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.wahdanz.loystudio.MainActivity
import io.github.wahdanz.loystudio.R
import java.util.Calendar

/**
 * Alerts from the app to the phone: "display disconnected" and drink-water reminders.
 * The drink-water reminder also flashes the Mac's hydration screen on the panel when it is connected.
 */
object PhoneAlerts {
    private const val TAG = "LoyAlerts"
    private const val CHANNEL_ALERTS = "display_alerts"
    private const val CHANNEL_REMINDERS = "reminders"
    private const val ID_DISCONNECTED = 2001
    private const val ID_HYDRATION = 2002
    const val ACTION_HYDRATION = "io.github.wahdanz.loystudio.HYDRATION"

    private fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ALERTS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "Display alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When your LOY display disconnects"
                },
            )
        }
        if (nm.getNotificationChannel(CHANNEL_REMINDERS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Drink-water reminders"
                },
            )
        }
    }

    private fun post(context: Context, id: Int, n: android.app.Notification) {
        runCatching { NotificationManagerCompat.from(context).notify(id, n) } // no permission: silently skipped
    }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The link dropped without the user asking (panel unplugged, out of range). */
    fun displayDisconnected(context: Context, name: String?) {
        channels(context)
        val reconnect = PendingIntent.getForegroundService(
            context, 40, Intent(context, DisplayService::class.java).setAction(DisplayService.ACTION_RECONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(
            context, ID_DISCONNECTED,
            NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_display)
                .setContentTitle("${name ?: "Display"} disconnected")
                .setContentText("The Bluetooth link was lost. Is the display on and nearby?")
                .setContentIntent(openApp(context))
                .addAction(0, "Reconnect", reconnect)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clearDisconnected(context: Context) = NotificationManagerCompat.from(context).cancel(ID_DISCONNECTED)

    // --- drink-water reminders -----------------------------------------------------------------

    private fun hydrationIntent(context: Context) = PendingIntent.getBroadcast(
        context, 41, Intent(context, HydrationReceiver::class.java).setAction(ACTION_HYDRATION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** (Re)schedule the repeating reminder from the settings (inexact: no exact-alarm permission). */
    fun scheduleHydration(context: Context) {
        val h = AlertSettings(context).get().getJSONObject("hydration")
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = hydrationIntent(context)
        am.cancel(pi)
        if (!h.optBoolean("enabled")) return
        val every = h.optInt("everyMin", 60).coerceIn(15, 240) * 60_000L
        val first = Calendar.getInstance().apply {
            add(Calendar.MINUTE, h.optInt("everyMin", 60).coerceIn(15, 240))
            set(Calendar.SECOND, 0)
        }.timeInMillis
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, first, every, pi)
        Log.i(TAG, "drink-water reminder every ${every / 60_000} min")
    }

    fun hydrationReminder(context: Context, force: Boolean = false) {
        val h = AlertSettings(context).get().getJSONObject("hydration")
        if (!force && (!h.optBoolean("enabled") || !AlertSettings.inWindow(h.optString("from"), h.optString("to")))) return
        channels(context)
        post(
            context, ID_HYDRATION,
            NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_stat_display)
                .setContentTitle("💧 Time to drink water")
                .setContentText("A glass now keeps you sharp.")
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .setTimeoutAfter(15 * 60_000L)
                .build(),
        )
        if (h.optBoolean("flashPanel", true)) {
            DisplayHub.init(context)
            DisplayHub.queueAlert(DisplayHub.PendingAlert.Hydration)
        }
    }

    class HydrationReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_HYDRATION -> hydrationReminder(context)
                Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> scheduleHydration(context)
            }
        }
    }
}
