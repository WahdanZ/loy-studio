# PR 3A Plan — Unified Notification Ingestion & Routing Engine

- **Branch:** `feat/nextgen-p3-notification-engine` (stacked on PR 2C `05d461c`, **uncommitted**, awaiting review)
- **Feature Flag:** `LOY_NEXTGEN_NOTIFICATIONS=0` (**OFF by default**; requires `LOY_NEXTGEN_EVENTS=1`)
- **Primary ADR:** [ADR-004-notifications-privacy.md](adrs/ADR-004-notifications-privacy.md)

---

## Architecture Delivered

1. **Reused Existing Notification Infrastructure (No Parallel Service or DB):**
   - Extended `mobile/android/app/.../LoyNotificationListener.kt` with `onListenerConnected`, `onListenerDisconnected`, `onNotificationRemoved` tombstone forwarding, and opt-in `NotificationBridge` forwarding — zero second `NotificationListenerService`, zero second WebSocket, zero impact on existing BLE LED alerts.
   - Reused PR 2A `EventStore` (`notification_states` + `events` tables) — zero second database.
2. **Source-Side & Server-Side Privacy Minimization (`NotificationBridge.kt` & `app/events/notifications.py`):**
   - Notification sharing defaults strictly to **OFF** (`sharing_enabled = false`, `allowed_packages = ∅`, `preview_packages = ∅`).
   - Sensitive content (OTP/2FA codes, passwords, payment/card numbers) is detected and redacted BOTH on-device before transmission AND on the Mac hub before persistence.
   - LOY self-packages (`io.github.wahdanz.loystudio`, `io.github.wahdanz.deskpanel`, `com.loy.studio`) are blocked on both Android and Mac to prevent feedback loops.
3. **Routing Engine & Secure Sync:**
   - Routes notifications by destination kind (`android`, `desktop`, `led`, `tv`), privacy class (`personal` vs `room_safe`), LOY scene (`meeting`, `focus`, `coding`), and priority.
   - Explicitly distinguishes LOY Focus from OS Focus/DND (`os_focus_status = "unknown"` unless reliably available).
   - Enforces TLS + `read.personal` scope on `notification.ingest` and `notification.action`, binds source ownership strictly to the authenticated display ID, expires active notifications on source disconnect, and clears cached personal notifications immediately on scope downgrade.
4. **Minimal Working UI:**
   - Desktop Notification Inbox card in `app/static/automations.js` (unread count, Android sharing toggle, LOY Focus vs OS Focus status, real notifications with `Ack` and `Dismiss in LOY` actions).
   - Android `HubClient.notificationInbox` StateFlow + `AdaptiveTouchBarView` notification entry badge.
