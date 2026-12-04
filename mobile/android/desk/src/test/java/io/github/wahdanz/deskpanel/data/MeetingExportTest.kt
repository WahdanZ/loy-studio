package io.github.wahdanz.deskpanel.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class MeetingExportTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val start = 1_700_000_000_000L // Tue 14 Nov 2023, 22:13:20 UTC

    private val record = MeetingNoteRecord(
        id = "mtg_1",
        title = "Design Sync: Q4 / plans",
        startedAt = start,
        endedAt = start + 25 * 60_000L,
        transcript = listOf(TranscriptLine(start + 5_000, "Hello"), TranscriptLine(start + 65_000, "Next item"), TranscriptLine(0, "No time")),
        manualNotes = "Bring slides",
        summary = "We agreed.",
        todos = listOf(MeetingTodo(1, "Send notes"), MeetingTodo(2, "Book room", done = true)),
    )

    @Test
    fun markdownHasEverySectionInOrder() {
        val md = MeetingExport.render(record, MeetingExport.Format.MARKDOWN, utc)
        assertTrue(md.startsWith("# Design Sync: Q4 / plans\n\nTue 14 Nov 2023, 22:13 · 25 min\n"))
        val order = listOf("## Summary", "We agreed.", "## To-dos", "- [ ] Send notes", "- [x] Book room", "## Notes", "Bring slides", "## Transcript",
            "- **[00:05]** Hello", "- **[01:05]** Next item", "- No time")
        var at = -1
        for (part in order) {
            val i = md.indexOf(part)
            assertTrue("missing or out of order: $part", i > at)
            at = i
        }
    }

    @Test
    fun plainTextHasNoMarkdown() {
        val txt = MeetingExport.render(record, MeetingExport.Format.TEXT, utc)
        assertFalse(txt.contains("#"))
        assertFalse(txt.contains("**"))
        assertTrue(txt.contains("[01:05] Next item"))
        assertTrue(txt.contains("[x] Book room"))
    }

    @Test
    fun emptyMeetingSaysSoAndSkipsEmptySections() {
        val md = MeetingExport.render(MeetingNoteRecord("m", "Call", start), MeetingExport.Format.MARKDOWN, utc)
        assertTrue(md.contains("_No transcript._"))
        assertFalse(md.contains("## Summary"))
        assertFalse(md.contains("min"))
    }

    @Test
    fun fileNameIsSafe() {
        assertEquals("design-sync-q4-plans-2023-11-14-2213.md", MeetingExport.fileName(record, MeetingExport.Format.MARKDOWN, utc))
        assertEquals("meeting-2023-11-14-2213.txt", MeetingExport.fileName(record.copy(title = "../../"), MeetingExport.Format.TEXT, utc))
    }
}
