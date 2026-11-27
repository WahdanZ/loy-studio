package io.github.wahdanz.loystudio.display

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.widget.RemoteViews
import io.github.wahdanz.loystudio.MainActivity
import io.github.wahdanz.loystudio.R

/**
 * Home-screen widget: what the panel shows, 4 one-tap modes, screen on/off and brightness.
 * Every button starts [DisplayService] with an action, so it works with the app closed (the service
 * reconnects to the last panel first). The widget redraws on every state change (DisplayHub.refreshViews).
 */
class LoyWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    data class Mode(val emoji: String, val label: String, val gif: String)

    companion object {
        /** Same GIFs as the app's One-Tap Switcher / Quick Desk modes (app/static/app.js). */
        val MODES = listOf(
            Mode("💻", "Coding", "10_mode_coding.gif"),
            Mode("🔴", "ON AIR", "11_mode_on_air_meeting.gif"),
            Mode("🎯", "Focus", "09_mode_deep_focus.gif"),
            Mode("☕", "Break", "13_mode_coffee_break.gif"),
        )
        private val MODE_IDS = intArrayOf(R.id.widget_mode_0, R.id.widget_mode_1, R.id.widget_mode_2, R.id.widget_mode_3)

        /** Emoji at 1.6x over the label. */
        private fun tileText(mode: Mode): CharSequence =
            android.text.SpannableString("${mode.emoji}\n${mode.label}").apply {
                setSpan(android.text.style.RelativeSizeSpan(1.6f), 0, mode.emoji.length, 0)
            }

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, LoyWidgetProvider::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context))
        }

        private fun serviceIntent(context: Context, requestCode: Int, action: String, extras: (Intent) -> Unit = {}): PendingIntent {
            val intent = Intent(context, DisplayService::class.java).setAction(action).also(extras)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(context, requestCode, intent, flags)
            } else {
                PendingIntent.getService(context, requestCode, intent, flags)
            }
        }

        fun views(context: Context): RemoteViews {
            DisplayHub.init(context)
            val snap = DisplayHub.state.snapshot()
            val connected = DisplayHub.isConnected
            val busy = DisplayHub.busy
            val known = snap.optString("deviceId").isNotBlank()
            val powerOn = snap.optBoolean("powerOn", true)
            val nowPlaying = snap.optString("nowPlaying").ifBlank { null }
            val preview = snap.optString("nowPlayingPreview")

            val v = RemoteViews(context.packageName, R.layout.widget_loy)
            v.setTextViewText(R.id.widget_title, snap.optString("name").ifBlank { "LOY Studio" })
            v.setTextViewText(
                R.id.widget_status,
                when {
                    busy != null -> busy
                    connected && !powerOn -> "Screen off"
                    connected -> nowPlaying?.let { "▶ $it" } ?: "Connected"
                    snap.optString("lastError").isNotBlank() -> snap.optString("lastError")
                    known -> "Not connected · tap a mode to connect"
                    else -> "Open the app to connect your display"
                },
            )
            v.setTextColor(
                R.id.widget_dot,
                when {
                    busy != null -> Color.parseColor("#FFF59E0B")
                    connected -> Color.parseColor("#FF22C55E")
                    else -> Color.parseColor("#FF64748B")
                },
            )
            v.setInt(R.id.widget_power, "setColorFilter", if (connected && powerOn) Color.parseColor("#FFF1F5F9") else Color.parseColor("#FF64748B"))
            v.setTextViewText(R.id.widget_brightness, "☀ ${snap.optInt("brightness", 12)} / 15")

            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            v.setOnClickPendingIntent(R.id.widget_header, open)

            if (known) {
                v.setOnClickPendingIntent(R.id.widget_power, serviceIntent(context, 10, DisplayService.ACTION_TOGGLE_POWER))
                v.setOnClickPendingIntent(R.id.widget_dimmer, serviceIntent(context, 11, DisplayService.ACTION_BRIGHTNESS) { it.putExtra(DisplayService.EXTRA_DELTA, -2) })
                v.setOnClickPendingIntent(R.id.widget_brighter, serviceIntent(context, 12, DisplayService.ACTION_BRIGHTNESS) { it.putExtra(DisplayService.EXTRA_DELTA, 2) })
            } else {
                // Never connected: every button opens the app so the user can scan.
                listOf(R.id.widget_power, R.id.widget_dimmer, R.id.widget_brighter).forEach { v.setOnClickPendingIntent(it, open) }
            }
            MODES.forEachIndexed { i, mode ->
                v.setTextViewText(MODE_IDS[i], tileText(mode))
                val active = connected && preview == "/gifs/${mode.gif}"
                v.setInt(MODE_IDS[i], "setBackgroundResource", if (active) R.drawable.widget_tile_active else R.drawable.widget_tile)
                v.setOnClickPendingIntent(
                    MODE_IDS[i],
                    if (!known) open else serviceIntent(context, 20 + i, DisplayService.ACTION_MODE) {
                        it.putExtra(DisplayService.EXTRA_GIF, mode.gif).putExtra(DisplayService.EXTRA_LABEL, mode.label)
                    },
                )
            }
            return v
        }
    }
}
