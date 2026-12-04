package io.github.wahdanz.deskpanel.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * One backup file for everything this app keeps that is worth moving to another install: settings,
 * desk layouts and deck, alerts and display settings, and every saved meeting.
 *
 * Secrets never go in: the Mac pairing token, saved Macs, API keys (all in the Keystore-backed vault)
 * and the Mac address that goes with them. After a restore the phone joins the Mac again. Speech
 * models stay out too (they are large and can be downloaded again).
 *
 * Pure logic (JSON in, JSON out) so it is unit-tested; [BackupIo] does the Android side.
 */
object AppBackup {
    const val FORMAT = "loy-backup"
    const val VERSION = 1
    const val MAX_BYTES = 64 * 1024 * 1024

    /** Logical store names, so a backup from the dev build restores into the main app and back. */
    const val DESK = "desk"
    val PREF_STORES = listOf(DESK, "alerts", "display", "updater")

    /** Keys that stay on the phone: secrets, and the Mac address that only works with them. */
    val EXCLUDED_KEYS = setOf("hubToken", "savedHubs", "meetingAiApiKey", "hubUrl")

    class Invalid(message: String) : Exception(message)

    data class Backup(
        val app: String,
        val appVersion: String,
        val createdAt: Long,
        val prefs: Map<String, Map<String, Any>>,
        val meetings: JSONArray,
    ) {
        val settingCount get() = prefs.values.sumOf { it.size }
        val meetingCount get() = meetings.length()
    }

    fun encode(
        app: String,
        appVersion: String,
        createdAt: Long,
        prefs: Map<String, Map<String, *>>,
        meetingsJson: String?,
    ): String {
        val p = JSONObject()
        for ((store, values) in prefs) {
            if (store !in PREF_STORES) continue
            val o = JSONObject()
            for ((k, v) in values.toSortedMap()) {
                if (k in EXCLUDED_KEYS) continue
                typed(v)?.let { o.put(k, it) }
            }
            p.put(store, o)
        }
        val meetings = meetingsJson?.takeIf { it.isNotBlank() }?.let { runCatching { JSONArray(it) }.getOrNull() } ?: JSONArray()
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("app", app)
            .put("appVersion", appVersion)
            .put("createdAt", createdAt)
            .put("prefs", p)
            .put("meetings", meetings)
            .toString(1)
    }

    /** Values keep their type, so an Int comes back as an Int and not a Long. */
    private fun typed(v: Any?): JSONObject? = when (v) {
        is Boolean -> JSONObject().put("t", "b").put("v", v)
        is Int -> JSONObject().put("t", "i").put("v", v)
        is Long -> JSONObject().put("t", "l").put("v", v)
        is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
        is String -> JSONObject().put("t", "s").put("v", v)
        is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
        else -> null
    }

    private fun untyped(o: JSONObject): Any? = when (o.optString("t")) {
        "b" -> o.optBoolean("v")
        "i" -> o.optInt("v")
        "l" -> o.optLong("v")
        "f" -> o.optDouble("v").toFloat()
        "s" -> o.optString("v")
        "ss" -> o.optJSONArray("v")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
        else -> null
    }

    fun decode(text: String): Backup {
        if (text.length > MAX_BYTES) throw Invalid("The file is too large to be a LOY backup")
        val o = runCatching { JSONObject(text) }.getOrNull() ?: throw Invalid("This is not a LOY backup file")
        if (o.optString("format") != FORMAT) throw Invalid("This is not a LOY backup file")
        val v = o.optInt("version", -1)
        if (v < 1) throw Invalid("This is not a LOY backup file")
        if (v > VERSION) throw Invalid("This backup was made by a newer LOY. Update the app first.")
        val prefs = mutableMapOf<String, Map<String, Any>>()
        val p = o.optJSONObject("prefs") ?: JSONObject()
        for (store in PREF_STORES) {
            val s = p.optJSONObject(store) ?: continue
            val m = mutableMapOf<String, Any>()
            for (k in s.keys()) {
                if (k in EXCLUDED_KEYS) continue
                val value = s.optJSONObject(k)?.let { untyped(it) } ?: continue
                m[k] = value
            }
            prefs[store] = m
        }
        val meetings = JSONArray()
        val raw = o.optJSONArray("meetings") ?: JSONArray()
        for (i in 0 until raw.length()) {
            val m = raw.optJSONObject(i) ?: continue
            if (m.optString("id").isNotBlank()) meetings.put(m)
        }
        return Backup(
            app = o.optString("app"),
            appVersion = o.optString("appVersion"),
            createdAt = o.optLong("createdAt"),
            prefs = prefs,
            meetings = meetings,
        )
    }

    /**
     * Meetings already on the phone stay; meetings from the backup are added. When both have the
     * same meeting, the phone's copy wins (it may have newer edits). Newest first.
     */
    fun mergeMeetings(currentJson: String?, incoming: JSONArray): String {
        val byId = LinkedHashMap<String, JSONObject>()
        for (i in 0 until incoming.length()) incoming.optJSONObject(i)?.let { byId[it.optString("id")] = it }
        val current = currentJson?.takeIf { it.isNotBlank() }?.let { runCatching { JSONArray(it) }.getOrNull() } ?: JSONArray()
        for (i in 0 until current.length()) current.optJSONObject(i)?.let { byId[it.optString("id")] = it }
        val out = JSONArray()
        byId.values.filter { it.optString("id").isNotBlank() }
            .sortedByDescending { it.optLong("startedAt") }
            .forEach { out.put(it) }
        return out.toString(1)
    }

    /**
     * What a store looks like after restore: keys that stay on the phone ([EXCLUDED_KEYS]) are kept,
     * everything else is replaced by the backup.
     */
    fun restoredStore(current: Map<String, *>, fromBackup: Map<String, Any>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in current) if (k in EXCLUDED_KEYS) out[k] = v
        for ((k, v) in fromBackup) if (k !in EXCLUDED_KEYS) out[k] = v
        return out
    }
}
