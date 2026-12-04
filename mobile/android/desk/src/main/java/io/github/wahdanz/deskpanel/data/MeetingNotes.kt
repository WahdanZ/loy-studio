package io.github.wahdanz.deskpanel.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class TranscriptLine(
    val ts: Long,
    val text: String,
)

data class MeetingTodo(
    val id: Long,
    val text: String,
    val done: Boolean = false,
)

data class MeetingNoteRecord(
    val id: String,
    val title: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val transcript: List<TranscriptLine> = emptyList(),
    val manualNotes: String = "",
    val summary: String = "",
    val todos: List<MeetingTodo> = emptyList(),
    val summarySource: String = "",
)

/**
 * Atomic JSON file store for meeting notes, transcripts, summaries, and to-do items.
 * Kept on-device in filesDir so large transcripts never bloat SharedPreferences.
 */
class MeetingNotesStore(
    private val file: File,
) {
    /**
     * Every saved meeting, newest first. A file that can't be read is set aside as
     * `meeting_notes.json.unreadable-<time>` so the next save never overwrites it.
     */
    fun load(): List<MeetingNoteRecord> {
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i -> parseRecord(arr.optJSONObject(i)) }
        } catch (_: Exception) {
            file.renameTo(File(file.parentFile, "${file.name}.unreadable-${System.currentTimeMillis()}"))
            emptyList()
        }
    }

    /** Keeps every meeting: one is only ever removed when the user deletes it. */
    fun save(records: List<MeetingNoteRecord>) {
        val arr = JSONArray()
        for (r in records.sortedByDescending { it.startedAt }) arr.put(toJson(r))
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(arr.toString(1), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString(1), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        fun toJson(r: MeetingNoteRecord): JSONObject = JSONObject().apply {
            put("id", r.id)
            put("title", r.title)
            put("startedAt", r.startedAt)
            if (r.endedAt != null) put("endedAt", r.endedAt)
            put("manualNotes", r.manualNotes)
            put("summary", r.summary)
            put("summarySource", r.summarySource)
            put(
                "transcript",
                JSONArray().apply {
                    for (line in r.transcript) {
                        put(JSONObject().put("ts", line.ts).put("text", line.text))
                    }
                },
            )
            put(
                "todos",
                JSONArray().apply {
                    for (todo in r.todos) {
                        put(JSONObject().put("id", todo.id).put("text", todo.text).put("done", todo.done))
                    }
                },
            )
        }

        fun parseRecord(obj: JSONObject?): MeetingNoteRecord? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            val transcriptArr = obj.optJSONArray("transcript")
            val transcript = buildList {
                if (transcriptArr != null) {
                    for (i in 0 until transcriptArr.length()) {
                        val item = transcriptArr.optJSONObject(i) ?: continue
                        val text = item.optString("text", "").trim()
                        if (text.isNotEmpty()) add(TranscriptLine(item.optLong("ts", 0L), text))
                    }
                }
            }
            val todosArr = obj.optJSONArray("todos")
            val todos = buildList {
                if (todosArr != null) {
                    for (i in 0 until todosArr.length()) {
                        val item = todosArr.optJSONObject(i) ?: continue
                        val text = item.optString("text", "").trim()
                        if (text.isNotEmpty()) add(MeetingTodo(item.optLong("id", i.toLong() + 1L), text, item.optBoolean("done", false)))
                    }
                }
            }
            return MeetingNoteRecord(
                id = id,
                title = obj.optString("title", "Meeting").ifBlank { "Meeting" },
                startedAt = obj.optLong("startedAt", 0L),
                endedAt = if (obj.has("endedAt") && !obj.isNull("endedAt")) obj.optLong("endedAt") else null,
                transcript = transcript,
                manualNotes = obj.optString("manualNotes", ""),
                summary = obj.optString("summary", ""),
                todos = todos,
                summarySource = obj.optString("summarySource", ""),
            )
        }
    }
}
