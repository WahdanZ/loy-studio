# PR 3B Implementation Plan — Unified Notification Experience

- **Branch:** `feat/nextgen-p3-notification-experience` (stacked on P3A `167843d`)
- **Feature Flags (all OFF by default):**
  - `LOY_NEXTGEN_NOTIFICATIONS=0` (requires `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_TLS=1`, `LOY_NEXTGEN_ACTIONS=1`, `LOY_NEXTGEN_EVENTS=1`)
  - `LOY_NEXTGEN_MAC_NOTIFICATIONS=0` (opt-in native macOS notifications strictly for LOY-generated events)

---

## 1. Objectives

Transform the P3A notification engine into a polished, daily-usable multi-device experience without weakening privacy, security, or existing StandBy / Adaptive Touch Bar / 64×64 LED workflows:

1. **Native Android Unified Inbox (`UnifiedInboxView.kt`)**:
   - Unread badge & non-destructive overlay entry points from both **StandBy** (Compact Notification Widget) and **Adaptive Touch Bar**.
   - Tabs for **Inbox**, **History**, and **Preferences**.
   - Search bar, filter chips (`All`, `Unread`, `High`, `Acknowledged`, `Source Offline`), and grouping modes (`Flat`, `By App`, `By Category`).
   - Expandable cards with priority badges, distinct `Ack` vs `Dismiss in LOY` vs opt-in `Dismiss on Phone` (with `dismiss_source_pending` state until confirmed by source).
   - Explicit empty, offline, reconnecting, permission-required, and source-unavailable states.
   - Responsive across portrait/landscape and phone/tablet layouts; immediate `Back` button returning to active StandBy / Touch Bar without destroying foreground app context, developer task progress, or pinned controls.

2. **Confirmed Source Dismissal & Preferences**:
   - Hub-initiated `notification.source_dismiss_request` gated on explicit `allow_source_dismiss=true` preference AND `notifications.dismiss_source` scope.
   - Hub marks notification `dismiss_source_pending=true` and **never** claims `dismissed_source` until the owning source device confirms via `onNotificationRemoved()` or `notification.source_dismiss_result {ok: true}`.
   - If the source device is offline, declines, or fails to cancel, the hub clears `dismiss_source_pending` and preserves active state with an error/unavailable indicator.
   - Full routing preferences: global sharing opt-in (default OFF), per-app allowlist, per-app preview allowlist, quiet hours (including midnight wrap), minimum priority, category filters, per-device routing overrides, LOY Focus vs OS Focus (`unknown` when macOS Focus is unavailable), meeting behavior, and retention days.

3. **Desktop Notification Center & Native macOS Integration**:
   - Upgrade `app/static/automations.js` to a full Notification Center (Inbox, History, Preferences, search/filters, Ack / Dismiss in LOY / Dismiss on Phone).
   - Add unread count indicator (`· 🔔 N`) to the macOS menu bar in `desktop_app.py` when `LOY_NEXTGEN_NOTIFICATIONS=1`.
   - Add `app/events/mac_notify.py` for opt-in native macOS notifications strictly for LOY-generated events (argv-only `osascript`, `shell=False`, never scraping third-party macOS notifications).

---

## 2. File Change Map

| Layer | Files | Responsibility |
| :--- | :--- | :--- |
| **Mac Hub / Event Store** | `app/events/store.py`, `app/events/notifications.py`, `app/events/mac_notify.py` | History queries, quiet hours, priority/category/per-device routing, confirmed source dismissal state machine, opt-in native macOS LOY-event alerts |
| **Hub WS & HTTP** | `app/desk_os.py`, `app/server.py`, `desktop_app.py` | `notification.source_dismiss_request` / `result` protocol, `POST /api/desk/admin/notifications/{id}/dismiss-source`, `include_history` query, menubar unread badge |
| **Desktop Web UI** | `app/static/automations.js` | Desktop Notification Center (Inbox / History / Preferences) |
| **Android Desk & Listener** | `NotificationBridge.kt`, `UnifiedInboxView.kt`, `StandByScreen.kt`, `DeskPanelApp.kt`, `HubClient.kt`, `LoyNotificationListener.kt` | Native Compose Unified Inbox, StandBy widget, non-destructive overlay, confirmed `cancelNotification(key)` handshake |
| **Tests** | `tests/test_p3b_notification_experience.py`, `NotificationBridgeTest.kt`, `tests/test_p2c_developer_workspace.py` | Full unit + WSS E2E coverage for P3B features, privacy, quiet hours, source dismissal, and Android bridge logic |
