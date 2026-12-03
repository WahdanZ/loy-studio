# Capability & Gap Matrix

- **Baseline Commit:** `main` @ `d089df3` (`v4.6.0`, 2026-12-02)
- **Status Legend:** `Implemented` | `Partial` | `Improve` | `Planned` | `Missing` | `OS Restricted`

---

## 1. Core Hub, Protocol & Security

| Capability | Status | Existing Code (`path:line / symbol`) | Gap & Next-Gen Action |
| :--- | :---: | :--- | :--- |
| **Desk OS Hub & Scenes** | `Implemented` | `app/desk_os.py:49-56` (`SCENES`), `685-736` (`set_scene`), `621-643` (`led_override`), `409-448` (`custom_scenes`) | Preserve intact; emit normalized events into P2 event bus |
| **BLE 64×64 LED Control & Pixel Studio** | `Implemented (Flagged)` | `protocol/`, `app/pixel_design.py`, `app/pixel_display/{icons_and_fonts,renderer,orchestrator}.py`, `app/static/pixel_studio_next.js`, `AlertRenderer.kt`, `present_program` | Non-negotiable invariant (`swnd=1`, Slot 1↔2 Flash, Slot 3 RAM, no OTA); **P7:** 37 native 64×64 modes, orchestrator with anti-flicker/auto-restore, desktop 64×64 Studio preview/simulation, RB-04 Android golden parity fixed; physical BLE hardware soak open in RB-02 |
| **6-Digit Pairing + Host Approval** | `Improve` | `app/desk_os.py:256-309` (`request_join`, `answer_join`, `join_status`) | Add pairing rate-limit per IP, host fingerprint pinning, explicit scope grant at approval |
| **LAN Encrypted Transport (TLS/WSS)** | `Implemented (Flagged)` | `app/security_core/tls.py`, `desktop_app.py` (loopback-isolated WebView + TLS LAN), `HubClient.kt` (`joinWithSas`, `PairingTransportPolicy`) | Verified on physical Flip5; zero silent HTTP downgrade; explicit legacy HTTP compatibility mode refuses `https://` and already-paired TLS hosts |
| **Per-Device Scopes & Least Privilege** | `Implemented (Flagged)` | `app/security_core/scopes.py`, `app/desk_os.py` (`read.room_safe`, `read.personal`, `control.scene`, `control.deck`, `developer.task.run`, `notifications.*`, `touchbar.native.{view,interact}`) | Verified on physical Flip5 & unit tests; all flags OFF by default |
| **Command Idempotency & Context Revision** | `Missing` | `app/desk_os.py:1052-1088` (`handle_tap`) | **P1:** Typed `command.request` with `request_id`, `context_revision`, `expires_at`, durable idempotency store, `command.result` |
| **Secure Token Storage (Android)** | `Improve` | `Prefs.kt:63,142-160` (plain `SharedPreferences`), `AndroidManifest.xml:7` (`allowBackup="true"`) | **P1:** Migrate tokens/keys to Android Keystore-backed encrypted storage & exclude secrets from backup |
| **mDNS Discovery** | `Implemented` | `app/server.py:4578-4600` (`_desk_mdns_start`), `HubFinder.kt`, `HostAnnouncer.kt` | Keep; explicitly treat mDNS as untrusted discovery only (trust via pinned cert + pairing) |
| **Android Host & Remote Roles** | `Implemented` | `mobile/android/desk/.../host/HostServer.kt`, `HostDesk.kt`, `RemoteScreen.kt`, `ControlHubView.kt` | Preserve both roles; reconcile multi-hub authority |
| **Protocol Versioning & Stream Deltas** | `Missing` | `app/server.py:4642-4677` (`handle_desk_ws`), `HubClient.kt:86-114` | **P1/P2:** Versioned `hello {versions, capabilities, cursor}`, monotonic `seq`, snapshot + delta + gap resync |

---

## 2. Context Engine, Adaptive Touch Bar & Mac Controls

| Capability | Status | Existing Code (`path:line / symbol`) | Gap & Next-Gen Action |
| :--- | :---: | :--- | :--- |
| **Deterministic Context Rules** | `Implemented` | `app/desk_rules.py:13-24,83-119` (`RULES`, `active_rule`, `_reason`) | Extend with `context_revision`, debounce, profile lock, and app-profile resolution |
| **Foreground App Detection (macOS)** | `Improve` | `app/smart_features.py:103-109` (`get_macos_frontmost_app` via 15s `osascript` poll) | Replace with event-driven `NSWorkspace` (`NSWorkspaceDidActivateApplicationNotification`) returning bundle ID + localized name |
| **Mac System Controls (Safe Deck)** | `Partial` | `app/desk_hub.py:38-46,227-263` (`DECK_KINDS`, `run_deck`, `media`) | Add CoreAudio volume/output, validated brightness (where supported), lock/sleep with confirmation, keep-awake |
| **Contextual App Profiles (Flip5)** | `Implemented (Flagged)` | `AdaptiveTouchBarView.kt`, `DisplayRole.kt`, `LoyDesignSystem.kt` | P4: Adaptive Touch Bar 2.0 (Touch Bar / Stream Deck Grid / Expanded), 6 distinct zones, stable slot placement, ≥48dp keys, manual override & honest disabled reasons |
| **Curated Accessibility Menu Fallback** | `Missing` | None | **P4:** Opt-in `AXUIElement` menu probing for approved action mappings with pre-execution revalidation |
| **Native Touch Bar Pixel Mirror** | `Experimental (Opt-In)` | `macos/loy_touchbar_bridge.m`, `app/context/native_touchbar.py`, `AdaptiveTouchBarView.kt` (`Semantic` / `Hybrid` / `Native`) | Strictly behind `LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=1` (`--native-touchbar`, OFF by default), separate `touchbar.native.{view,interact}` scopes, personal-only, TLS-only, rate-limited, stale-context checked; `Semantic` mode remains the reliable fallback |
| **System Focus / DND Sync (macOS)** | `OS Restricted` | `docs/desk-os.md:37` (user Shortcut only) | No public macOS API to toggle system Focus directly; use LOY-local Focus + optional user Shortcut |
| **macOS Notification Center Ingestion** | `OS Restricted` | None | `UNUserNotificationCenter` only sees LOY's own notifications; use dedicated Calendar/IDE/Agent/CI adapters |

---

## 3. Developer Cockpit & Integrations

| Capability | Status | Existing Code (`path:line / symbol`) | Gap & Next-Gen Action |
| :--- | :---: | :--- | :--- |
| **Claude Code Session Status** | `Implemented` | `app/desk_hub.py:148-223` (`claude_sessions`), `app/desk_rules.py:169-181` (`claude_alerts`) | Reuse & emit normalized observed events; never allow remote auto-approval |
| **Trusted Local Task Runner (Flutter/Gradle)** | `Missing` | None | **P5 / Slice 1:** Local workspace registry + typed `dev.tests.run` with fixed executable/args, scrubbed env, timeout, cancellation |
| **Git / ADB Read-Only Status** | `Missing` | None | **P5:** Typed read-only branch/dirty count & connected `adb devices` adapter |
| **JetBrains / VS Code Integration** | `Missing` | None | **P5:** Workspace detection + documented plugin/CLI/task adapters |
| **GitHub / CI Status** | `Planned` | None | **P5:** Opt-in local-first polling/webhook adapter with Keychain token storage |
| **Mac Stats & Now Playing** | `Implemented` | `app/desk_hub.py:110-145` (`mac_stats`, `mac_music`), `app/creative.py` | Reuse in Developer & Music views |

---

## 4. Timeline, Calendar & Unified Notifications

| Capability | Status | Existing Code (`path:line / symbol`) | Gap & Next-Gen Action |
| :--- | :---: | :--- | :--- |
| **Mac Calendar (EventKit + ICS)** | `Implemented` | `app/smart_features.py:131-414` (`_get_macos_eventkit_event`, `_fetch_upcoming_ics_event`), `app/desk_os.py:89-103` (`mac_agenda`) | Reuse; feed into unified planned timeline events with timezone/DST handling |
| **Phone + Mac Merged Agenda** | `Implemented` | `mobile/android/desk/.../logic/Agenda.kt:27-67` (`Agenda.merge`) | Preserve privacy guarantee (phone titles stay on phone) |
| **Durable Unified Event Log & Timeline** | `Partial` | `app/desk_os.py:164,610-619` (in-memory `deque(maxlen=200)`), `StandByScreen.kt` (Today bar) | **P2:** SQLite/transactional bounded store, planned vs observed lanes, correlation IDs, delta sync, scroll-anchor preservation |
| **Android Notification Listener** | `Implemented (Flagged)` | `LoyNotificationListener.kt`, `NotificationBridge.kt` | P3A/P3B: Per-package opt-in (default empty), `onNotificationRemoved`, source redaction, reconnect reconciliation, opt-in confirmed `cancelNotification(key)` |
| **Unified Inbox (Ack vs Source Dismiss)** | `Implemented (Flagged)` | `app/events/notifications.py`, `UnifiedInboxView.kt`, `StandByScreen.kt`, `app/static/automations.js` | P3B: Native Compose Unified Inbox + Desktop Notification Center; distinct `Ack`, `Dismiss in LOY`, and opt-in confirmed `Dismiss on Phone` (`dismiss_source_pending` → source ack); quiet hours, grouping, search, history |
| **Room-Safe Privacy Projection** | `Implemented (Flagged)` | `app/desk_os.py`, `app/events/notifications.py` | P1/P3: Server-side per-device projection stripping private titles/bodies/notifications before serialization |

---

## 5. Multi-Display UX, Desktop Studio & Local Intelligence

| Capability | Status | Existing Code (`path:line / symbol`) | Gap & Next-Gen Action |
| :--- | :---: | :--- | :--- |
| **Android StandBy (Landscape)** | `Implemented` | `StandByScreen.kt` (7 pages, 4 clock faces, Red Night, burn-in drift, device switcher) | Preserve all existing pages; refine Dev/Timeline/Inbox & Flip5 Adaptive Deck |
| **Android StandBy (Portrait)** | `Implemented (Flagged)` | `AndroidManifest.xml:36` (`fullUser`), `DeskActivity.kt`, `LoyDesignSystem.kt`, `StandByPremiumPages.kt` | P4: Unlocked portrait & landscape (`OrientationMode`), responsive `LoyViewport` layouts across Clock, Today, Timeline, Developer, Media, Notifications, Focus |
| **Smart Stacks & Moment Queue** | `Implemented` | `StackLogic.kt:32-60`, `MomentPolicy.kt:40-82` | Reuse and feed from unified P2/P3 event stream |
| **Desktop Studio & Layout Builder** | `Implemented (Flagged)` | `app/desk_deck_studio.py`, `app/static/{home,screens,automations,deck_studio,builder}.js`, `SyncedDeckLayout.kt` | P5: 3-Pane Visual Deck Studio (draft/publish/rollback, Chrome CDP DOM-verified, WSS `deck.layout.sync` → validated/persisted Android apply → authenticated `deck.layout.ack`, per-device profiles, undo/redo, hardened secret-free export/import), Home Desk Overview, Integration Center, Automation Safe Simulator |
| **Native macOS Menu Bar** | `Implemented (Flagged)` | `desktop_app.py:164-365`, `macos/menubar_app.py` | P5: Live scene, active app profile, unread alerts, running dev task progress, Pause Automation & Pause Notification Routing |
| **Offline Local AI & Live Captions** | `Implemented (Flagged)` | `mobile/android/intelligence/` (Sherpa-ONNX v2.0.3 + Silero VAD v5), `app/audio_intelligence/` (`whisper.cpp` Metal GPU + `Ollama` loopback `llama3.2:latest`), `app/static/audio_intelligence.js`, `StandByScreen.kt` (`LIVE CC`, opt-in `Summary`), `audio.captions.view`, `meeting.summary.view` | **P6A/P6B:** Offline local transcription, structured meeting intelligence, clickable evidence, action confirmation/export, grounded single-meeting Q&A, prompt-injection defense |
| **Contextual Desk Assistant** | `Implemented (Flagged)` | `app/assistant/{models,resolver,suggestions}.py`, `app/static/assistant.js`, `HubClient.kt`, `DeskPanelApp.kt`, `StandByScreen.kt` (`✦ Assistant`), `LOY_NEXTGEN_ASSISTANT=1` | **P6C:** 24-intent allowlist, `<1 ms` EN/DE/AR-EG deterministic matcher + loopback Ollama fallback (`tools_enabled=False`), independent policy gate via P1 `ActionRegistry`, deterministic suggestions with dismiss/snooze/quiet-hours/`room_safe` isolation |
| **TV / Browser Display (`/display`)** | `Implemented` | `app/static/display.{html,js,css}` | **P9:** Default to `room.safe` read-only profile with zero private metadata/controls |
| **E-Ink Display Adapter** | `Planned` | None | **P9:** Capability-driven slow-refresh static agenda/status endpoint (hardware TBD) |
