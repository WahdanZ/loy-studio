# PR-7 Plan — Premium 64×64 Pixel Display Experience

- **Branch:** `feat/nextgen-p7-premium-pixel-display` (stacked on P6C `85d7af3`, **uncommitted** awaiting approval)
- **Feature Flag:** `LOY_NEXTGEN_PIXEL_DISPLAY=1` (strictly **OFF** by default in production; enabled only inside isolated `scripts/loy-next.sh`)
- **Non-Negotiable BLE Invariants:** Preserve `swnd=1`, Slot 1↔2 atomic Flash switching (`present_program`), Slot 3 RAM alerts (`ALERT_SLOT=3`), zero unsupported firmware/OTA commands, zero removal of existing Library/GIF/clock functionality.

## 1. Objectives
1. **Audit & Preserve:** Inventory all existing BLE commands (`protocol/commands.py`), Mac/Android renderers, Track 01 design tokens (`app/pixel_design.py`), clocks, GIFs, and Pixel Studio flows.
2. **Fix Pre-Existing LED Regression (RB-04):** Resolve `AlertRendererTest > framesMatchTheMac` by bringing Android `AlertRenderer.kt` into byte-identical parity with Mac Track 01 (`app/smart_features.py` + `app/pixel_design.py`) without regenerating golden fixtures.
3. **Native 64×64 Pixel Design System (`app/pixel_display/`):**
   - Extend Track 01 (`FONT_3X5`, `FONT_5X7`, `LED_PALETTES`) with native `FONT_7X11` editorial numerals, hand-crafted pixel-art `PIXEL_ICONS`, crisp arc rings, and honest progress bars.
   - Redesign **37 native 64×64 modes** across Clocks (8), Developer Intelligence (7), AI Agent Status (5), Privacy-Safe Notifications (5), Focus & Meeting Modes (6), Media & Weather (3), and Ambient & Artistic (3).
4. **Display Orchestration (`PixelDisplayOrchestrator`):**
   - Reuse existing `DeskOS` scenes, `EventStore`, `dev_runner`, `claude_sessions`, and P6A recording state (no second scene engine).
   - Enforce priority stack (`recording` → `manual_override` → `transient_event` → `dev_or_agent` → `scene_focus_meeting` → `base_clock`), anti-flicker debouncing, SHA-256 frame deduplication, automatic restoration after short attention animations, and real BLE transfer telemetry.
5. **Desktop Pixel Studio Extensions (`app/static/pixel_studio_next.js`):**
   - Accurate nearest-neighbor 64×64 preview, configurable pixel grid, brightness preview, semantic Track 01 color swatches, appearance (`dark`/`day`/`red_night`), **Simulated Event Preview** (strictly separated from live hardware/dev tasks), BLE hardware push with upload telemetry, restore defaults, and JSON config export/import.
6. **Visual Evidence & Hardware Honesty:**
   - Generate all 37 native 64×64 PNGs, 37 animated GIFs, and 3 enlarged 4× nearest-neighbor contact sheets in `docs/next-generation/evidence/p7/`.
   - Attempt real physical BLE discovery and honestly report hardware availability (keeping RB-02 open if the physical panel is offline).
