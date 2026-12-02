package io.github.wahdanz.intelligence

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service (`foregroundServiceType="microphone"`) that provides a visible privacy
 * indicator and keeps on-device transcription alive while the screen is off or backgrounded.
 */
class LiveCaptionsForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            onStopRequested?.invoke()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val modelLabel = intent?.getStringExtra(EXTRA_MODEL_LABEL).orEmpty().ifBlank { "Local AI" }
        ensureChannel()
        val notification = buildNotification(modelLabel)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "LOY Intelligence Live Captions",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shown while LOY Intelligence is transcribing microphone audio on-device."
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(modelLabel: String): Notification {
        val stopIntent = Intent(this, LiveCaptionsForegroundService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("LOY Live Captions · On-Device")
            .setContentText("Listening locally with $modelLabel (no cloud)")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "loy_intelligence_captions"
        private const val NOTIF_ID = 4207
        private const val ACTION_STOP = "io.github.wahdanz.intelligence.STOP_CAPTIONS"
        private const val EXTRA_MODEL_LABEL = "model_label"

        /** Optional hook invoked when the user taps Stop in the ongoing notification. */
        @Volatile
        var onStopRequested: (() -> Unit)? = null

        fun start(context: Context, modelLabel: String) {
            val intent = Intent(context, LiveCaptionsForegroundService::class.java)
                .putExtra(EXTRA_MODEL_LABEL, modelLabel)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, LiveCaptionsForegroundService::class.java)) }
        }
    }
}
