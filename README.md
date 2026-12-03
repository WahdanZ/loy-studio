# LOY Studio v5 — The Intelligent Desk

**A 100% local, privacy-first multi-display desk OS, ambient 64×64 pixel controller, developer cockpit, and offline AI workspace.**

LOY Studio coordinates your **Mac**, **Android companion displays**, and **`64×64` BLE RGB LED matrix** around one unified desk state — with pinned TLS/WSS security, zero cloud accounts, zero telemetry, and full offline operation on your local network.

> **Current Pre-Release:** **[LOY Studio v5.0.0 RC1 — The Intelligent Desk](https://github.com/WahdanZ/loy-studio/releases/tag/v5.0.0-rc.1)** (`v5.0.0-rc.1`)
> **Stable Release:** **[v4.6.0](https://github.com/WahdanZ/loy-studio/releases/tag/v4.6.0)** remains preserved and untouched.

---

## Live Hardware & Visual Showcase

### Physical Galaxy Z Flip5 (`LOY Next`) & Mac Desktop Studio
*Actual photographs and captures from the isolated `LOY Next` environment on macOS (Apple Silicon) and physical Samsung Galaxy Z Flip5:*

| Adaptive Touch Bar 2.0 (Physical Flip5) | Real Flutter Test Execution on Flip5 |
| :---: | :---: |
| <img src="docs/next-generation/evidence/hw-validation/flip5-04-standby-touchbar.png" width="420" alt="Adaptive Touch Bar 2.0 on physical Galaxy Z Flip5" /> | <img src="docs/next-generation/evidence/hw-validation/flip5-06-flutter-pass.png" width="420" alt="Flutter tests passing on physical Galaxy Z Flip5" /> |

| StandBy Clock & Workspace (Physical Flip5) | Unified Privacy-Safe Inbox (Physical Flip5) |
| :---: | :---: |
| <img src="docs/next-generation/evidence/hw-validation/flip5-05-standby-clock.png" width="420" alt="StandBy Clock on physical Galaxy Z Flip5" /> | <img src="docs/next-generation/evidence/hw-validation/flip5-08-inbox.png" width="420" alt="Unified Inbox on physical Galaxy Z Flip5" /> |

| Desktop Studio Home Overview | Visual Deck Studio (3-Pane Live Sync) |
| :---: | :---: |
| <img src="docs/next-generation/evidence/p5-after/desktop-home-after.png" width="420" alt="LOY Desktop Studio Home Overview" /> | <img src="docs/next-generation/evidence/p5-after/desktop-screens-deck-studio-after.png" width="420" alt="LOY Visual Deck Studio" /> |

### Physical `64×64` BLE LED Matrix & P7 Native Pixel Previews
*Physical panel photographs (v4.6 hardware) alongside locally rendered native `64×64` P7 animations (4× nearest-neighbor previews; physical P7 BLE hardware soak remains tracked in RB-02):*

| Physical LED — Live Weather & Clock | Physical LED — Coding Scene |
| :---: | :---: |
| <img src="docs/screenshots/display_weather.jpg" width="320" alt="Physical 64x64 LED displaying live weather and clock" /> | <img src="docs/screenshots/display_coding.jpg" width="320" alt="Physical 64x64 LED displaying coding scene" /> |

| P7 Clocks Preview (4× Nearest-Neighbor) | P7 Developer & AI Agent States (4×) |
| :---: | :---: |
| <img src="docs/next-generation/evidence/p7/gallery_clocks.png" width="420" alt="P7 64x64 Clock Styles Preview" /> | <img src="docs/next-generation/evidence/p7/gallery_dev_and_agent.png" width="420" alt="P7 Developer and AI Agent 64x64 States Preview" /> |

| Animated Previews (`64×64` Native GIFs — Local Renders) |
| :---: |
| <img src="docs/next-generation/evidence/p7/gifs/clock.minimal.gif" width="96" alt="Minimal Clock" /> &nbsp; <img src="docs/next-generation/evidence/p7/gifs/dev.passed.gif" width="96" alt="Tests Passed" /> &nbsp; <img src="docs/next-generation/evidence/p7/gifs/agent.working.gif" width="96" alt="AI Working" /> &nbsp; <img src="docs/next-generation/evidence/p7/gifs/mode.meeting.gif" width="96" alt="On Air" /> &nbsp; <img src="docs/next-generation/evidence/p7/gifs/mode.recording.gif" width="96" alt="Recording" /> &nbsp; <img src="docs/next-generation/evidence/p7/gifs/media.playing.gif" width="96" alt="Music Ambient" /> |

*(Browse all 37 interactive animations locally in [docs/next-generation/evidence/p7/gallery.html](docs/next-generation/evidence/p7/gallery.html).)*

---

## What's Inside LOY Studio v5

### macOS Desktop Studio & Visual Deck Studio
- **Home Desk Overview:** Active scene with explicit reason, connected displays, running developer tasks, focus timer, and recent timeline events.
- **Visual Deck Studio:** 3-pane visual builder with per-app profiles, draft/publish/rollback, undo/redo, live `wss://` layout sync (`deck.layout.sync` → verified Android `deck.layout.ack`), and secret-free JSON export/import.
- **Native macOS Menu Bar:** Live scene switching, active app profile, unread alerts, running test progress, and quick pause controls.

### Android StandBy & Adaptive Touch Bar 2.0
- **Portrait & Landscape StandBy:** Responsive layouts across Clock, Today, Timeline, Developer, Media, Notifications, and Focus pages with OLED burn-in drift and Red Night mode.
- **Adaptive Touch Bar 2.0:** Event-driven macOS `NSWorkspace` foreground app tracking switches Android controls automatically across Android Studio, VS Code, Browser, Finder, Media, and Meeting profiles with manual override and explicit disabled reasons.
- **Side-by-Side Isolated `LOY Next` Variant:** Installs as `io.github.wahdanz.loystudio.next` alongside stable `io.github.wahdanz.loystudio` with separate preferences and Android Keystore vault.

### Unified Notifications
- **Opt-In Android Bridging:** Per-package allowlist (empty by default), on-device and hub redaction of OTPs/passwords/cards, and non-destructive reconnect reconciliation.
- **Explicit Lifecycle:** Distinct **Ack**, **Dismiss in LOY**, and opt-in confirmed **Dismiss on Phone** (`notifications.dismiss_source`) actions, plus quiet hours and `room_safe` display isolation.

### Developer Workspace
- **Trusted Local Workspaces:** Explicitly trust local Flutter repositories on your Mac and trigger real `flutter test --machine` runs from your Mac or authorized Android display.
- **Strict Safety:** Fixed executable allowlist, scrubbed environment, real-time progress streaming (never fabricated), cancellation, and SHA-256 substitution guard.

### Local Audio & Meeting Intelligence (Optional, 100% Offline)
- **Private Local Transcription (P6A):** Apple Silicon Metal `whisper.cpp` (`ggml-small.bin` + Silero VAD) on Mac and Sherpa-ONNX on Android, explicit recording consent, ephemeral unsaved sessions (zero unintended persistence), and opt-in cross-device captions (`audio.captions.view`).
- **Evidence-Grounded Meeting Notes (P6B):** Strictly local loopback Ollama (`127.0.0.1:11434`, zero cloud fallback) generating summaries, decisions, and action items with clickable transcript segment evidence, prompt-injection quarantine, and single-meeting Q&A.

### Contextual Desk Assistant (Optional, 100% Offline)
- **Two-Path Resolution:** `<1 ms` deterministic matcher (English, German, and Egyptian Arabic + English code-switching) + local loopback Ollama fallback (`tools_enabled: False`) across 24 allowlisted capabilities.
- **Independent Authorization Policy:** Mutating commands require a server-verifiable, single-use confirmation token bound to authenticated device, exact intent, validated parameters, `context_revision`, and 45s TTL, executing exclusively through the P1 `ActionRegistry`.
- **Isolated Ephemeral Voice PTT:** Android voice commands release the microphone immediately, populate an editable text field (never auto-executing), and never save as meeting recordings.

### Premium `64×64` Pixel Display Experience (P7)
- **37 Native `64×64` Modes:** Redesigned natively on true `#000000` negative space across Clocks (8), Developer Intelligence (7), AI Agent Status (5), Privacy-Safe Notifications (5), Focus & Meeting Modes (6), Media & Weather (3), and Ambient (3).
- **Display Orchestrator:** Coordinates real DeskOS scenes, developer runs, agent states, and recording indicators with anti-flicker debouncing, SHA-256 deduplication, and automatic restoration.
- **Pixel Studio Extensions:** Accurate nearest-neighbor `64×64` preview, configurable pixel grid, brightness preview, simulated event previews (strictly separated from live hardware), and existing GIF Library preservation.

---

## Local-First Architecture, Privacy & Security

- **Zero Cloud Accounts & Zero Telemetry:** Every service runs on your Mac and local Wi-Fi/BLE. Local AI runtimes enforce loopback-only connections with HTTP 3xx redirects blocked.
- **Pinned TLS/WSS & SAS Pairing:** Self-signed ECDSA P-256 LAN identity, SPKI pinning, single-use QR nonces, and zero silent HTTPS→HTTP downgrade.
- **Least-Privilege Capability Scopes:** Every paired display receives explicit server-enforced scopes (`read.room_safe`, `read.personal`, `control.scene`, `control.deck`, `developer.task.run`, `notifications.*`, `audio.captions.view`, `meeting.summary.view`, `touchbar.native.*`).
- **Hardened Desktop WebView:** Ephemeral `127.0.0.1` UI listener with exact-`Host` DNS-rebinding resistance, `Origin`/`Sec-Fetch-Site` CSRF checks, one-time `HttpOnly; SameSite=Strict` bootstrap cookie, and `403` isolation blocking remote WS/pairing endpoints.
- **Android Keystore Vault & Backup Exclusions:** Tokens and SPKI pins are stored in Keystore-backed encrypted storage and excluded from Android cloud backup and device transfer (`data_extraction_rules.xml`, `full_backup_content.xml`).

---

## Downloads & Quick Start (`v5.0.0-rc.1`)

Download verified release candidate artifacts and `SHA256SUMS.txt` from **[GitHub Releases](https://github.com/WahdanZ/loy-studio/releases/tag/v5.0.0-rc.1)**.

### 1. Run `LOY Next` on macOS (Isolated, Preserves Existing `v4.6.0` Data)
```bash
git clone https://github.com/WahdanZ/loy-studio.git
cd loy-studio
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt

# Launch isolated LOY Next (Desktop UI + HTTPS LAN hub on port 18429)
./scripts/loy-next.sh

# Or run headless LAN hub only
./scripts/loy-next.sh --headless
```

### 2. Install `LOY Next` Android Companion (Side-by-Side)
```bash
adb install -r loy-next-5.0.0-rc.1-android-debug.apk
```
*(Debug-signed RC APK; installs side-by-side as `io.github.wahdanz.loystudio.next` without touching your stable `io.github.wahdanz.loystudio` app.)*

### 3. Safe Migration & Rollback from `v4.6.x`
See [docs/next-generation/migration-and-rollback.md](docs/next-generation/migration-and-rollback.md) for non-destructive migration (`app/migration.py`) that preserves layouts, clocks, `user_gifs/`, automations, and workspaces while stripping legacy plaintext credentials and creating an automatic rollback backup.

---

## Supported Hardware Matrix (`v5.0.0-rc.1`)

| Hardware | Role | RC1 Verification Status |
| :--- | :--- | :--- |
| **Apple Silicon Mac (M1 Pro, macOS)** | Primary Desk OS Hub, Desktop Studio, Local AI | **Verified** (Python 197/197 tests, live HTTPS/WSS, Flutter runner, Metal `whisper.cpp`, local Ollama) |
| **Samsung Galaxy Z Flip5** | Interactive Control Display / Adaptive Touch Bar | **Core P1–P5 + P6A Verified** (cert rotation, mid-session revocation, live source-dismiss & P6C overlay/PTT UI pending final pass — RB-03) |
| **Samsung Galaxy A17 (`SM-A175F`)** | Information Display | **Pending Physical Validation** (RB-01) |
| **`64×64` BLE RGB LED Matrix** | Ambient Pixel Display | **v4.6 BLE + Android Golden Parity Verified** (P7 37-mode physical BLE soak pending — RB-02) |

---

## Experimental Features (Strictly Opt-In)

- **Native Apple Touch Bar Pixel Mirror (`--native-touchbar`):** Streams the macOS Touch Bar framebuffer to an authorized personal Android display (`Semantic` / `Hybrid` / `Native` modes). Disabled by default (`LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=0`), never enabled by release profiles, requires separate `touchbar.native.{view,interact}` scopes, and relies on private macOS SPIs that may change across macOS updates (RB-05).

---

## Known Limitations (`v5.0.0-rc.1`)

- **Pre-Release Packaging:** The macOS `.app` zip is **unsigned / not notarized** and the Android APK is **debug-signed**; production Apple Developer ID signing/notarization and Android release keystore signing are deferred to the final `v5.0.0` stable release.
- **Pending Physical Hardware Sign-Off:** Physical Galaxy A17 (RB-01), physical `64×64` BLE LED P7 soak (RB-02), remaining Flip5 physical acceptance items (RB-03), and native Camera QR pairing scanner UI (RB-06) remain open before stable `v5.0.0`.
- **Post-Release Roadmap:** Dedicated TV (`P9`) and E-Ink (`P10`) experiences are deferred until after the `v5.0.0` release.

---

## Documentation & Licenses

- [Release Readiness & Go/No-Go Report](docs/next-generation/release-readiness.md)
- [Release Notes (`v5.0.0-rc.1`)](docs/next-generation/release-notes-v5.0.0-rc.1.md)
- [Installation, Signing & Troubleshooting](docs/next-generation/install-and-troubleshooting.md)
- [Migration & Rollback Guide](docs/next-generation/migration-and-rollback.md)
- [Final Security & Privacy Review](docs/next-generation/security-final-review.md)
- [Release Blockers Tracker](docs/next-generation/release-blockers.md)
