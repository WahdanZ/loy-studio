package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray
import org.json.JSONObject

data class ProviderStatusInfo(
    val id: String,
    val label: String,
    val available: Boolean,
    val reason: String? = null,
)

data class SemanticActionItem(
    val actionId: String,
    val label: String,
    val icon: String,
    val category: String,
    val provider: String,
    val available: Boolean,
    val disabledReason: String? = null,
    val requiredPermission: String? = null,
    val requiredScope: String = "control.deck",
    val requiresConfirmation: Boolean = false,
    val contextRevision: Int = 1,
    val maturity: String = "implemented",
    val pinned: Boolean = false,
)

data class AdaptiveContextState(
    val bundleId: String,
    val appName: String,
    val activatedAt: Long,
    val contextRevision: Int,
    val profileId: String,
    val manualOverrideProfile: String? = null,
    val workspaceId: String? = null,
    val scene: String? = null,
    val accessibilityStatus: String = "denied",
    val contextStatus: String = "live",
    val providers: List<ProviderStatusInfo> = emptyList(),
    val actions: List<SemanticActionItem> = emptyList(),
    val receivedAtMs: Long = System.currentTimeMillis(),
) {
    val contextActions: List<SemanticActionItem>
        get() = actions.filter { it.category != "system" && it.category != "pinned" }

    val pinnedActions: List<SemanticActionItem>
        get() = actions.filter { it.pinned || it.category == "pinned" }

    val systemActions: List<SemanticActionItem>
        get() = actions.filter { it.category == "system" }

    companion object {
        fun fromJson(msg: JSONObject, receivedAtMs: Long = System.currentTimeMillis()): AdaptiveContextState? {
            val ctx = msg.optJSONObject("context") ?: return null
            val bundleId = ctx.optString("bundle_id").trim()
            if (bundleId.isEmpty()) return null
            val providers = parseProviders(ctx.optJSONArray("providers"))
            val actions = parseActions(msg.optJSONArray("actions"), ctx.optInt("context_revision", 1))
            return AdaptiveContextState(
                bundleId = bundleId,
                appName = ctx.optString("app_name").ifBlank { bundleId },
                activatedAt = ctx.optLong("activated_at", receivedAtMs),
                contextRevision = ctx.optInt("context_revision", 1),
                profileId = ctx.optString("profile_id").ifBlank { "generic" },
                manualOverrideProfile = ctx.optString("manual_override_profile").takeIf { it.isNotBlank() && it != "null" },
                workspaceId = ctx.optString("workspace_id").takeIf { it.isNotBlank() && it != "null" },
                scene = ctx.optString("scene").takeIf { it.isNotBlank() && it != "null" },
                accessibilityStatus = ctx.optString("accessibility_status").ifBlank { "denied" },
                contextStatus = ctx.optString("context_status").ifBlank { "live" },
                providers = providers,
                actions = actions,
                receivedAtMs = receivedAtMs,
            )
        }

        private fun parseProviders(arr: JSONArray?): List<ProviderStatusInfo> {
            if (arr == null) return emptyList()
            val out = ArrayList<ProviderStatusInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isEmpty()) continue
                out.add(
                    ProviderStatusInfo(
                        id = id,
                        label = o.optString("label").ifBlank { id },
                        available = o.optBoolean("available", false),
                        reason = o.optString("reason").takeIf { it.isNotBlank() && it != "null" },
                    ),
                )
            }
            return out
        }

        private fun parseActions(arr: JSONArray?, defaultRev: Int): List<SemanticActionItem> {
            if (arr == null) return emptyList()
            val out = ArrayList<SemanticActionItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val aid = o.optString("action_id").trim()
                if (aid.isEmpty()) continue
                out.add(
                    SemanticActionItem(
                        actionId = aid,
                        label = o.optString("label").ifBlank { aid },
                        icon = o.optString("icon").ifBlank { "bolt" },
                        category = o.optString("category").ifBlank { "app" },
                        provider = o.optString("provider").ifBlank { "app_profile" },
                        available = o.optBoolean("available", false),
                        disabledReason = o.optString("disabled_reason").takeIf { it.isNotBlank() && it != "null" },
                        requiredPermission = o.optString("required_permission").takeIf { it.isNotBlank() && it != "null" },
                        requiredScope = o.optString("required_scope").ifBlank { "control.deck" },
                        requiresConfirmation = o.optBoolean("requires_confirmation", false),
                        contextRevision = o.optInt("context_revision", defaultRev),
                        maturity = o.optString("maturity").ifBlank { "implemented" },
                        pinned = o.optBoolean("pinned", false),
                    ),
                )
            }
            return out
        }
    }
}

/**
 * Prevents accidental action execution when foreground app context switches
 * right as the user is touching a control.
 */
object AdaptiveTouchGuard {
    const val CONTEXT_SETTLE_MS = 350L

    fun canExecute(
        action: SemanticActionItem,
        context: AdaptiveContextState,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!action.available) return false
        if (action.contextRevision != context.contextRevision) return false
        if (action.category != "system" && action.category != "pinned" && (nowMs - context.receivedAtMs) < CONTEXT_SETTLE_MS) {
            return false
        }
        return true
    }
}

data class TimelineEventItem(
    val seq: Long,
    val id: String,
    val kind: String,
    val category: String,
    val status: String,
    val title: String,
    val subtitle: String,
    val occurredAt: Long,
)

data class EventTimelineState(
    val seq: Long = 0L,
    val minSeq: Long = 0L,
    val epoch: String = "",
    val privacyClass: String = "room_safe",
    val upcoming: List<TimelineEventItem> = emptyList(),
    val current: List<TimelineEventItem> = emptyList(),
    val completed: List<TimelineEventItem> = emptyList(),
    val activeNotifications: Int = 0,
    val resyncCount: Int = 0,
) {
    fun applySnapshot(msg: JSONObject): EventTimelineState {
        val tl = msg.optJSONObject("timeline")
        val notifs = msg.optJSONArray("notifications")
        return EventTimelineState(
            seq = msg.optLong("seq", seq),
            minSeq = msg.optLong("min_seq", minSeq),
            epoch = msg.optString("epoch").ifBlank { epoch },
            privacyClass = msg.optString("privacy_class").ifBlank { privacyClass },
            upcoming = parseItems(tl?.optJSONArray("upcoming")),
            current = parseItems(tl?.optJSONArray("current")),
            completed = parseItems(tl?.optJSONArray("completed")),
            activeNotifications = notifs?.length() ?: 0,
            resyncCount = resyncCount,
        )
    }

    fun applyDelta(msg: JSONObject): EventTimelineState {
        val arr = msg.optJSONArray("events") ?: return this
        val existingSeqs = completed.map { it.seq }.toHashSet()
        val added = ArrayList<TimelineEventItem>()
        var maxSeq = maxOf(seq, msg.optLong("seq", seq))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val s = o.optLong("seq", 0L)
            if (s <= 0L || s in existingSeqs) continue
            existingSeqs.add(s)
            if (s > maxSeq) maxSeq = s
            added.add(parseSingle(o))
        }
        if (added.isEmpty()) {
            return copy(seq = maxSeq, epoch = msg.optString("epoch").ifBlank { epoch })
        }
        val merged = (added.sortedByDescending { it.seq } + completed).take(150)
        return copy(
            seq = maxSeq,
            epoch = msg.optString("epoch").ifBlank { epoch },
            completed = merged,
        )
    }

    fun markResync(): EventTimelineState = copy(resyncCount = resyncCount + 1)

    companion object {
        private fun parseItems(arr: JSONArray?): List<TimelineEventItem> {
            if (arr == null) return emptyList()
            val out = ArrayList<TimelineEventItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(parseSingle(o))
            }
            return out
        }

        private fun parseSingle(o: JSONObject): TimelineEventItem = TimelineEventItem(
            seq = o.optLong("seq", 0L),
            id = o.optString("event_id").ifBlank { o.optString("id").ifBlank { "ev-${o.optLong("seq", 0L)}" } },
            kind = o.optString("kind").ifBlank { "observed" },
            category = o.optString("category").ifBlank { "automation" },
            status = o.optString("status").ifBlank { "completed" },
            title = o.optString("title"),
            subtitle = o.optString("subtitle"),
            occurredAt = o.optLong("occurred_at", o.optLong("starts_at", 0L)),
        )
    }
}

data class DevWorkspaceInfo(
    val workspaceId: String,
    val name: String,
    val kind: String = "flutter",
    val trusted: Boolean = false,
    val valid: Boolean = false,
    val fvmVersion: String? = null,
    val validationError: String? = null,
)

data class DevTaskState(
    val taskId: String,
    val correlationId: String = "",
    val actionId: String = "dev.tests.run",
    val workspaceId: String = "",
    val workspaceName: String = "",
    val status: String = "idle", // queued | running | succeeded | failed | error | cancelled | timed_out
    val totalTests: Int = 0,
    val passed: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val progressPct: Int = 0,
    val durationMs: Long = 0L,
    val summary: String = "",
) {
    val isRunning: Boolean get() = status == "queued" || status == "running"
}

data class DevHubState(
    val privacyClass: String = "room_safe",
    val task: DevTaskState? = null,
    val workspaces: List<DevWorkspaceInfo> = emptyList(),
    val activeWorkspaceId: String? = null,
    val ambiguous: Boolean = false,
) {
    val activeWorkspace: DevWorkspaceInfo?
        get() = workspaces.firstOrNull { it.workspaceId == activeWorkspaceId }

    companion object {
        fun fromJson(msg: JSONObject): DevHubState {
            val taskObj = msg.optJSONObject("task")
            val task = taskObj?.let { t ->
                val tid = t.optString("task_id").trim()
                if (tid.isEmpty()) null else DevTaskState(
                    taskId = tid,
                    correlationId = t.optString("correlation_id"),
                    actionId = t.optString("action_id").ifBlank { "dev.tests.run" },
                    workspaceId = t.optString("workspace_id"),
                    workspaceName = t.optString("workspace_name"),
                    status = t.optString("status").ifBlank { "idle" },
                    totalTests = t.optInt("total_tests", 0),
                    passed = t.optInt("passed", 0),
                    failed = t.optInt("failed", 0),
                    skipped = t.optInt("skipped", 0),
                    progressPct = t.optInt("progress_pct", 0),
                    durationMs = t.optLong("duration_ms", 0L),
                    summary = t.optString("summary"),
                )
            }
            val wsArr = msg.optJSONArray("workspaces")
            val workspaces = ArrayList<DevWorkspaceInfo>()
            if (wsArr != null) {
                for (i in 0 until wsArr.length()) {
                    val o = wsArr.optJSONObject(i) ?: continue
                    val wid = o.optString("workspace_id").trim()
                    if (wid.isEmpty()) continue
                    workspaces.add(
                        DevWorkspaceInfo(
                            workspaceId = wid,
                            name = o.optString("name").ifBlank { wid },
                            kind = o.optString("kind").ifBlank { "flutter" },
                            trusted = o.optBoolean("trusted", false),
                            valid = o.optBoolean("valid", false),
                            fvmVersion = o.optString("fvm_version").takeIf { it.isNotBlank() && it != "null" },
                            validationError = o.optString("validation_error").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
            }
            return DevHubState(
                privacyClass = msg.optString("privacy_class").ifBlank { "room_safe" },
                task = task,
                workspaces = workspaces,
                activeWorkspaceId = msg.optString("active_workspace_id").takeIf { it.isNotBlank() && it != "null" },
                ambiguous = msg.optBoolean("ambiguous", false),
            )
        }
    }
}
