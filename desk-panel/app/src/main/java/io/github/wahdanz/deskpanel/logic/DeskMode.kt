package io.github.wahdanz.deskpanel.logic

/**
 * A desk mode is shown on every display at once: the LED plays its GIF, a phone shows a banner.
 * `gif` is the LOY Studio bundled GIF (same list as LOY Studio's widget, LoyWidgetProvider.MODES).
 * `id` is the stable name used by the Wi-Fi Display API.
 */
enum class DeskMode(val id: String, val label: String, val emoji: String, val gif: String, val color: Long) {
    CODING("coding", "Coding", "💻", "10_mode_coding.gif", 0xFF3B82F6),
    ON_AIR("on_air", "ON AIR", "🔴", "11_mode_on_air_meeting.gif", 0xFFEF4444),
    FOCUS("focus", "Focus", "🎯", "09_mode_deep_focus.gif", 0xFFA855F7),
    BREAK("break", "Break", "☕", "13_mode_coffee_break.gif", 0xFFF59E0B);

    companion object {
        fun fromId(id: String?): DeskMode? = entries.firstOrNull { it.id == id }
        fun fromGif(gif: String?): DeskMode? =
            if (gif.isNullOrBlank()) null else entries.firstOrNull { gif.endsWith(it.gif) }
    }
}
