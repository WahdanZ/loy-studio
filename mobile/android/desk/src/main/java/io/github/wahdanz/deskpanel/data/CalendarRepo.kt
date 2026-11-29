package io.github.wahdanz.deskpanel.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Instances
import io.github.wahdanz.deskpanel.logic.CalEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Meetings from the phone's own calendar. The data never leaves the phone. */
class CalendarRepo(private val context: Context) {

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Events that started up to 12 h ago (may still run) through `hours` from now. Null = no permission. */
    suspend fun upcoming(hours: Int = 24): List<CalEvent>? {
        if (!hasPermission()) return null
        return withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val uri = Instances.CONTENT_URI.buildUpon()
                .appendPath((now - 12 * HOUR).toString())
                .appendPath((now + hours.coerceIn(1, 72) * HOUR).toString())
                .build()
            val cols = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.SELF_ATTENDEE_STATUS)
            val out = mutableListOf<CalEvent>()
            try {
                context.contentResolver.query(uri, cols, "${Instances.VISIBLE} = 1", null, "${Instances.BEGIN} ASC")?.use { c ->
                    while (c.moveToNext() && out.size < 50) {
                        if (c.getInt(4) == Attendees.ATTENDEE_STATUS_DECLINED) continue
                        val end = c.getLong(2)
                        if (end <= now) continue
                        out += CalEvent(
                            title = c.getString(0)?.ifBlank { null } ?: "(no title)",
                            begin = c.getLong(1),
                            end = end,
                            allDay = c.getInt(3) == 1,
                        )
                    }
                }
            } catch (_: SecurityException) {
                return@withContext null
            }
            out
        }
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
