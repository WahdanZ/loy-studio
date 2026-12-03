package io.github.wahdanz.deskpanel.hub

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationBridgeTest {

    @Test
    fun sharingDefaultsToOffAndBlocksSelfNotifications() {
        val defaultPolicy = NotificationSharingPolicy()
        assertFalse(defaultPolicy.enabled)
        assertTrue(defaultPolicy.allowedPackages.isEmpty())

        assertNull(
            NotificationBridge.buildIngestPayload(
                action = "posted",
                packageName = "com.slack",
                appName = "Slack",
                sourceKey = "k1",
                activePolicy = defaultPolicy,
            ),
        )

        val enabledAll = NotificationSharingPolicy(
            enabled = true,
            allowedPackages = setOf("io.github.wahdanz.loystudio", "com.slack"),
        )
        // Self-package feedback loop is always blocked
        assertNull(
            NotificationBridge.buildIngestPayload(
                action = "posted",
                packageName = "io.github.wahdanz.loystudio",
                appName = "LOY Studio",
                sourceKey = "k-self",
                activePolicy = enabledAll,
            ),
        )
    }

    @Test
    fun redactsSensitiveOtpPasswordsAndCardsOnDevice() {
        assertTrue(NotificationBridge.isSensitiveText("Your verification code is 482910"))
        assertTrue(NotificationBridge.isSensitiveText("OTP: 9931"))
        assertTrue(NotificationBridge.isSensitiveText("Card 4111 2222 3333 4444 charged"))
        assertTrue(NotificationBridge.isSensitiveText("Reset password requested"))
        assertFalse(NotificationBridge.isSensitiveText("PR #42 approved by Alex"))

        val previewPolicy = NotificationSharingPolicy(
            enabled = true,
            allowedPackages = setOf("com.slack"),
            previewPackages = setOf("com.slack"),
        )
        // Sensitive preview is stripped before transmission
        val otpPayload = NotificationBridge.buildIngestPayload(
            action = "posted",
            packageName = "com.slack",
            appName = "Slack",
            sourceKey = "k-otp",
            title = "Auth Bot",
            preview = "Your 2FA code is 884210",
            activePolicy = previewPolicy,
        )
        assertNotNull(otpPayload)
        assertEquals("", otpPayload!!.optString("preview"))

        // Non-sensitive preview allowed only for explicitly opted-in package
        val safePayload = NotificationBridge.buildIngestPayload(
            action = "posted",
            packageName = "com.slack",
            appName = "Slack",
            sourceKey = "k-ok",
            title = "Alex",
            preview = "PR #42 approved",
            activePolicy = previewPolicy,
        )
        assertNotNull(safePayload)
        assertEquals("PR #42 approved", safePayload!!.optString("preview"))
    }

    @Test
    fun parsesNotificationInboxSnapshot() {
        val snap = JSONObject()
            .put("type", "notifications.snapshot")
            .put("privacy_class", "personal")
            .put("unread_count", 1)
            .put("total_active", 2)
            .put("loy_focus_active", true)
            .put("os_focus_status", "unknown")
            .put(
                "items",
                JSONArray().put(
                    JSONObject()
                        .put("notification_id", "n1")
                        .put("source", "android:com.slack")
                        .put("title", "Slack")
                        .put("subtitle", "New message notification")
                        .put("state", "received")
                        .put("acknowledged", false)
                        .put("routing_mode", "redacted"),
                ),
            )
        val parsed = NotificationInboxState.fromJson(snap)
        assertEquals(1, parsed.unreadCount)
        assertTrue(parsed.loyFocusActive)
        assertEquals("unknown", parsed.osFocusStatus)
        assertEquals(1, parsed.items.size)
        assertEquals("redacted", parsed.items.first().routingMode)
    }

    @Test
    fun inboxFilteringHistoryAndSourceDismissOptInGuard() {
        val snap = JSONObject()
            .put("type", "notifications.snapshot")
            .put("privacy_class", "personal")
            .put("unread_count", 1)
            .put("total_active", 2)
            .put(
                "items",
                JSONArray()
                    .put(JSONObject().put("notification_id", "n1").put("source", "dev_runner").put("category", "developer").put("title", "Tests passed").put("acknowledged", false).put("priority", "high"))
                    .put(JSONObject().put("notification_id", "n2").put("source", "android:com.slack").put("category", "notification").put("title", "Slack").put("acknowledged", true).put("source_unavailable", true)),
            )
            .put(
                "history",
                JSONArray().put(JSONObject().put("notification_id", "h1").put("source", "android:com.slack").put("title", "Old").put("state", "dismissed_source")),
            )
        val st = NotificationInboxState.fromJson(snap)
        assertEquals(1, st.filteredItems(filter = "unread").size)
        assertEquals(1, st.filteredItems(filter = "developer").size)
        assertEquals(1, st.filteredItems(filter = "android").size)
        assertEquals(1, st.filteredItems(showHistory = true).size)
        assertTrue(st.items[1].sourceUnavailable)

        // Source dismissal fails closed when allowSourceDismiss is false (default)
        NotificationBridge.policy = NotificationSharingPolicy(enabled = true, allowSourceDismiss = false)
        NotificationBridge.listenerConnected = true
        NotificationBridge.attachCancelHandler { true }
        assertFalse(NotificationBridge.handleSourceDismissRequest("key-1"))

        NotificationBridge.policy = NotificationSharingPolicy(enabled = true, allowSourceDismiss = true)
        assertTrue(NotificationBridge.handleSourceDismissRequest("key-1"))
        NotificationBridge.policy = NotificationSharingPolicy()
        NotificationBridge.attachCancelHandler(null)
    }
}
