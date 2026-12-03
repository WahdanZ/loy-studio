# PR 3B Review & Verification — Unified Notification Experience

- **Branch:** `feat/nextgen-p3-notification-experience` (uncommitted working tree, stacked on P3A `167843d`)
- **Date:** 2026-12-02
- **Feature Flags:** All `LOY_NEXTGEN_*` flags (`LOY_NEXTGEN_NOTIFICATIONS`, `LOY_NEXTGEN_MAC_NOTIFICATIONS`, etc.) remain **OFF by default**.

---

## 1. Implementation Summary

### Native Android Unified Inbox & Surfaces
- **`UnifiedInboxView.kt` (NEW):** Track 01 Compose Unified Inbox with unread counter, Inbox / History / Preferences tabs, search bar, filter chips (`All`, `Unread`, `High`, `Acknowledged`, `Source Offline`), grouping modes (`Flat`, `By App`, `By Category`), priority badges, expandable cards, distinct `Ack` vs `Dismiss in LOY` vs opt-in `Dismiss on Phone` actions, empty / offline / reconnect / permission-required / source-unavailable states, and an immediate `Back` action.
- **`StandByScreen.kt` & `DeskPanelApp.kt`:**
  - Compact StandBy Notification Widget in `StandByTodayPage` showing unread count and highest-priority notification without disturbing clocks, calendars, developer status, or existing layouts.
  - Persistent notification entry point from Adaptive Touch Bar & StandBy that opens `UnifiedInboxView` as a **non-destructive overlay** — active foreground app context, running developer task progress, and pinned controls remain intact on return.
- **`NotificationBridge.kt`, `HubClient.kt`, `LoyNotificationListener.kt`:**
  - Added `priority`, `sourceUnavailable`, `dismissSourcePending`, `canDismissSource`, `highestPriority`, `history`, and `filteredItems()` to `NotificationInboxState`.
  - Wired `notification.source_dismiss_request` → `LoyNotificationListener.cancelNotification(key)` → `notification.source_dismiss_result` (explicitly reporting `ok: false` if source dismiss is disabled, listener disconnected, or cancellation fails).

### Mac Hub, Desktop Notification Center & macOS Integration
- **`app/events/notifications.py` & `app/events/store.py`:**
  - Added `query_notification_history()`, `PRIORITY_RANK`, `_in_quiet_hours()` (midnight-wrap safe), and full `NotificationRoutingConfig` (quiet hours, `min_priority`, `allowed_categories`, `per_device_routing`, `allow_source_dismiss`, `retention_days`).
  - Implemented confirmed source dismissal state machine (`request_source_dismiss()` → `dismiss_source_pending` → `complete_source_dismiss_result()`), validating source device ownership and never falsely marking `dismissed_source` on failure or disconnect.
  - Enriched `inbox_snapshot(..., include_history=True)` with `highest_priority`, `dismiss_source_pending`, `can_dismiss_source`, and `history` (strictly empty for `room_safe` displays).
- **`app/desk_os.py` & `app/server.py`:** Wired `SCOPE_NOTIF_DISMISS_SOURCE`, `notification.source_dismiss_request`, `notification.source_dismiss_result`, `POST /api/desk/admin/notifications/{id}/dismiss-source`, and `GET /api/desk/admin/notifications?include_history=1`.
- **`app/static/automations.js`:** Upgraded to full Desktop Notification Center (Inbox, History, Preferences tabs, search, category/status filters, `Ack` / `Dismiss in LOY` / `Dismiss on Phone`, quiet hours, focus/meeting toggles, per-app allowlists).
- **`desktop_app.py`:** Added menubar unread count badge (`· 🔔 N`) in `_status_line()` when `LOY_NEXTGEN_NOTIFICATIONS=1`.
- **`app/events/mac_notify.py` (NEW):** Opt-in native macOS notification helper (`LOY_NEXTGEN_MAC_NOTIFICATIONS=0`) strictly for LOY-generated events using argv-only `osascript` (`shell=False`); never scrapes other apps' macOS notifications.

---

## 2. Security & Privacy Verification

| Invariant | Status | Verification |
| :--- | :---: | :--- |
| Global notification sharing OFF by default | **Verified** | `test_p3b_notification_experience.py` + `NotificationRoutingConfig.enabled == False` |
| `room_safe` displays receive zero notifications / history / `highest_priority` | **Verified** | `test_p3b_notification_experience.py` (`items == []`, `history == []`, `highest_priority is None`) |
| Confirmed source dismissal requires `allow_source_dismiss=true` AND `notifications.dismiss_source` scope | **Verified** | Unit + WSS E2E tests confirm denial without scope or preference |
| Source dismissal never falsely reports success on offline/failed source | **Verified** | `dismiss_source_pending` clears and item stays active when `ok: false` or source offline |
| `Ack` vs `Dismiss in LOY` vs `Dismiss on Phone` remain distinct | **Verified** | Separate DB columns & UI states across Android & Desktop |
| Native macOS notifications strictly opt-in & shell-injection-safe | **Verified** | `LOY_NEXTGEN_MAC_NOTIFICATIONS=0` default; argv-only `osascript` (`shell=False`) |
| OS Focus reported honestly as `unknown` when unavailable | **Verified** | `os_focus_status == "unknown"` preserved in snapshot & UI |

---

## 3. Automated Test & Live Runtime Evidence

- **Python Test Suite (`.venv/bin/pytest -q tests/`):** **164 passed, 0 failed, 0 skipped** (`24.78s`), including all new `tests/test_p3b_notification_experience.py` tests and the stabilized drain loop in `tests/test_p2c_developer_workspace.py`.
- **Desktop JS Syntax Check (`node --check app/static/automations.js`):** Passed (`exit 0`).
- **Android Build & Unit Tests (`./gradlew :desk:testDebugUnitTest :intelligence:testDebugUnitTest :app:assembleDebug`):** **BUILD SUCCESSFUL** (all P3B `NotificationBridgeTest` cases + debug APK passed; pre-existing `:app` `AlertRendererTest` remains tracked separately).
- **Live Android Emulator (`emulator-5554`):** Installed P3B `app-debug.apk` (`Success`), launched `DeskActivity`, captured live screenshot `docs/next-generation/evidence/android-emulator-p3b-desk.png` (`23,381 B`).
- **Live Desktop Notification Center Screenshot:** Captured `docs/next-generation/evidence/pr-3b-notification-center-desktop.png` (`134,268 B`).
- **Truthful Hardware Status:** Samsung Galaxy Z Flip5 (`R5CW90DE8FR`) user data was preserved untouched; Galaxy A17 (`SM-A175F`) and 64×64 BLE LED remain offline and pending consolidated physical-hardware sign-off.

---

## 4. Capability Matrix Delta (P3B)

Updated `docs/next-generation/capability-matrix.md`:
- **Android Notification Listener:** `Partial` → `Implemented (Flagged)` (per-package opt-in, source redaction, reconnect reconciliation, opt-in confirmed `cancelNotification`).
- **Unified Inbox (Ack vs Source Dismiss):** `Missing` → `Implemented (Flagged)` (native Compose Unified Inbox + Desktop Notification Center + confirmed source dismissal + quiet hours/history/search).
- **Room-Safe Privacy Projection:** `Missing` → `Implemented (Flagged)`.

---

## 5. P4 Proposal — Premium Multi-Display UX & Layout Studio (Do Not Start Without Approval)

With Security (P1), Event/Context/Dev Workspace (P2), and Unified Notification Experience (P3) complete behind feature flags, **P4** focuses on daily multi-display ergonomics and polish across all form factors:

1. **Responsive Portrait & Foldable Support (Android):**
   - Unlock portrait + cover/folded orientations for phone/foldable roles (`DeskActivity`) while preserving landscape StandBy lock as a user preference.
   - Dedicated compact layouts for Galaxy Z Flip5 folded/half-folded flex mode (Adaptive Touch Bar + Notification pill on bottom half, StandBy/Dev status on top half).
2. **Unified StandBy & Timeline Polish:**
   - Merge Planned (Calendar) + Observed (Dev Tasks, Focus, Notifications) into a crisp single-glance Timeline page with scroll-anchor preservation and zero flicker on delta updates.
   - Quick-switch drawer between StandBy, Adaptive Touch Bar, Developer Cockpit, and Unified Inbox with haptic/visual confirmation.
3. **Desktop Deck Studio & Display Profiles:**
   - Extend `app/static/screens.js` with a draft/publish Deck Studio (custom pinned actions per app profile, drag-to-reorder, undo/redo) and explicit per-display privacy & routing badges (`personal` vs `room_safe`).
4. **Consolidated Physical-Hardware E2E Sign-Off:**
   - Run the non-destructive isolated TLS validation runbook across Galaxy Z Flip5, Galaxy A17, and the 64×64 BLE LED panel before evaluating any default flag flips.
