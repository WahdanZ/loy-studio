package io.github.wahdanz.loystudio.display

import android.content.Context
import org.json.JSONObject

/**
 * What the panel is showing, shared by the web UI and native jobs and kept across restarts.
 *
 * Keys (JSON): deviceId, name, width, height, activeSlot (1|2, the live slot: CLAUDE.md #3),
 * tempAlertActive, inModalMode, powerOn, brightness, nowPlaying* (title/kind/preview/source shown in
 * the notification, the widget and the app), lastError (last failed widget action).
 * The web UI pushes its copy when it releases the session; native jobs update it directly.
 */
class DisplayState(context: Context) {
    private val prefs = context.getSharedPreferences("loy_display", Context.MODE_PRIVATE)
    private var data: JSONObject = runCatching { JSONObject(prefs.getString("state", "{}") ?: "{}") }.getOrElse { JSONObject() }

    @Synchronized
    fun snapshot(): JSONObject = JSONObject(data.toString())

    @Synchronized
    fun update(block: (JSONObject) -> Unit) {
        block(data)
        prefs.edit().putString("state", data.toString()).apply()
    }

    /** Merge a snapshot from the web UI (only the keys it knows; unknown keys are ignored). */
    fun mergeFromJs(js: JSONObject) = update { d ->
        for (key in KEYS) if (js.has(key)) d.put(key, js.get(key))
    }

    val name: String? get() = snapshot().optString("name").ifBlank { null }
    val nowPlaying: String? get() = snapshot().optString("nowPlaying").ifBlank { null }
    val powerOn: Boolean get() = snapshot().optBoolean("powerOn", true)
    val brightness: Int get() = snapshot().optInt("brightness", 12)

    companion object {
        val KEYS = listOf(
            "name", "width", "height", "activeSlot", "tempAlertActive", "inModalMode", "powerOn", "brightness",
            "nowPlaying", "nowPlayingKind", "nowPlayingPreview", "nowPlayingSource",
        )
    }
}
