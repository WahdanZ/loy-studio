package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Same cases as tests/test_desk_layout.py, so the phone pages a layout exactly like the hub does. */
class DeskGridPagesTest {
    private fun cards(pages: List<List<LayoutItem>>) = pages.map { p -> p.map { it.card } }

    private val layout = listOf(
        LayoutItem("clock", 4, 2),
        LayoutItem("deck", 4, 1),
        LayoutItem("mode", 4, 1),
        LayoutItem("led", 1, 1, page = 1),
    )

    @Test
    fun `cards that do not fit move to an extra page in order`() {
        assertEquals(listOf(listOf("clock", "deck"), listOf("mode"), listOf("led")), cards(DeskGrid.pages(layout, rowsFit = 3)))
        assertEquals(listOf(listOf("clock", "deck", "mode"), listOf("led")), cards(DeskGrid.pages(layout, rowsFit = 6)))
    }

    @Test
    fun `a card taller than the screen still gets a page`() {
        assertEquals(listOf(listOf("clock")), cards(DeskGrid.pages(listOf(LayoutItem("clock", 4, 3)), rowsFit = 1)))
    }

    @Test
    fun `no cards means no pages`() {
        assertEquals(emptyList<List<String>>(), cards(DeskGrid.pages(emptyList(), rowsFit = 3)))
    }

    @Test
    fun `page is read from the hub and clamped`() {
        val a = JSONArray()
            .put(JSONObject().put("card", "clock").put("w", 2).put("h", 2))
            .put(JSONObject().put("card", "deck").put("page", 2))
            .put(JSONObject().put("card", "mode").put("page", 99))
        assertEquals(listOf(0, 2, DeskGrid.MAX_PAGES - 1), DeskGrid.parse(a).map { it.page })
    }

    @Test
    fun `rows that fit a phone on its side and upright`() {
        assertEquals(3, DeskGrid.rowsFit(330f)) // landscape phone, after padding
        assertEquals(6, DeskGrid.rowsFit(700f)) // portrait phone
        assertEquals(1, DeskGrid.rowsFit(20f))
    }
}
