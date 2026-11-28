package io.github.wahdanz.deskpanel.displays

import android.content.Context
import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.data.RemoteDisplayConfig
import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * All displays on the desk. A mode goes to every display at once; during a meeting the hub can
 * switch them all to ON AIR and put each one back afterwards.
 */
class DisplayHub(context: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    val phone = ThisPhoneDisplay(prefs)
    val led = LoyLedDisplay(context.applicationContext, scope)

    private val _displays = MutableStateFlow<List<Display>>(listOf(phone, led) + prefs.remoteDisplays.map { RemoteDisplay(it, scope) })
    val displays: StateFlow<List<Display>> = _displays

    /** The mode picked on this phone (highlighted button). */
    private val _mode = MutableStateFlow(phone.status.value.mode)
    val mode: StateFlow<DeskMode?> = _mode

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private var autoSnapshot: Map<String, Any?>? = null
    private var modeBeforeAuto: DeskMode? = null
    val autoOnAirActive: Boolean get() = autoSnapshot != null

    /** Told about every mode this phone picks (by a tap, a meeting or the pomodoro), so the Mac hub can follow. */
    var onModeChosen: ((mode: DeskMode?, auto: Boolean) -> Unit)? = null

    fun start() = _displays.value.forEach { it.start() }
    fun stop() = _displays.value.forEach { it.stop() }
    fun refresh() = _displays.value.forEach { it.refresh() }

    /** The user picked a mode (or null = clear). Cancels an automatic ON AIR. */
    fun setMode(mode: DeskMode?) {
        autoSnapshot = null
        sendToAll(mode)
        onModeChosen?.invoke(mode, false)
        val online = _displays.value.count { it.status.value.online }
        _messages.tryEmit(mode?.let { "${it.label} on $online display${if (online == 1) "" else "s"}" } ?: "Mode cleared")
    }

    private fun sendToAll(mode: DeskMode?) {
        _mode.value = mode
        for (d in _displays.value) {
            scope.launch {
                try {
                    d.show(mode)
                } catch (e: Exception) {
                    _messages.tryEmit("${d.name}: ${e.message ?: "failed"}")
                }
            }
        }
    }

    /** A meeting is running: everything shows ON AIR (once). */
    fun meetingStarted() {
        if (autoSnapshot != null) return
        autoSnapshot = _displays.value.associate { it.id to it.snapshot() }
        modeBeforeAuto = _mode.value
        sendToAll(DeskMode.ON_AIR)
        onModeChosen?.invoke(DeskMode.ON_AIR, true)
        _messages.tryEmit("Meeting started: ON AIR")
    }

    /** The meeting ended: every display goes back to what it showed before. */
    fun meetingEnded() {
        val snap = autoSnapshot ?: return
        autoSnapshot = null
        _mode.value = modeBeforeAuto
        onModeChosen?.invoke(modeBeforeAuto, true)
        for (d in _displays.value) {
            scope.launch {
                try {
                    d.restore(snap[d.id])
                } catch (_: Exception) {
                }
            }
        }
        _messages.tryEmit("Meeting ended")
    }

    fun say(message: String) {
        _messages.tryEmit(message)
    }

    fun togglePower(d: Display) = scope.launch { d.togglePower(); d.refresh() }
    fun changeBrightness(d: Display, delta: Int) = scope.launch { d.changeBrightness(delta); d.refresh() }

    fun addRemote(config: RemoteDisplayConfig) {
        prefs.remoteDisplays = prefs.remoteDisplays.filter { it.baseUrl != config.baseUrl } + config
        _displays.value.filter { it is RemoteDisplay && it.config.baseUrl == config.baseUrl }.forEach { it.stop() }
        val d = RemoteDisplay(config, scope)
        _displays.value = _displays.value.filterNot { it is RemoteDisplay && it.config.baseUrl == config.baseUrl } + d
        d.start()
    }

    fun removeRemote(id: String) {
        prefs.remoteDisplays = prefs.remoteDisplays.filter { it.id != id }
        _displays.value.filter { it.id == id }.forEach { it.stop() }
        _displays.value = _displays.value.filterNot { it.id == id }
    }
}
