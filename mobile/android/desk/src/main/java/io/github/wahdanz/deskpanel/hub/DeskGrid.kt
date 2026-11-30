package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray

/** One card of a hub layout: a card id, its size on the 4-column grid, and its page (0 = first). */
data class LayoutItem(val card: String, val w: Int, val h: Int, val page: Int = 0)

data class Placed(val item: LayoutItem, val x: Int, val y: Int, val w: Int, val h: Int)

/**
 * The hub's layout grid (app/desk_layout.py). Each card goes in the first free spot that fits, in
 * order ("dense" packing), so the phone shows exactly what the editor on the Mac shows.
 */
object DeskGrid {
    const val COLS = 4
    const val MAX_PAGES = 4

    /** Shortest row that still reads from across the desk; fewer rows fit, the rest go to another page. */
    const val MIN_ROW_DP = 96

    fun parse(a: JSONArray?): List<LayoutItem> =
        (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
            LayoutItem(
                it.optString("card"),
                it.optInt("w", 2).coerceIn(1, COLS),
                it.optInt("h", 1).coerceIn(1, 3),
                it.optInt("page", 0).coerceIn(0, MAX_PAGES - 1),
            )
        }.filter { it.card.isNotBlank() }

    /** How many grid rows fit in `heightDp` with `gapDp` between rows (at least 1). */
    fun rowsFit(heightDp: Float, gapDp: Float = 8f): Int =
        ((heightDp + gapDp) / (MIN_ROW_DP + gapDp)).toInt().coerceAtLeast(1)

    /**
     * The pages a screen shows (app/desk_layout.py `pages`): by `page`, then the cards that don't fit
     * in `rowsFit` rows move to an extra page after it, in order. A card taller than the screen gets
     * a page of its own.
     */
    fun pages(items: List<LayoutItem>, rowsFit: Int, cols: Int = COLS): List<List<LayoutItem>> {
        val fit = rowsFit.coerceAtLeast(1)
        val out = mutableListOf<List<LayoutItem>>()
        for (n in items.map { it.page }.distinct().sorted()) {
            var rest = items.filter { it.page == n }
            while (rest.isNotEmpty()) {
                val placed = place(rest, cols)
                val page = placed.filter { it.y + it.h <= fit }.map { it.item }.ifEmpty { listOf(rest.first()) }
                out.add(page)
                rest = rest.filterNot { r -> page.any { it === r } }
            }
        }
        return out
    }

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
