# ADR-004: Source-Redacted Unified Notifications & Ack/Dismiss Separation

- **Date:** 2026-12-02 (Updated after P3A implementation)
- **Status:** Implemented behind `LOY_NEXTGEN_NOTIFICATIONS=0` (P3A, awaiting review)
- **Context:** `LoyNotificationListener.kt` already exists in `mobile/android/app/` (73 lines) and filters system/ongoing notifications for BLE LED flashes. macOS `UNUserNotificationCenter` only sees LOY's own notifications.
- **Decision:**
  1. Reuse `LoyNotificationListener.kt` as the Android notification source; add explicit per-package opt-in allowlist (default **empty**), `onNotificationRemoved` tombstone handling, and source-side redaction before any LAN transmission.
  2. Never scrape macOS Notification Center databases; macOS notifications come strictly from LOY's own native adapters (Calendar EventKit, IDE/CLI, Claude Code, GitHub/CI).
  3. Maintain two independent state dimensions: `source_state` (`active|removed|expired`) and `inbox_state` (`unread|acknowledged|hidden`). **Acknowledging or hiding in LOY never dismisses the source notification.** Source dismissal (`notification.dismiss_source`) requires per-device/per-package opt-in and stays `pending` until confirmed by `onNotificationRemoved`.
  4. Default **zero persistence** of notification bodies; shared `room.safe` displays (TV/LED) never receive private senders, titles, or bodies.
- **Consequences:** Strong privacy guarantees, zero self-mirror loops, and honest UI feedback when OS/work-profile policies block dismissal.
