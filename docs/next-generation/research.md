# Technical Research, Platform Verification & Competitive Analysis

- **Audit Date:** 2026-12-02
- **Evidence Tiers:** **A** = Official vendor documentation / verified on local Mac (`MacBookPro18,3`, macOS `26.0`, Xcode `26.3`, `SM-A175F` Android `16`); **B** = Direct source inspection of `WahdanZ/loy-studio` @ `d089df3`; **C** = Competitive interaction design reference (no proprietary assets copied).

---

## 1. Platform API Feasibility Matrix (Tier A Verified)

| Platform / API | Official Reference | License / Cost | Feasibility & Constraints on Target Setup |
| :--- | :--- | :--- | :--- |
| **macOS `NSWorkspace`** (`frontmostApplication`, `NSWorkspaceDidActivateApplicationNotification`) | [Apple AppKit NSWorkspace](https://developer.apple.com/documentation/appkit/nsworkspace) | System framework (PyObjC already bundled in `desktop_app.py`) | **Primary Context Provider.** Event-driven bundle ID + localized name + PID; **no Accessibility or Automation permission required**. Replaces 15s `osascript` poll in `app/smart_features.py:103`. |
| **macOS `NSStatusItem` / `NSMenu`** | [Apple AppKit NSStatusItem](https://developer.apple.com/documentation/appkit/nsstatusitem) | System framework | **Already implemented** in `desktop_app.py:163`. Extend cleanly for context/attention/health; do not duplicate macOS Control Center. |
| **macOS `AXUIElement`** | [Apple ApplicationServices AXUIElement](https://developer.apple.com/documentation/applicationservices/axuielement) | System framework | **Secondary Curated Fallback (Opt-in).** Requires explicit user grant in System Settings → Privacy & Security → Accessibility. Apps vary in menu/identifier stability; localized labels are fragile. Must revalidate PID/bundle/enabled state before execution. Never auto-execute discovered items. |
| **macOS `NSTouchBar` & Sidecar** | [Apple NSTouchBar](https://developer.apple.com/documentation/appkit/nstouchbar), [Sidecar](https://support.apple.com/en-us/102597) | System framework | **OS Restricted for Mirroring.** `NSTouchBar` is app-owned. Sidecar is iPad-only with no Android API. `MacBookPro18,3` has no hardware Touch Bar; `DFRFoundation.framework` is private; `sindresorhus/touch-bar-simulator` is discontinued. **Verdict: Semantic controls are primary; native mirror is experimental-only.** |
| **macOS `UNUserNotificationCenter`** | [Apple UserNotifications](https://developer.apple.com/documentation/usernotifications/unusernotificationcenter) | System framework | **OS Restricted for Other Apps.** Only accesses LOY Studio's own notifications. Never scrape macOS Notification Center SQLite DBs. Use dedicated adapters (Calendar EventKit, IDE/CLI, Claude Code, GitHub/CI). |
| **macOS `CoreAudio`** | [Apple CoreAudio](https://developer.apple.com/documentation/coreaudio) | System framework | **Supported** for volume, mute, and audio output device enumeration/switching without shell scripts. |
| **macOS `EventKit`** | [Apple EventKit](https://developer.apple.com/documentation/eventkit) | System framework | **Already implemented** in `app/smart_features.py:310-361`. Requires Calendar permission; falls back to ICS URL. |
| **macOS `ScreenCaptureKit`** | [Apple ScreenCaptureKit](https://developer.apple.com/documentation/screencapturekit) | System framework | **Deferred.** Requires Screen Recording permission and visible OS indicator; out of scope for P1–P5. |
| **Android `NotificationListenerService`** | [Android NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService) | Android SDK | **Already implemented** in `LoyNotificationListener.kt`. Requires explicit user Notification Access grant. Supports `onNotificationPosted`, `onNotificationRemoved`, and `cancelNotification(key)` (source dismiss, subject to OS/work-profile limits). |
| **Android Keystore / Encrypted Storage** | [Android Keystore System](https://developer.android.com/privacy-and-security/keystore) | Android SDK / Jetpack | **Required in P1** to protect paired hub tokens and optional API keys instead of plain `SharedPreferences`. |
| **Flutter CLI & ADB** | [Flutter CLI](https://docs.flutter.dev/tools/flutter-cli), [ADB](https://developer.android.com/tools/adb) | BSD-3 / Apache-2.0 | **Verified locally** (`$HOME/fvm/default/bin/flutter`, `adb`). Ideal for Slice 1 trusted local task execution via fixed argv (`["flutter", "test", "--machine"]`) with no shell interpolation. |
| **Sherpa-ONNX + Silero VAD** | [k2-fsa/sherpa-onnx](https://k2-fsa.github.io/sherpa/onnx/) | Apache-2.0 / MIT | **Already integrated** in `mobile/android/intelligence/` (v2.0.3). Verified offline on ARM64 Android. |

---

## 2. Native macOS vs LOY Studio Boundary (Complement, Don't Duplicate)

| macOS Native Surface | What macOS Already Does Best | What LOY Studio Adds (Unique Value) |
| :--- | :--- | :--- |
| **Control Center** | Local Wi-Fi/BT/AirDrop/Display/Focus toggles on the Mac screen | Remote, physical-feel hardware controls on unfolded Flip5 underneath the monitor (no cursor travel or context switch) |
| **Menu Bar** | App-level quick actions & status indicators | Compact `▣ LOY` popover showing desk scene, active context reason, Focus hold, priority attention count, and A17/Flip5/LED health |
| **Notification Center** | All macOS local app banners | Cross-device routing (Android opt-in notifications + Claude Code + build/test results + calendar countdowns) with Focus holds and room-safe redaction |
| **Shortcuts** | User-authored macOS automation workflows | Triggering explicitly allowlisted named Shortcuts from Flip5 without opening Shortcuts.app |
| **Widgets / StandBy** | Single-device glanceable widgets (iOS/macOS only) | Coordinated multi-surface desk state across Android (A17 + Flip5), 64×64 LED, and TV/Browser with developer & agent awareness |

---

## 3. Competitive Design Synthesis (Tier C — Principles Only)

| Reference | Strength Adopted | Weakness Avoided |
| :--- | :--- | :--- |
| **Apple StandBy** | Calm OLED black negative space, oversized tabular clock, glanceable two-column landscape, Red Night mode | iOS-only lock-in; no developer/IDE/Mac command integration |
| **Elgato Stream Deck** | Large tactile keys, automatic per-app profile switching, persistent pinned actions, clear visual feedback | Proprietary hardware; requires dedicated USB device and heavy desktop daemon |
| **Raycast** | Fast keyboard-first command palette (`⌘K`), structured typed actions with clear availability | Mac-screen only (requires shifting focus away from IDE) |
| **Home Assistant** | Local-first privacy, explicit integration health/diagnostics, explainable automation traces | Overly dense generic dashboard grids unsuitable for 1–2m desk glanceability |
| **KDE Connect / Touch Portal** | Cross-device LAN pairing, notification bridging, remote media/deck controls | Broad un-scoped permissions or raw macro/keystroke injection risks |
| **DAKboard / iStat Menus** | Clean agenda timelines and compact telemetry readouts | Cloud subscriptions (DAKboard) or cluttered multi-graph widgets (iStat) |

---

## 4. Open Hardware & Design Decisions to Confirm Before P1

1. **Galaxy Z Flip5 exact metrics & mount clearance:** Confirm unfolded resolution/dpi via ADB and physical underside clearance of the Dell 24-inch monitor before mechanical CAD.
2. **Android TLS pinning UX:** Confirm whether self-signed local CA / leaf cert pinning during the 6-digit pairing handshake (TOFU pinned SHA-256 SPKI fingerprint displayed alongside the 6-digit code) is acceptable for LAN `wss://` on phones and browsers.
3. **Registered Flutter workspace for Slice 1:** Confirm which local Flutter project path on the Mac should be the first registered workspace for `dev.tests.run`.
4. **Optional Touch Bar research spike:** Confirm whether to defer Native Touch Bar Mirror indefinitely (recommended, semantic-only) or schedule an isolated experimental spike later.
