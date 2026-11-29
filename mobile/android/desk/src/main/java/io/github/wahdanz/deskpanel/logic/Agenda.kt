package io.github.wahdanz.deskpanel.logic

import java.util.Calendar

/** One meeting in the merged agenda, and which calendars have it. */
data class AgendaItem(
    val title: String,
    val begin: Long,
    val end: Long,
    val onPhone: Boolean,
    val onMac: Boolean,
) {
    val event: CalEvent get() = CalEvent(title, begin, end)

    /** "Phone", "Mac" or "Phone + Mac". */
    val source: String get() = when {
        onPhone && onMac -> "Phone + Mac"
        onMac -> "Mac"
        else -> "Phone"
    }
}

/**
 * Today's meetings from this phone's calendar and the Mac's, as one list sorted by start.
 * The merge runs on the phone, so the phone calendar never leaves it.
 */
object Agenda {
    /** Same title and a start this close means it is the same meeting in both calendars. */
    const val SAME_START_MS = 5 * 60_000L

    /** The Mac sends titles cut to 24 characters, so only that much is compared. */
    private const val TITLE_KEY_LEN = 24

    private fun key(title: String) = title.trim().lowercase().take(TITLE_KEY_LEN)

    /**
     * Timed meetings that have not ended, from both calendars, sorted by start. A Mac meeting with
     * the same title (ignoring case) and a start within 5 minutes of a phone meeting is shown once,
     * with the phone's full title. All-day events are left out. Null phone events = no permission.
     */
    fun merge(phone: List<CalEvent>?, mac: List<CalEvent>, now: Long): List<AgendaItem> {
        val out = phone.orEmpty()
            .filter { !it.allDay && it.end > now }
            .map { AgendaItem(it.title, it.begin, it.end, onPhone = true, onMac = false) }
            .toMutableList()
        for (m in mac) {
            if (m.allDay || m.end <= now || m.title.isBlank()) continue
            val i = out.indexOfFirst { it.onPhone && !it.onMac && key(it.title) == key(m.title) && kotlin.math.abs(it.begin - m.begin) <= SAME_START_MS }
            if (i >= 0) out[i] = out[i].copy(onMac = true)
            else out += AgendaItem(m.title, m.begin, m.end, onPhone = false, onMac = true)
        }
        return out.sortedWith(compareBy({ it.begin }, { it.title }))
    }

    /** Only the meetings that start before midnight tonight. */
    fun today(items: List<AgendaItem>, now: Long): List<AgendaItem> {
        val midnight = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return items.filter { it.begin < midnight }
    }

    /** What the meeting line says, from both calendars. */
    fun pick(items: List<AgendaItem>, now: Long): Meeting = DashLogic.pickMeeting(items.map { it.event }, now)
}
