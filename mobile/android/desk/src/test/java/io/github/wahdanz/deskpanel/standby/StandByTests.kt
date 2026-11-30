package io.github.wahdanz.deskpanel.standby

import io.github.wahdanz.deskpanel.ui.AppearanceMode
import io.github.wahdanz.deskpanel.ui.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandByTests {
    @Test
    fun activationRespectsChargingLandscapeAndManualExitSuppression() {
        var s = StandByActivationState()
        // Charging + landscape activates
        s = StandByPolicy.step(s, StandByTriggerMode.CHARGING, landscape = true, charging = true)
        assertTrue(s.active)

        // Manual exit suppresses re-entry while still landscape + charging
        s = StandByPolicy.manualExit(s)
        assertFalse(s.active)
        assertTrue(s.manuallyExited)
        s = StandByPolicy.step(s, StandByTriggerMode.CHARGING, landscape = true, charging = true)
        assertFalse(s.active)

        // Unplugging resets suppression; plugging back in re-activates
        s = StandByPolicy.step(s, StandByTriggerMode.CHARGING, landscape = true, charging = false)
        assertFalse(s.manuallyExited)
        s = StandByPolicy.step(s, StandByTriggerMode.CHARGING, landscape = true, charging = true)
        assertTrue(s.active)
    }

    @Test
    fun nightHysteresisRequires20sHold() {
        var st = NightHysteresisState(isDark = false)
        st = NightHysteresis.update(st, lux = 3f, nowMs = 0L)
        assertFalse(st.isDark)
        st = NightHysteresis.update(st, lux = 3f, nowMs = 19_999L)
        assertFalse(st.isDark)
        st = NightHysteresis.update(st, lux = 3f, nowMs = 20_000L)
        assertTrue(st.isDark)

        // Mid-band (10 lux) stays dark
        st = NightHysteresis.update(st, lux = 10f, nowMs = 50_000L)
        assertTrue(st.isDark)

        // > 15 lux for 20s exits dark
        st = NightHysteresis.update(st, lux = 20f, nowMs = 60_000L)
        assertTrue(st.isDark)
        st = NightHysteresis.update(st, lux = 20f, nowMs = 80_000L)
        assertFalse(st.isDark)
    }

    @Test
    fun smartStackHonorsPriorityAndManualRetention() {
        val base = StackState(cards = listOf("clock", "meeting", "claude", "focus", "mac_music"))
        assertEquals("clock", StackLogic.top(base, StackSignals(), nowMs = 1000L))
        assertEquals("meeting", StackLogic.top(base, StackSignals(meetingSoonOrActive = true, claudeNeedsInput = true), nowMs = 1000L))
        assertEquals("claude", StackLogic.top(base, StackSignals(claudeNeedsInput = true, focusRunning = true), nowMs = 1000L))
        assertEquals("focus", StackLogic.top(base, StackSignals(focusRunning = true, macMusicPlaying = true), nowMs = 1000L))

        // Manual pick stays pinned for 2 minutes even when higher-priority signal arrives
        val picked = StackLogic.userPicked(base, "mac_music", nowMs = 10_000L)
        assertEquals("mac_music", StackLogic.top(picked, StackSignals(meetingSoonOrActive = true), nowMs = 60_000L))
        // After 2 minutes, smart priority resumes
        assertEquals("meeting", StackLogic.top(picked, StackSignals(meetingSoonOrActive = true), nowMs = 130_001L))
    }

    @Test
    fun momentQueueOrdersByPriorityNotNewestWinsAndRestoresPage() {
        var q = MomentQueueState()
        val urgent = MomentEvent("m1", MomentSeverity.URGENT, "Meeting now", createdAtMs = 100L, expiresAtMs = 30_000L)
        val info = MomentEvent("i1", MomentSeverity.INFO, "Joined", createdAtMs = 200L, expiresAtMs = 30_000L)
        q = MomentPolicy.enqueue(q, urgent, nowMs = 100L, currentPage = RestorePoint(pageIndex = 2, variationIndex = 1))
        q = MomentPolicy.enqueue(q, info, nowMs = 200L)
        // Urgent stays ahead of newer info
        assertEquals("m1", q.active?.id)

        val (q2, r1) = MomentPolicy.dismissActive(q, nowMs = 300L)
        assertNull(r1)
        assertEquals("i1", q2.active?.id)

        val (q3, r2) = MomentPolicy.dismissActive(q2, nowMs = 400L)
        assertNull(q3.active)
        assertNotNull(r2)
        assertEquals(2, r2?.pageIndex)
        assertEquals(1, r2?.variationIndex)
    }

    @Test
    fun themePaletteResolutionAndSemanticSceneColors() {
        val red = Palettes.resolve(AppearanceMode.ADAPTIVE, isNight = true, systemDark = false)
        assertTrue(red.redNight)
        val light = Palettes.resolve(AppearanceMode.LIGHT, isNight = false, systemDark = true)
        assertTrue(light.light)
        // Coding resolves to green in Dark and Light, deep red in Red Night
        assertEquals(0xFF57D7A1.toInt(), Palettes.sceneColor("coding", Palettes.Default).hashCode().let {
            (Palettes.sceneColor("coding", Palettes.Default).value shr 32).toInt()
        })
        assertEquals(0xFF1E6F4B.toInt(), (Palettes.sceneColor("coding", Palettes.Light).value shr 32).toInt())
        assertEquals(0xFFA92A1F.toInt(), (Palettes.sceneColor("coding", Palettes.RedNight).value shr 32).toInt())
    }
}
