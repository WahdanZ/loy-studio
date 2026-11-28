package io.github.wahdanz.deskpanel.displays

import kotlinx.coroutines.flow.StateFlow

data class LedStatus(
    val connected: Boolean = false,
    val powerOn: Boolean = true,
    val brightness: Int? = null,
    val name: String? = null,
    val nowPlaying: String? = null,
    val nowPlayingGif: String? = null,
)

interface DeskLed {
    val status: StateFlow<LedStatus>
    fun mode(gif: String, label: String)
    fun togglePower()
    fun brightness(delta: Int)
    fun refresh()
    fun openStudio()
}

object DeskLedRegistry {
    @Volatile
    var led: DeskLed? = null
}
