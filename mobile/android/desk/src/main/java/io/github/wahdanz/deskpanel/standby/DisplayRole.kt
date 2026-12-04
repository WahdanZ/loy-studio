package io.github.wahdanz.deskpanel.standby

import androidx.compose.runtime.Immutable

/**
 * Display presets. A phone is either a glanceable Display (e.g. Galaxy A17 on the desk) or a compact
 * Controller (e.g. Galaxy Z Flip5). Device models are only examples: the user picks the preset.
 *
 * Privacy for a shared room is a separate switch (`DeskSettings.roomSafe`), not a role. Pages come
 * from one model: `DeskSettings.standbyPages` blank = the preset's [defaultPages], otherwise the
 * user's own list (see [StandByPages.resolve]).
 */
enum class DisplayRole(
    val key: String,
    val label: String,
    val description: String,
    val defaultPages: List<StandByPage>,
) {
    DISPLAY(
        key = "display",
        label = "Display",
        description = "Glanceable clock, today, timeline, developer status and priority alerts",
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
    CONTROLLER(
        key = "controller",
        label = "Controller",
        description = "Control deck, quick inbox triage and media controls",
        defaultPages = listOf(
            StandByPage.CONTROL_DECK,
            StandByPage.NOTIFICATIONS,
            StandByPage.DEVELOPER,
            StandByPage.MUSIC,
            StandByPage.CLOCK,
        ),
    );

    companion object {
        /** Accepts the new keys and every key saved by older versions. Unknown = Display. */
        fun fromKey(raw: String?): DisplayRole = when (raw?.trim()?.lowercase()) {
            "controller", "interactive_control" -> CONTROLLER
            else -> DISPLAY
        }
    }
}

/** One page model for StandBy: blank list = follow the preset, otherwise the user's own pages. */
object StandByPages {
    fun resolve(role: DisplayRole, saved: String): List<StandByPage> =
        if (saved.isBlank()) role.defaultPages else StandByPage.parseList(saved)

    fun csv(pages: List<StandByPage>): String = pages.joinToString(",") { it.id }
}

/**
 * Moves the five older roles (information, interactive_control, hybrid, shared_room, ambient) to the
 * two presets without changing what the phone shows:
 * - interactive_control -> Controller; every other role -> Display.
 * - shared_room -> Display with the privacy switch on.
 * - The pages the phone showed before are kept as the user's own list, unless they equal the new
 *   preset's pages (then the list is cleared so the preset applies). So ambient becomes Display
 *   with its three pages, and hybrid keeps its control deck page.
 */
object RoleMigration {
    data class Result(val role: String, val pages: String, val roomSafe: Boolean)

    const val OLD_DEFAULT_ROLE = "hybrid"
    const val OLD_DEFAULT_PAGES = "clock,today,deck"

    /** Default pages of the older roles, exactly as they shipped. */
    private val LEGACY_ROLE_PAGES = mapOf(
        "information" to "clock,today,timeline,developer,notifications,focus,music",
        "interactive_control" to "deck,notifications,developer,music,clock",
        "hybrid" to "clock,today,timeline,deck,developer,notifications,music,focus",
        "shared_room" to "clock,focus,pixel",
        "ambient" to "clock,pixel,focus",
    )

    fun migrate(savedRole: String?, savedPages: String?, premiumUi: Boolean): Result {
        val old = savedRole?.trim()?.lowercase().takeUnless { it.isNullOrEmpty() } ?: OLD_DEFAULT_ROLE
        val oldPages = savedPages?.trim().takeUnless { it.isNullOrEmpty() } ?: OLD_DEFAULT_PAGES
        val legacy = LEGACY_ROLE_PAGES[old] ?: LEGACY_ROLE_PAGES.getValue(OLD_DEFAULT_ROLE)
        // Before: the premium UI read the untouched default list as "use the role's pages".
        val shown = StandByPage.parseList(if (premiumUi && oldPages == OLD_DEFAULT_PAGES) legacy else oldPages)
        val role = DisplayRole.fromKey(old)
        val pages = if (shown == role.defaultPages) "" else StandByPages.csv(shown)
        return Result(role = role.key, pages = pages, roomSafe = old == "shared_room")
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
                DisplayRole.CONTROLLER -> StandByPage.CONTROL_DECK
                DisplayRole.DISPLAY -> StandByPage.DEVELOPER
            }
            "meeting" -> when (role) {
                DisplayRole.CONTROLLER -> StandByPage.CONTROL_DECK
                DisplayRole.DISPLAY -> StandByPage.TODAY
            }
            "focus" -> StandByPage.FOCUS
            "music" -> StandByPage.MUSIC
            "break", "night", "away" -> StandByPage.CLOCK
            else -> null
        } ?: return null
        return target.takeIf { it in availablePages }
    }
}
