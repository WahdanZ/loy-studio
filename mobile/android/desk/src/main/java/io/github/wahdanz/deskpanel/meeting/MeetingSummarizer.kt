package io.github.wahdanz.deskpanel.meeting

import io.github.wahdanz.deskpanel.data.TranscriptLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SummaryResult(
    val summary: String,
    val todos: List<String>,
    val source: String, // "offline", "gemini", "openai"
    val note: String? = null,
)

/**
 * Hybrid meeting summarizer & to-do extractor:
 * - Always works 100% offline with local extractive summary + action-item detection.
 * - Optionally upgrades to Gemini or OpenAI when the user sets an API key in Settings,
 *   automatically falling back to offline mode on any network or API error.
 */
object MeetingSummarizer {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val SUMMARY_KEYWORDS = listOf(
        "decided", "decision", "agreed", "agree", "plan", "deadline", "launch", "release",
        "goal", "problem", "issue", "blocker", "risk", "next step", "summary", "important",
        "confirm", "confirmed", "approved", "budget", "timeline", "milestone", "priority",
        "shipping", "deliver", "delivery", "target", "update", "status", "progress",
    )

    private val ACTION_PREFIX_REGEX = Regex(
        pattern = """^(?:[-*•]\s*)?(?:\[\s*]\s*)?(?:todo|to-do|to do|action item|action|task|follow[- ]?up)\s*:?\s*(.+)$""",
        option = RegexOption.IGNORE_CASE,
    )

    private val ACTION_PHRASE_REGEX = Regex(
        pattern = """\b(?:todo|to-do|to do|action item|follow up|need to|needs to|have to|has to|must|should|remember to|don't forget|make sure|let's|lets|i'll|we'll|will send|will share|will check|will fix|will update|will review|will schedule|will create|will prepare|can you|please send|please check|please review|please update|please share|assign to|assigned to)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val SENTENCE_SPLIT_REGEX = Regex("""(?<=[.!?])\s+|\n+""")

    suspend fun summarize(
        title: String,
        transcript: List<TranscriptLine>,
        manualNotes: String,
        provider: String,
        apiKey: String,
    ): SummaryResult = withContext(Dispatchers.IO) {
        val cleanProvider = provider.trim().lowercase()
        val cleanKey = apiKey.trim()
        val fullTranscript = transcript.joinToString("\n") { it.text.trim() }.trim()
        val cleanNotes = manualNotes.trim()

        if (fullTranscript.isEmpty() && cleanNotes.isEmpty()) {
            return@withContext SummaryResult(
                summary = "No transcript or notes captured yet.",
                todos = emptyList(),
                source = "offline",
            )
        }

        if (cleanKey.isNotEmpty() && (cleanProvider == "gemini" || cleanProvider == "openai")) {
            val aiResult = runCatching {
                when (cleanProvider) {
                    // The meeting title comes from the phone's calendar and never leaves the phone.
                    "gemini" -> callGemini(fullTranscript, cleanNotes, cleanKey)
                    "openai" -> callOpenAi(fullTranscript, cleanNotes, cleanKey)
                    else -> null
                }
            }
            val parsed = aiResult.getOrNull()
            if (parsed != null) {
                return@withContext SummaryResult(
                    summary = parsed.first,
                    todos = parsed.second,
                    source = cleanProvider,
                )
            }
            val offline = summarizeOffline(title, transcript, cleanNotes)
            val errMsg = aiResult.exceptionOrNull()?.message?.take(80)
            return@withContext offline.copy(
                note = "AI unavailable (${errMsg ?: "network error"}); used offline summary.",
            )
        }

        summarizeOffline(title, transcript, cleanNotes)
    }

    /** Pure Kotlin offline summary + action-item extractor (deterministic, unit-tested). */
    fun summarizeOffline(
        title: String,
        transcript: List<TranscriptLine>,
        manualNotes: String,
    ): SummaryResult {
        val transcriptSentences = transcript
            .flatMap { splitSentences(it.text) }
            .map { it.trim() }
            .filter { it.length >= 4 }

        val noteLines = manualNotes
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (transcriptSentences.isEmpty() && noteLines.isEmpty()) {
            return SummaryResult(
                summary = "No transcript or notes captured yet.",
                todos = emptyList(),
                source = "offline",
            )
        }

        // 1. Extract to-dos from manual notes first (explicit checkboxes / TODO lines), then transcript.
        val todos = linkedMapOf<String, String>() // normalized key -> display text
        for (line in noteLines) {
            val prefixed = ACTION_PREFIX_REGEX.find(line)
            if (prefixed != null) {
                val item = cleanTodoText(prefixed.groupValues[1])
                if (item.isNotEmpty()) todos.putIfAbsent(item.lowercase(), item)
            } else if (line.startsWith("- [ ]") || line.startsWith("[ ]") || ACTION_PHRASE_REGEX.containsMatchIn(line)) {
                val item = cleanTodoText(line)
                if (item.isNotEmpty()) todos.putIfAbsent(item.lowercase(), item)
            }
        }
        for (sentence in transcriptSentences) {
            val prefixed = ACTION_PREFIX_REGEX.find(sentence)
            if (prefixed != null) {
                val item = cleanTodoText(prefixed.groupValues[1])
                if (item.isNotEmpty()) todos.putIfAbsent(item.lowercase(), item)
            } else if (ACTION_PHRASE_REGEX.containsMatchIn(sentence)) {
                val item = cleanTodoText(sentence)
                if (item.isNotEmpty()) todos.putIfAbsent(item.lowercase(), item)
            }
        }

        // 2. Score sentences for extractive summary.
        val allCandidates = buildList {
            noteLines.forEachIndexed { idx, line ->
                val cleaned = line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
                if (cleaned.length >= 6) add(ScoredSentence(cleaned, idx, isManual = true, score = scoreSentence(cleaned, true, 0, 1)))
            }
            val n = transcriptSentences.size
            transcriptSentences.forEachIndexed { idx, s ->
                add(ScoredSentence(s, noteLines.size + idx, isManual = false, score = scoreSentence(s, false, idx, n)))
            }
        }

        val seenNorm = mutableSetOf<String>()
        val picked = allCandidates
            .sortedByDescending { it.score }
            .filter { seenNorm.add(it.text.lowercase()) }
            .take(5)
            .sortedBy { it.order }

        val summary = buildString {
            if (picked.isEmpty()) {
                append("Captured ${transcript.size} transcript line(s) for $title.")
            } else {
                for ((i, item) in picked.withIndex()) {
                    if (i > 0) append("\n")
                    append("• ")
                    append(item.text)
                }
            }
        }

        return SummaryResult(
            summary = summary,
            todos = todos.values.take(15).toList(),
            source = "offline",
        )
    }

    private data class ScoredSentence(
        val text: String,
        val order: Int,
        val isManual: Boolean,
        val score: Int,
    )

    private fun scoreSentence(text: String, isManual: Boolean, index: Int, total: Int): Int {
        var score = 0
        if (isManual) score += 25
        val words = text.split(Regex("\\s+")).size
        if (words in 6..35) score += 10 else if (words > 35) score += 5
        val lower = text.lowercase()
        for (kw in SUMMARY_KEYWORDS) {
            if (lower.contains(kw)) score += 12
        }
        if (ACTION_PHRASE_REGEX.containsMatchIn(text)) score += 6
        if (index == 0 || index == total - 1) score += 4
        return score
    }

    private fun splitSentences(text: String): List<String> =
        text.split(SENTENCE_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }

    private fun cleanTodoText(raw: String): String {
        var t = raw.trim()
        t = t.removePrefix("- [ ]").removePrefix("[ ]").removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
        if (t.length < 4) return ""
        return t.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }.take(180)
    }

    private fun buildPrompt(transcript: String, manualNotes: String): String = buildString {
        appendLine("You are a concise meeting assistant. Summarize the meeting and extract concrete action items (to-dos).")
        appendLine("Return ONLY valid JSON with this exact schema:")
        appendLine("""{"summary": "short bullet-point summary string using • bullets", "todos": ["action item 1", "action item 2"]}""")
        if (manualNotes.isNotBlank()) {
            appendLine()
            appendLine("Manual notes:")
            appendLine(manualNotes.take(4000))
        }
        if (transcript.isNotBlank()) {
            appendLine()
            appendLine("Transcript:")
            appendLine(transcript.take(12000))
        }
    }

    private fun callGemini(transcript: String, manualNotes: String, apiKey: String): Pair<String, List<String>>? {
        // The key goes in a header, not the URL (URLs end up in logs and proxies).
        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", buildPrompt(transcript, manualNotes))),
                    ),
                ),
            )
            put(
                "generationConfig",
                JSONObject().put("responseMimeType", "application/json"),
            )
        }
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Gemini HTTP ${resp.code}")
            val root = JSONObject(body)
            val text = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                .orEmpty()
            return parseAiJson(text)
        }
    }

    private fun callOpenAi(transcript: String, manualNotes: String, apiKey: String): Pair<String, List<String>>? {
        val payload = JSONObject().apply {
            put("model", "gpt-4o-mini")
            put("response_format", JSONObject().put("type", "json_object"))
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Return only valid JSON with keys summary (string) and todos (array of strings)."))
                    .put(JSONObject().put("role", "user").put("content", buildPrompt(transcript, manualNotes))),
            )
        }
        val req = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("OpenAI HTTP ${resp.code}")
            val root = JSONObject(body)
            val text = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                .orEmpty()
            return parseAiJson(text)
        }
    }

    /** Parse JSON returned by Gemini/OpenAI, stripping optional markdown code fences. */
    fun parseAiJson(raw: String): Pair<String, List<String>>? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (cleaned.isEmpty()) return null
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { JSONObject(cleaned.substring(start, end + 1)) }.getOrNull() ?: return null
        val summary = obj.optString("summary", "").trim()
        val todosArr = obj.optJSONArray("todos")
        val todos = buildList {
            if (todosArr != null) {
                for (i in 0 until todosArr.length()) {
                    val item = todosArr.optString(i, "").trim()
                    if (item.isNotEmpty()) add(item.take(180))
                }
            }
        }
        if (summary.isEmpty() && todos.isEmpty()) return null
        return summary.ifEmpty { "Meeting summarized." } to todos
    }
}
