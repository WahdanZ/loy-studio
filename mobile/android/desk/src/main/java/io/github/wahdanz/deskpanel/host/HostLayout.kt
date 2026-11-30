package io.github.wahdanz.deskpanel.host

import io.github.wahdanz.deskpanel.hub.DeskGrid
import io.github.wahdanz.deskpanel.hub.LayoutItem
import io.github.wahdanz.deskpanel.hub.Placed
import org.json.JSONArray
import org.json.JSONObject

/**
 * Port of app/desk_layout.py for a phone-hosted desk (Mac-only cards hidden).
 */
object HostLayout {
    const val GRID_COLS = 4
    const val MAX_ROWS_PER_CARD = 3
    const val MAX_CARDS = 16

    data class CardDef(val id: String, val label: String, val kinds: Set<String>, val w: Int, val h: Int)

    /** Phone-hostable cards only (no mac_stats, mac_music, mac_sessions, or deck). */
    val CARDS: Map<String, CardDef> = linkedMapOf(
        "clock" to CardDef("clock", "Clock", setOf("android", "browser"), 2, 2),
        "mode" to CardDef("mode", "Scene banner", setOf("android", "browser"), 2, 1),
        "meeting" to CardDef("meeting", "Meeting", setOf("android", "browser"), 2, 1),
        "agenda" to CardDef("agenda", "Today's meetings", setOf("android"), 2, 2),
        "weather" to CardDef("weather", "Weather", setOf("android"), 2, 1),
        "displays" to CardDef("displays", "Displays", setOf("android"), 2, 2),
        "led" to CardDef("led", "LED panel", setOf("android", "browser"), 1, 1),
        "controls" to CardDef("controls", "Scene buttons", setOf("android", "browser"), 4, 1),
        "pomodoro" to CardDef("pomodoro", "Focus timer", setOf("android", "browser"), 2, 2),
        "notes" to CardDef("notes", "Notes", setOf("android"), 2, 2),
        "meeting_notes" to CardDef("meeting_notes", "Meeting notes", setOf("android"), 2, 2),
        "music" to CardDef("music", "Phone music", setOf("android"), 2, 1),
    )

    val DEFAULTS: Map<String, List<LayoutItem>> = mapOf(
        "coding" to listOf(
            LayoutItem("clock", 2, 2),
            LayoutItem("displays", 2, 2),
            LayoutItem("mode", 2, 1),
            LayoutItem("meeting", 2, 1),
            LayoutItem("controls", 4, 1),
        ),
        "meeting" to listOf(
            LayoutItem("clock", 2, 2),
            LayoutItem("meeting", 2, 1),
            LayoutItem("mode", 2, 1),
            LayoutItem("meeting_notes", 2, 1),
            LayoutItem("controls", 4, 1),
        ),
        "focus" to listOf(
            LayoutItem("pomodoro", 2, 2),
            LayoutItem("notes", 2, 2),
            LayoutItem("mode", 2, 1),
            LayoutItem("music", 2, 1),
            LayoutItem("controls", 4, 1),
        ),
        "break" to listOf(
            LayoutItem("clock", 2, 2),
            LayoutItem("weather", 2, 1),
            LayoutItem("mode", 2, 1),
            LayoutItem("music", 2, 1),
            LayoutItem("controls", 4, 1),
        ),
        "away" to listOf(
            LayoutItem("clock", 4, 2),
            LayoutItem("weather", 2, 1),
            LayoutItem("meeting", 2, 1),
            LayoutItem("controls", 4, 1),
        ),
        "night" to listOf(
            LayoutItem("clock", 4, 3),
            LayoutItem("controls", 4, 1),
        ),
    )

    fun supported(kind: String): Set<String> =
        CARDS.values.filter { kind in it.kinds }.mapTo(linkedSetOf()) { it.id }

    fun defaultItems(scene: String?, kind: String): List<LayoutItem> {
        val ok = supported(kind)
        val base = DEFAULTS[scene ?: "coding"] ?: DEFAULTS.getValue("coding")
        return base.filter { it.card in ok }
    }

    /** Validate a layout array from the editor. Throws IllegalArgumentException with a plain message. */
    fun cleanItems(raw: Any?, kind: String): List<LayoutItem> {
        if (raw !is JSONArray) throw IllegalArgumentException("A layout is a list of cards.")
        if (raw.length() > MAX_CARDS) throw IllegalArgumentException("A layout holds up to $MAX_CARDS cards.")
        val ok = supported(kind)
        val out = mutableListOf<LayoutItem>()
        val seen = mutableSetOf<String>()
        for (i in 0 until raw.length()) {
            val obj = raw.optJSONObject(i) ?: throw IllegalArgumentException("A card is not valid.")
            val card = obj.optString("card", "")
            val def = CARDS[card] ?: throw IllegalArgumentException("Unknown card: $card")
            if (card !in ok) throw IllegalArgumentException("${def.label} can't show on this display.")
            if (!seen.add(card)) throw IllegalArgumentException("${def.label} is already on the screen.")
            val w = parseIntField(obj, "w", def.w).coerceIn(1, GRID_COLS)
            val h = parseIntField(obj, "h", def.h).coerceIn(1, MAX_ROWS_PER_CARD)
            val page = parseIntField(obj, "page", 0).coerceIn(0, DeskGrid.MAX_PAGES - 1)
            out.add(LayoutItem(card, w, h, page))
        }
        return out
    }

    private fun parseIntField(obj: JSONObject, key: String, fallback: Int): Int {
        if (!obj.has(key) || obj.isNull(key)) return fallback
        val v = obj.get(key)
        return when (v) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: throw IllegalArgumentException("Card sizes are whole numbers.")
            else -> throw IllegalArgumentException("Card sizes are whole numbers.")
        }
    }

    fun place(items: List<LayoutItem>, cols: Int = GRID_COLS): List<Placed> =
        DeskGrid.place(items, cols)

    fun itemsToJson(items: List<LayoutItem>): JSONArray {
        val arr = JSONArray()
        for (it in items) {
            val o = JSONObject().put("card", it.card).put("w", it.w).put("h", it.h)
            if (it.page > 0) o.put("page", it.page) // left out on the first page, like the Mac hub
            arr.put(o)
        }
        return arr
    }

    fun catalogJson(): JSONArray {
        val arr = JSONArray()
        for (c in CARDS.values) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("label", c.label)
                    .put("kinds", JSONArray(c.kinds.toList()))
                    .put("w", c.w)
                    .put("h", c.h),
            )
        }
        return arr
    }
}
