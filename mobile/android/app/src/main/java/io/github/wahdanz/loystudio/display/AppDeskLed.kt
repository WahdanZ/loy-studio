package io.github.wahdanz.loystudio.display

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import io.github.wahdanz.deskpanel.displays.DeskLed
import io.github.wahdanz.deskpanel.displays.LedStatus
import io.github.wahdanz.loystudio.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Connects LOY Desk to the in-process [DisplayHub] and [DisplayService].
 */
class AppDeskLed(private val context: Context) : DeskLed {
    private val _status = MutableStateFlow(parse(DisplayHub.statusJson()))
    override val status: StateFlow<LedStatus> = _status

    private val listener = object : DisplayHub.Listener {
        override fun onNotify(data: ByteArray) {}
        override fun onLinkDropped() = refresh()
        override fun onStateChanged(state: JSONObject) {
            _status.value = parse(state)
        }
    }

    init {
        DisplayHub.listeners.add(listener)
    }

    override fun mode(gif: String, label: String) {
        val intent = Intent(context, DisplayService::class.java)
            .setAction(DisplayService.ACTION_MODE)
            .putExtra(DisplayService.EXTRA_GIF, gif)
            .putExtra(DisplayService.EXTRA_LABEL, label)
        ContextCompat.startForegroundService(context, intent)
    }

    override fun togglePower() {
        val intent = Intent(context, DisplayService::class.java)
            .setAction(DisplayService.ACTION_TOGGLE_POWER)
        ContextCompat.startForegroundService(context, intent)
    }

    override fun setPower(on: Boolean) {
        val intent = Intent(context, DisplayService::class.java)
            .setAction(if (on) DisplayService.ACTION_SCREEN_ON else DisplayService.ACTION_SCREEN_OFF)
        ContextCompat.startForegroundService(context, intent)
    }

    override fun brightness(delta: Int) {
        val intent = Intent(context, DisplayService::class.java)
            .setAction(DisplayService.ACTION_BRIGHTNESS)
            .putExtra(DisplayService.EXTRA_DELTA, delta)
        ContextCompat.startForegroundService(context, intent)
    }

    override fun refresh() {
        _status.value = parse(DisplayHub.statusJson())
    }

    override fun openStudio() {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun parse(j: JSONObject): LedStatus {
        val rawPreview = j.str("nowPlayingPreview")
        val gif = rawPreview?.substringAfterLast('/')?.takeIf { it.endsWith(".gif") }
        val preview = when {
            rawPreview == null -> null
            rawPreview.startsWith("/") || rawPreview.startsWith("data:") -> rawPreview
            gif != null -> "/gifs/$gif"
            else -> rawPreview
        }
        return LedStatus(
            connected = j.optBoolean("connected", false),
            powerOn = j.optBoolean("powerOn", true),
            brightness = if (j.has("brightness") && !j.isNull("brightness")) j.optInt("brightness") else null,
            name = j.str("name"),
            nowPlaying = j.str("nowPlaying"),
            nowPlayingGif = gif,
            preview = preview,
        )
    }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}
