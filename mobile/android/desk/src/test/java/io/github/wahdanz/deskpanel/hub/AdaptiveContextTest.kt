package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveContextTest {

    private fun sampleSnapshot(rev: Int = 3, profile: String = "android_studio", axGranted: Boolean = false): JSONObject {
        val actions = JSONArray()
            .put(
                JSONObject()
                    .put("action_id", "scene.coding")
                    .put("label", "Coding Scene")
                    .put("icon", "code")
                    .put("category", "developer")
                    .put("provider", "app_profile")
                    .put("available", true)
                    .put("context_revision", rev)
                    .put("maturity", "implemented"),
            )
            .put(
                JSONObject()
                    .put("action_id", "dev.flutter.run_tests")
                    .put("label", "Run Flutter Tests")
                    .put("icon", "play_test")
                    .put("category", "developer")
                    .put("provider", "integration")
                    .put("available", false)
                    .put("disabled_reason", "Planned for PR 2C")
                    .put("required_permission", "integration")
                    .put("context_revision", rev)
                    .put("maturity", "future"),
            )
            .put(
                JSONObject()
                    .put("action_id", "ax.studio.reformat")
                    .put("label", "Reformat Code")
                    .put("icon", "code")
                    .put("category", "accessibility")
                    .put("provider", "accessibility")
                    .put("available", axGranted)
                    .put("disabled_reason", if (axGranted) JSONObject.NULL else "Accessibility permission required")
                    .put("required_permission", "accessibility")
                    .put("context_revision", rev)
                    .put("maturity", if (axGranted) "implemented" else "permission_required"),
            )
            .put(
                JSONObject()
                    .put("action_id", "scene.focus")
                    .put("label", "Focus")
                    .put("icon", "focus")
                    .put("category", "pinned")
                    .put("provider", "user_pinned")
                    .put("available", true)
                    .put("context_revision", rev)
                    .put("pinned", true),
            )
            .put(
                JSONObject()
                    .put("action_id", "media.play_pause")
                    .put("label", "Play / Pause")
                    .put("icon", "play_pause")
                    .put("category", "system")
                    .put("provider", "system")
                    .put("available", true)
                    .put("context_revision", rev),
            )

        val ctx = JSONObject()
            .put("bundle_id", "com.google.android.studio")
            .put("app_name", "Android Studio")
            .put("activated_at", 1_700_000_000_000L)
            .put("context_revision", rev)
            .put("profile_id", profile)
            .put("accessibility_status", if (axGranted) "granted" else "denied")
            .put("context_status", "live")
            .put("scene", "focus")
            .put("providers", JSONArray().put(JSONObject().put("id", "app_profile").put("label", "App Profiles").put("available", true)))

        return JSONObject()
            .put("type", "context.snapshot")
            .put("v", 1)
            .put("context", ctx)
            .put("actions", actions)
    }

    @Test
    fun parsesAdaptiveContextAndSeparatesSections() {
        val state = AdaptiveContextState.fromJson(sampleSnapshot(rev = 5), receivedAtMs = 10_000L)
        assertNotNull(state)
        assertEquals("com.google.android.studio", state!!.bundleId)
        assertEquals("android_studio", state.profileId)
        assertEquals("focus", state.scene)
        assertEquals(5, state.contextRevision)
        assertEquals(3, state.contextActions.size)
        assertEquals(1, state.pinnedActions.size)
        assertEquals(1, state.systemActions.size)

        val futureAction = state.contextActions.first { it.actionId == "dev.flutter.run_tests" }
        assertFalse(futureAction.available)
        assertEquals("future", futureAction.maturity)
        assertEquals("Planned for PR 2C", futureAction.disabledReason)
    }

    @Test
    fun touchGuardBlocksAccidentalTapImmediatelyAfterSwitchAndStaleRevision() {
        val state = AdaptiveContextState.fromJson(sampleSnapshot(rev = 7), receivedAtMs = 10_000L)!!
        val ctxAction = state.contextActions.first { it.actionId == "scene.coding" }
        val sysAction = state.systemActions.first()

        // Within settle window (100ms after switch): context action is guarded, system action still allowed
        assertFalse(AdaptiveTouchGuard.canExecute(ctxAction, state, nowMs = 10_100L))
        assertTrue(AdaptiveTouchGuard.canExecute(sysAction, state, nowMs = 10_100L))

        // After settle window (500ms): context action executes cleanly
        assertTrue(AdaptiveTouchGuard.canExecute(ctxAction, state, nowMs = 10_500L))

        // Stale revision action is always rejected
        val stale = ctxAction.copy(contextRevision = 6)
        assertFalse(AdaptiveTouchGuard.canExecute(stale, state, nowMs = 20_000L))

        // Unavailable/future action is always rejected
        val future = state.contextActions.first { it.actionId == "dev.flutter.run_tests" }
        assertFalse(AdaptiveTouchGuard.canExecute(future, state, nowMs = 20_000L))
    }

    @Test
    fun eventTimelineSnapshotDeltaDedupAndResync() {
        val snap = JSONObject()
            .put("type", "events.snapshot")
            .put("seq", 10L)
            .put("min_seq", 1L)
            .put("epoch", "ep-1")
            .put("privacy_class", "personal")
            .put(
                "timeline",
                JSONObject()
                    .put("upcoming", JSONArray().put(JSONObject().put("id", "cal:1").put("title", "Standup").put("starts_at", 2000L)))
                    .put("current", JSONArray())
                    .put("completed", JSONArray().put(JSONObject().put("seq", 10L).put("event_id", "e10").put("title", "Coding"))),
            )
            .put("notifications", JSONArray().put(JSONObject().put("notification_id", "n1")))

        val s1 = EventTimelineState().applySnapshot(snap)
        assertEquals(10L, s1.seq)
        assertEquals("ep-1", s1.epoch)
        assertEquals(1, s1.upcoming.size)
        assertEquals(1, s1.activeNotifications)

        // Apply delta containing duplicate seq=10 and new seq=11
        val delta = JSONObject()
            .put("type", "events.delta")
            .put("seq", 11L)
            .put(
                "events",
                JSONArray()
                    .put(JSONObject().put("seq", 10L).put("event_id", "e10").put("title", "Coding"))
                    .put(JSONObject().put("seq", 11L).put("event_id", "e11").put("title", "Focus")),
            )
        val s2 = s1.applyDelta(delta)
        assertEquals(11L, s2.seq)
        assertEquals(2, s2.completed.size)
        assertEquals("Focus", s2.completed.first().title)

        val s3 = s2.markResync()
        assertEquals(1, s3.resyncCount)
        assertNull(AdaptiveContextState.fromJson(JSONObject()))
    }

    @Test
    fun parsesDevHubStatePersonalAndRoomSafe() {
        val personal = JSONObject()
            .put("type", "dev.task.update")
            .put("privacy_class", "personal")
            .put("active_workspace_id", "ws_demo")
            .put("ambiguous", false)
            .put(
                "workspaces",
                JSONArray().put(
                    JSONObject()
                        .put("workspace_id", "ws_demo")
                        .put("name", "MyFlutterApp")
                        .put("trusted", true)
                        .put("valid", true)
                        .put("fvm_version", "3.24.0"),
                ),
            )
            .put(
                "task",
                JSONObject()
                    .put("task_id", "task_123")
                    .put("workspace_id", "ws_demo")
                    .put("workspace_name", "MyFlutterApp")
                    .put("status", "running")
                    .put("passed", 3)
                    .put("failed", 1)
                    .put("progress_pct", 75)
                    .put("duration_ms", 1200L)
                    .put("summary", "3 passed, 1 failed (75%)"),
            )
        val st = DevHubState.fromJson(personal)
        assertEquals("personal", st.privacyClass)
        assertEquals("MyFlutterApp", st.activeWorkspace?.name)
        assertTrue(st.task?.isRunning == true)
        assertEquals(3, st.task?.passed)
        assertEquals(1, st.task?.failed)

        val roomSafe = JSONObject()
            .put("type", "dev.task.update")
            .put("privacy_class", "room_safe")
            .put("workspaces", JSONArray())
            .put("task", JSONObject().put("task_id", "task_123").put("status", "succeeded").put("progress_pct", 100))
        val stRoom = DevHubState.fromJson(roomSafe)
        assertEquals("room_safe", stRoom.privacyClass)
        assertTrue(stRoom.workspaces.isEmpty())
        assertEquals("succeeded", stRoom.task?.status)
        assertFalse(stRoom.task?.isRunning == true)
    }
}
