# Unified Notification Engine — Privacy & Routing Reference (`app/events/notifications.py`)

## 1. Data Minimization & What Is Collected / Transmitted / Retained

| Stage | Default Mode (`preview_packages = ∅`) | Explicit Per-App Preview Opt-In |
| :--- | :--- | :--- |
| **Collected on Android (`LoyNotificationListener`)** | Package ID, app label, `sbn.key`, `groupKey`, category, priority, post time | Same + title/text scanned locally by `NotificationBridge.isSensitiveText()` |
| **Transmitted over Pinned WSS** | Metadata only (`app_name`, `category`, `priority`, `source_key`, `group_key`) — **no message body** | Non-sensitive title/preview (OTP/2FA, passwords, card numbers stripped on-device) |
| **Retained in SQLite (`desk_events.db`, `0o600`)** | Bounded `notification_states` + `events` rows subject to `retention_days` / `max_rows`; `ALLOWLIST` strips raw body keys | Same — sensitive text replaced with `"Protected notification (content redacted)"` |
| **Delivered to Shared TV / `room_safe` Displays** | **Zero** personal notifications (suppressed by `NotificationRouter`) | **Zero** personal notifications |
| **Delivered to 64×64 LED** | Generic ambient indicator (`ALERT / NEW`) only when not in meeting/LOY Focus | Generic ambient indicator only |

## 2. Lifecycle Separation

- `received` / `updated` — active notification in LOY inbox.
- `acknowledged` — marked read/acknowledged in LOY (`acknowledged_at` set; `dismissed_source_at` remains `NULL`). Visually distinct from dismissed notifications.
- `dismissed_loy` — hidden from LOY inbox (`dismissed_loy_at` set; never silently dismisses on Android).
- `dismiss_source_pending` — transient flag set when an authorized client requests **Dismiss on Phone** (`allow_source_dismiss=true` + `notifications.dismiss_source` scope). The hub **never** marks `dismissed_source` optimistically.
- `dismissed_source` — recorded only after the owning Android device confirms removal via `LoyNotificationListener.onNotificationRemoved()` or `notification.source_dismiss_result {ok: true}`. If the source is offline or fails, `dismiss_source_pending` clears and the item remains active/visible.
- `source_unavailable` — non-destructive flag set when the owning source device disconnects; cleared on reconnect reconciliation (`notification.reconcile`).
- `expired` — recorded when a notification TTL elapses.

## 3. Routing Preferences & Quiet Hours (P3B)

`NotificationRoutingConfig` (persisted in hub config; defaults preserve strict privacy):
- `enabled`: `false` by default (global sharing opt-in).
- `allowed_packages` / `preview_packages`: explicit per-app allowlists (both empty by default).
- `quiet_hours_enabled`, `quiet_hours_start`, `quiet_hours_end`: supports overnight wrap (e.g. `22:00`–`07:00`), suppressing ambient LED/macOS interruptions while keeping inbox state accurate.
- `min_priority`: `"low" | "normal" | "high" | "urgent"`.
- `allowed_categories`: optional category allowlist (`msg`, `call`, `email`, `developer`, `calendar`, `system`, `other`).
- `per_device_routing`: per-device display overrides (`enabled`, `min_priority`, `allowed_categories`).
- `loy_focus_active` vs `os_focus_status`: OS Focus is honestly reported as `"unknown"` when unavailable on macOS.
- `meeting_hold`: suppresses ambient interruptions during active meetings.
- `allow_source_dismiss`: `false` by default; must be explicitly enabled to permit `notification.source_dismiss_request`.
- `retention_days`: bounded SQLite retention window (default `14` days).

## 4. Native macOS LOY-Event Notifications (`app/events/mac_notify.py`)

- Strictly gated behind `LOY_NEXTGEN_MAC_NOTIFICATIONS=1` (OFF by default).
- Emits native macOS notifications **only for LOY-generated events** (e.g. developer test completion, pairing alerts) via argv-only `osascript` (`shell=False`, no shell interpolation).
- Never scrapes or reads third-party macOS Notification Center entries.
