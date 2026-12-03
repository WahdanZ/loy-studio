package io.github.wahdanz.deskpanel.standby

import androidx.compose.runtime.Immutable

/**
 * P4 — Capability-driven Display Roles.
 *
 * Roles are user-configured per device, never hardcoded to device model names.
 * Example pairing: Galaxy A17 -> INFORMATION, Galaxy Z Flip5 -> INTERACTIVE_CONTROL.
 */
enum class DisplayRole(
    val key: String,
    val label: String,
    val description: String,
    val defaultPages: List<StandByPage>,
    val roomSafeDefault: Boolean = false,
) {
    INFORMATION(
        key = "information",
        label = "Information Display",
        description = "Glanceable clock, schedule, timeline, developer status, and priority alerts",
        defaultPages = listOf(
            StandByPage.CLOCK,
            StandByPage.TODAY,
            StandByPage.TIMELINE,
            StandByPage.DEVELOPER,
            StandByPage.NOTIFICATIONS,
            StandByPage.FOCUS,
            StandByPage.MUSIC,
        ),
    ),
    INTERACTIVE_CONTROL(
        key = "interactive_control",
        label = "Interactive Control",
        description = "Adaptive Touch Bar 2.0, pinned actions, quick inbox triage, and media controls",
        defaultPages = listOf(
            StandByPage.CONTROL_DECK,
            StandByPage.NOTIFICATIONS,
            StandByPage.DEVELOPER,
            StandByPage.MUSIC,
            StandByPage.CLOCK,
        ),
    ),
    HYBRID(
        key = "hybrid",
        label = "Hybrid Display",
        description = "Balanced glanceable StandBy and interactive Touch Bar controls on one screen",
        defaultPages = listOf(
            StandByPage.CLOCK,
            StandByPage.TODAY,
            StandByPage.TIMELINE,
            StandByPage.CONTROL_DECK,
            StandByPage.DEVELOPER,
            StandByPage.NOTIFICATIONS,
            StandByPage.MUSIC,
            StandByPage.FOCUS,
        ),
    ),
    SHARED_ROOM(
        key = "shared_room",
        label = "Shared Room Display",
        description = "Privacy-safe public overview with zero personal notification bodies or privileged controls",
        defaultPages = listOf(
            StandByPage.CLOCK,
            StandByPage.FOCUS,
            StandByPage.PIXEL,
        ),
        roomSafeDefault = true,
    ),
    AMBIENT(
        key = "ambient",
        label = "Ambient Display",
        description = "Minimal clock-only and ambient scene surface with low distraction",
        defaultPages = listOf(
            StandByPage.CLOCK,
            StandByPage.PIXEL,
            StandByPage.FOCUS,
        ),
    );

    companion object {
        fun fromKey(raw: String?): DisplayRole =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: HYBRID
    }
}

/** P4 — User-selectable orientation preference (no forced landscape lock). */
enum class OrientationMode(val key: String, val label: String) {
    AUTO("auto", "Auto (Portrait & Landscape)"),
    LANDSCAPE("landscape", "Landscape"),
    PORTRAIT("portrait", "Portrait");

    companion object {
        fun fromKey(raw: String?): OrientationMode =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** P4 — Adaptive Touch Bar 2.0 layout modes. */
enum class TouchBarLayoutMode(val key: String, val label: String) {
    TOUCH_BAR("touch_bar", "Touch Bar"),
    STREAM_DECK("stream_deck", "Stream Deck"),
    EXPANDED("expanded", "Expanded");

    companion object {
        fun fromKey(raw: String?): TouchBarLayoutMode =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: STREAM_DECK
    }
}

/** P4 — Clock presentation styles. */
enum class ClockStyle(val key: String, val label: String) {
    MINIMAL("minimal", "Minimal"),
    EDITORIAL("editorial", "Editorial"),
    UTILITY("utility", "Utility");

    companion object {
        fun fromKey(raw: String?): ClockStyle =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: MINIMAL
    }
}

/**
 * Pure coordination helper that maps an active scene to a suggested StandBy page
 * based on the device's configured DisplayRole. Manual user page picks always override.
 */
@Immutable
object DisplayCoordinator {
    fun suggestedPageForScene(
        role: DisplayRole,
        sceneId: String?,
        availablePages: List<StandByPage>,
    ): StandByPage? {
        val target = when (sceneId?.lowercase()) {
            "coding" -> when (role) {
                DisplayRole.INTERACTIVE_CONTROL -> StandByPage.CONTROL_DECK
                DisplayRole.INFORMATION, DisplayRole.HYBRID -> StandByPage.DEVELOPER
                else -> StandByPage.CLOCK
            }
            "meeting" -> when (role) {
                DisplayRole.INTERACTIVE_CONTROL -> StandByPage.CONTROL_DECK
                DisplayRole.INFORMATION, DisplayRole.HYBRID -> StandByPage.TODAY
                else -> StandByPage.CLOCK
            }
            "focus" -> StandByPage.FOCUS
            "music" -> StandByPage.MUSIC
            "break", "night", "away" -> StandByPage.CLOCK
            else -> null
        } ?: return null
        return target.takeIf { it in availablePages }
    }
}
