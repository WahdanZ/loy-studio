# PR 3A Review — Notification Engine, Privacy Assessment, Benchmarks & P3B Proposal

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p3-notification-engine` (stacked on PR 2C `05d461c`, committed locally after final review fixes)
- **Feature Flag:** `LOY_NEXTGEN_NOTIFICATIONS=0` (**OFF by default**; requires `LOY_NEXTGEN_EVENTS=1`)

---

## 0. Final P3A Review — Concrete Defects Found & Fixed

1. **Distinct Notification Capability Scopes (`app/security_core/scopes.py`, `HubCapabilities.kt`, `desk_os.py`, `HubClient.kt`):** Separated notification publishing (`notifications.publish`), acknowledgment/local dismissal (`notifications.ack`), and source dismissal (`notifications.dismiss_source`) from `read.personal`. Verified via negative test that a display with only `read.personal` is rejected with `scope_denied` when attempting `notification.ingest`.
2. **Non-Destructive Disconnect & Reconnect Reconciliation (`app/events/notifications.py`, `desk_os.py`, `server.py`):** Replaced immediate expiration on temporary source disconnect with `mark_source_unavailable()` (`source_unavailable: true` in inbox snapshots, preserving user inbox and locally dismissed state). Added `notification.reconcile` (`reconcile_source_snapshot`) so reconnecting sources clear `source_unavailable`, mark vanished keys `dismissed_source`, and never resurrect `dismissed_loy` notifications.

---

## 1. Privacy & Security Assessment

1. **Default-Off & Fail-Closed Opt-In:** Sharing defaults to `False` and `allowed_packages` defaults to empty on both Android (`NotificationSharingPolicy`) and Mac (`NotificationRoutingConfig`).
2. **Two-Layer Sensitive Content Exclusion:** OTP/2FA codes, passwords, and payment/card patterns are stripped on-device in `NotificationBridge.kt` before LAN transmission AND re-checked in `app/events/notifications.py` before SQLite insertion.
3. **Anti-Impersonation & Transport Enforcement:** `handle_notification_ingest` requires TLS (when `LOY_NEXTGEN_SECURITY=1`) and `read.personal` scope, ignores any spoofed `device_id` in the payload, and binds ownership strictly to the authenticated WebSocket `display["id"]`.
4. **Immediate Scope-Downgrade Cleanup:** Downgrading a display from `read.personal` to `read.room_safe` immediately sends an empty `room_safe` `notifications.snapshot` and clears `_notificationInbox` on Android.
5. **No Feedback Loops & No Private macOS DB Scraping:** LOY's own package names are blocked on both Android and Mac; macOS uses only LOY's own native event adapters (never scraping Apple Notification Center SQLite databases).

---

## 2. Measured Notification Ingestion & Delivery Latency (`MacBookPro18,3`, Live Pinned WSS)

| Benchmark | Workload | Measured Result |
| :--- | :--- | :--- |
| **Notification Ingest → WSS Inbox Snapshot** | 20 live `notification.ingest` messages over pinned `wss://` (with SQLite write + privacy routing + snapshot push) | **mean `1.257 ms`**, p50 `1.163 ms`, p95 **`2.111 ms`** |

---

## 3. Capability Matrix

| Capability | Status | Notes |
| :--- | :---: | :--- |
| Android opt-in `LoyNotificationListener` + `onNotificationRemoved` + `NotificationBridge` | **Implemented & Unit-Tested** | Reuses existing listener; defaults OFF; OTP/card/password redacted on-device |
| Mac `NotificationEngine` + `NotificationRouter` backed by `EventStore` | **Implemented & Verified** | Zero second DB; source disconnect cleanup; meeting/focus/room_safe routing |
| Secure WSS `notification.ingest` / `notification.action` / `notifications.snapshot` | **Implemented & Verified** | `1.257 ms` mean / `2.111 ms` p95; TLS + scope enforced |
| Minimal Desktop Notification Inbox UI (`automations.js`) | **Implemented & Captured** | Live screenshot: `docs/next-generation/evidence/pr-3a-notification-inbox-desktop.png` |
| Full Android Unified Inbox UI, per-app settings UI, macOS native notifications, opt-in source dismissal | **Planned (P3B)** | Proposed below; not implemented in P3A |
| Universal reading of third-party macOS Notification Center contents | **OS-Restricted** | Not supported by public macOS APIs; never scraped |
| Physical Flip5 / A17 / 64×64 LED live notification E2E | **Pending Hardware** | Flip5 (`SM_F731B`) & `emulator-5554` detected via ADB; A17 & LED offline; existing Flip5 data preserved untouched |

---

## 4. Automated Test & Visual Evidence

- **Python Full Suite (`.venv/bin/pytest -q tests/`):** **162 passed, 0 failed, 0 skipped** (including `tests/test_p3a_notification_engine.py`).
- **Android Build & Tests (`:desk:testDebugUnitTest :intelligence:testDebugUnitTest :app:compileDebugKotlin`):** **BUILD SUCCESSFUL** (including `NotificationBridgeTest.kt`).
- **Syntax Checks:** `py_compile` + `node --check app/static/automations.js` → **0 errors**.
- **Live Desktop UI Evidence:** `docs/next-generation/evidence/pr-3a-notification-inbox-desktop.png` (134 KB PNG with real LOY + Android-ingested notifications).

---

## 5. P3B Proposal — Complete Notification Experience (Not Started)

When P3A is approved, P3B (`feat/nextgen-p3-notification-experience`) will deliver:
1. **Native Android Unified Inbox & Controls:** Full Track 01 Compose Inbox screen (app/source filters, priority grouping, notification history, per-app allowlist & preview opt-in toggles, `Ack` vs `Dismiss in LOY`, and explicit opt-in `Dismiss on phone` using `NotificationListenerService.cancelNotification(key)` with `pending` state until `onNotificationRemoved` confirms).
2. **A17 & Flip5 Glanceable Surfaces:** Glanceable notification cards on StandBy (any Android device) and contextual notification controls on Adaptive Touch Bar.
3. **Desktop Notification Center & Native macOS Notifications:** Integrated desktop Notification Center panel with per-device routing & privacy controls, plus native macOS `UNUserNotificationCenter` / `NSUserNotification` alerts for LOY's own events (test failures, attention alerts).
4. **LED & Shared TV Polish:** Dedicated Track 01 ambient LED notification cues and privacy-safe room status indicators.
5. **Boundaries:** Interactive replies treated as a separate capability-dependent track (never automatic replies or unrestricted remote notification actions); native OS notification centers preserved.
