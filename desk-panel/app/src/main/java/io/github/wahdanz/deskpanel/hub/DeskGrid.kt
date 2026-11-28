package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray

/** One card of a hub layout: a card id and its size on the 4-column grid. */
data class LayoutItem(val card: String, val w: Int, val h: Int)

data class Placed(val item: LayoutItem, val x: Int, val y: Int, val w: Int, val h: Int)

/**
 * The hub's layout grid (app/desk_layout.py). Each card goes in the first free spot that fits, in
 * order ("dense" packing), so the phone shows exactly what the editor on the Mac shows.
 */
object DeskGrid {
    const val COLS = 4

    fun parse(a: JSONArray?): List<LayoutItem> =
        (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
            LayoutItem(it.optString("card"), it.optInt("w", 2).coerceIn(1, COLS), it.optInt("h", 1).coerceIn(1, 3))
        }.filter { it.card.isNotBlank() }

    fun place(items: List<LayoutItem>, cols: Int = COLS): List<Placed> {
        val taken = mutableListOf<BooleanArray>()
        fun free(x: Int, y: Int, w: Int, h: Int): Boolean {
            for (dy in 0 until h) for (dx in 0 until w) if (taken.getOrNull(y + dy)?.get(x + dx) == true) return false
            return true
        }
        return items.map { item ->
            val w = item.w.coerceAtMost(cols)
            var y = 0
            while (true) {
                val x = (0..cols - w).firstOrNull { free(it, y, w, item.h) }
                if (x != null) {
                    while (taken.size < y + item.h) taken.add(BooleanArray(cols))
                    for (dy in 0 until item.h) for (dx in 0 until w) taken[y + dy][x + dx] = true
                    return@map Placed(item, x, y, w, item.h)
                }
                y++
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
    }

    fun rows(placed: List<Placed>): Int = placed.maxOfOrNull { it.y + it.h } ?: 1
}
