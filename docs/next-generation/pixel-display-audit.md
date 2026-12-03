# LOY Studio — 64×64 Pixel Display Audit (P7)

## 1. BLE Transport & Protocol Inventory (`protocol/`)
- **`protocol/transport.py`:** `BleTransport` (Bleak GATT client, `swnd=1` stop-and-wait framing, `BleTransport.scan()`), `MockTransport` for offline unit tests.
- **`protocol/commands.py`:** Supported hardware commands preserved intact:
  - Device info/power/brightness/rotation/mirror/time sync (`cmd_set_power`, `cmd_set_brightness`, `cmd_set_brightness_schedule`, `cmd_set_rotation`, `cmd_sync_time`).
  - Program slots & atomic presentation (`build_gif_program_frames`, `build_image_program_frames`, `build_text_clock_program_frames`, `build_multi_region_hw_clock_frames`, `cmd_dispatch_program`, `cmd_pgm_play`, `cmd_delete_programs`).
  - Built-in hardware modes (`cmd_set_clock_mode`, `cmd_set_countdown`, `cmd_set_scoreboard`, `cmd_set_stopwatch`, `cmd_set_music_spectrum`, `cmd_set_ambient_light`, `cmd_rt_draw_rect`, `cmd_rt_draw_pixels`).
- **Single Atomic Presentation Path (`app/server.py:present_program`):** Locks `state.lock`, selects back slot (`1 ↔ 2`), uploads silently (`show_now=False`), switches atomically (`dispatch` + `pgm_play`), clears any temporary Slot 3 RAM alert, and persists slot state.

## 2. Existing Renderers & Design Tokens
- **`app/pixel_design.py` (Track 01):** Defines canonical `#000000` negative space, `LED_PALETTES` (`dark`, `day`, `red_night`), `SCENE_HEX`, `FONT_3X5`, `FONT_5X7`, and crisp integer-grid pixel helpers (`draw_text_3x5`, `draw_text_5x7`, `draw_pixel_circle`, `draw_pixel_line`).
- **`app/smart_features.py`:** `render_notification_frames` (10-frame Track 01 borderless alerts), `render_hydration_gif` (12-frame water drop), `render_weather_clock_bg_gif`, `render_calendar_clock_bg_gif`.
- **`app/creative.py`:** Procedural effects (`PROCEDURAL_EFFECTS`), avatar/image studio processor, video-to-GIF converter, macOS stats & now-playing readers.
- **`app/server.py`:** Custom clock renderer (`_render_custom_clock_frames`), hardware multi-region clock (`_render_hw_clock_shape_pil`, `handle_hw_text_clock`), weather/transit/calendar clocks, existing GIF Library & custom uploads.
- **`mobile/android/app/.../protocol/AlertRenderer.kt`:** Native Android twin of `render_notification_frames` verified against `mobile/test/fixtures/alerts_golden.json` (`AlertRendererTest`).

## 3. Audit Findings & Actions Taken in P7
1. **RB-04 Root Cause Confirmed & Fixed:** `AlertRenderer.kt` still used pre-Track-01 offsets (`y=38/49/43`), pure `WHITE` (`255,255,255`), and lacked `FONT_3X5` fallback for strings `> 9` chars, while Mac `app/smart_features.py` and `alerts_golden.json` reflected Track 01 (`y=41/52/46` + `42/53/47`, `#E2E9ED` primary / `#60717E` muted, `FONT_3X5` for `> 9` chars). Fixed directly in `AlertRenderer.kt` without modifying `alerts_golden.json`; `:app:testNextgenDebugUnitTest` now passes 100%.
2. **Preserved Unchanged:** All existing GIF Library uploads, custom clocks, procedural effects, hardware clock endpoints, and BLE transport framing (`swnd=1`, Slot 1↔2, Slot 3 RAM) remain intact.
3. **Extended (Flagged `LOY_NEXTGEN_PIXEL_DISPLAY=1`):** Added `app/pixel_display/` (37 native 64×64 modes + `PixelDisplayOrchestrator`) and desktop `app/static/pixel_studio_next.js`.
