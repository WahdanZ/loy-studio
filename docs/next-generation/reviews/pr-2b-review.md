# PR 2B Review — Context Engine, Adaptive Touch Bar, Benchmarks & Verification

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p2-context-engine` (stacked on PR 2A `66a2af4`, committed locally after final review fixes)
- **Feature Flags:** `LOY_NEXTGEN_CONTEXT=0`, `LOY_EXP_TOUCHBAR_MIRROR=0` (**OFF by default**)

---

## 0. Final PR 2B Review — Concrete Defects Found & Fixed

1. **Cold-Restart Incomplete Timeline & Cross-Host Cursor Leakage (`HubClient.kt`):** Previously `HubClient` sent `prefs.eventsCursor` on cold app restart even though the local timeline projection wasn't persisted to disk, which could produce an incomplete timeline after restart, and did not reset cached context/timeline when switching hosts. Fixed by tracking `syncedHostUrl` and `hasHydratedSnapshot` in memory: cold starts and host switches always reset host-bound state (`resetHostBoundState()`) and request a fresh `events.snapshot`; same-host in-memory reconnects send `(events_cursor, events_epoch)`.
2. **Permission Downgrade Clearing Cached Personal Info (`HubClient.kt`):** Added immediate clearing of `_eventTimeline` and `_commandFeedback` whenever `hello.ack` downgrades `canReadPersonal` from `true` to `false` or `events.resync_required` arrives with `reason == "scope_changed"`.
3. **Accessibility Permission vs. Supported Execution (`app/context/providers.py`):** Distinguished `AXIsProcessTrusted()` permission status from actual supported menu execution: `ax.*` actions remain `available=False` (`maturity="integration_required"`) even when Accessibility is granted until a curated execution adapter is wired, ensuring unsupported actions are never presented as working controls.
4. **Actual Android Timeline Rendering (`StandByScreen.kt`):** Wired `eventTimeline` into `StandByTodayPage` so synced hub timeline items render natively on Android (not only parsed in `HubClient`).
5. **Latency Clarification:** The `0.989 ms` mean / `1.512 ms` p95 measurement below is **server-to-WebSocket delivery latency** on loopback WSS (`debounce_ms = 0`), NOT full end-to-end foreground-switch-to-Android-UI-render latency (which adds macOS `NSWorkspace` dispatch + `120 ms` debounce + Wi-Fi RTT + Compose frame time). Physical Android / emulator visual validation remains **Pending** because hardware/emulator are offline.

---

## 1. Ten-Step Working Demonstration & Evidence

Executed live against the production `app/server.py` (`create_app()`) with `LOY_NEXTGEN_TLS=1`, `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_ACTIONS=1`, `LOY_NEXTGEN_EVENTS=1`, `LOY_NEXTGEN_CONTEXT=1` in `tests/test_p2b_context_engine.py::test_ten_step_live_wss_adaptive_touchbar_demo_and_latency`:

1. Launched real Mac host with pinned ECDSA P-256 HTTPS/WSS.
2. Paired and connected Android display (`AndroidDeck`) and read-only display (`RoomTV`).
3. Switched foreground apps across Android Studio → Finder → Safari → UnknownApp (`generic`) → Android Studio; verified automatic `context.update` pushes with exact profile & `context_revision`.
4. Verified `RoomTV` (read-only) saw all control actions marked `available=False` (scope-aware) and future PR 2C Flutter actions marked `available=False, maturity="future"`.
5. Executed supported non-destructive semantic action (`scene.coding`) at current `context_revision` → verified `command.result` (`succeeded`) and scene change + timeline event.
6. Switched foreground app to Safari and sent a command with the previous `context_revision` → verified server rejected with `stale_context`.
7. Triggered manual profile override (`meeting`) over WS → verified immediate `context.update`.
8. Disconnected and reconnected client → verified `context.snapshot` restored current app (`Safari`), manual override (`meeting`), and timeline state.

> **Hardware Honesty Note:** Physical Galaxy A17, Galaxy Z Flip5, and 64×64 LED were not connected over USB/BLE during this session (`emulator-5554` was offline). All live WSS E2E steps ran against the real production Python hub with real TLS/WSS clients, and all Android Kotlin/Compose models, `HubClient`, `Prefs`, `AdaptiveTouchBarView`, and `StandByScreen` compiled and passed JVM unit tests (`:desk:testDebugUnitTest`). Physical-device validation remains an explicit release gate in [device-validation.md](device-validation.md).

---

## 2. Real Measured Foreground-Switch-to-Client Latency

Measured on `MacBookPro18,3` (M1 Pro, `macOS 26.0`, Python `3.12.16`) over live local pinned `wss://` (`n = 20` foreground switches across Android Studio, Safari, Finder, VS Code, Zoom):

| Metric | Measured WSS Delivery (`debounce_ms = 0`) | Interactive Effective (`debounce_ms = 120`) | Target |
| :--- | :---: | :---: | :---: |
| **Mean** | **`0.989 ms`** | `~121.0 ms` | — |
| **p50** | **`0.965 ms`** | `~121.0 ms` | — |
| **p95** | **`1.512 ms`** | `~121.5 ms` | **< 500 ms** |
| **Max** | **`1.512 ms`** | `~121.5 ms` | — |

---

## 3. Complete Test & Visual Evidence

- **Python Full Suite (`.venv/bin/pytest -q tests/`):** **154 passed, 0 failed, 0 skipped** (including 4 PR 2B suites in `tests/test_p2b_context_engine.py`).
- **Syntax Checks:** `py_compile` (`app/context/*.py`, `app/desk_os.py`, `app/server.py`, `desktop_app.py`) + `node --check app/static/automations.js` → **0 errors**.
- **Android Gradle (`:desk:testDebugUnitTest :intelligence:testDebugUnitTest`):** **BUILD SUCCESSFUL** (including new `AdaptiveContextTest` covering parsing, section separation, `AdaptiveTouchGuard` settle window & stale-revision rejection, and `EventTimelineState` snapshot/delta dedup & resync).
- **Live Desktop UI Evidence:** `docs/next-generation/evidence/pr-2b-adaptive-context-desktop.png` (captured from running `LOY_NEXTGEN_CONTEXT=1 LOY_NEXTGEN_EVENTS=1` Mac host).
- **Native Touch Bar Research:** `docs/next-generation/research/native-touchbar-feasibility.md` (real `MacBookPro18,3` / `macOS 26.0` / `Xcode 26.3` probe evidence).
