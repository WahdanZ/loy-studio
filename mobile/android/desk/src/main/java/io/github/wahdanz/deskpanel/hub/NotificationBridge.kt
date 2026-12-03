package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray
import org.json.JSONObject

/**
 * Source-side privacy policy & payload minimization for opt-in Android notification sharing (P3A / ADR-004).
 *
 * Defaults strictly to OFF (`enabled = false`, `allowedPackages = emptySet()`).
 * Sensitive content (OTP/2FA codes, passwords, payment/card numbers) is redacted on-device
 * BEFORE any LAN transmission.
 */
data class NotificationSharingPolicy(
    val enabled: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
    val previewPackages: Set<String> = emptySet(),
    val allowSourceDismiss: Boolean = false,
)

data class InboxNotificationItem(
    val notificationId: String,
    val source: String,
    val category: String,
    val title: String,
    val subtitle: String,
    val state: String,
    val acknowledged: Boolean,
    val routingMode: String = "redacted",
    val priority: String = "normal",
    val sourceUnavailable: Boolean = false,
    val dismissSourcePending: Boolean = false,
    val canDismissSource: Boolean = false,
    val updatedAt: Long = 0L,
) {
    val appLabel: String
        get() = if (source.startsWith("android:")) source.substringAfterLast('.') else source.ifBlank { "LOY" }
}

data class NotificationInboxState(
    val privacyClass: String = "room_safe",
    val unreadCount: Int = 0,
    val totalActive: Int = 0,
    val loyFocusActive: Boolean = false,
    val osFocusStatus: String = "unknown",
    val highestPriority: InboxNotificationItem? = null,
    val items: List<InboxNotificationItem> = emptyList(),
    val history: List<InboxNotificationItem> = emptyList(),
) {
    fun filteredItems(
        showHistory: Boolean = false,
        filter: String = "all",
        query: String = "",
    ): List<InboxNotificationItem> {
        val base = if (showHistory) history else items
        val q = query.trim().lowercase()
        return base.filter { item ->
            val matchFilter = when (filter) {
                "unread" -> !item.acknowledged
                "developer" -> item.category == "developer"
                "android" -> item.source.startsWith("android:")
                else -> true
            }
            val matchQuery = q.isEmpty() ||
                "${item.title} ${item.subtitle} ${item.source} ${item.category}".lowercase().contains(q)
            matchFilter && matchQuery
        }
    }

    companion object {
        private fun parseItem(o: JSONObject): InboxNotificationItem? {
            val nid = o.optString("notification_id").trim()
            if (nid.isEmpty()) return null
            return InboxNotificationItem(
                notificationId = nid,
                source = o.optString("source"),
                category = o.optString("category").ifBlank { "notification" },
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                state = o.optString("state").ifBlank { "received" },
                acknowledged = o.optBoolean("acknowledged", false),
                routingMode = o.optString("routing_mode").ifBlank { "redacted" },
                priority = o.optString("priority").ifBlank { "normal" },
                sourceUnavailable = o.optBoolean("source_unavailable", false),
                dismissSourcePending = o.optBoolean("dismiss_source_pending", false),
                canDismissSource = o.optBoolean("can_dismiss_source", false),
                updatedAt = o.optLong("updated_at", 0L),
            )
        }

        private fun parseList(arr: JSONArray?): List<InboxNotificationItem> {
            if (arr == null) return emptyList()
            val out = ArrayList<InboxNotificationItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseItem(o)?.let(out::add)
            }
            return out
        }

        fun fromJson(msg: JSONObject): NotificationInboxState {
            val items = parseList(msg.optJSONArray("items"))
            val history = parseList(msg.optJSONArray("history"))
            val highest = msg.optJSONObject("highest_priority")?.let(::parseItem)
            return NotificationInboxState(
                privacyClass = msg.optString("privacy_class").ifBlank { "room_safe" },
                unreadCount = msg.optInt("unread_count", 0),
                totalActive = msg.optInt("total_active", items.size),
                loyFocusActive = msg.optBoolean("loy_focus_active", false),
                osFocusStatus = msg.optString("os_focus_status").ifBlank { "unknown" },
                highestPriority = highest,
                items = items,
                history = history,
            )
        }
    }
}

object NotificationBridge {
    val LOY_SELF_PACKAGES = setOf(
        "io.github.wahdanz.loystudio",
        "io.github.wahdanz.deskpanel",
        "com.loy.studio",
    )

    private val OTP_REGEX = Regex(
        """\b(?:otp|code|verify|verification|pin|2fa|passcode|auth)\b.*\b\d{4,8}\b|\b\d{4,8}\b.*\b(?:otp|code|verify|verification|pin|2fa|passcode)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val SECRET_REGEX = Regex(
        """\b(?:password|passwd|secret|cvv|routing|iban|api[_-]?key|bearer\s+[a-z0-9._-]+)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CARD_REGEX = Regex("""\b(?:\d{4}[\s-]?){3}\d{4}\b""")

    @Volatile var policy: NotificationSharingPolicy = NotificationSharingPolicy()
    @Volatile var listenerConnected: Boolean = false
    @Volatile private var sink: ((JSONObject) -> Boolean)? = null
    @Volatile private var cancelHandler: ((String) -> Boolean)? = null

    fun attachSink(fn: ((JSONObject) -> Boolean)?) {
        sink = fn
    }

    fun attachCancelHandler(fn: ((String) -> Boolean)?) {
        cancelHandler = fn
    }

    /** Attempt explicit opt-in source dismissal on Android; returns false if disabled, disconnected, or blocked. */
    fun handleSourceDismissRequest(sourceKey: String): Boolean {
        if (!policy.enabled || !policy.allowSourceDismiss || !listenerConnected) return false
        return runCatching { cancelHandler?.invoke(sourceKey) == true }.getOrDefault(false)
    }

    fun isSensitiveText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return OTP_REGEX.containsMatchIn(text) || SECRET_REGEX.containsMatchIn(text) || CARD_REGEX.containsMatchIn(text)
    }

    /**
     * Build a source-redacted `notification.ingest` JSON payload, or return null if suppressed
     * by opt-in policy, self-package loop guard, or missing required fields.
     */
    fun buildIngestPayload(
        action: String,
        packageName: String,
        appName: String,
        sourceKey: String,
        groupKey: String? = null,
        category: String = "notification",
        priority: String = "normal",
        title: String? = null,
        preview: String? = null,
        postedAtMs: Long = System.currentTimeMillis(),
        activePolicy: NotificationSharingPolicy = policy,
    ): JSONObject? {
        if (!activePolicy.enabled) return null
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg in LOY_SELF_PACKAGES) return null
        if (pkg !in activePolicy.allowedPackages) return null
        val key = sourceKey.trim().take(128)
        if (key.isEmpty()) return null
        if (action !in setOf("posted", "updated", "removed")) return null

        val out = JSONObject()
            .put("type", "notification.ingest")
            .put("v", 1)
            .put("action", action)
            .put("package", pkg.take(120))
            .put("app_name", appName.ifBlank { pkg.substringAfterLast('.') }.take(64))
            .put("source_key", key)
            .put("category", category.take(40))
            .put("priority", priority.take(16))
            .put("posted_at", postedAtMs)
        if (!groupKey.isNullOrBlank()) {
            out.put("group_key", groupKey.take(96))
        }
        // Source-side data minimization: never transmit private preview unless explicitly opted in
        // for this package AND verified free of OTP/password/card patterns.
        if (action != "removed" && pkg in activePolicy.previewPackages) {
            val safeTitle = if (isSensitiveText(title)) "" else (title ?: "").trim().take(120)
            val safePreview = if (isSensitiveText(preview)) "" else (preview ?: "").trim().take(160)
            if (safeTitle.isNotEmpty()) out.put("title", safeTitle)
            if (safePreview.isNotEmpty()) out.put("preview", safePreview)
        }
        return out
    }

    fun emitFromAndroidListener(
        action: String,
        packageName: String,
        appName: String,
        sourceKey: String,
        groupKey: String? = null,
        category: String = "notification",
        priority: String = "normal",
        title: String? = null,
        preview: String? = null,
        postedAtMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val payload = buildIngestPayload(
            action = action,
            packageName = packageName,
            appName = appName,
            sourceKey = sourceKey,
            groupKey = groupKey,
            category = category,
            priority = priority,
            title = title,
            preview = preview,
            postedAtMs = postedAtMs,
        ) ?: return false
        return sink?.invoke(payload) == true
    }
}
