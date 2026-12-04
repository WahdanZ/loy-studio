package io.github.wahdanz.deskpanel.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import io.github.wahdanz.deskpanel.security.SecureVault
import io.github.wahdanz.deskpanel.standby.DisplayRole
import io.github.wahdanz.deskpanel.standby.RoleMigration
import io.github.wahdanz.deskpanel.security.VaultHealth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

private const val PREMIUM_DISPLAY_UI_KEY = "premiumDisplayUi"
private const val ROLES_MIGRATED_KEY = "displayRolesV2"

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
    /** StandBy pages (comma-separated ids). Blank = the display preset's own pages. */
    val standbyPages: String = "",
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
    /** Display preset: "display" (glanceable, e.g. Galaxy A17) or "controller" (compact, e.g. Z Flip5). */
    val displayRole: String = "display",
    /** Shared room privacy: hide notification text, meeting titles, captions and the assistant. */
    val roomSafe: Boolean = false,
    /** P4: Orientation preference ("auto", "landscape", "portrait"). */
    val orientationMode: String = "auto",
    /** P4: Adaptive Touch Bar 2.0 layout ("touch_bar", "stream_deck", "expanded"). */
    val touchBarLayout: String = "stream_deck",
    /** P4: StandBy Clock style ("minimal", "editorial", "utility"). */
    val clockStyle: String = "minimal",
    /** P4: Premium Multi-Display Experience. Fresh LOY Next profiles start with it on. */
    val premiumDisplayUi: Boolean = false,
    /** Screen brightness override (-1 = follow Android system slider, 10..100 = explicit %). */
    val screenBrightnessPct: Int = -1,
)

class Prefs internal constructor(
    private val sp: SharedPreferences,
    private val vault: SecureVault,
    isNextFlavor: Boolean = false,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences(
            if (context.packageName.endsWith(".next")) "desk_panel_next" else "desk_panel",
            Context.MODE_PRIVATE,
        ),
        SecureVault.create(context),
        isNextFlavor = context.packageName.endsWith(".next"),
    )

    val vaultHealth: VaultHealth get() = vault.health

    init {
        val freshInstall = sp.all.isEmpty()
        // Persist the choice before migration can empty an initialized preference store.
        if (isNextFlavor && !sp.contains(PREMIUM_DISPLAY_UI_KEY)) {
            sp.edit().putBoolean(PREMIUM_DISPLAY_UI_KEY, sp.all.isEmpty()).apply()
        }

        // Safe, idempotent migration of sensitive credentials from plaintext SharedPreferences
        // into Android Keystore-backed SecureVault. Plaintext is removed ONLY after verified encryption.
        vault.migratePlaintextKey(sp, "hubToken")
        vault.migratePlaintextKey(sp, "savedHubs")
        vault.migratePlaintextKey(sp, "meetingAiApiKey")

        migrateDisplayRoles(freshInstall)
    }

    /** Once: the five older display roles become the Display / Controller presets (see [RoleMigration]). */
    private fun migrateDisplayRoles(freshInstall: Boolean) {
        if (sp.getBoolean(ROLES_MIGRATED_KEY, false)) return
        val edit = sp.edit().putBoolean(ROLES_MIGRATED_KEY, true)
        if (!freshInstall) {
            val r = RoleMigration.migrate(
                savedRole = sp.getString("displayRole", null),
                savedPages = sp.getString("standbyPages", null),
                premiumUi = sp.getBoolean(PREMIUM_DISPLAY_UI_KEY, false),
            )
            edit.putString("displayRole", r.role).putString("standbyPages", r.pages)
            if (r.roomSafe) edit.putBoolean("roomSafe", true)
        }
        edit.apply()
    }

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
            .remove("meetingAiApiKey")
            .putString("meetingSpeechLang", next.meetingSpeechLang.trim().take(20))
            .putBoolean("pixelLook", next.pixelLook)
            .putString("appearance", next.appearance.ifBlank { "dark" })
            .putString("standbyMode", next.standbyMode.ifBlank { "charging" })
            .putString("standbyClockFace", next.standbyClockFace.ifBlank { "digital" })
            .putString("standbyPages", next.standbyPages.trim())
            .putString("aiModelId", next.aiModelId.ifBlank { "whisper-base" })
            .putString("aiProfile", next.aiProfile.ifBlank { "balanced" })
            .putString("aiLanguage", next.aiLanguage.trim().take(10))
            .putString("aiBackend", next.aiBackend.ifBlank { "cpu" })
            .putBoolean("aiShareToNetwork", next.aiShareToNetwork)
            .putString("aiAudioSource", next.aiAudioSource.ifBlank { "builtin_mic" })
            .putString("displayRole", DisplayRole.fromKey(next.displayRole).key)
            .putBoolean("roomSafe", next.roomSafe)
            .putString("orientationMode", next.orientationMode.ifBlank { "auto" })
            .putString("touchBarLayout", next.touchBarLayout.ifBlank { "stream_deck" })
            .putString("clockStyle", next.clockStyle.ifBlank { "minimal" })
            .putBoolean(PREMIUM_DISPLAY_UI_KEY, next.premiumDisplayUi)
            .putInt("screenBrightnessPct", next.screenBrightnessPct)
            .apply()
        val apiKey = next.meetingAiApiKey.trim().take(256)
        if (apiKey.isEmpty()) vault.removeSecret("meetingAiApiKey") else vault.putSecret("meetingAiApiKey", apiKey)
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
            meetingAiApiKey = vault.getSecret("meetingAiApiKey") ?: d.meetingAiApiKey,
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
            displayRole = DisplayRole.fromKey(sp.getString("displayRole", d.displayRole)).key,
            roomSafe = sp.getBoolean("roomSafe", d.roomSafe),
            orientationMode = sp.getString("orientationMode", d.orientationMode) ?: d.orientationMode,
            touchBarLayout = sp.getString("touchBarLayout", d.touchBarLayout) ?: d.touchBarLayout,
            clockStyle = sp.getString("clockStyle", d.clockStyle) ?: d.clockStyle,
            premiumDisplayUi = sp.getBoolean(PREMIUM_DISPLAY_UI_KEY, d.premiumDisplayUi),
            screenBrightnessPct = sp.getInt("screenBrightnessPct", d.screenBrightnessPct),
        )
    }

    // --- the LOY Studio hub this phone joined (docs/desk-os.md & ADR-001) -----------------------
    var hubUrl: String?
        get() = sp.getString("hubUrl", null)
        set(value) = sp.edit().putString("hubUrl", value).apply()

    var hubToken: String?
        get() = vault.getSecret("hubToken")
        set(value) {
            sp.edit().remove("hubToken").apply()
            if (value == null) vault.removeSecret("hubToken") else vault.putSecret("hubToken", value)
        }

    data class SavedHub(
        val url: String,
        val name: String,
        val token: String,
        val spkiPin: String? = null,
        val nextSpkiPin: String? = null,
        val requireTls: Boolean = false,
    )

    /** Cached pairings per hub URL (encrypted in Keystore-backed SecureVault). */
    fun savedHubs(): List<SavedHub> = parse(vault.getSecret("savedHubs") ?: "[]") {
        SavedHub(
            url = it.getString("url"),
            name = it.optString("name", ""),
            token = it.getString("token"),
            spkiPin = it.optString("spkiPin", "").ifBlank { null },
            nextSpkiPin = it.optString("nextSpkiPin", "").ifBlank { null },
            requireTls = it.optBoolean("requireTls", false),
        )
    }

    fun savedHub(url: String?): SavedHub? {
        if (url.isNullOrBlank()) return null
        val clean = url.trim().trimEnd('/')
        return savedHubs().firstOrNull { it.url.equals(clean, ignoreCase = true) }
    }

    fun savedHubToken(url: String): String? = savedHub(url)?.token

    fun saveHubToken(
        url: String,
        name: String,
        token: String,
        spkiPin: String? = null,
        nextSpkiPin: String? = null,
        requireTls: Boolean = false,
    ) {
        val cleanUrl = url.trim().trimEnd('/')
        if (cleanUrl.isEmpty() || token.isEmpty()) return
        val existing = savedHub(cleanUrl)
        val effectivePin = spkiPin ?: existing?.spkiPin
        val effectiveNextPin = nextSpkiPin ?: existing?.nextSpkiPin
        // Never silently downgrade requireTls from true -> false for an existing securely paired hub.
        val effectiveTls = requireTls || (existing?.requireTls == true)
        val next = savedHubs().filterNot { it.url.equals(cleanUrl, ignoreCase = true) } +
            SavedHub(cleanUrl, name.trim().take(40), token, effectivePin, effectiveNextPin, effectiveTls)
        writeSavedHubs(next.takeLast(12))
    }

    fun updateHubNextSpkiPin(url: String?, nextSpki: String?) {
        val existing = savedHub(url) ?: return
        if (nextSpki != null && !nextSpki.startsWith("sha256/")) return
        val updated = existing.copy(nextSpkiPin = nextSpki)
        val next = savedHubs().filterNot { it.url.equals(existing.url, ignoreCase = true) } + updated
        writeSavedHubs(next.takeLast(12))
    }

    fun removeSavedHub(url: String?) {
        if (url.isNullOrBlank()) return
        val cleanUrl = url.trim().trimEnd('/')
        val next = savedHubs().filterNot { it.url.equals(cleanUrl, ignoreCase = true) }
        writeSavedHubs(next)
    }

    private fun writeSavedHubs(items: List<SavedHub>) {
        val serialized = JSONArray(items.map {
            JSONObject()
                .put("url", it.url)
                .put("name", it.name)
                .put("token", it.token)
                .put("requireTls", it.requireTls)
                .apply {
                    if (it.spkiPin != null) put("spkiPin", it.spkiPin)
                    if (it.nextSpkiPin != null) put("nextSpkiPin", it.nextSpkiPin)
                }
        }).toString()
        sp.edit().remove("savedHubs").apply()
        vault.putSecret("savedHubs", serialized)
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

    // --- PR 2A/2B Event Engine cursor persistence for reconnect recovery ----------------------
    var eventsCursor: Long
        get() = sp.getLong("eventsCursor", 0L)
        set(value) = sp.edit().putLong("eventsCursor", value).apply()

    var eventsEpoch: String?
        get() = sp.getString("eventsEpoch", null)
        set(value) = sp.edit().putString("eventsEpoch", value).apply()

    // --- P5 Synced Deck Studio layout persistence across app restarts -------------------------
    var syncedDeckLayoutJson: String?
        get() = sp.getString("syncedDeckLayoutJson", null)
        set(value) = sp.edit().putString("syncedDeckLayoutJson", value).apply()

    var syncedDeckRevision: Int
        get() = sp.getInt("syncedDeckRevision", 0)
        set(value) = sp.edit().putInt("syncedDeckRevision", value).apply()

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
