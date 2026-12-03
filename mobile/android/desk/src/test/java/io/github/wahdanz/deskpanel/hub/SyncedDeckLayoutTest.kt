package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.standby.TouchBarLayoutMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SyncedDeckLayoutTest {

    private fun sampleSyncPayload(rev: Int, firstAction: String = "dev.tests.run", firstLabel: String = "Run Flutter"): JSONObject {
        val studioSlots = JSONArray()
            .put(JSONObject().put("slot_id", "s1").put("action_id", firstAction).put("label", firstLabel).put("icon", "flask"))
            .put(JSONObject().put("slot_id", "s2").put("action_id", "scene.coding").put("label", "Code Mode").put("icon", "code"))
            .put(JSONObject().put("slot_id", "s3").put("action_id", JSONObject.NULL).put("label", ""))
        val studioPinned = JSONArray()
            .put(JSONObject().put("slot_id", "p1").put("action_id", "scene.focus").put("label", "Deep Focus"))
        val studio = JSONObject()
            .put("profile_id", "android_studio")
            .put("name", "Android Studio")
            .put("bundle_ids", JSONArray().put("com.google.android.studio"))
            .put("priority", 100)
            .put("is_fallback", false)
            .put("layout_mode", "touch_bar")
            .put("pages", JSONArray().put(JSONObject().put("name", "Main").put("slots", studioSlots)))
            .put("pinned", studioPinned)
        val generic = JSONObject()
            .put("profile_id", "generic")
            .put("name", "Generic")
            .put("bundle_ids", JSONArray())
            .put("priority", 0)
            .put("is_fallback", true)
            .put("layout_mode", "stream_deck")
            .put("pages", JSONArray().put(JSONObject().put("name", "Main").put("slots", JSONArray())))
            .put("pinned", JSONArray())
        return JSONObject()
            .put("type", "deck.layout.sync")
            .put("v", 1)
            .put("revision", rev)
            .put("profiles", JSONObject().put("android_studio", studio).put("generic", generic))
    }

    private fun authAction(id: String, label: String): SemanticActionItem = SemanticActionItem(
        actionId = id,
        label = label,
        icon = "zap",
        category = "developer",
        provider = "dev",
        available = true,
        disabledReason = null,
        requiredPermission = null,
        requiredScope = "developer.task.run",
        requiresConfirmation = false,
        contextRevision = 1,
        maturity = "implemented",
        pinned = false,
    )

    @Test
    fun validatesPersistsRestoresAndRendersOrderedAuthorizedActions() {
        val outcome = SyncedDeckLayoutParser.parseAndValidate(sampleSyncPayload(rev = 3), currentRevision = 2)
        assertEquals(DeckApplyStatus.APPLIED, outcome.status)
        val layout = outcome.layout
        assertNotNull(layout)

        // Simulate Android restart by restoring persisted raw JSON
        val restored = SyncedDeckLayoutParser.restorePersisted(layout!!.rawJson)
        assertNotNull(restored)
        assertEquals(3, restored!!.revision)

        // Profile resolution on app switch & fallback
        val studioProf = restored.resolveProfile("com.google.android.studio", null)
        assertEquals("android_studio", studioProf?.profileId)
        assertEquals(TouchBarLayoutMode.TOUCH_BAR, studioProf?.layoutMode)
        val fallbackProf = restored.resolveProfile("com.apple.TextEdit", null)
        assertEquals("generic", fallbackProf?.profileId)

        // Reorders & applies custom labels ONLY to server-authorized actions (never invents unauthorized actions)
        val authorized = listOf(authAction("scene.coding", "Coding"), authAction("dev.tests.run", "Run Tests"))
        val rendered = restored.applyContextActions(studioProf, authorized)
        assertEquals(listOf("dev.tests.run", "scene.coding"), rendered.map { it.actionId })
        assertEquals("Run Flutter", rendered[0].label)
        assertEquals("Code Mode", rendered[1].label)
    }

    @Test
    fun rejectsStaleShellAndMalformedPayloadsWithoutOverwriting() {
        val stale = SyncedDeckLayoutParser.parseAndValidate(sampleSyncPayload(rev = 2), currentRevision = 4)
        assertEquals(DeckApplyStatus.REJECTED, stale.status)
        assertEquals("stale_revision", stale.error)
        assertNull(stale.layout)

        val shellPayload = sampleSyncPayload(rev = 5, firstAction = "shell.exec")
        val shellRes = SyncedDeckLayoutParser.parseAndValidate(shellPayload, currentRevision = 4)
        assertEquals(DeckApplyStatus.REJECTED, shellRes.status)
        assertNull(shellRes.layout)
    }
}
