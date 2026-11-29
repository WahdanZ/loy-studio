package io.github.wahdanz.deskpanel.ui

import io.github.wahdanz.deskpanel.WeatherState
import io.github.wahdanz.deskpanel.data.DeskSettings
import io.github.wahdanz.deskpanel.logic.Meeting
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCardSizeTest {
    private fun state(cellHeight: Float) = DashState(
        now = 0L, settings = DeskSettings(deviceName = "Test"), meeting = Meeting.Free, calendarOff = false,
        weather = WeatherState.Off, phoneMode = null, displays = emptyList(), clockSize = 80f, cellHeight = cellHeight,
    )

    @Test
    fun oneRowCellsGetTheCompactTrack() {
        // A one-row cell on a 1080p phone in landscape is about 170 dp: too short for three buttons.
        assertTrue(shortForTrack(state(170f)))
        assertTrue(shortForTrack(state(120f)))
    }

    @Test
    fun tallCellsAndPagesGetTheFullTrack() {
        assertFalse(shortForTrack(state(TRACK_VIEW_MIN_DP)))
        assertFalse(shortForTrack(state(340f)))
        assertFalse(shortForTrack(state(0f))) // not on a grid: phone pages scroll
    }
}
