package io.github.wahdanz.deskpanel.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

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
    val deviceName: String = Build.MODEL ?: "Android phone",
    /** Volume up/down move between dashboard pages (like PhoneBox). */
    val volumeKeysPages: Boolean = true,
    val focusMinutes: Int = 25,
    val breakMinutes: Int = 5,
    /** "display", "remote", "host", or null on a fresh install. */
    val role: String? = null,
    /** When role = host, also show the desk dashboard on this phone (default on). */
    val hostShowDesk: Boolean = true,
    /** Show a one-tap "Record meeting" prompt when a meeting starts (never records silently). */
    val meetingPromptOnStart: Boolean = true,
    /** "offline", "gemini", or "openai" for meeting summary & to-do extraction. */
    val meetingAiProvider: String = "offline",
    /** Optional API key for Gemini or OpenAI; stays on this phone. */
    val meetingAiApiKey: String = "",
    /** Optional BCP-47 speech recognition language (e.g. "en-US"); blank = device default. */
    val meetingSpeechLang: String = "",
    /** Retro LED-style desk screen with pixel clock. */
    val pixelLook: Boolean = false,
    /** Track 01/03 appearance: "dark", "light", "red_night", or "adaptive". */
    val appearance: String = "dark",
    /** Track 03 StandBy activation: "charging", "always", or "off". */
    val standbyMode: String = "charging",
    /** Track 03 StandBy clock face: "digital", "pixel", "analog", "dual". */
    val standbyClockFace: String = "digital",
    /** Track 03 enabled StandBy pages (comma-separated). Default: clock,today,deck. */
    val standbyPages: String = "clock,today,deck",
    /** LOY Intelligence: active local ASR model id (e.g. whisper-base). */
    val aiModelId: String = "whisper-base",
    /** LOY Intelligence: adaptive performance profile ("efficiency", "balanced", "quality"). */
    val aiProfile: String = "balanced",
    /** LOY Intelligence: language code ("", "en", "de", "ar"). Empty = auto-detect. */
    val aiLanguage: String = "",
    /** LOY Intelligence: inference backend ("cpu", "nnapi"). */
    val aiBackend: String = "cpu",
    /** LOY Intelligence: explicit user consent to share live captions over local Desk OS network (OFF by default). */
    val aiShareToNetwork: Boolean = false,
    /** LOY Intelligence: audio input ("builtin_mic" or "bluetooth_mic"). */
    val aiAudioSource: String = "builtin_mic",
)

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
            .putString("deviceName", next.deviceName.trim().take(40))
            .putBoolean("volumeKeysPages", next.volumeKeysPages)
            .putInt("focusMinutes", next.focusMinutes.coerceIn(1, 120))
            .putInt("breakMinutes", next.breakMinutes.coerceIn(1, 60))
            .apply { if (next.role == null) remove("role") else putString("role", next.role) }
            .putBoolean("hostShowDesk", next.hostShowDesk)
            .putBoolean("meetingPromptOnStart", next.meetingPromptOnStart)
            .putString("meetingAiProvider", next.meetingAiProvider.ifBlank { "offline" })
            .putString("meetingAiApiKey", next.meetingAiApiKey.trim().take(256))
            .putString("meetingSpeechLang", next.meetingSpeechLang.trim().take(20))
            .putBoolean("pixelLook", next.pixelLook)
            .putString("appearance", next.appearance.ifBlank { "dark" })
            .putString("standbyMode", next.standbyMode.ifBlank { "charging" })
            .putString("standbyClockFace", next.standbyClockFace.ifBlank { "digital" })
            .putString("standbyPages", next.standbyPages.ifBlank { "clock,today,deck" })
            .putString("aiModelId", next.aiModelId.ifBlank { "whisper-base" })
            .putString("aiProfile", next.aiProfile.ifBlank { "balanced" })
            .putString("aiLanguage", next.aiLanguage.trim().take(10))
            .putString("aiBackend", next.aiBackend.ifBlank { "cpu" })
            .putBoolean("aiShareToNetwork", next.aiShareToNetwork)
            .putString("aiAudioSource", next.aiAudioSource.ifBlank { "builtin_mic" })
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
            deviceName = (sp.getString("deviceName", d.deviceName) ?: d.deviceName).ifBlank { d.deviceName },
            volumeKeysPages = sp.getBoolean("volumeKeysPages", d.volumeKeysPages),
            focusMinutes = sp.getInt("focusMinutes", d.focusMinutes),
            breakMinutes = sp.getInt("breakMinutes", d.breakMinutes),
            role = sp.getString("role", null),
            hostShowDesk = sp.getBoolean("hostShowDesk", d.hostShowDesk),
            meetingPromptOnStart = sp.getBoolean("meetingPromptOnStart", d.meetingPromptOnStart),
            meetingAiProvider = sp.getString("meetingAiProvider", d.meetingAiProvider) ?: d.meetingAiProvider,
            meetingAiApiKey = sp.getString("meetingAiApiKey", d.meetingAiApiKey) ?: d.meetingAiApiKey,
            meetingSpeechLang = sp.getString("meetingSpeechLang", d.meetingSpeechLang) ?: d.meetingSpeechLang,
            pixelLook = sp.getBoolean("pixelLook", d.pixelLook),
            appearance = sp.getString("appearance", d.appearance) ?: d.appearance,
            standbyMode = sp.getString("standbyMode", d.standbyMode) ?: d.standbyMode,
            standbyClockFace = sp.getString("standbyClockFace", d.standbyClockFace) ?: d.standbyClockFace,
            standbyPages = sp.getString("standbyPages", d.standbyPages) ?: d.standbyPages,
            aiModelId = sp.getString("aiModelId", d.aiModelId) ?: d.aiModelId,
            aiProfile = sp.getString("aiProfile", d.aiProfile) ?: d.aiProfile,
            aiLanguage = sp.getString("aiLanguage", d.aiLanguage) ?: d.aiLanguage,
            aiBackend = sp.getString("aiBackend", d.aiBackend) ?: d.aiBackend,
            aiShareToNetwork = sp.getBoolean("aiShareToNetwork", d.aiShareToNetwork),
            aiAudioSource = sp.getString("aiAudioSource", d.aiAudioSource) ?: d.aiAudioSource,
        )
    }

    // --- the LOY Studio hub this phone joined (docs/desk-os.md) ---------------------------------
    var hubUrl: String?
        get() = sp.getString("hubUrl", null)
        set(value) = sp.edit().putString("hubUrl", value).apply()

    var hubToken: String?
        get() = sp.getString("hubToken", null)
        set(value) = sp.edit().putString("hubToken", value).apply()

    data class SavedHub(val url: String, val name: String, val token: String)

    /** Cached pairings per hub URL so switching between previously paired devices is 1-tap. */
    fun savedHubs(): List<SavedHub> = parse(sp.getString("savedHubs", "[]")) {
        SavedHub(it.getString("url"), it.optString("name", ""), it.getString("token"))
    }

    fun savedHubToken(url: String): String? =
        savedHubs().firstOrNull { it.url.equals(url.trimEnd('/'), ignoreCase = true) }?.token

    fun saveHubToken(url: String, name: String, token: String) {
        val cleanUrl = url.trim().trimEnd('/')
        if (cleanUrl.isEmpty() || token.isEmpty()) return
        val next = savedHubs().filterNot { it.url.equals(cleanUrl, ignoreCase = true) } +
            SavedHub(cleanUrl, name.trim().take(40), token)
        sp.edit().putString("savedHubs", JSONArray(next.takeLast(12).map {
            JSONObject().put("url", it.url).put("name", it.name).put("token", it.token)
        }).toString()).apply()
    }

    fun removeSavedHub(url: String?) {
        if (url.isNullOrBlank()) return
        val cleanUrl = url.trim().trimEnd('/')
        val next = savedHubs().filterNot { it.url.equals(cleanUrl, ignoreCase = true) }
        sp.edit().putString("savedHubs", JSONArray(next.map {
            JSONObject().put("url", it.url).put("name", it.name).put("token", it.token)
        }).toString()).apply()
    }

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
