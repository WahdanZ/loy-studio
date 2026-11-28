package io.github.wahdanz.deskpanel.displays

import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The LOY 64×64 LED panel, driven in-process through [DeskLedRegistry.led].
 */
class LedDisplay(private val scope: CoroutineScope) : Display {
    override val id = "loy-led"
    override val name = "LOY LED panel"
    override val kind = DisplayKind.LED
    override val supportsPower = true
    override val supportsBrightness = true

    private val _status = MutableStateFlow(toDisplayStatus(DeskLedRegistry.led?.status?.value))
    override val status: StateFlow<DisplayStatus> = _status

    private var collectJob: Job? = null

    override fun start() {
        val led = DeskLedRegistry.led ?: return
        _status.value = toDisplayStatus(led.status.value)
        collectJob?.cancel()
        collectJob = scope.launch {
            led.status.collect { _status.value = toDisplayStatus(it) }
        }
        led.refresh()
    }

    override fun stop() {
        collectJob?.cancel()
        collectJob = null
    }

    override fun refresh() {
        val led = DeskLedRegistry.led
        if (led == null) {
            _status.value = toDisplayStatus(null)
        } else {
            led.refresh()
            _status.value = toDisplayStatus(led.status.value)
        }
    }

    override suspend fun show(mode: DeskMode?) {
        if (mode == null) return // the panel has no "clear"; it keeps what it plays
        DeskLedRegistry.led?.mode(mode.gif, mode.label)
    }

    override suspend fun togglePower() {
        DeskLedRegistry.led?.togglePower()
    }

    override suspend fun changeBrightness(delta: Int) {
        DeskLedRegistry.led?.brightness(delta)
    }

    override fun snapshot(): Any? = DeskLedRegistry.led?.status?.value?.nowPlayingGif

    override suspend fun restore(snapshot: Any?) {
        val gif = snapshot as? String ?: return
        if (gif.isBlank()) return
        val label = DeskMode.fromGif(gif)?.label ?: "mode"
        DeskLedRegistry.led?.mode(gif, label)
    }

    fun openStudio() {
        DeskLedRegistry.led?.openStudio()
    }

    private fun toDisplayStatus(s: LedStatus?): DisplayStatus {
        if (s == null || !s.connected) {
            return DisplayStatus(summary = "Panel not connected", needsLoyStudio = true)
        }
        val line = when {
            !s.powerOn -> "Screen off"
            !s.nowPlaying.isNullOrBlank() -> "▶ ${s.nowPlaying}"
            else -> "▶ —"
        }
        val suffix = s.name?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
        return DisplayStatus(
            online = true,
            summary = line + suffix,
            mode = DeskMode.fromGif(s.nowPlayingGif),
            powerOn = s.powerOn,
            brightness = s.brightness,
        )
    }
}
