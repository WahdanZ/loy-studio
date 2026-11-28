package io.github.wahdanz.deskpanel.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashLogicTest {
    private val min = 60_000L

    @Test fun pickMeetingKeepsTheMeetingInProgressThenShowsTheNext() {
        val now = 1_000_000_000_000L
        val events = listOf(
            CalEvent("All day", now - 60 * min, now + 600 * min, allDay = true),
            CalEvent("Done", now - 90 * min, now - 30 * min),
            CalEvent("Standup", now - 5 * min, now + 10 * min),
            CalEvent("Review", now + 40 * min, now + 70 * min),
        )
        assertEquals(Meeting.Now(events[2], 10), DashLogic.pickMeeting(events, now))
        assertEquals(Meeting.Next(events[3], 40), DashLogic.pickMeeting(events.drop(3), now))
        assertEquals(Meeting.Free, DashLogic.pickMeeting(events.take(2), now))
        assertEquals(Meeting.Free, DashLogic.pickMeeting(null, now))
    }

    @Test fun inMinutesReadsWell() {
        assertEquals("in 5 min", DashLogic.inMinutes(5))
        assertEquals("in 1 h 20 min", DashLogic.inMinutes(80))
        assertEquals("in 3 h", DashLogic.inMinutes(180))
    }

    @Test fun nightWindowWorksPastMidnight() {
        fun at(h: Int, m: Int) = h * 60 + m
        assertTrue(DashLogic.inWindow("22:00", "07:00", at(23, 30)))
        assertTrue(DashLogic.inWindow("22:00", "07:00", at(6, 59)))
        assertFalse(DashLogic.inWindow("22:00", "07:00", at(7, 0)))
        assertFalse(DashLogic.inWindow("22:00", "07:00", at(14, 0)))
        assertTrue(DashLogic.inWindow("13:00", "14:00", at(13, 30)))
        assertFalse(DashLogic.inWindow("08:00", "08:00", at(8, 0)))
        assertFalse(DashLogic.inWindow("bad", "07:00", at(1, 0)))
        assertNull(DashLogic.minutesOf("24:00"))
    }

    @Test fun burnInDriftRepeatsEveryTenMinutesAndStaysSmall() {
        val offs = (0 until 10).map { DashLogic.burnInOffset(it, 10) }
        assertEquals(10, offs.toSet().size)
        assertTrue(offs.all { (x, y) -> kotlin.math.abs(x) <= 10 && kotlin.math.abs(y) <= 10 })
        assertEquals(DashLogic.burnInOffset(0), DashLogic.burnInOffset(10))
        assertEquals(DashLogic.burnInOffset(9), DashLogic.burnInOffset(-1))
    }

    @Test fun clockParts24And12Hour() {
        assertEquals("14:05" to "", DashLogic.clockParts(14, 5, false))
        assertEquals("2:05" to "PM", DashLogic.clockParts(14, 5, true))
        assertEquals("12:00" to "AM", DashLogic.clockParts(0, 0, true))
        assertEquals("09:30" to "", DashLogic.clockParts(9, 30, false))
    }

    @Test fun weatherCodes() {
        assertEquals(WeatherKind.CLEAR_NIGHT, DashLogic.wmoKind(0, isDay = false))
        assertEquals(WeatherKind.CLOUDY, DashLogic.wmoKind(3))
        assertEquals(WeatherKind.SNOW, DashLogic.wmoKind(75))
        assertEquals(WeatherKind.STORM, DashLogic.wmoKind(95))
        assertEquals(WeatherKind.RAIN, DashLogic.wmoKind(61))
    }

    @Test fun modesMatchLoyGifs() {
        assertEquals(DeskMode.ON_AIR, DeskMode.fromGif("/gifs/11_mode_on_air_meeting.gif"))
        assertNull(DeskMode.fromGif("/gifs/other.gif"))
        assertEquals(DeskMode.BREAK, DeskMode.fromId("break"))
    }
}
