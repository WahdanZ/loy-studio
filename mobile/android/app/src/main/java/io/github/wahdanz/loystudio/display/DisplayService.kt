package io.github.wahdanz.loystudio.display

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.wahdanz.loystudio.MainActivity
import io.github.wahdanz.loystudio.R

/**
 * Foreground service that keeps the panel connected while the app is in the background or closed
 * (the link itself lives in [DisplayHub]). Its notification shows the panel and what it plays, with
 * Screen on/off and Disconnect buttons. Home-screen widget buttons (LoyWidgetProvider) start it too,
 * so they work with the app closed: it reconnects to the last panel first if needed.
 */
class DisplayService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DisplayHub.init(this)
        createChannel(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(this), type)
        } catch (e: Exception) {
            Log.e(TAG, "could not enter the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_SCREEN_ON -> job { DisplayHub.action("Screen on…") { DisplayHub.setPower(true) } }
            ACTION_SCREEN_OFF -> job { DisplayHub.action("Screen off…") { DisplayHub.setPower(false) } }
            ACTION_TOGGLE_POWER -> job {
                val on = !DisplayHub.state.powerOn
                DisplayHub.action(if (on) "Screen on…" else "Screen off…") { DisplayHub.setPower(on) }
            }
            ACTION_BRIGHTNESS -> job {
                val delta = intent.getIntExtra(EXTRA_DELTA, 0)
                DisplayHub.action("Brightness…") { DisplayHub.setBrightness(DisplayHub.state.brightness + delta) }
            }
            ACTION_MODE -> job {
                val gif = intent.getStringExtra(EXTRA_GIF) ?: return@job
                val label = intent.getStringExtra(EXTRA_LABEL) ?: "mode"
                DisplayHub.action("Sending $label…") { DisplayHub.presentBundledGif(gif) }
            }
            ACTION_DISCONNECT -> job { DisplayHub.disconnect(fromNative = true) }
            ACTION_RECONNECT -> job { DisplayHub.action("Reconnecting…") {} }
        }
        if (!DisplayHub.isConnected && intent?.action == null) stopSelf()
        // Not sticky: after a process kill the BLE link is gone; the user reconnects from the app.
        return START_NOT_STICKY
    }

    private fun job(block: () -> Unit) {
        DisplayHub.jobs.execute {
            try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "widget/notification action failed: ${e.message}")
            } finally {
                if (!DisplayHub.isConnected) stop(this)
            }
        }
    }

    companion object {
        private const val TAG = "LoyService"
        private const val CHANNEL_ID = "display_link"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_SCREEN_ON = "io.github.wahdanz.loystudio.SCREEN_ON"
        const val ACTION_SCREEN_OFF = "io.github.wahdanz.loystudio.SCREEN_OFF"
        const val ACTION_DISCONNECT = "io.github.wahdanz.loystudio.DISCONNECT"
        const val ACTION_RECONNECT = "io.github.wahdanz.loystudio.RECONNECT"
        const val ACTION_TOGGLE_POWER = "io.github.wahdanz.loystudio.TOGGLE_POWER"
        const val ACTION_BRIGHTNESS = "io.github.wahdanz.loystudio.BRIGHTNESS"
        const val ACTION_MODE = "io.github.wahdanz.loystudio.MODE"
        const val EXTRA_DELTA = "delta"
        const val EXTRA_GIF = "gif"
        const val EXTRA_LABEL = "label"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, DisplayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DisplayService::class.java))
        }

        /** Redraw the notification (connected panel, now playing, screen state). */
        fun refresh(context: Context) {
            if (!DisplayHub.isConnected) return
            createChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.notify(NOTIFICATION_ID, buildNotification(context)) }
        }

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Display connection", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows while LOY Studio is connected to your display"
                    setShowBadge(false)
                },
            )
        }

        private fun action(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getService(
                context, requestCode,
                Intent(context, DisplayService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun buildNotification(context: Context): Notification {
            val state = DisplayHub.state
            val name = state.name ?: "LOY display"
            val connected = DisplayHub.isConnected
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val text = when {
                DisplayHub.busy != null -> DisplayHub.busy!!
                !connected -> "Connecting…"
                !state.powerOn -> "Screen off"
                else -> state.nowPlaying?.let { "Now: $it" } ?: "Connected"
            }
            val b = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_display)
                .setContentTitle(name)
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            if (connected) {
                if (state.powerOn) b.addAction(0, "Screen off", action(context, ACTION_SCREEN_OFF, 1))
                else b.addAction(0, "Screen on", action(context, ACTION_SCREEN_ON, 2))
                b.addAction(0, "Disconnect", action(context, ACTION_DISCONNECT, 3))
            }
            return b.build()
        }
    }
}
