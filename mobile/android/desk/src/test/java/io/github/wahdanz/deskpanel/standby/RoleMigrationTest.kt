package io.github.wahdanz.deskpanel.standby

import org.junit.Assert.assertEquals
import org.junit.Test

class RoleMigrationTest {
    private fun m(role: String?, pages: String?, premium: Boolean) = RoleMigration.migrate(role, pages, premium)

    @Test
    fun everyOlderRoleMapsToOneOfTwoPresets() {
        assertEquals("display", m("information", null, true).role)
        assertEquals("controller", m("interactive_control", null, true).role)
        assertEquals("display", m("hybrid", null, true).role)
        assertEquals("display", m("shared_room", null, true).role)
        assertEquals("display", m("ambient", null, true).role)
        assertEquals("display", m("something_else", null, true).role)
        assertEquals("display", m(null, null, false).role)
    }

    @Test
    fun presetPagesClearTheListOtherPagesAreKept() {
        assertEquals("", m("information", "clock,today,deck", true).pages)
        assertEquals("", m("interactive_control", "clock,today,deck", true).pages)
        assertEquals("clock,pixel,focus", m("ambient", "clock,today,deck", true).pages)
        assertEquals(
            "clock,today,timeline,deck,developer,notifications,music,focus",
            m("hybrid", "clock,today,deck", true).pages,
        )
        // Without the premium UI the stored list was what the phone showed.
        assertEquals("clock,today,deck", m("information", "clock,today,deck", false).pages)
        // A list the user picked always stays.
        assertEquals("music,clock", m("ambient", "music,clock", true).pages)
    }

    @Test
    fun onlySharedRoomTurnsOnPrivacy() {
        assertEquals(true, m("shared_room", null, true).roomSafe)
        assertEquals(false, m("ambient", null, true).roomSafe)
        assertEquals(false, m("information", null, false).roomSafe)
    }

    @Test
    fun blankPagesFollowThePreset() {
        assertEquals(DisplayRole.CONTROLLER.defaultPages, StandByPages.resolve(DisplayRole.CONTROLLER, ""))
        assertEquals(listOf(StandByPage.CLOCK, StandByPage.MUSIC), StandByPages.resolve(DisplayRole.DISPLAY, "clock,music"))
    }

    @Test
    fun onlyTheControllerPutsTheButtonsFirstOnHome() {
        assertEquals(true, io.github.wahdanz.deskpanel.ui.PresetHome.controlsFirst(DisplayRole.CONTROLLER))
        assertEquals(false, io.github.wahdanz.deskpanel.ui.PresetHome.controlsFirst(DisplayRole.DISPLAY))
    }
}
