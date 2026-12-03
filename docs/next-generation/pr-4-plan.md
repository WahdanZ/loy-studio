# PR 4 Implementation Plan — Premium Multi-Display Experience

- **Branch:** `feat/nextgen-p4-premium-display-experience` (stacked on P3B `02104f0`)
- **Feature Flag:** `DeskSettings.premiumDisplayUi` (boolean, default `false` — existing Track 03 StandBy and legacy Dashboard remain completely intact when OFF; P4 Premium Experience activates when enabled or opted-in via role/layout picker).
- **Non-Goals:** Zero new context engines, event stores, or WebSocket clients; zero fabricated Run/Debug/Hot Reload implementations; zero breaking changes to BLE 64×64 LED protocol or P1–P3 security invariants.

---

## 1. Architecture & File Change Map

| Area | Files | Responsibility |
| :--- | :--- | :--- |
| **Design System Tokens & Components** | `mobile/android/desk/.../ui/LoyDesignSystem.kt` (NEW) | Unified Track 01 semantic tokens, typography scale (`tnum`), spacing/shape/surface hierarchy, ≥48dp action buttons, status pills (icon+label+color), progress bars, offline/empty states, adaptive window size classes (`LoyViewport`) |
| **Display Roles & Preferences** | `mobile/android/desk/.../standby/DisplayRole.kt` (NEW), `data/Prefs.kt`, `AndroidManifest.xml`, `DeskActivity.kt` | Capability-driven Display Roles (`INFORMATION`, `INTERACTIVE_CONTROL`, `HYBRID`, `SHARED_ROOM`, `AMBIENT`), orientation preference (`auto`/`landscape`/`portrait`), Touch Bar layout mode (`touch_bar`/`stream_deck`/`expanded`), clock style (`minimal`/`editorial`/`utility`), unlock `sensorLandscape` when user selects `auto`/`portrait` |
| **Premium StandBy** | `mobile/android/desk/.../standby/StandByScreen.kt`, `standby/StandByPremiumPages.kt` (NEW), `standby/StandByPolicy.kt` | Distinct responsive pages: **Clock** (digital/analog/pixel/dual + minimal/editorial/utility + weather/countdown), **Today**, **Timeline** (planned vs observed lanes, grouped/filtered), **Developer** (active app/workspace, live progress bar, build/test results, AI agent attention, Mac stats), **Media** (artwork frame, track/artist, progress, ≥48dp controls), **Notifications** (unread count, highest priority, privacy-safe preview, quick inbox), **Focus** (progress ring, scene, time remaining, next event), plus preserved **Pixel** & **Control Deck** |
| **Adaptive Touch Bar 2.0** | `mobile/android/desk/.../ui/AdaptiveTouchBarView.kt` | Clear 6-zone separation (Context Header, Contextual Actions, Pinned Actions, System Controls, Notifications pill, Task Feedback), layout modes (Compact Touch Bar, Stream Deck Grid, Expanded Deck, Media, Developer, Meeting, Generic), stable slot placement (no jumping), ≥48dp touch targets, honest disabled reasons (removes raw `"PR 2C"` labels), touch guard during app switching |
| **App Wiring & Performance** | `mobile/android/desk/.../ui/DeskPanelApp.kt`, `DeskSettings` | `@Immutable` UI models, cached formatters, tap-to-jump page nav rail/pill bar, role-aware default pages & scene auto-focus (respecting manual user override), offline usability |
| **Tests** | `mobile/android/desk/src/test/.../DisplayRoleAndLayoutTest.kt` (NEW) | Unit tests for DisplayRole defaults/coordination, orientation policy, Touch Bar layout/slot stability, planned vs observed timeline separation, and adaptive scene routing |
| **Docs & Evidence** | `p4-ux-audit.md`, `p4-design-system.md`, `p4-display-layouts.md`, `prototypes/p4-interactive-prototype.html`, `reviews/pr-4-review.md`, `evidence/p4-before/`, `evidence/p4-after/` | Audit, design tokens, layout specs, interactive prototype, before/after screenshots, performance measurements, P5 proposal |

---

## 2. Rollout & Verification Plan

1. **Before-and-After Audit:** Capture baseline emulator screenshots, audit every surface against Apple StandBy / Touch Bar / Stream Deck interaction principles.
2. **Design System & Roles:** Build `LoyDesignSystem.kt` and `DisplayRole.kt` reusing Track 01 `Palettes` (`Dark`, `Light`, `RedNight`, `Pixel`).
3. **StandBy & Touch Bar 2.0:** Implement adaptive portrait + landscape layouts using `BoxWithConstraints` (`LoyViewport`), never stretching portrait into landscape.
4. **Tests & Measurements:** Run `./gradlew :desk:testDebugUnitTest :intelligence:testDebugUnitTest :app:assembleDebug` and `.venv/bin/pytest -q tests/`, install APK on `emulator-5554`, capture live portrait + landscape screenshots, and collect real `dumpsys gfxinfo` / `meminfo` frame & memory measurements.
