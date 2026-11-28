package io.github.wahdanz.deskpanel.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** Everything the user can change. Kept on the phone (SharedPreferences). */
data class DeskSettings(
    val city: String = "",
    val hour12: Boolean = false,
    /** "charging" or "always" */
    val keepAwake: String = "charging",
    val nightDim: Boolean = true,
    val nightFrom: String = "22:00",
    val nightTo: String = "07:00",
    /** Switch every display to ON AIR while a meeting runs, then back. */
    val autoOnAir: Boolean = true,
    /** Serve the Wi-Fi Display API so other apps can add this phone as a display. */
    val serverEnabled: Boolean = false,
    val deviceName: String = Build.MODEL ?: "Android phone",
    /** Volume up/down move between dashboard pages (like PhoneBox). */
    val volumeKeysPages: Boolean = true,
    val focusMinutes: Int = 25,
    val breakMinutes: Int = 5,
)

/** A display this phone controls over Wi-Fi (another Desk Panel, or anything with the same API). */
data class RemoteDisplayConfig(val id: String, val name: String, val baseUrl: String, val token: String)

/** An app that paired with this phone's Wi-Fi Display API. */
data class PairedClient(val name: String, val token: String, val pairedAt: Long)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("desk_panel", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<DeskSettings> = _settings

    fun update(change: (DeskSettings) -> DeskSettings) {
        val next = change(_settings.value)
        sp.edit()
            .putString("city", next.city.trim().take(60))
            .putBoolean("hour12", next.hour12)
            .putString("keepAwake", next.keepAwake)
            .putBoolean("nightDim", next.nightDim)
            .putString("nightFrom", next.nightFrom)
            .putString("nightTo", next.nightTo)
            .putBoolean("autoOnAir", next.autoOnAir)
            .putBoolean("serverEnabled", next.serverEnabled)
            .putString("deviceName", next.deviceName.trim().take(40))
            .putBoolean("volumeKeysPages", next.volumeKeysPages)
            .putInt("focusMinutes", next.focusMinutes.coerceIn(1, 120))
            .putInt("breakMinutes", next.breakMinutes.coerceIn(1, 60))
            .apply()
        _settings.value = readSettings()
    }

    private fun readSettings(): DeskSettings {
        val d = DeskSettings()
        return DeskSettings(
            city = sp.getString("city", d.city) ?: d.city,
            hour12 = sp.getBoolean("hour12", d.hour12),
            keepAwake = sp.getString("keepAwake", d.keepAwake) ?: d.keepAwake,
            nightDim = sp.getBoolean("nightDim", d.nightDim),
            nightFrom = sp.getString("nightFrom", d.nightFrom) ?: d.nightFrom,
            nightTo = sp.getString("nightTo", d.nightTo) ?: d.nightTo,
            autoOnAir = sp.getBoolean("autoOnAir", d.autoOnAir),
            serverEnabled = sp.getBoolean("serverEnabled", d.serverEnabled),
            deviceName = (sp.getString("deviceName", d.deviceName) ?: d.deviceName).ifBlank { d.deviceName },
            volumeKeysPages = sp.getBoolean("volumeKeysPages", d.volumeKeysPages),
            focusMinutes = sp.getInt("focusMinutes", d.focusMinutes),
            breakMinutes = sp.getInt("breakMinutes", d.breakMinutes),
        )
    }

    // --- displays this phone controls ---------------------------------------------------------
    var remoteDisplays: List<RemoteDisplayConfig>
        get() = parse(sp.getString("remoteDisplays", "[]")) {
            RemoteDisplayConfig(it.getString("id"), it.getString("name"), it.getString("baseUrl"), it.getString("token"))
        }
        set(value) = sp.edit().putString("remoteDisplays", JSONArray(value.map {
            JSONObject().put("id", it.id).put("name", it.name).put("baseUrl", it.baseUrl).put("token", it.token)
        }).toString()).apply()

    // --- apps that may control this phone -----------------------------------------------------
    var pairedClients: List<PairedClient>
        get() = parse(sp.getString("pairedClients", "[]")) {
            PairedClient(it.getString("name"), it.getString("token"), it.optLong("pairedAt"))
        }
        set(value) = sp.edit().putString("pairedClients", JSONArray(value.map {
            JSONObject().put("name", it.name).put("token", it.token).put("pairedAt", it.pairedAt)
        }).toString()).apply()

    /** The 6-digit code another app types to pair. A new one after every pairing. */
    val pairingCode: String
        get() = sp.getString("pairingCode", null) ?: newPairingCode()

    fun newPairingCode(): String {
        val code = (SecureRandom().nextInt(900_000) + 100_000).toString()
        sp.edit().putString("pairingCode", code).apply()
        return code
    }

    // --- the LOY Studio hub this phone joined (docs/desk-os.md) ---------------------------------
    var hubUrl: String?
        get() = sp.getString("hubUrl", null)
        set(value) = sp.edit().putString("hubUrl", value).apply()

    var hubToken: String?
        get() = sp.getString("hubToken", null)
        set(value) = sp.edit().putString("hubToken", value).apply()

    var lastMode: String?
        get() = sp.getString("lastMode", null)
        set(value) = sp.edit().putString("lastMode", value).apply()

    // --- what the Mac hub chose to show (null = this phone's own default) ----------------------
    var layoutCards: Set<String>?
        get() = sp.getString("layoutCards", null)?.let { j -> parse(j) { it.getString("id") }.toSet() }
        set(value) = sp.edit().putString("layoutCards", value?.let { v -> JSONArray(v.map { JSONObject().put("id", it) }).toString() }).apply()

    var deck: List<DeckButton>
        get() = MacFeedJson.parseDeck(runCatching { JSONArray(sp.getString("deck", "[]")) }.getOrNull())
        set(value) = sp.edit().putString("deck", MacFeedJson.deckToJson(value).toString()).apply()

    // --- notes and pomodoro ------------------------------------------------------------------
    var notes: List<NoteItem>
        get() = parse(sp.getString("notes", "[]")) { NoteItem(it.getLong("id"), it.getString("text"), it.optBoolean("done")) }
        set(value) = sp.edit().putString("notes", JSONArray(value.map {
            JSONObject().put("id", it.id).put("text", it.text).put("done", it.done)
        }).toString()).apply()

    var pomodoro: Pomodoro
        get() = Pomodoro(
            runCatching { Pomodoro.Phase.valueOf(sp.getString("pomoPhase", "IDLE")!!) }.getOrDefault(Pomodoro.Phase.IDLE),
            sp.getLong("pomoEndsAt", 0L),
        )
        set(value) = sp.edit().putString("pomoPhase", value.phase.name).putLong("pomoEndsAt", value.endsAt).apply()

    private fun <T> parse(json: String?, item: (JSONObject) -> T): List<T> = try {
        val arr = JSONArray(json ?: "[]")
        (0 until arr.length()).map { item(arr.getJSONObject(it)) }
    } catch (_: Exception) {
        emptyList()
    }
}
