package io.github.wahdanz.deskpanel.displays

import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.flow.StateFlow

enum class DisplayKind { PHONE, LED, REMOTE }

/** What a display shows right now, in plain words for the dashboard. */
data class DisplayStatus(
    /** Can take commands now. */
    val online: Boolean = false,
    /** One short line: "▶ Coding", "Screen off", "LOY Studio not connected". */
    val summary: String = "",
    val mode: DeskMode? = null,
    val powerOn: Boolean? = null,
    val brightness: Int? = null,
    /** Show an "Open LOY Studio" button next to it. */
    val needsLoyStudio: Boolean = false,
)

/**
 * One screen on the desk: this phone, the LOY LED panel, another phone over Wi-Fi, later more.
 * A desk mode goes to every display at once (see DisplayHub). New kinds of display only need
 * this interface.
 */
interface Display {
    val id: String
    val name: String
    val kind: DisplayKind
    val status: StateFlow<DisplayStatus>
    val supportsPower: Boolean get() = false
    val supportsBrightness: Boolean get() = false

    fun start() {}
    fun stop() {}
    /** Ask the display for its state again (when the dashboard comes back to the front). */
    fun refresh() {}

    /** Show a desk mode; null clears it where the display can. */
    suspend fun show(mode: DeskMode?)
    suspend fun togglePower() {}
    suspend fun changeBrightness(delta: Int) {}

    /** What to put back after an automatic switch (ON AIR during a meeting). */
    fun snapshot(): Any? = status.value.mode
    suspend fun restore(snapshot: Any?) = show(snapshot as? DeskMode)
}
