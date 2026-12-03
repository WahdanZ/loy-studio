# Phase Zero — Repository, Environment & UX Audit

- **Date:** 2026-12-02
- **Repository:** `https://github.com/WahdanZ/loy-studio`
- **Branch / HEAD:** `main` @ `d089df3` (`docs(readme): document LOY Intelligence offline local AI, Live Captions & StandBy device switcher`), release tag `v4.6.0` (`9a96cf9`)
- **Working Tree State:** Clean except untracked handoff package `LOY-Studio-Handoff/` (preserved untouched).
- **Phase Zero Status:** Docs-only audit & architecture baseline. **Zero production files modified.**

---

## 1. Verified Host, Toolchain & Hardware Environment

| Component | Observed Value | Evidence / Notes |
| :--- | :--- | :--- |
| **Mac Model** | `MacBookPro18,3` (14-inch MacBook Pro, Apple M1 Pro) | `sysctl -n hw.model machdep.cpu.brand_string` — **no physical Touch Bar** |
| **macOS** | `26.0` (Build `25A354`) | `sw_vers` |
| **Xcode** | `26.3` (Build `17C529`) | `xcodebuild -version` |
| **Python** | `3.12.16` (`.venv`) | `.venv/bin/python --version` |
| **Node.js** | `v20.16.0` | `node --version` |
| **JDKs** | OpenJDK `25.0.2` (default), OpenJDK `22.0.2`, JBR `17.0.14`, Android Studio bundled JBR | `/usr/libexec/java_home -V` (`:capacitor-android` requires Java 21) |
| **Developer Tools** | Flutter (`$HOME/fvm/default/bin/flutter`), ADB (`platform-tools/adb`), VS Code (`/usr/local/bin/code`), Android Studio, Xcode | Installed locally |
| **Connected Android Hardware** | **Samsung Galaxy A17 (`SM-A175F`)**, Android `16` (API `36`), Physical `1080×2340` (`19.5:9`), `450 dpi` (override `420 dpi` → **`411×891 dp`** portrait / **`891×411 dp`** landscape) | `adb -s R5GL54S95RT shell wm size && wm density` |
| **Galaxy Z Flip5** | Not connected via USB during P0 audit (exact unfolded dp metrics to be confirmed on hardware; nominal `1080×2640` / `22:9`) | Pending physical ADB check |
| **64×64 LED Panel (`EXYC-A`)** | Not connected over BLE during P0 audit | Physical BLE verification required in hardware gate |

---

## 2. Baseline Test Results

| Suite | Command | Result | Notes |
| :--- | :--- | :--- | :--- |
| **Python Unit & Integration** | `.venv/bin/pytest -q tests/` | **125 passed, 0 failed, 0 skipped** (`8.77s`) | Covers `protocol/`, `server.py`, `desk_os.py`, `desk_rules.py`, `desk_layout.py`, `desk_hub.py`, `desk_captions`, `desk_remote`, `desktop_app.py`, `calendar`, `transit`, `pixel_design` |
| **Python Syntax** | `.venv/bin/python -m py_compile app/server.py app/smart_features.py app/desk_os.py app/desk_rules.py app/desk_layout.py app/desk_hub.py app/security.py desktop_app.py build_portable.py` | **Passed** (0 errors) | Matches CI syntax check |
| **Frontend JS Syntax** | `node --check app/static/{app,home,screens,automations,desk,display,ui}.js` | **Passed** (0 errors) | Vanilla JS, zero build step |
| **Android `:desk` Unit Tests** | `./gradlew -Dorg.gradle.java.home=.../openjdk-22.0.2/Contents/Home :desk:testDebugUnitTest --no-daemon --rerun-tasks` | **61 passed, 0 failed, 0 skipped** (17 suites) | Root cause of earlier Java 21 error was `~/.gradle/gradle.properties` pinning `jbrsdk_jcef-17.0.14`; CLI `-Dorg.gradle.java.home` override resolves it with zero repo edits |
| **Android `:intelligence` Unit Tests** | `./gradlew -Dorg.gradle.java.home=.../openjdk-22.0.2/Contents/Home :intelligence:testDebugUnitTest --no-daemon --rerun-tasks` | **7 passed, 0 failed, 0 skipped** (1 suite) | Clean pass |
| **Android `:app` Unit Tests** | `./gradlew -Dorg.gradle.java.home=.../openjdk-22.0.2/Contents/Home :app:testDebugUnitTest --no-daemon --rerun-tasks` | **23 passed, 1 pre-existing failure, 0 skipped** (24 total) | Pre-existing failure on `main @ d089df3`: `AlertRendererTest > framesMatchTheMac` (`AlertRendererTest.kt:26` golden mismatch after Track 01 LED borderless redesign). Not a regression; do not conflate with Next-Gen changes. |

---

## 3. Codebase & Architecture Audit Findings

### 3.1 What Already Exists and MUST Be Reused (Do Not Rewrite)

1. **Desk OS Hub (`app/desk_os.py`, 1,106 lines)**
   - Complete scene state machine (`SCENES` L49–56, custom scenes L409–448, `set_scene` L685–736, manual holds `HOLD_MODES` L64, breakthrough rules `meeting`/`call` L65, `led_override` L621–643).
   - 6-digit pairing flow (`request_join` L256–271, `answer_join` L273–295, `join_status` L297–309) with 120s TTL, max 5 pending joins, 32-byte random token stored as SHA-256 `tokenHash` in `desk_os.json` (`0o600` at L219).
   - Role model (`ROLES = ("display", "remote")` L76, `handle_admin` L898–930) enforcing that remotes cannot edit deck commands, grant roles, or remove other remotes.
   - Explicit opt-in live transcription fan-out (`gets_captions` L471–475, `handle_transcription` L818–866) with per-session sequence dedup and zero disk persistence.
   - Activity ring buffer (`self.activity = deque(maxlen=200)` L164, `log_activity` L610–619).
2. **Pure Rules Engine (`app/desk_rules.py`, 181 lines)**
   - Deterministic priority rules (`meeting:10 > call:9 > away:5 > night:4 > coding:2`) with human-readable `reason` strings (`active_rule` L83–95), alert rules (`claude_alerts`, `meeting_soon_alerts`), and `prioritize_alerts` (L150–166).
3. **Dense 4-Column Layout Engine (`app/desk_layout.py`, 151 lines)**
   - Shared across Python (`place`/`pages`), Kotlin (`DeskGrid.kt`), and Browser (`display.js`), with 16 typed cards (`CARDS` L25–42), per-scene defaults, and validation (`clean_items` L75–102).
4. **Mac Data & Safe Control Deck (`app/desk_hub.py`, 263 lines)**
   - `DECK_KINDS` (L38–46): `media`, `app`, `url`, `shortcut`, `mute_mic`, `mute`, `display_sleep` — all executed via `subprocess` argument lists with **no shell** (`run_deck` L227–253).
   - `claude_sessions` (L148–190) parses `~/.claude/projects/*/*.jsonl` locally without exposing message contents.
   - `mac_stats` (L110–128) and `mac_music` (L131–145).
5. **LAN Security Primitives (`app/security.py`, 263 lines)**
   - `LanAuthStore` (PBKDF2-SHA256 240k iterations, per-device hashed sessions, 30-day idle TTL), `LoginRateLimiter` (exponential lockout), `host_allowed` (DNS-rebinding guard), `same_origin` (CSRF guard).
6. **Native macOS Menu Bar (`desktop_app.py` L163–450 + `macos/menubar_app.py`)**
   - `NSStatusBar` `▣ LOY` menu item with live status polling, scene checkmarks, join-request count, LED controls, and deep links.
7. **Android LOY Desk (`mobile/android/desk/`)**
   - `StandByScreen.kt` (865 lines): 7 pages (`Clock`, `Today`, `Focus`, `Music`, `Pixel`, `Control Deck`, `Developer`), 4 clock faces, 1-tap Wi-Fi device switcher, burn-in drift, Dark/Light/Red Night/Adaptive themes.
   - `MomentPolicy.kt` (82 lines): priority-based Moment queue (1–5), dedup, expiry, DND filtering, and `RestorePoint`.
   - `StackLogic.kt` (60 lines): `SMART`/`MANUAL`/`PINNED` Smart Stack logic with 120s manual retention.
   - `Agenda.kt` (67 lines): on-device merge of Mac + phone calendars (phone titles never leave the phone).
   - `HubClient.kt` (270 lines) + `HostServer.kt` / `HostDesk.kt` (Android Host mode) + `RemoteScreen.kt` / `ControlHubView.kt` (Android Remote mode).
8. **Android Notification Listener (`mobile/android/app/.../LoyNotificationListener.kt`, 73 lines)**
   - Already extends `NotificationListenerService`, filters group summaries, ongoing events (except calls), and system categories, deduplicates within 20s, and extracts only app label + sender (never message body). Currently routes only to BLE LED via `DisplayHub.onPhoneNotification`.
9. **Offline Local AI (`mobile/android/intelligence/`)**
   - Production Sherpa-ONNX v2.0.3 + Silero VAD v5 with SHA-256 verified Model Manager (Parakeet TDT 0.6B v3, Omnilingual 300M CTC, Whisper INT8), Live Captions, and offline meeting notes.

---

### 3.2 Critical Gaps & Security Findings (Observed in Code)

| # | Severity | Finding | Exact Code Location |
| :--- | :---: | :--- | :--- |
| **F1** | **Critical** | **Plaintext LAN transport for Desk OS:** `/api/desk/ws`, `/api/desk/join`, and `/api/desk/join/{id}` run over plaintext `http://` and `ws://` (`web.TCPSite` without `ssl_context`). Android explicitly sets `<base-config cleartextTrafficPermitted="true" />`. | `desktop_app.py:96`, `app/server.py:4642`, `HubClient.kt:84`, `network_security_config.xml:5` |
| **F2** | **Critical** | **No per-device action scopes:** Any paired display (including a browser/TV with `role="display"`) can send `tap {kind: "deck"}`, `tap {kind: "media"}`, `tap {kind: "scene"}`, or `tap {kind: "led"}`. `layout_msg()` sends the full `deck` list to every display. | `app/desk_os.py:532`, `app/desk_os.py:1052-1088` |
| **F3** | **High** | **No privacy projection for shared/room displays:** `state_msg()` sends `meeting` and `agenda` (with Mac calendar titles) to every connected display, including browsers/TVs. | `app/desk_os.py:492-493` |
| **F4** | **High** | **Plaintext token & API key storage on Android:** `Prefs.kt` stores `hubToken`, `savedHubs` tokens, and `meetingAiApiKey` in standard `SharedPreferences`, and `AndroidManifest.xml` has `android:allowBackup="true"`. | `Prefs.kt:63,142-160`, `mobile/android/app/src/main/AndroidManifest.xml:7` |
| **F5** | **High** | **No command idempotency, context revision, or replay protection:** `handle_tap` executes deck/media/scene actions fire-and-forget without `request_id`, `context_revision`, expiry, or execution status responses. | `app/desk_os.py:1068-1079`, `HubClient.kt:136-139` |
| **F6** | **Medium** | **Polling `osascript` for frontmost app (15s interval):** `get_macos_frontmost_app()` shells out to `osascript` / System Events every 15s and returns only localized app name (no bundle ID, no push notifications, requires Automation permission). | `app/smart_features.py:103-109`, `app/desk_os.py:74` |
| **F7** | **Medium** | **Portrait orientation locked out on Android:** `DeskActivity` hardcodes `android:screenOrientation="sensorLandscape"`. A17 portrait mode cannot activate without updating manifest & responsive Compose layouts. | `mobile/android/desk/src/main/AndroidManifest.xml:36` |
| **F8** | **Medium** | **Ephemeral activity log & no sequence cursor:** `self.activity` is an in-memory `deque(maxlen=200)` lost on restart; `/api/desk/ws` sends full `state` snapshots without stream sequence numbers or delta/gap recovery. | `app/desk_os.py:164,370-373` |
| **F9** | **Medium** | **Notification listener isolated from Desk OS:** `LoyNotificationListener.kt` only forwards to BLE `DisplayHub`, does not implement `onNotificationRemoved`, and does not publish normalized notifications to Desk OS hub. | `LoyNotificationListener.kt:17-53` |
| **F10** | **Low** | **Monolithic `app/server.py` (5,043 lines):** Desk OS routes, BLE control, clock rendering, and scheduling all live in one file; new Next-Gen capabilities should be added as clean, small modules (`app/security/`, `app/actions/`, `app/context/`, `app/events/`, `app/integrations/`). | `app/server.py:1-5043` |

---

## 4. Prototype Reconciliation & UX Critique

We compared `LOY-Studio-Handoff/prototype/index.html` (and all 21 screenshots) against the **live LOY Studio v4.6.0** UI (`docs/screenshots/desktop_home.png`, `docs/redesign/deliverables/03-samsung-live/`, `app/static/tokens.css`, `docs/adr-001-ux-redesign.md`).

### 4.1 Token & Visual Alignment (Challenge to Handoff Prototype)
- **Adopt existing Track 01 semantic hues (already shipped in `tokens.css` & 52 LED GIFs):**
  - Handoff prototype uses generic `#A5E3C2` / `#EAC585` / `#EF8585` / `#8EBFFF`.
  - Actual LOY Studio Track 01 (approved & unified across 64×64 LED, desktop, and Android StandBy) uses:
    - Coding / Online: **`#57D7A1`**
    - Focus / Info: **`#66B9F1`**
    - Meeting / Danger: **`#FA574F`**
    - Break / Attention: **`#EFB066`**
    - Away / Offline: **`#60717E`**
    - Night / Red Night: **`#A52B20`**
    - True OLED / LED black: **`#000000`**
  - **Recommendation:** Keep Track 01 hues as the single source of truth so the physical LED, A17, Flip5, and Mac Studio never contradict each other.

### 4.2 Information Architecture Reconciliation (Mac Studio)
- Existing ADR-001 (`docs/adr-001-ux-redesign.md`) consolidated the Mac app into **6 workspaces**: `Home · Screens · Automations · Library · Studio · Settings`.
- Handoff prototype proposes **9 sidebar tabs**: `Overview · Displays · Deck Studio · Timeline · Notifications · Automations · Integrations · Intelligence · Settings` — which omits **Library** (15 panel clocks + 52 GIFs) and **Pixel Studio**!
- **Recommendation:** Evolve the existing 6-tab IA rather than replacing it:
  1. **Home** (Overview + Today/Timeline summary + Attention inbox strip)
  2. **Screens** (LED panel + A17/Flip5/TV/E-Ink + Layout Builder + **Deck Studio** sub-tab)
  3. **Timeline** (Dedicated Workday Planned + Observed timeline & Unified Inbox, or sub-tab of Home/Automations — proposed as 7th top-level item once P2/P3 ship)
  4. **Automations** (Desk Rules + 24h Schedule + Context Engine + Activity)
  5. **Library** (15 clocks, 52 GIFs, saved art — preserved intact)
  6. **Studio** (64×64 pixel editor — preserved intact)
  7. **Settings** (Integrations Center, Local Intelligence, Security & Paired Devices)

### 4.3 Phone Surface Reconciliation (A17 & Flip5)
- **A17 (`SM-A175F`, verified `1080×2340` / `19.5:9`, `411×891 dp`):**
  - Existing `StandByScreen.kt` already has a gorgeous two-column landscape Today view (`02_standby_today_timeline.png`), 4 clock faces, Smart Stacks (`StackLogic.kt`), and Red Night mode.
  - **Gap:** `DeskActivity` locks orientation to `sensorLandscape`. Enabling portrait + adding a dedicated **Timeline** (planned vs observed) and **Inbox** (read-only alerts) page upgrades A17 without rewriting StandBy.
- **Flip5 (Unfolded `~22:9` landscape):**
  - Existing `StandByScreen.kt` Control Deck (`03_standby_deck_v2.png`) only shows the 6 static scenes.
  - **Upgrade:** Flip5 becomes an **Adaptive Control Deck** with 6 large contextual keys (`≥56dp` height), top app/context bar with **Profile Lock** and **Explainability reason**, optional **Volume/Media** strip, and **Pinned / System / Inbox** tabs — reusing `StandByScreen.kt` chrome and Track 01 tokens.
- **Native macOS Menu Bar:**
  - Existing `desktop_app.py:163-450` uses `NSMenu` (`▣ LOY`). Extending it with current context, Focus hold toggle, priority alert count, and device health directly complements macOS Control Center without duplicating system toggles.

---

## 5. Time-Boxed Native Touch Bar Spike (P0 Findings)

- **Hardware:** `MacBookPro18,3` (14-inch M1 Pro, **no physical Touch Bar**).
- **OS & Xcode:** `macOS 26.0` (Build `25A354`), `Xcode 26.3` (Build `17C529`).
- **System Check:** `/System/Library/PrivateFrameworks/DFRFoundation.framework` still exists on disk as a **private framework**, but Apple provides **no public API** to mirror another app's `NSTouchBar` or inject touch events into it.
- **Historical Repos:** `TouchBarDemoApp` and `sindresorhus/touch-bar-simulator` rely on private `DFRDisplayStream` / `DFRFoundation` APIs and `touch-bar-simulator` is explicitly discontinued.
- **Verdict:** **Blocked for production default.** Do not use private frameworks, do not disable SIP, do not install unsigned legacy binaries.
- **Primary Route (Recommended):** Supported `NSWorkspace` foreground bundle ID + opt-in `AXUIElement` curated menu metadata + explicit IDE/CLI adapters (Flutter/Gradle/Git/ADB/Shortcuts) + pinned actions. Keep Native Touch Bar Mirror strictly as an **optional, off-by-default experimental flag** only if the user later approves a separate research spike.
