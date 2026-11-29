package io.github.wahdanz.deskpanel.meeting

import io.github.wahdanz.deskpanel.data.TranscriptLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingSummarizerTest {

    @Test
    fun offlineSummaryExtractsDecisionsAndTodos() {
        val transcript = listOf(
            TranscriptLine(1_000L, "Welcome everyone to the sprint planning call."),
            TranscriptLine(2_000L, "We decided to ship the Android release on Friday."),
            TranscriptLine(3_000L, "Ahmed will send the release checklist before Thursday."),
            TranscriptLine(4_000L, "Please review the pull request for meeting notes today."),
            TranscriptLine(5_000L, "The main blocker is the flaky Bluetooth test."),
        )
        val manualNotes = """
            TODO: Update the changelog before tagging
            - [ ] Verify dark mode contrast on landscape phones
            Key goal: keep everything offline-first
        """.trimIndent()

        val result = MeetingSummarizer.summarizeOffline("Sprint Planning", transcript, manualNotes)

        assertEquals("offline", result.source)
        assertTrue(result.summary.contains("• "))
        assertTrue(result.summary.contains("ship the Android release on Friday"))
        assertTrue(result.todos.any { it.contains("Update the changelog", ignoreCase = true) })
        assertTrue(result.todos.any { it.contains("Verify dark mode contrast", ignoreCase = true) })
        assertTrue(result.todos.any { it.contains("send the release checklist", ignoreCase = true) })
        assertTrue(result.todos.any { it.contains("review the pull request", ignoreCase = true) })
    }

    @Test
    fun offlineSummaryHandlesEmptyInputGracefully() {
        val result = MeetingSummarizer.summarizeOffline("Empty", emptyList(), "   ")
        assertEquals("offline", result.source)
        assertTrue(result.summary.contains("No transcript"))
        assertTrue(result.todos.isEmpty())
    }

    @Test
    fun parseAiJsonStripsMarkdownFences() {
        val raw = """
            ```json
            {
              "summary": "• Agreed on Q4 roadmap\n• Launch set for Nov 15",
              "todos": ["Share roadmap deck", "Book QA review"]
            }
            ```
        """.trimIndent()

        val parsed = MeetingSummarizer.parseAiJson(raw)
        assertNotNull(parsed)
        assertTrue(parsed!!.first.contains("Agreed on Q4 roadmap"))
        assertEquals(listOf("Share roadmap deck", "Book QA review"), parsed.second)
    }

    @Test
    fun parseAiJsonReturnsNullOnInvalidPayload() {
        assertNull(MeetingSummarizer.parseAiJson("not json at all"))
        assertNull(MeetingSummarizer.parseAiJson("{}"))
    }
}
