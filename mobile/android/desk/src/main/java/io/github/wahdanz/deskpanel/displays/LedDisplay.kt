package io.github.wahdanz.deskpanel.displays

import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The LOY 64×64 LED panel: prefers this phone's in-process [DeskLedRegistry.led] when connected,
 * and falls back to the Mac hub's live LED status/controls when joined to a Desk OS hub.
 */
class LedDisplay(private val scope: CoroutineScope) : Display {
    override val id = "loy-led"
    override val name = "LOY LED panel"
    override val kind = DisplayKind.LED
    override val supportsPower = true
    override val supportsBrightness = true

    @Volatile private var localLed: LedStatus? = DeskLedRegistry.led?.status?.value
    @Volatile private var hubLed: LedStatus? = null
    @Volatile private var hubTogglePower: (() -> Unit)? = null
    @Volatile private var hubBrightness: ((Int) -> Unit)? = null

    private val _status = MutableStateFlow(computeStatus())
    override val status: StateFlow<DisplayStatus> = _status

    private var collectJob: Job? = null

    override fun start() {
        val led = DeskLedRegistry.led ?: return
        localLed = led.status.value
        _status.value = computeStatus()
        collectJob?.cancel()
        collectJob = scope.launch {
            led.status.collect {
                localLed = it
                _status.value = computeStatus()
            }
        }
        led.refresh()
    }

    override fun stop() {
        collectJob?.cancel()
        collectJob = null
    }

    override fun refresh() {
        val led = DeskLedRegistry.led
        if (led != null) {
            led.refresh()
            localLed = led.status.value
        } else {
            localLed = null
        }
        _status.value = computeStatus()
    }

    /** Update the Mac hub's live LED state and remote control callbacks. */
    fun setHubLed(
        status: LedStatus?,
        onTogglePower: (() -> Unit)?,
        onBrightness: ((Int) -> Unit)?,
    ) {
        hubLed = status
        hubTogglePower = onTogglePower
        hubBrightness = onBrightness
        _status.value = computeStatus()
    }

    private val usingHubLed: Boolean
        get() = localLed?.connected != true && hubLed?.connected == true

    override suspend fun show(mode: DeskMode?) {
        if (mode == null) return
        if (localLed?.connected == true) {
            DeskLedRegistry.led?.mode(mode.gif, mode.label)
        }
    }

    override suspend fun togglePower() {
        if (usingHubLed) {
            hubTogglePower?.invoke()
        } else {
            DeskLedRegistry.led?.togglePower()
        }
    }

    override suspend fun changeBrightness(delta: Int) {
        if (usingHubLed) {
            hubBrightness?.invoke(delta)
        } else {
            DeskLedRegistry.led?.brightness(delta)
        }
    }

    override fun snapshot(): Any? =
        if (usingHubLed) hubLed?.nowPlayingGif else DeskLedRegistry.led?.status?.value?.nowPlayingGif

    override suspend fun restore(snapshot: Any?) {
        val gif = snapshot as? String ?: return
        if (gif.isBlank()) return
        val label = DeskMode.fromGif(gif)?.label ?: "mode"
        if (localLed?.connected == true) {
            DeskLedRegistry.led?.mode(gif, label)
        }
    }

    fun openStudio() {
        DeskLedRegistry.led?.openStudio()
    }

    private fun computeStatus(): DisplayStatus {
        val active = when {
            localLed?.connected == true -> localLed
            hubLed?.connected == true -> hubLed
            else -> null
        }
        if (active == null) {
            return DisplayStatus(summary = "Panel not connected", needsLoyStudio = true)
        }
        val line = when {
            !active.powerOn -> "Screen off"
            !active.nowPlaying.isNullOrBlank() -> "▶ ${active.nowPlaying}"
            else -> "▶ —"
        }
        val suffix = active.name?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
        return DisplayStatus(
            online = true,
            summary = line + suffix,
            mode = DeskMode.fromGif(active.nowPlayingGif),
            powerOn = active.powerOn,
            brightness = active.brightness,
        )
    }
}
