package io.github.wahdanz.deskpanel.hub

import androidx.compose.runtime.Immutable
import io.github.wahdanz.deskpanel.standby.TouchBarLayoutMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * P5 — Validated, persisted Deck Studio layout synchronized from the Mac hub.
 *
 * Security & correctness invariants:
 * - Every `deck.layout.sync` payload is validated before persistence or UI application.
 * - Forbidden/shell action IDs or malformed structures are rejected (`DeckApplyStatus.REJECTED`)
 *   and never overwrite the last-known-good layout.
 * - Presentation labels and slot order overlay ONLY server-authorized `SemanticActionItem`s;
 *   a synced layout can NEVER grant unauthorized actions or bypass `HubCapabilities`.
 */
enum class DeckApplyStatus(val wireValue: String) {
    PENDING("pending"),
    RECEIVED("received"),
    APPLIED("applied"),
    REJECTED("rejected"),
}

@Immutable
data class SyncedSlot(
    val slotId: String,
    val actionId: String?,
    val label: String,
    val icon: String,
    val span: Int = 1,
)

@Immutable
data class SyncedProfile(
    val profileId: String,
    val name: String,
    val bundleIds: List<String>,
    val priority: Int,
    val isFallback: Boolean,
    val layoutMode: TouchBarLayoutMode,
    val slots: List<SyncedSlot>,
    val pinned: List<SyncedSlot>,
)

@Immutable
data class SyncedDeckLayout(
    val revision: Int = 0,
    val profiles: Map<String, SyncedProfile> = emptyMap(),
    val displayRole: String? = null,
    val rawJson: String = "",
) {
    /** Resolve best matching profile for the active Mac foreground app bundle ID / profile ID. */
    fun resolveProfile(bundleId: String?, profileId: String?): SyncedProfile? {
        if (profiles.isEmpty()) return null
        val bid = bundleId?.trim()?.lowercase().orEmpty()
        if (bid.isNotEmpty()) {
            val matched = profiles.values
                .filter { p -> p.bundleIds.any { it.equals(bid, ignoreCase = true) } }
                .maxByOrNull { it.priority }
            if (matched != null) return matched
        }
        if (!profileId.isNullOrBlank()) {
            profiles[profileId]?.let { return it }
        }
        return profiles.values.firstOrNull { it.isFallback } ?: profiles["generic"] ?: profiles.values.firstOrNull()
    }

    /**
     * Order & label server-authorized actions according to the synced profile.
     * Never invents or enables actions that are not authorized in `authorizedActions`.
     */
    fun applyContextActions(
        profile: SyncedProfile?,
        authorizedActions: List<SemanticActionItem>,
    ): List<SemanticActionItem> {
        if (profile == null || profile.slots.isEmpty()) return authorizedActions
        val byId = authorizedActions.associateBy { it.actionId }
        val ordered = mutableListOf<SemanticActionItem>()
        val used = hashSetOf<String>()
        for (slot in profile.slots) {
            val aid = slot.actionId ?: continue
            val auth = byId[aid] ?: continue
            if (used.add(aid)) {
                ordered.add(
                    if (slot.label.isNotBlank()) auth.copy(label = slot.label) else auth,
                )
            }
        }
        // Append any remaining authorized actions not explicitly placed so controls are never silently lost
        for (act in authorizedActions) {
            if (act.actionId !in used) ordered.add(act)
        }
        return ordered
    }

    fun applyPinnedActions(
        profile: SyncedProfile?,
        authorizedContext: List<SemanticActionItem>,
        authorizedPinned: List<SemanticActionItem>,
        authorizedSystem: List<SemanticActionItem>,
    ): List<SemanticActionItem> {
        if (profile == null || profile.pinned.isEmpty()) return authorizedPinned
        val allAuth = (authorizedPinned + authorizedContext + authorizedSystem).associateBy { it.actionId }
        val result = mutableListOf<SemanticActionItem>()
        val seen = hashSetOf<String>()
        for (slot in profile.pinned) {
            val aid = slot.actionId ?: continue
            val auth = allAuth[aid] ?: continue
            if (seen.add(aid)) {
                result.add(if (slot.label.isNotBlank()) auth.copy(label = slot.label) else auth)
            }
        }
        return if (result.isNotEmpty()) result else authorizedPinned
    }
}

data class DeckApplyOutcome(
    val status: DeckApplyStatus,
    val revision: Int,
    val layout: SyncedDeckLayout? = null,
    val error: String? = null,
)

object SyncedDeckLayoutParser {
    private val FORBIDDEN_TOKENS = listOf("shell", "bash", "exec", "eval", "script", "raw_key", "keystroke", "agent.approve")
    private val VALID_MODES = setOf("touch_bar", "stream_deck", "expanded")
    private const val MAX_SLOTS_PER_PAGE = 16
    private const val MAX_PINNED = 6

    fun parseAndValidate(
        msg: JSONObject,
        currentRevision: Int = 0,
        allowRollbackToLowerRevision: Boolean = false,
    ): DeckApplyOutcome {
        val rev = msg.optInt("revision", 0)
        if (rev <= 0) {
            return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "invalid_revision")
        }
        if (!allowRollbackToLowerRevision && currentRevision > 0 && rev < currentRevision) {
            return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "stale_revision")
        }
        val profilesObj = msg.optJSONObject("profiles")
            ?: return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "missing_profiles")
        val keys = profilesObj.keys()
        val parsed = linkedMapOf<String, SyncedProfile>()
        while (keys.hasNext()) {
            val pid = keys.next()
            val pObj = profilesObj.optJSONObject(pid)
                ?: return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "invalid_profile:$pid")
            val modeRaw = pObj.optString("layout_mode", "stream_deck")
            if (modeRaw !in VALID_MODES) {
                return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "invalid_layout_mode:$modeRaw")
            }
            val pagesArr = pObj.optJSONArray("pages")
                ?: return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "missing_pages:$pid")
            if (pagesArr.length() == 0) {
                return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "empty_pages:$pid")
            }
            val firstPage = pagesArr.optJSONObject(0)
            val slotsArr = firstPage?.optJSONArray("slots") ?: JSONArray()
            val slots = parseSlots(slotsArr, MAX_SLOTS_PER_PAGE)
                ?: return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "unsafe_or_invalid_slots:$pid")
            val pinnedArr = pObj.optJSONArray("pinned") ?: JSONArray()
            val pinned = parseSlots(pinnedArr, MAX_PINNED)
                ?: return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "unsafe_or_invalid_pinned:$pid")

            val bundlesArr = pObj.optJSONArray("bundle_ids") ?: JSONArray()
            val bundles = mutableListOf<String>()
            for (i in 0 until bundlesArr.length()) {
                val b = bundlesArr.optString(i).trim()
                if (b.isNotEmpty()) bundles.add(b)
            }
            parsed[pid] = SyncedProfile(
                profileId = pid,
                name = pObj.optString("name", pid).take(48),
                bundleIds = bundles,
                priority = pObj.optInt("priority", 0),
                isFallback = pObj.optBoolean("is_fallback", false),
                layoutMode = TouchBarLayoutMode.fromKey(modeRaw),
                slots = slots,
                pinned = pinned,
            )
        }
        if (parsed.isEmpty()) {
            return DeckApplyOutcome(DeckApplyStatus.REJECTED, rev, error = "empty_profiles")
        }
        val devCfg = msg.optJSONObject("device_config")
        val role = devCfg?.optString("display_role")?.takeIf { it.isNotBlank() }
        val layout = SyncedDeckLayout(
            revision = rev,
            profiles = parsed,
            displayRole = role,
            rawJson = msg.toString(),
        )
        return DeckApplyOutcome(DeckApplyStatus.APPLIED, rev, layout = layout)
    }

    private fun parseSlots(arr: JSONArray, maxCount: Int): List<SyncedSlot>? {
        if (arr.length() > maxCount) return null
        val out = mutableListOf<SyncedSlot>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: return null
            if (s.has("command") || s.has("shell") || s.has("script")) return null
            val rawAid = if (s.isNull("action_id")) null else s.optString("action_id", "").trim().ifBlank { null }
            if (rawAid != null && FORBIDDEN_TOKENS.any { rawAid.lowercase().contains(it) }) {
                return null
            }
            out.add(
                SyncedSlot(
                    slotId = s.optString("slot_id", "s${i + 1}").take(24),
                    actionId = rawAid,
                    label = s.optString("label", "").take(32),
                    icon = s.optString("icon", "").take(24),
                    span = s.optInt("span", 1).coerceIn(1, 2),
                ),
            )
        }
        return out
    }

    fun restorePersisted(rawJson: String?): SyncedDeckLayout? {
        if (rawJson.isNullOrBlank()) return null
        return try {
            val outcome = parseAndValidate(JSONObject(rawJson), currentRevision = 0)
            if (outcome.status == DeckApplyStatus.APPLIED) outcome.layout else null
        } catch (_: Exception) {
            null
        }
    }
}
