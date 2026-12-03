# Physical Device Validation Log — PR 1C

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p1-security-integration`
- **Truthful Hardware Status:** During PR 1C execution, `adb devices -l` reported **no physical Android device connected** (`emulator-5554 offline`; Galaxy A17 `SM-A175F`, Galaxy Z Flip5, and 64×64 BLE LED were disconnected). **No physical-device tests are claimed as passed.**

---

## 1. Automated Production-Server E2E Evidence (`Verified`)

Tested against the **actual production `app.server.create_app()`** running on a live `aiohttp.web.TCPSite(..., ssl_context=app[DESK_TLS_CTX_KEY])` (`tests/test_p1c_e2e_tls.py`) plus live OkHttp ECDSA P-256 `wss://` handshake (`TlsPinningAndLiveWssTest.kt`):

| Scenario | Production Automated E2E | Physical SM-A175F | Physical Z Flip5 | 64×64 LED (BLE) |
| :--- | :---: | :---: | :---: | :---: |
| Fresh secure QR pairing + SPKI-bound SAS | **Verified** | Pending (connect USB) | Pending (connect USB) | N/A |
| Replayed / invalid pairing nonce rejected | **Verified** | Pending | Pending | N/A |
| Real HTTPS + WSS handshake (`hello.ack tls:true`) | **Verified** | Pending | Pending | N/A |
| Mac restart preserves SPKI & paired device | **Verified** | Pending | Pending | N/A |
| Incorrect certificate / SPKI mismatch rejected | **Verified** (`TlsPinningAndLiveWssTest`) | Pending | Pending | N/A |
| Authorized certificate rotation (dual-pin) | **Verified** (`TlsPinningAndLiveWssTest`) | Pending | Pending | N/A |
| Device revocation during active WSS connection | **Verified** (socket closed immediately) | Pending | Pending | N/A |
| Replay & duplicate `command.request` cached/rejected | **Verified** | Pending | Pending | N/A |
| Read-only `room_safe` device denied privileged command + redacted wire | **Verified** | Pending | Pending | N/A |
| Live scope change during active WSS connection | **Verified** | Pending | Pending | N/A |
| Plaintext HTTP/WS downgrade rejected | **Verified** | Pending | Pending | N/A |
| Existing device migration + Android app restart + Wi-Fi drop recovery | **Verified** (unit/vault) | Pending | Pending | N/A |
| Physical BLE Slot 1↔2/3 regression | Unit verified (`test_protocol.py`) | N/A | N/A | Pending (connect BLE) |

---

## 2. Isolated Hardware Validation Runbook (Non-Destructive)

When Galaxy A17 (`SM-A175F`) and/or Z Flip5 are reconnected via USB, run against an **isolated temp data directory & alternate port** so your production `~/Library/Application Support/LOY Studio` config and paired devices are never touched:

```bash
# 1. Start isolated production TLS Mac hub on port 18429
LOY_DATA_DIR=/tmp/loy-p1c-test \
LOY_NEXTGEN_TLS=1 LOY_NEXTGEN_SECURITY=1 LOY_NEXTGEN_ACTIONS=1 \
.venv/bin/python app/server.py --lan --port 18429

# 2. Fetch pairing QR payload from loopback
curl -sk https://127.0.0.1:18429/api/desk/admin/pairing-qr

# 3. Capture real device screenshots via ADB
adb -s <SERIAL> exec-out screencap -p > docs/next-generation/screenshots/a17_pr1c_<state>.png
```


---

## Consolidated Hardware Check Update (2026-12-02, Before P3A)

- **ADB Probe (`adb devices -l`):**
  - `R5CW90DE8FR` (**Samsung Galaxy Z Flip5 `SM_F731B`**): **Connected via USB** (`io.github.wahdanz.loystudio` installed; existing user configuration and working app data preserved untouched — no destructive overwrite performed).
  - `emulator-5554` (`sdk_gphone64_arm64`): **Online**.
  - **Samsung Galaxy A17 (`SM-A175F`)**: **Offline / Not connected**.
  - **64×64 BLE LED Panel**: **Not connected** (64×64 alert frame generation verified in Python).
- **Status:** Consolidated physical-hardware E2E validation across Flip5 + A17 + 64×64 LED remains an explicit **Pending release gate** before enabling secure mode (`LOY_NEXTGEN_*`) globally by default.


### Live Android Emulator Build & Runtime Validation (2026-12-02)
- **P3A Baseline:** `./gradlew :app:assembleDebug` (`BUILD SUCCESSFUL`), installed on `emulator-5554`, live screenshot `docs/next-generation/evidence/android-emulator-desk.png` (`100,548 B`).
- **P3B Unified Notification Experience:**
  - **APK Built:** `./gradlew :desk:testDebugUnitTest :intelligence:testDebugUnitTest :app:assembleDebug` (`BUILD SUCCESSFUL`).
  - **Installed & Launched on `emulator-5554` (`sdk_gphone64_arm64`):** `adb -s emulator-5554 install -r app-debug.apk` → `Success`; launched `io.github.wahdanz.loystudio/io.github.wahdanz.deskpanel.DeskActivity` cleanly.
  - **Live Android Emulator Screenshot:** `docs/next-generation/evidence/android-emulator-p3b-desk.png` (`23,381 B`).
  - **Live Desktop Notification Center Screenshot:** `docs/next-generation/evidence/pr-3b-notification-center-desktop.png` (`134,268 B`).
- **P4 Premium Multi-Display Experience:**
  - **APK Built & Tested:** `./gradlew :desk:testDebugUnitTest :intelligence:testDebugUnitTest :app:assembleDebug` (`BUILD SUCCESSFUL`).
  - **Installed & Verified Portrait + Landscape on `emulator-5554`:** `adb -s emulator-5554 install -r app-debug.apk` → `Success`; captured `docs/next-generation/evidence/p4-after/emulator-p4-portrait.png` (`93 KB`) and `emulator-p4-landscape.png` (`95 KB`).
  - **Emulator Performance (`dumpsys gfxinfo` / `meminfo`):** GPU p50 `9 ms` / p90 `15 ms` / p95 `20 ms`; TOTAL PSS `118.0 MB` (Java Heap `16.4 MB`, Native Heap `26.2 MB`). Explicitly labeled as emulator debug-APK measurements.
- **P5 Desktop Studio & Visual Deck Studio:**
  - **Live TLS/WSS 15-Step E2E & Ack Hardening (`tests/test_p5_deck_studio.py`):** Verified offline publish → reconnect → `deck.layout.sync` → `received` → `applied` (`synced`), rejection of stale/fabricated/duplicate/unassigned acks, per-device profile independence, import security hardening, app switch → `dev.tests.run` progress on info display → rollback.
  - **Real Chrome CDP Browser Interaction:** Verified live DOM clicks (`Duplicate`, `Assign Run Tests`, `Move Right`, `Undo/Redo`, `Portrait/Landscape`, `Save Draft`, `Publish`, `Rollback`) against running TLS `app/server.py` (`published_revision == 3`, `draft_revision == 4`).
  - **Android Emulator (`emulator-5554`):** Installed P5 `app-debug.apk` with `SyncedDeckLayout` validation/persistence/rendering and verified clean cold restart (`pidof` active).
  - **Outstanding Physical-Device Gates (Explicitly Open):** Physical-hardware E2E validation on Galaxy Z Flip5 (`R5CW90DE8FR` user data preserved untouched), Galaxy A17 (`SM-A175F`, offline), and 64×64 BLE LED (offline) — including physical sign-off for P3B, P4, and P5 — remains **Pending** before enabling any next-gen flag globally.

---

## Consolidated P1–P5 Physical Hardware Validation — Galaxy Z Flip5 (`SM-F731B`) + Mac (`2026-12-02`)

- **Isolated Environment:**
  - **Android Variant:** `LOY Next` (`io.github.wahdanz.loystudio.next`, Gradle flavor `nextgen`), own SharedPreferences (`desk_panel_next`), own Android Keystore alias (`loy_next_vault_aes256_v1`). Verified side-by-side coexistence with untouched `io.github.wahdanz.loystudio`.
  - **Mac Host Launcher:** `./scripts/loy-next.sh` (`LOY_DATA_DIR=~/Library/Application Support/LOY Studio Next`, port `18429`, hub name `LOY Next (Mac)`, isolated ECDSA P-256 TLS identity `sha256/TestHubSpkiPinExample1234567890abcdef123456=`).
  - **Isolated Flutter Workspace:** `~/Library/Application Support/LOY Studio Next/demo_flutter` (`ws_1127c6ab`, trusted, real `$HOME/fvm/default/bin/flutter`).
  - **Transport:** Wireless ADB (`<lan-adb-device>`) + pinned TLS/WSS over LAN (`<lan-hub-ip>:18429`).

### Verified on Physical Galaxy Z Flip5 (`SM-F731B`, `2640 × 1080`)

| Surface / Flow | Result | Evidence |
| :--- | :---: | :--- |
| Side-by-side install & fresh isolated Role Picker | **Verified** | `evidence/hw-validation/flip5-01-launch.png` |
| SPKI-bound TLS SAS pairing & live WSS connection | **Verified** | `SM-F731B` (`<paired-flip5-id>`) `online: true` on `https://<lan-hub-ip>:18429` |
| Least-privilege default scopes (`read.personal`, `control.scene`) | **Verified** | `Play / Pause` disabled with `Needs control.deck` (`flip5-04-standby-touchbar.png`) |
| Adaptive Touch Bar 2.0 + live NSWorkspace app tracking | **Verified** | `Antigravity IDE` → `Android Studio` (`flip5-04-standby-touchbar.png`, `flip5-05-deck-synced-studio.png`) |
| Visual Deck Studio publish → Flip5 validation → persistence → `deck.layout.ack` | **Verified** | `published_rev: 2` → `acked_revision: 2` (`status: synced`) + `<int name="syncedDeckRevision" value="2" />` persisted on Flip5 |
| Real Flutter `flutter test --machine` triggered by physical tap on Flip5 | **Verified** | `All 2 tests passed in 6.8s`, `● SUCCEEDED`, 100% progress bar (`flip5-06-flutter-pass.png`, `flip5-07-developer.png`) |
| Premium StandBy Clock, Developer & Notifications Inbox (zero private messages) | **Verified** | `flip5-05-standby-clock.png`, `flip5-07-developer.png`, `flip5-08-inbox.png` |
| Cold restart (`am force-stop`) persistence + automatic TLS/WSS reconnect | **Verified** | `reconnected_after_cold_restart: true`, persisted layout restored |
| Layout Rollback (`rev #3`) → Flip5 apply & authenticated ack | **Verified** | `rollback_rev: 3` → `acked_revision: 3` (`status: synced`), `<int name="syncedDeckRevision" value="3" />` (`flip5-09-rollback.png`) |

### Concrete Integration Blockers Found & Fixed During Hardware Validation
1. **macOS `WKWebView` TLS Black Screen & Loopback Hardening (`desktop_app.py`, `app/server.py`):** `pywebview` silently refused self-signed `https://127.0.0.1:18429`, rendering a blank `#08090d` window. **Fixed** by binding a strictly loopback-only ephemeral `127.0.0.1` UI site for `pywebview` with exact-`Host` DNS-rebinding resistance, `Origin` + `Sec-Fetch-Site` CSRF protection, a one-time bootstrap URL issuing a per-launch `HttpOnly; SameSite=Strict` cookie (`loy_ui_token`), and explicit `403` isolation blocking `/api/desk/ws`, `/api/desk/join*`, and `/display` so it can never bypass P1 TLS/WSS policies. Verified in `tests/test_webview_loopback_security.py`.
2. **Strict TLS/SAS Pairing — Zero Silent HTTP Downgrade (`HubClient.kt`, `PairingTransportPolicy.kt`, `SettingsScreen.kt`):** `HubClient.join()` now strictly performs SPKI-bound `joinWithSas()` and reports the actual TLS/SAS error on failure with zero automatic HTTP downgrade. Legacy plaintext HTTP pairing is only available via explicit user-selected compatibility mode (`joinLegacyHttp`), which refuses `https://` URLs and any already securely paired (`requireTls == true`) host. Verified in `HubClientPairingPolicyTest.kt`.
3. **Daytime Brightness Lock & Non-Overlapping StandBy Layout (`DeskActivity.kt`, `SettingsScreen.kt`, `StandByScreen.kt`):** Stopped the ambient light sensor from forcing `0.02f` brightness during daytime, added quick `Brightness` cycling (`System / 25% / 50% / 75% / 100%`), auto-switched `standbyMode` to `"always"` when opting into P4 UI, and replaced floating top/bottom overlays with docked non-overlapping header (`LOY` monogram, scene, brightness, `Exit StandBy`) and bottom nav bars (`flip5-14-native-touch-clean-layout.png`).
4. **Opt-In Experimental Native macOS Touch Bar Mirror (`macos/loy_touchbar_bridge.m`, `app/context/native_touchbar.py`, `app/desk_os.py`, `AdaptiveTouchBarView.kt`):**
   - Strictly experimental (`LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=0` by default; opt-in only via `./scripts/loy-next.sh --native-touchbar`).
   - Enforces separate least-privilege scopes (`touchbar.native.view`, `touchbar.native.interact`), personal-only privacy class (never streamed to shared/browser displays), TLS-only transport, input validation, 60 events/sec rate limit, stale `context_revision` rejection, immediate scope revocation (`touchbar.revoked`), graceful fallback (`touchbar.unavailable`), and subprocess cleanup on disconnect/shutdown. Verified in `tests/test_native_touchbar_security.py`.
   - Provides three selectable modes on Android (`Semantic`, `Hybrid`, `Native`) with `Semantic` as the reliable default/fallback.
   - Measured helper resource impact on Apple Silicon (`MacBookPro18,3`, PID `40735`): **0.5% CPU**, **16.4 MB RSS (`0.1%` RAM)**, ~12–18 KB/frame only on UI dirties (0 KB/s idle; helper stopped when no authorized viewer is online).
   - Verified live on physical Flip5: `2170×60` streaming, expand `<`, close `✕`, Volume Slider, Mission Control, and expanded Control Strip hardware keys (`Volume +` `63 → 69 → 75`, `Volume -`, `Mute`).

### Daily-Use Isolated `LOY Next` Environment (`scripts/loy-next.sh`)
- **Start (default Semantic mode):** `./scripts/loy-next.sh` (or `--headless` for LAN server only)
- **Start with experimental Native Touch Bar:** `./scripts/loy-next.sh --native-touchbar`
- **Stop cleanly (including Touch Bar helper):** `./scripts/loy-next.sh stop`
- **Check status:** `./scripts/loy-next.sh status`
- **Rebuild & install isolated Android APK (`io.github.wahdanz.loystudio.next`):** `./scripts/loy-next.sh rebuild-android [ADB_ADDR]`
- **Recompile macOS Touch Bar helper:** `./scripts/loy-next.sh rebuild-bridge`
- **Production preservation:** Existing `~/Library/Application Support/LOY Studio` (port `18420`) and Android `io.github.wahdanz.loystudio` are untouched.

### Regression Suites & Untested Scenarios
- **Python full regression suite:** `170 passed, 0 failed` (`pytest -q`, including `test_webview_loopback_security.py` and `test_native_touchbar_security.py`).
- **Android `:desk` & `:intelligence` unit tests:** `BUILD SUCCESSFUL` (including `HubClientPairingPolicyTest`).
- **Pre-existing `:app` `AlertRendererTest > framesMatchTheMac`:** Confirmed separately as pre-existing `main @ d089df3` golden mismatch (`AlertRenderer.kt:71-74` pre-Track-01 text offsets vs `alerts_golden.json`); not a regression and tracked separately in `release-blockers.md`.
- **Untested on physical Flip5 (not claimed complete):** P1 certificate rotation on physical device, P1 mid-session device revocation on physical device, P3B Android `NotificationListenerService` live source-dismiss on physical device, P4 portrait-mode thermal/battery soak, and multi-device simultaneous sync.

### Remaining Hardware Limitations (Explicitly Open)
- **Galaxy A17 (`SM-A175F`):** Pending physical pairing and E2E validation.
- **64×64 BLE LED Panel:** Disconnected during this pass; physical BLE Slot 1↔2/3 regression remains pending.
- **Android Recents UX:** `DeskActivity` has `excludeFromRecents="true"` (intentional for Home-app mode).

---

## P6A Local Audio Intelligence Validation (`2026-12-02`, `feat/nextgen-p6-audio-intelligence`)
- **Mac Benchmarks (`whisper.cpp v1.9.5`, `ggml-small.bin` + `ggml-silero-v5.1.2.bin`, Metal GPU):** EN `RTF 0.126` (`0.0%` WER), DE `RTF 0.155`, AR `RTF 0.163` (~6–9× faster than CPU-only `-ng`).
- **Live 10-Step E2E (`LOY Next (Mac)` + physical Galaxy Z Flip5 `<paired-flip5-id>`):** Selected `whisper-small`, started controlled synthetic session `aud_9a46b6027f` with explicit `consent=true`, transcribed live chunks (`RTF 0.435` first chunk, 4 finalized segments), streamed authorized captions (`audio.captions.view`) over pinned TLS/WSS, added bookmark, explicitly saved (`raw_audio_retained=false`), verified search + Markdown export (`572 B`), revoked `audio.captions.view` (`ai.transcription.revoked`), deleted session, and confirmed zero leftover temp/raw audio files.
- **Evidence:** `local-intelligence.md`, `audio-privacy.md`, `reviews/pr-6a-review.md`, `evidence/p6a/mac-desktop-p6a-settings.png`. (Flip5 was PIN-locked during final screencap; lock screen was respected and not bypassed.)
- **Preserved Release Blockers:** All 7 open gates remain explicitly tracked in `release-blockers.md`.

---

## P6C Contextual Desk Assistant Validation (`2026-12-03`, `feat/nextgen-p6-contextual-assistant`)
- **Live 12-Step Mac E2E (`https://127.0.0.1:18429`, `LOY_NEXTGEN_ASSISTANT=1`, Ollama `llama3.2:latest`):** All **12/12** steps passed — `<1 ms` deterministic resolution across EN/DE/Egyptian AR+EN (`8/8`), `691–991 ms` warm local Ollama natural-language fallback (`5,444 ms` cold load), `0 ms` immediate policy blocking of shell/privilege/injection utterances, unconfirmed mutating rejection (`confirmation_required`), real `flutter test --machine` execution via `ActionRegistry` (`All 2 tests passed in 2.8s`), deterministic contextual suggestion + snooze, grounded `meeting.ask` over a temporary saved session (subsequently deleted cleanly), stale `context_revision` rejection (`stale_context`), and duplicate `request_id` deduplication (`duplicate=True`).
- **Automated Regression Suites:** **184 passed, 0 failed** (`.venv/bin/pytest -q`); Android `:desk:testDebugUnitTest` & `:intelligence:testDebugUnitTest` **BUILD SUCCESSFUL**.
- **Physical Device Honesty Note:** Native Android Assistant overlay (`HubClient.kt`, `DeskPanelApp.kt`, `StandByScreen.kt`) compiles and passes unit tests; live physical UI verification on Galaxy Z Flip5 remains pending until unlocked (tracked under open release blocker RB-03). All 7 release blockers remain intact in `release-blockers.md`.
- **Evidence:** `pr-6c-plan.md`, `contextual-assistant.md`, `assistant-security.md`, `reviews/pr-6c-review.md`, `evidence/p6c/p6c_live_demo_and_benchmarks.json`.

---

## P7 Premium 64×64 Pixel Display Validation (`2026-12-03`, `feat/nextgen-p7-premium-pixel-display`)
- **RB-04 Cross-Platform Golden Parity Fix (Both `prod` & `nextgen`):** Updated Android `AlertRenderer.kt` to match Mac Track 01 (`app/smart_features.py` + `app/pixel_design.py`: `#E2E9ED`/`#60717E`, `y=41/52/46` + `42/53/47`, `FONT_3X5` for `> 9` chars) without modifying `mobile/test/fixtures/alerts_golden.json`. Both `:app:testProdDebugUnitTest` AND `:app:testNextgenDebugUnitTest` (`AlertRendererTest > framesMatchTheMac`) pass **100%**.
- **Native 64×64 Visual Gallery & QA:** Visually reviewed all 37 modes across 3 enlarged 4× nearest-neighbor contact sheets, fixed 4 rendering defects (`clock.editorial`/`clock.night` date truncation, `dev.attention` `!` overlap, `weather` `°C` centering, `ambient.seasonal` diagonal alignment), generated interactive `docs/next-generation/evidence/p7/gallery.html`, 37 native 64×64 PNGs, and 37 animated GIFs (avg `1,088 B`, max `4,611 B`; **estimated** ~0.57–2.43 s at 1.9 KB/s BLE — not measured hardware throughput).
- **Automated Regression Suites:** **194 passed, 0 failed** (`.venv/bin/pytest -q`, including overlapping transients, failed transfer retry, and reconnect restoration); Android `:app:testProdDebugUnitTest`, `:app:testNextgenDebugUnitTest`, `:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest` all **BUILD SUCCESSFUL**.
- **Physical 64×64 BLE Hardware Honesty Note:** Re-ran `BleTransport.scan(timeout=8.0)` — **`0` LOY BLE devices found** (panel powered off / out of range / connected elsewhere). Simulated previews and estimated transfer times are NOT counted as physical hardware evidence; **RB-02** remains explicitly **Open** for P8 physical BLE verification.

---

## P8 Release Stabilization Validation (`2026-12-03`, `feat/nextgen-p8-release-stabilization`)
- **Automated Full Matrix:** **197 passed, 0 failed** (Python), **13/13** desktop JS syntax checks, **all 4 Android Gradle unit suites** (`:app:testProdDebugUnitTest`, `:app:testNextgenDebugUnitTest`, `:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest`), and `:app:assembleNextgenDebug` RC APK (`dist/v5.0.0-rc.1/loy-next-5.0.0-rc.1-android-debug.apk`).
- **RB-07 Resolved:** Android backup exclusions verified for `desk_panel_next.xml`, `desk_panel_secrets_next.xml`, and `desk_panel_secrets.xml`.
- **Physical Hardware Status (Honest Accounting):** During P8, `adb devices -l` showed no physical Galaxy A17 or unlocked Galaxy Z Flip5 attached, and `BleTransport.scan(timeout=8.0)` found `0` LOY BLE panels. Therefore **RB-01**, **RB-02**, and **RB-03** remain explicitly **Open** and block public general release (`release-readiness.md`).
