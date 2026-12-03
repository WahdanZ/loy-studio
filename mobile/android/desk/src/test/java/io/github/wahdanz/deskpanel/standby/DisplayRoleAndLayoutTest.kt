package io.github.wahdanz.deskpanel.standby

import androidx.compose.ui.unit.dp
import io.github.wahdanz.deskpanel.hub.SemanticActionItem
import io.github.wahdanz.deskpanel.ui.LoyViewport
import io.github.wahdanz.deskpanel.ui.honestDisabledReason
import io.github.wahdanz.deskpanel.ui.honestShortTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayRoleAndLayoutTest {

    @Test
    fun displayRolesAreCapabilityDrivenAndDistinct() {
        val info = DisplayRole.fromKey("information")
        val ctrl = DisplayRole.fromKey("interactive_control")
        val shared = DisplayRole.fromKey("shared_room")

        assertEquals(DisplayRole.INFORMATION, info)
        assertEquals(DisplayRole.INTERACTIVE_CONTROL, ctrl)
        assertTrue(shared.roomSafeDefault)
        assertFalse(info.roomSafeDefault)
        assertTrue(StandByPage.TIMELINE in info.defaultPages)
        assertTrue(StandByPage.CONTROL_DECK == ctrl.defaultPages.first())
        assertFalse(StandByPage.NOTIFICATIONS in shared.defaultPages)
    }

    @Test
    fun displayCoordinatorMapsScenesDifferentlyPerRole() {
        val codingInfo = DisplayCoordinator.suggestedPageForScene(
            DisplayRole.INFORMATION,
            "coding",
            DisplayRole.INFORMATION.defaultPages,
        )
        val codingCtrl = DisplayCoordinator.suggestedPageForScene(
            DisplayRole.INTERACTIVE_CONTROL,
            "coding",
            DisplayRole.INTERACTIVE_CONTROL.defaultPages,
        )
        assertEquals(StandByPage.DEVELOPER, codingInfo)
        assertEquals(StandByPage.CONTROL_DECK, codingCtrl)

        val roomCoding = DisplayCoordinator.suggestedPageForScene(
            DisplayRole.SHARED_ROOM,
            "coding",
            DisplayRole.SHARED_ROOM.defaultPages,
        )
        assertEquals(StandByPage.CLOCK, roomCoding)
    }

    @Test
    fun standByPolicySupportsPortraitWhenEnabledWithoutBreakingLegacy() {
        // Legacy default: portrait does NOT trigger StandBy
        assertFalse(StandByPolicy.shouldTrigger(StandByTriggerMode.ALWAYS, landscape = false, charging = true))
        // P4 allowPortrait: portrait triggers StandBy cleanly
        assertTrue(StandByPolicy.shouldTrigger(StandByTriggerMode.ALWAYS, landscape = false, charging = false, allowPortrait = true))
        assertTrue(StandByPolicy.shouldTrigger(StandByTriggerMode.CHARGING, landscape = false, charging = true, allowPortrait = true))
        assertFalse(StandByPolicy.shouldTrigger(StandByTriggerMode.CHARGING, landscape = false, charging = false, allowPortrait = true))
    }

    @Test
    fun viewportResolvesPortraitLandscapeAndTablet() {
        assertEquals(LoyViewport.COMPACT_PORTRAIT, LoyViewport.resolve(412.dp, 915.dp))
        assertEquals(LoyViewport.WIDE_LANDSCAPE, LoyViewport.resolve(915.dp, 412.dp))
        assertEquals(LoyViewport.TABLET_WIDE, LoyViewport.resolve(1024.dp, 768.dp))
        assertEquals(2, LoyViewport.COMPACT_PORTRAIT.gridColumns)
        assertEquals(4, LoyViewport.WIDE_LANDSCAPE.gridColumns)
    }

    @Test
    fun touchBarHonestDisabledReasonsNeverLeakEngineeringLabels() {
        val futureAct = SemanticActionItem(
            actionId = "dev.hot_reload",
            label = "Hot Reload",
            icon = "bolt",
            category = "developer",
            provider = "dev",
            available = false,
            disabledReason = null,
            requiredPermission = null,
            requiredScope = "developer.task.run",
            requiresConfirmation = false,
            contextRevision = 1,
            maturity = "future",
            pinned = false,
        )
        assertEquals("Not supported yet", honestShortTag(futureAct))
        assertFalse(honestDisabledReason(futureAct).contains("PR 2C"))
        assertNull(DisplayCoordinator.suggestedPageForScene(DisplayRole.AMBIENT, "unknown_scene", DisplayRole.AMBIENT.defaultPages))
    }
}
