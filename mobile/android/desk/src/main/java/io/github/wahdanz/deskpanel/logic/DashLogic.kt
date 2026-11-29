package io.github.wahdanz.deskpanel.logic

import kotlin.math.ceil
import kotlin.math.max

/**
 * The pure parts of the dashboard (no Android, no network), ported from LOY Studio's
 * mobile/dashboard/logic.js so both behave the same. Unit tested in DashLogicTest.
 */
object DashLogic {

    /** Minutes since midnight for "HH:MM", or null. */
    fun minutesOf(hhmm: String?): Int? {
        val m = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(hhmm.orEmpty().trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h <= 23 && min <= 59) h * 60 + min else null
    }

    /** True when minuteOfDay is inside from..to; a window past midnight (22:00-07:00) works too. */
    fun inWindow(from: String?, to: String?, minuteOfDay: Int): Boolean {
        val f = minutesOf(from) ?: return false
        val t = minutesOf(to) ?: return false
        if (f == t) return false
        return if (f < t) minuteOfDay in f until t else minuteOfDay >= f || minuteOfDay < t
    }

    /**
     * What the meeting line says: keep the meeting in progress until it ends, then the next one.
     * All-day events never count. (Declined events are dropped when reading the calendar.)
     */
    fun pickMeeting(events: List<CalEvent>?, now: Long): Meeting {
        val timed = events.orEmpty().filter { !it.allDay && it.end > now }.sortedBy { it.begin }
        timed.firstOrNull { it.begin <= now }?.let { return Meeting.Now(it, minutesUntil(it.end, now)) }
        timed.firstOrNull { it.begin > now }?.let { return Meeting.Next(it, minutesUntil(it.begin, now)) }
        return Meeting.Free
    }

    private fun minutesUntil(t: Long, now: Long) = max(0, ceil((t - now) / 60_000.0).toInt())

    /** "in 5 min", "in 1 h 20 min", "in 3 h" */
    fun inMinutes(min: Int): String {
        if (min < 60) return "in $min min"
        val h = min / 60
        val m = min % 60
        return if (m != 0) "in $h h $m min" else "in $h h"
    }

    /** Open-Meteo WMO weather code -> look (same groups as LOY Studio's _wmo_to_kind). */
    fun wmoKind(code: Int, isDay: Boolean = true): WeatherKind = when (code) {
        0 -> if (isDay) WeatherKind.CLEAR_DAY else WeatherKind.CLEAR_NIGHT
        1, 2, 3, 45, 48 -> WeatherKind.CLOUDY
        71, 73, 75, 77, 85, 86 -> WeatherKind.SNOW
        95, 96, 99 -> WeatherKind.STORM
        else -> WeatherKind.RAIN
    }

    private val DRIFT_PATH = listOf(
        0 to 0, 1 to 0, 2 to 1, 1 to 2, 0 to 2, -1 to 1, -2 to 0, -1 to -1, 0 to -2, 1 to -1,
    )

    /**
     * Burn-in care: the whole dashboard drifts a few pixels each minute along a repeating path,
     * so nothing sits on the same pixels for hours. Returns (x, y) in dp.
     */
    fun burnInOffset(minuteOfDay: Int, range: Int = 10): Pair<Float, Float> {
        val n = DRIFT_PATH.size
        val (x, y) = DRIFT_PATH[((minuteOfDay % n) + n) % n]
        return (x * range / 2f) to (y * range / 2f)
    }

    /** ("14:05", "") or ("2:05", "PM") */
    fun clockParts(hour: Int, minute: Int, hour12: Boolean): Pair<String, String> {
        val mm = minute.toString().padStart(2, '0')
        if (!hour12) return "${hour.toString().padStart(2, '0')}:$mm" to ""
        val h = (hour % 12).let { if (it == 0) 12 else it }
        return "$h:$mm" to (if (hour < 12) "AM" else "PM")
    }
}

data class CalEvent(val title: String, val begin: Long, val end: Long, val allDay: Boolean = false)

sealed interface Meeting {
    data class Now(val event: CalEvent, val minutesLeft: Int) : Meeting
    data class Next(val event: CalEvent, val minutesUntil: Int) : Meeting
    data object Free : Meeting
}

enum class WeatherKind(val icon: String, val label: String) {
    CLEAR_DAY("☀️", "Clear"),
    CLEAR_NIGHT("🌙", "Clear"),
    CLOUDY("☁️", "Cloudy"),
    RAIN("🌧️", "Rain"),
    SNOW("❄️", "Snow"),
    STORM("⛈️", "Storm"),
}
