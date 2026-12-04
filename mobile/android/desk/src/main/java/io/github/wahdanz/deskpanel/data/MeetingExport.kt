package io.github.wahdanz.deskpanel.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A saved meeting as Markdown or plain text, for the share sheet. */
object MeetingExport {
    enum class Format(val ext: String, val mime: String) {
        MARKDOWN("md", "text/markdown"),
        TEXT("txt", "text/plain"),
    }

    fun render(r: MeetingNoteRecord, format: Format, tz: TimeZone = TimeZone.getDefault()): String =
        if (format == Format.MARKDOWN) markdown(r, tz) else plain(r, tz)

    /** A safe file name: the title and start time, letters, digits and dashes only. */
    fun fileName(r: MeetingNoteRecord, format: Format, tz: TimeZone = TimeZone.getDefault()): String {
        val stamp = fmt("yyyy-MM-dd-HHmm", tz).format(Date(r.startedAt))
        val title = r.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "meeting" }
        return "$title-$stamp.${format.ext}"
    }

    private fun fmt(p: String, tz: TimeZone) = SimpleDateFormat(p, Locale.US).apply { timeZone = tz }

    private fun header(r: MeetingNoteRecord, tz: TimeZone): String {
        val start = fmt("EEE d MMM yyyy, HH:mm", tz).format(Date(r.startedAt))
        val mins = r.endedAt?.let { ((it - r.startedAt).coerceAtLeast(0) + 30_000) / 60_000 }
        return if (mins != null) "$start · $mins min" else start
    }

    /** Minutes:seconds from the meeting start; blank when the line has no time. */
    private fun offset(r: MeetingNoteRecord, ts: Long): String {
        if (ts < r.startedAt) return ""
        val s = (ts - r.startedAt) / 1000
        return "%02d:%02d".format(s / 60, s % 60)
    }

    private fun markdown(r: MeetingNoteRecord, tz: TimeZone) = buildString {
        appendLine("# ${r.title}")
        appendLine()
        appendLine(header(r, tz))
        if (r.summary.isNotBlank()) {
            appendLine(); appendLine("## Summary"); appendLine(); appendLine(r.summary.trim())
        }
        if (r.todos.isNotEmpty()) {
            appendLine(); appendLine("## To-dos"); appendLine()
            for (t in r.todos) appendLine("- [${if (t.done) "x" else " "}] ${t.text}")
        }
        if (r.manualNotes.isNotBlank()) {
            appendLine(); appendLine("## Notes"); appendLine(); appendLine(r.manualNotes.trim())
        }
        appendLine(); appendLine("## Transcript"); appendLine()
        if (r.transcript.isEmpty()) appendLine("_No transcript._")
        for (line in r.transcript) {
            val at = offset(r, line.ts)
            appendLine(if (at.isEmpty()) "- ${line.text}" else "- **[$at]** ${line.text}")
        }
    }

    private fun plain(r: MeetingNoteRecord, tz: TimeZone) = buildString {
        appendLine(r.title)
        appendLine(header(r, tz))
        if (r.summary.isNotBlank()) {
            appendLine(); appendLine("SUMMARY"); appendLine(r.summary.trim())
        }
        if (r.todos.isNotEmpty()) {
            appendLine(); appendLine("TO-DOS")
            for (t in r.todos) appendLine("${if (t.done) "[x]" else "[ ]"} ${t.text}")
        }
        if (r.manualNotes.isNotBlank()) {
            appendLine(); appendLine("NOTES"); appendLine(r.manualNotes.trim())
        }
        appendLine(); appendLine("TRANSCRIPT")
        for (line in r.transcript) {
            val at = offset(r, line.ts)
            appendLine(if (at.isEmpty()) line.text else "[$at] ${line.text}")
        }
    }
}
