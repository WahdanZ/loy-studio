package io.github.wahdanz.deskpanel.displays

import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The phone itself: a mode shows as a big coloured banner on the dashboard. */
class ThisPhoneDisplay(private val prefs: Prefs) : Display {
    override val id = "phone"
    override val name = "This phone"
    override val kind = DisplayKind.PHONE

    private val _status = MutableStateFlow(statusFor(DeskMode.fromId(prefs.lastMode)))
    override val status: StateFlow<DisplayStatus> = _status

    override suspend fun show(mode: DeskMode?) = set(mode)

    /** Also used by the Wi-Fi Display API, off the main thread. */
    fun set(mode: DeskMode?) {
        prefs.lastMode = mode?.id
        _status.value = statusFor(mode)
    }

    private fun statusFor(mode: DeskMode?) = DisplayStatus(
        online = true,
        summary = mode?.let { "${it.emoji} ${it.label}" } ?: "No mode",
        mode = mode,
    )
}
