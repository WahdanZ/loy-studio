package io.github.wahdanz.deskpanel.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class MeetingNotesStoreTest {

    @Test
    fun roundTripSavesAndLoadsMeetingRecords() {
        val dir = createTempDirectory("meeting_notes_test").toFile()
        try {
            val store = MeetingNotesStore(File(dir, "meeting_notes.json"))
            val r1 = MeetingNoteRecord(
                id = "mtg_1",
                title = "Design Sync",
                startedAt = 1_700_000_000_000L,
                endedAt = 1_700_000_600_000L,
                transcript = listOf(
                    TranscriptLine(1_700_000_010_000L, "Let's finalize the icon set."),
                    TranscriptLine(1_700_000_050_000L, "I'll share the Figma link after this call."),
                ),
                manualNotes = "TODO: Export SVG icons",
                summary = "• Finalized icon set",
                todos = listOf(
                    MeetingTodo(1L, "Export SVG icons", false),
                    MeetingTodo(2L, "Share Figma link", true),
                ),
                summarySource = "offline",
            )
            val r2 = MeetingNoteRecord(
                id = "mtg_2",
                title = "Standup",
                startedAt = 1_700_001_000_000L,
            )

            store.save(listOf(r1, r2))
            val loaded = store.load()

            assertEquals(2, loaded.size)
            // Newest first
            assertEquals("mtg_2", loaded[0].id)
            assertEquals("mtg_1", loaded[1].id)
            assertEquals(r1, loaded[1])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun keepsEveryMeetingNewestFirst() {
        val dir = createTempDirectory("meeting_notes_all").toFile()
        try {
            val store = MeetingNotesStore(File(dir, "meeting_notes.json"))
            store.save((1..120).map { i -> MeetingNoteRecord(id = "mtg_$i", title = "Meeting $i", startedAt = i * 1000L) })
            val loaded = store.load()
            assertEquals(120, loaded.size)
            assertEquals("mtg_120", loaded.first().id)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unreadableFileIsSetAsideNotOverwritten() {
        val dir = createTempDirectory("meeting_notes_bad").toFile()
        try {
            val file = File(dir, "meeting_notes.json").apply { writeText("[{\"id\":\"mtg_1\", broken") }
            val store = MeetingNotesStore(file)
            assertTrue(store.load().isEmpty())
            store.save(listOf(MeetingNoteRecord(id = "mtg_2", title = "New", startedAt = 2L)))
            val kept = dir.listFiles()!!.single { it.name.startsWith("meeting_notes.json.unreadable-") }
            assertEquals("[{\"id\":\"mtg_1\", broken", kept.readText())
            assertEquals(listOf("mtg_2"), store.load().map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }
}
