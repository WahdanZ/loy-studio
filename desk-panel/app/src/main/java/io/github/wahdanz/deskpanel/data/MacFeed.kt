package io.github.wahdanz.deskpanel.data

import org.json.JSONArray
import org.json.JSONObject

/** What the Mac hub (LOY Studio) pushes to this phone: POST /api/v1/feed (docs/display-api.md). */
data class MacFeed(
    val receivedAt: Long,
    val hub: String,
    val stats: MacStats?,
    val music: MacMusic?,
    val sessions: List<ClaudeSession>,
)

data class MacStats(val cpu: Int, val ram: Int, val battery: Int?, val charging: Boolean?, val diskFreeGb: Int?)

data class MacMusic(val app: String, val title: String, val artist: String, val playing: Boolean)

/** A Claude Code session on the Mac. Only the folder, branch and state: never the conversation. */
data class ClaudeSession(val project: String, val branch: String?, val status: String, val detail: String?, val minutesAgo: Int)

/** A Control deck button. The Mac decides what it does; the phone only sends the id back. */
data class DeckButton(val id: String, val label: String, val emoji: String)

object MacFeedJson {
    fun parse(j: JSONObject, now: Long): MacFeed = MacFeed(
        receivedAt = now,
        hub = j.str("hub").take(60).ifBlank { "Mac" },
        stats = j.optJSONObject("stats")?.let {
            MacStats(
                cpu = it.optInt("cpu").coerceIn(0, 100),
                ram = it.optInt("ram").coerceIn(0, 100),
                battery = if (it.has("battery") && !it.isNull("battery")) it.optInt("battery").coerceIn(0, 100) else null,
                charging = if (it.has("charging") && !it.isNull("charging")) it.optBoolean("charging") else null,
                diskFreeGb = if (it.has("diskFreeGb") && !it.isNull("diskFreeGb")) it.optInt("diskFreeGb") else null,
            )
        },
        music = j.optJSONObject("music")?.let {
            MacMusic(it.str("app").take(30), it.str("title").take(120), it.str("artist").take(120), it.optBoolean("playing"))
        }?.takeIf { it.title.isNotBlank() },
        sessions = j.optJSONArray("sessions").objects().take(8).map {
            ClaudeSession(
                project = it.str("project").take(60).ifBlank { "session" },
                branch = it.str("branch").take(60).ifBlank { null },
                status = it.str("status").take(20).ifBlank { "idle" },
                detail = it.str("detail").take(60).ifBlank { null },
                minutesAgo = it.optInt("minutesAgo").coerceAtLeast(0),
            )
        },
    )

    fun parseDeck(a: JSONArray?): List<DeckButton> = a.objects().take(24).mapNotNull {
        val id = it.optString("id").take(40)
        if (id.isBlank()) null else DeckButton(id, it.optString("label").take(24).ifBlank { id }, it.optString("emoji").take(4))
    }

    fun deckToJson(d: List<DeckButton>) = JSONArray(d.map { JSONObject().put("id", it.id).put("label", it.label).put("emoji", it.emoji) })

    /** optString, but JSON null is "" (optString returns the text "null"). */
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
