package io.github.wahdanz.deskpanel.logic

import io.github.wahdanz.deskpanel.hub.DeskGrid
import io.github.wahdanz.deskpanel.hub.LayoutItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** Must match app/desk_layout.py `place` (tests/test_desk_layout.py uses the same case). */
class DeskGridTest {
    @Test fun densePackingFillsGapsInOrder() {
        val placed = DeskGrid.place(
            listOf(LayoutItem("clock", 2, 2), LayoutItem("a", 4, 1), LayoutItem("b", 2, 1), LayoutItem("c", 1, 1)),
        )
        assertEquals(listOf(0 to 0, 0 to 2, 2 to 0, 2 to 1), placed.map { it.x to it.y })
        assertEquals(3, DeskGrid.rows(placed))
    }

    @Test fun tooWideCardsAreClamped() {
        assertEquals(4, DeskGrid.place(listOf(LayoutItem("x", 9, 1)))[0].w)
    }
}
