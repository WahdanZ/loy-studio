package io.github.wahdanz.deskpanel.displays

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The LOY 64×64 LED panel. LOY Studio on this phone owns the Bluetooth link; Desk Panel talks to
 * it with the small broadcast API in docs/loy-studio-api.md. Until LOY Studio ships that API,
 * this shows "LOY Studio not connected" and offers to open LOY Studio.
 */
class LoyLedDisplay(private val context: Context, private val scope: CoroutineScope) : Display {
    override val id = "loy-led"
    override val name = "LOY LED panel"
    override val kind = DisplayKind.LED
    override val supportsPower = true
    override val supportsBrightness = true

    private val _status = MutableStateFlow(DisplayStatus(summary = "Checking LOY Studio…"))
    override val status: StateFlow<DisplayStatus> = _status

    /** Last GIF the panel reported, to put back after an automatic ON AIR. */
    @Volatile private var nowPlayingGif: String? = null
    @Volatile private var lastReplyAt = 0L
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == ACTION_STATUS) onStatus(i)
        }
    }

    override fun start() {
        if (!registered) {
            // Only apps holding LOY Studio's signature permission can send us a status.
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(ACTION_STATUS), PERMISSION, null, ContextCompat.RECEIVER_EXPORTED,
            )
            registered = true
        }
        refresh()
    }

    override fun stop() {
        if (registered) context.unregisterReceiver(receiver)
        registered = false
    }

    fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    override fun refresh() {
        if (!isInstalled()) {
            _status.value = DisplayStatus(summary = "LOY Studio is not installed")
            return
        }
        val askedAt = System.currentTimeMillis()
        send(ACTION_GET_STATUS)
        scope.launch {
            delay(REPLY_TIMEOUT_MS)
            if (lastReplyAt < askedAt) {
                _status.value = DisplayStatus(summary = "LOY Studio not connected", needsLoyStudio = true)
            }
        }
    }

    override suspend fun show(mode: DeskMode?) {
        if (mode == null) return // the panel has no "clear"; it keeps what it plays
        send(ACTION_MODE) { putExtra(EXTRA_GIF, mode.gif).putExtra(EXTRA_LABEL, mode.label) }
    }

    override suspend fun togglePower() = send(ACTION_TOGGLE_POWER)

    override suspend fun changeBrightness(delta: Int) = send(ACTION_BRIGHTNESS) { putExtra(EXTRA_DELTA, delta) }

    override fun snapshot(): Any? = nowPlayingGif

    override suspend fun restore(snapshot: Any?) {
        val gif = snapshot as? String
        if (gif.isNullOrBlank()) {
            send(ACTION_RESTORE) // optional in LOY Studio: put back what played before the last MODE
        } else {
            val label = DeskMode.fromGif(gif)?.label ?: "mode"
            send(ACTION_MODE) { putExtra(EXTRA_GIF, gif).putExtra(EXTRA_LABEL, label) }
        }
    }

    fun openLoyStudio() {
        context.packageManager.getLaunchIntentForPackage(PKG)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let(context::startActivity)
    }

    private fun send(action: String, extras: Intent.() -> Unit = {}) {
        val i = Intent(action).setPackage(PKG).putExtra(EXTRA_API, API_VERSION).apply(extras)
        context.sendBroadcast(i)
    }

    private fun onStatus(i: Intent) {
        lastReplyAt = System.currentTimeMillis()
        val connected = i.getBooleanExtra("connected", false)
        val powerOn = i.getBooleanExtra("powerOn", true)
        val playing = i.getStringExtra("nowPlaying")
        val preview = i.getStringExtra("nowPlayingPreview")
        nowPlayingGif = preview?.substringAfterLast('/')?.takeIf { it.endsWith(".gif") }
        val deviceName = i.getStringExtra("name")?.takeIf { it.isNotBlank() }
        _status.value = if (!connected) {
            DisplayStatus(summary = "Panel not connected. Open LOY Studio to connect.", needsLoyStudio = true)
        } else {
            DisplayStatus(
                online = true,
                summary = when {
                    !powerOn -> "Screen off"
                    !playing.isNullOrBlank() -> "▶ $playing"
                    else -> "▶ —"
                } + (deviceName?.let { " · $it" } ?: ""),
                mode = DeskMode.fromGif(preview),
                powerOn = powerOn,
                brightness = if (i.hasExtra("brightness")) i.getIntExtra("brightness", 12) else null,
            )
        }
    }

    companion object {
        const val PKG = "io.github.wahdanz.loystudio"
        const val PERMISSION = "io.github.wahdanz.loystudio.permission.DISPLAY_CONTROL"
        const val API_VERSION = 1

        // Same action strings as LOY Studio's DisplayService, so its receiver can forward them as-is.
        const val ACTION_MODE = "io.github.wahdanz.loystudio.MODE"
        const val ACTION_TOGGLE_POWER = "io.github.wahdanz.loystudio.TOGGLE_POWER"
        const val ACTION_BRIGHTNESS = "io.github.wahdanz.loystudio.BRIGHTNESS"
        // New in the Desk Panel API.
        const val ACTION_GET_STATUS = "io.github.wahdanz.loystudio.GET_STATUS"
        const val ACTION_RESTORE = "io.github.wahdanz.loystudio.RESTORE"
        const val ACTION_STATUS = "io.github.wahdanz.loystudio.STATUS"

        const val EXTRA_GIF = "gif"
        const val EXTRA_LABEL = "label"
        const val EXTRA_DELTA = "delta"
        const val EXTRA_API = "api"

        private const val REPLY_TIMEOUT_MS = 3_000L
    }
}
