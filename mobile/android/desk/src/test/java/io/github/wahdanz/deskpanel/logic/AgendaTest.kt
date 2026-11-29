package io.github.wahdanz.deskpanel.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AgendaTest {
    private val now = Calendar.getInstance().apply {
        set(2026, Calendar.NOVEMBER, 30, 10, 0, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val min = 60_000L

    private fun ev(title: String, startMin: Int, lenMin: Int = 30, allDay: Boolean = false) =
        CalEvent(title, now + startMin * min, now + (startMin + lenMin) * min, allDay)

    @Test
    fun sameMeetingInBothCalendarsIsShownOnce() {
        val phone = listOf(ev("Weekly Planning with the design team", 60))
        val mac = listOf(ev("weekly planning with the", 62)) // Mac titles are cut to 24 characters
        val got = Agenda.merge(phone, mac, now)
        assertEquals(1, got.size)
        assertEquals("Weekly Planning with the design team", got[0].title)
        assertEquals("Phone + Mac", got[0].source)
    }

    @Test
    fun differentMeetingsAreKeptAndSorted() {
        val phone = listOf(ev("Dentist", 120), ev("Standup", 30))
        val mac = listOf(ev("Standup", 45), ev("Retro", 90)) // Standup 15 min apart: not the same one
        val got = Agenda.merge(phone, mac, now)
        assertEquals(listOf("Standup", "Standup", "Retro", "Dentist"), got.map { it.title })
        assertEquals(listOf("Phone", "Mac", "Mac", "Phone"), got.map { it.source })
    }

    @Test
    fun endedAllDayAndUntitledAreLeftOut() {
        val phone = listOf(ev("Holiday", -600, 1440, allDay = true), ev("Done", -60, 30), ev("Running", -10, 30))
        val mac = listOf(ev("", 20), ev("Old", -90, 30))
        assertEquals(listOf("Running"), Agenda.merge(phone, mac, now).map { it.title })
    }

    @Test
    fun noPhonePermissionStillShowsTheMac() {
        val got = Agenda.merge(null, listOf(ev("Retro", 30)), now)
        assertEquals(listOf("Retro" to "Mac"), got.map { it.title to it.source })
        val m = Agenda.pick(got, now)
        assertTrue(m is Meeting.Next && m.event.title == "Retro" && m.minutesUntil == 30)
    }

    @Test
    fun meetingLinePicksTheRunningOneFromEitherCalendar() {
        val got = Agenda.merge(listOf(ev("Lunch", 120)), listOf(ev("Planning", -5, 30)), now)
        val m = Agenda.pick(got, now)
        assertTrue(m is Meeting.Now && m.event.title == "Planning" && m.minutesLeft == 25)
    }

    @Test
    fun todayStopsAtMidnight() {
        val got = Agenda.merge(listOf(ev("Late call", 13 * 60), ev("Tomorrow", 15 * 60)), emptyList(), now)
        assertEquals(listOf("Late call"), Agenda.today(got, now).map { it.title })
    }
}
