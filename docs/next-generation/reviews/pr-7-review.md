# PR-7 Review — Premium 64×64 Pixel Display Experience

- **Branch:** `feat/nextgen-p7-premium-pixel-display` (stacked on P6C `85d7af3`, **uncommitted** awaiting approval)
- **Feature Flag:** `LOY_NEXTGEN_PIXEL_DISPLAY=1` (OFF by default; enabled only in `scripts/loy-next.sh`)
- **Date:** 2026-12-03

---

## 1. Summary of Implementation

| Area | Files | Highlights |
| :--- | :--- | :--- |
| **RB-04 Regression Fix** | `mobile/android/app/.../protocol/AlertRenderer.kt` | Fixed root cause of `AlertRendererTest > framesMatchTheMac`: aligned Android renderer to Mac Track 01 contract (`#E2E9ED` primary, `#60717E` muted for success title, `y=41/52/46` + `42/53/47`, native `FONT_3X5` for `> 9` chars). Zero changes to `alerts_golden.json`; `:app:testNextgenDebugUnitTest` passes 100%. |
| **Native 64×64 Design System & Renderer** | `app/pixel_display/icons_and_fonts.py`, `app/pixel_display/renderer.py` | `FONT_7X11` editorial numerals, 9 native pixel-art `PIXEL_ICONS`, crisp arc rings & honest progress bars, **37 native 64×64 modes** across Clocks (8), Developer (7), AI Agent (5), Privacy-Safe Notifications (5), Focus & Meeting (6), Media & Weather (3), and Ambient (3). |
| **Display Orchestrator** | `app/pixel_display/orchestrator.py`, `app/desk_os.py` | Reuses existing `DeskOS` scenes, `dev_runner`, `claude_sessions`, and P6A recording state; enforces 6-tier priority stack (`recording` → `manual` → `transient` → `dev/agent` → `scene/focus/meeting` → `base_clock`), anti-flicker `1.5 s` debounce, SHA-256 deduplication, auto-restoration, and BLE transfer telemetry. |
| **Desktop Pixel Studio (P7)** | `app/server.py`, `app/static/pixel_studio_next.js`, `app/static/index.html` | 5 loopback admin endpoints (`/api/desk/admin/pixel/*`), nearest-neighbor 64×64 live preview with configurable pixel grid, brightness preview, Track 01 color swatches, Dark/Day/Red Night appearance, **Simulated Event Preview** (strictly separated from live hardware/dev tasks), BLE push via `present_program`, restore defaults, and JSON export/import. |
| **Automated Tests** | `tests/test_p7_pixel_display.py` | Validates all 37 modes (`64×64` RGB, GIF89a `< 12 KB`, real BLE `build_gif_program_frames` wire packing), zero-blue Red Night invariant, honest unknown-total dev progress, orchestrator priority/suppression/auto-restore/dedup/debounce, and default-OFF feature flag. |

---

## 2. Visual Gallery & Visual QA Fixes (Checks 1 & 2)

All 37 native 64×64 PNGs, 37 animated GIFs, 3 enlarged 4× nearest-neighbor contact sheets, and an interactive browser gallery are stored in `docs/next-generation/evidence/p7/`:
- **Interactive Visual Gallery (all 37 animated GIFs + 1×/3×/4× nearest-neighbor + pixel grid toggle + category filter):** `docs/next-generation/evidence/p7/gallery.html`
- **4× Contact Sheets:** `gallery_clocks.png`, `gallery_dev_and_agent.png`, `gallery_modes_notifs_ambient.png`
- **Native Assets & Manifest:** `native_64x64/`, `gifs/`, `gallery_manifest.json`
- **4 Real Visual Defects Caught & Fixed During Final QA:**
  1. `clock.editorial` & `clock.night`: fixed date truncation (`"THU 03 D"` → clean `"THU 03"` in editorial, full `"THU 03 DEC"` in Red Night).
  2. `dev.attention`: removed stray `"1"` glyph overlapping the `!` bar inside the amber ring.
  3. `weather.day` & `weather.night`: dynamically centered `"18°C"` as a combined pair instead of fixed `x=46`.
  4. `ambient.seasonal`: replaced collinear diagonal coordinates with organically distributed 64×64 drifting particles.
- **Estimated BLE Payload Budget (NOT measured hardware throughput):** Average GIF = **`1,088 bytes`** (estimated ~0.57 s at 1.9 KB/s BLE), Maximum GIF = **`4,611 bytes`** (estimated ~2.43 s at 1.9 KB/s BLE), 100% verified packing into `build_gif_program_frames` (`swnd=1`, Slot 1↔2).

---

## 3. Final Approval Gate Checks (All 10 Items)

| # | Gate Check | Status | Verification Evidence |
| :-: | :--- | :---: | :--- |
| **1** | Visual QA of all 37 PNGs & GIFs at native 64×64 & 4× nearest-neighbor | **Passed** | Inspected all 3 contact sheets visually; fixed 4 real defects (`clock.editorial`/`clock.night` date truncation, `dev.attention` `!` overlap, `weather` `°C` centering, `ambient.seasonal` diagonal alignment) and re-verified all 3 regenerated sheets. |
| **2** | Convenient visual gallery for reviewing all 37 modes & animations | **Passed** | Created self-contained interactive `docs/next-generation/evidence/p7/gallery.html` (category filter, GIF/PNG toggle, 1×/3×/4× nearest-neighbor, pixel grid toggle, estimated BLE transfer note). |
| **3** | Orchestrator non-interference with scenes, manual overrides, notifications & BLE slots | **Passed** | Reuses `DeskOS` scenes & `present_program` (Slot 1↔2, `ALERT_SLOT=3`, `swnd=1`); zero second scene engine. Verified in `test_p7_pixel_display.py`. |
| **4** | Transient restoration after overlapping events, failed transfers & reconnection | **Passed** | Added `on_hardware_reconnected()` / `on_hardware_disconnected()` in `orchestrator.py`; verified failed uploads never poison dedup hash, overlapping transients restore user's exact base/manual mode, and reconnect immediately re-pushes restored state (`test_orchestrator_restores_user_content_after_overlapping_events_failures_and_reconnect`). |
| **5** | Physical 64×64 BLE LED panel scan | **Unavailable (RB-02 Open)** | Re-ran `BleTransport.scan(timeout=8.0)` on macOS: **`0` LOY BLE devices found**. Exact physical action documented below & in `release-blockers.md`. |
| **6–8** | Live physical LED demo, measured BLE latency/throughput, brightness, interrupted uploads, reconnect & Android coexistence | **Pending Physical Panel (RB-02)** | Clearly separated from local previews & estimated 1.9 KB/s payload times; remains a **Release Blocker (RB-02)** for P8 Release Stabilization. |
| **9** | `AlertRendererTest` in BOTH stable (`prod`) and `nextgen` Android variants (golden untouched) | **Passed** | `:app:testProdDebugUnitTest`, `:app:testNextgenDebugUnitTest`, `:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest` all **BUILD SUCCESSFUL**; `git diff mobile/test/fixtures/alerts_golden.json` empty (`GOLDEN_UNMODIFIED`). |
| **10** | Full regression suites & docs updated | **Passed** | **194 Python tests passed** (`.venv/bin/pytest -q`), **4 Android Gradle test suites passed**, `device-validation.md`, `pr-7-review.md`, `progress.md`, `release-blockers.md` updated. |

---

## 4. Physical Hardware Action Required to Clear RB-02 (in P8)

To unblock physical 64×64 BLE verification in P8:
1. Power on the 64×64 LOY LED panel (USB power connected and display lit).
2. Ensure no phone/tablet app is currently holding an active BLE GATT connection to the panel (the panel only advertises when disconnected).
3. Keep the panel within Bluetooth range of the Mac with macOS Bluetooth enabled.

---

## 5. Proposal for Next Phase — P8: Release Stabilization (Before Releasing LOY Next)

Per the revised roadmap, feature development freezes after P7 approval. **P8 — Release Stabilization** will focus exclusively on clearing remaining release blockers and hardening LOY Next for release (no TV or E-Ink work):
1. **Clear RB-07:** Add explicit `<exclude>` rules for `desk_panel_next.xml` and `desk_panel_secrets_next.xml` in Android `backup_rules.xml` / `data_extraction_rules.xml`.
2. **Clear RB-02 (Physical 64×64 BLE Panel):** Connect physical LED panel, measure real BLE upload latency/throughput/reconnection/interrupted-transfer recovery/scene restoration, and capture physical panel photos.
3. **Clear RB-01 & RB-03 (Physical Galaxy A17 + Unlocked Flip5):** Run the remaining physical-device acceptance matrix (cert rotation, mid-session revocation, live `NotificationListenerService` source-dismiss, Flip5 Assistant overlay/PTT UI, and Galaxy A17 pairing/StandBy E2E).
4. **End-to-End Release Candidate Check:** Full Python + Android regression pass, clean flag-default verification, and release checklist sign-off before releasing LOY Next.
