package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray
import org.json.JSONObject

/**
 * Server-authoritative capability permissions for this Android device (ADR-001).
 *
 * UI components hide or disable controls when the corresponding capability is absent,
 * while the Mac hub always enforces authorization server-side.
 * Never hardcoded to specific device models.
 */
data class HubCapabilities(
    val scopes: Set<String> = emptySet(),
    val privacyClass: String = PRIVACY_ROOM_SAFE,
    val secureTls: Boolean = false,
) {
    val canReadPersonal: Boolean get() = SCOPE_READ_PERSONAL in scopes
    val canControlScene: Boolean get() = SCOPE_CONTROL_SCENE in scopes
    val canControlDeck: Boolean get() = SCOPE_CONTROL_DECK in scopes
    val canRunDevTasks: Boolean get() = SCOPE_DEV_TASK_RUN in scopes
    val canPublishNotifications: Boolean get() = SCOPE_NOTIF_PUBLISH in scopes
    val canAckNotifications: Boolean get() = SCOPE_NOTIF_ACK in scopes || canReadPersonal
    val canDismissSourceNotifications: Boolean get() = SCOPE_NOTIF_DISMISS_SOURCE in scopes
    val isRemoteAdmin: Boolean get() = SCOPE_ADMIN_REMOTE in scopes
    val isRoomSafe: Boolean get() = privacyClass == PRIVACY_ROOM_SAFE || !canReadPersonal

    companion object {
        const val SCOPE_READ_ROOM_SAFE = "read.room_safe"
        const val SCOPE_READ_PERSONAL = "read.personal"
        const val SCOPE_CONTROL_SCENE = "control.scene"
        const val SCOPE_CONTROL_DECK = "control.deck"
        const val SCOPE_DEV_TASK_RUN = "developer.task.run"
        const val SCOPE_ADMIN_REMOTE = "admin.remote"
        const val SCOPE_NOTIF_PUBLISH = "notifications.publish"
        const val SCOPE_NOTIF_ACK = "notifications.ack"
        const val SCOPE_NOTIF_DISMISS_SOURCE = "notifications.dismiss_source"

        const val PRIVACY_ROOM_SAFE = "room_safe"
        const val PRIVACY_PERSONAL = "personal"

        /** Legacy v0 fallback (when hub security mode is disabled). */
        val LEGACY_DEFAULT = HubCapabilities(
            scopes = setOf(SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE, SCOPE_CONTROL_DECK),
            privacyClass = PRIVACY_PERSONAL,
            secureTls = false,
        )

        fun fromHelloAck(ack: JSONObject): HubCapabilities {
            val scopes = parseScopes(ack.optJSONArray("scopes"))
            val privacy = ack.optString("privacy_class", PRIVACY_ROOM_SAFE).ifBlank { PRIVACY_ROOM_SAFE }
            return HubCapabilities(
                scopes = scopes,
                privacyClass = privacy,
                secureTls = ack.optBoolean("tls", false),
            )
        }

        fun fromStateYou(you: JSONObject?, current: HubCapabilities): HubCapabilities {
            if (you == null) return current
            val arr = you.optJSONArray("scopes") ?: return current
            val scopes = parseScopes(arr)
            val privacy = you.optString("privacyClass", current.privacyClass).ifBlank { current.privacyClass }
            return current.copy(scopes = scopes, privacyClass = privacy)
        }

        private fun parseScopes(arr: JSONArray?): Set<String> {
            if (arr == null) return emptySet()
            return buildSet {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }
    }
}
