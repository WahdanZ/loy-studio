# CLAUDE.md — LOY Studio Project Guide

This file gives Claude (Claude Code / Claude Chat) complete architectural context, hardware constraints, and review guidelines for **LOY Studio**.

---

## 1. What This Project Is

**LOY Studio** is a 100% offline, privacy-first controller for `64×64` RGB LED Matrix pixel displays (`EXYC-A` / `YS*L` BLE protocol). It ships as:
1. **Portable Desktop App** (`desktop_app.py` + `build_portable.py` via PyInstaller & `pywebview`) — `.app` on macOS (with native `NSStatusBar` menu bar icon & EventKit Calendar picker) and `.exe` on Windows, with an **in-app auto-updater** backed by GitHub Releases.
2. **Responsive Web / Mobile PWA** (`app/static/index.html`, `app.js`, `style.css`) — local `aiohttp` server (`127.0.0.1:18420`, optional `--lan` with PIN/session auth + WebSocket live sync across Mac, Menu Bar, iPhone, and Google Home).
3. **Local Google Home / Nest Hub Matter Bridge** (`matter/bridge.mjs` using `@matter/main` + `@matter/nodejs`) — exposes the display and preset modes as local Matter switches.

---

## 2. Repository Map

| Path | Responsibility |
|---|---|
| `protocol/` | Pure-Python BLE protocol library: packet framing, `YSTP01` image encoding, multi-region hardware RTC clocks, GIF/text programs, `TLV 0x16` (`PERIOD_PRO`) on-device Flash schedules, `BleTransport`, and `MockTransport`. |
| `app/server.py` | Main `aiohttp` HTTP + WebSocket backend (`APP_VERSION`, BLE state & lock, Slot 1↔2 double-buffering, `state.now_playing` sync, LAN auth, smart automation loop, on-device Flash scheduling, and in-app self-updater). |
| `app/paths.py` / `app/updater.py` / `app/lan.py` / `app/clock_render.py` / `app/work_schedule.py` / `app/web_gifs.py` / `app/lan_access.py` / `app/desk_admin.py` / `app/intelligence_routes.py` | Split out of `server.py` with no behavior change: data folder and asset paths / GitHub Releases self-updater (routes via `updater.add_routes`) / LAN address detection / pixel clock rendering and RTC clock regions / weekly schedule rules / web GIF search and SSRF-guarded download. `app/lan_access.py` (LAN auth guard middleware, phone password/session routes), `app/desk_admin.py` (Desk OS app keys and `/api/desk/admin/*` settings routes) and `app/intelligence_routes.py` (audio, meeting, assistant routes) reach the server through hooks bound in `create_app()` (`bind(...)`, `add_routes(...)`), never by importing `app.server`. The slot map, `present_program()`, the BLE/LED code and the smart automation loop stay in `server.py`. |
| `app/creative.py` | Procedural pixel effects, image/video-to-GIF conversion, palette extraction, local system stats, and macOS Now Playing helper. |
| `app/smart_features.py` | Open-Meteo weather clock rendering (using `truststore` + `certifi` for corporate/Keychain SSL), macOS EventKit & `.ics` Calendar clock/alerts, active app context detection, and hydration/notification GIF generators. |
| `app/static/` | Vanilla JS/CSS/HTML v4.0 "Effortless Control" UI: Home, Screens, Automations (Rules · Alerts · Activity; one ordered rule list, top match wins), Library (with Create: the pixel studio and Live Widgets), Settings (incl. Sources and Advanced), live screen bezel mirror with ticking clock overlay, multi-touch mobile pixel editor, storyboard grid, and device/update settings. |
| `app/desk_os.py` + `app/desk_rules.py` + `app/desk_layout.py` + `app/desk_hub.py` | **Desk OS** hub (`docs/desk-os.md`): one desk state, scenes, focus timer, rules (meeting, call, away, night, coding; Claude Code alerts), per-display per-scene layouts on a 4-column grid; displays (LOY Desk on Android, any browser at `/display`) join with approval on the Mac and keep a WebSocket (`/api/desk/ws`). `desk_hub.py` holds the Mac feed (stats, music, Claude Code sessions) and the Control deck. `/api/desk/admin/*` is loopback-only. UI: `app/static/desk.js`, `app/static/display.*`. Tests: `tests/test_desk_os.py`, `tests/test_desk_rules.py`, `tests/test_desk_layout.py`, `tests/test_desk_hub.py`. |
| `mobile/android/desk/` | **LOY Desk** (`:desk` library module inside the LOY Studio Android app, Kotlin + Compose): home screen, dashboard, app drawer, settings, Desk OS link, and in-process LED control via `DisplayHub`. See `mobile/android/desk/README.md`. |
| `desktop_app.py` | Launches the local `aiohttp` server in a background thread, opens `pywebview`, and registers the native macOS `▣ LOY` menu bar menu. |
| `build_portable.py` | PyInstaller bundler for macOS `.app` (patches `Info.plist` permissions + version + ad-hoc `codesign`) and Windows `.exe`. |
| `matter/bridge.mjs` | Local Matter bridge exposing display power & modes to Google Home / Nest Hub. |
| `app/security.py` / `app/storage.py` / `app/update_signing.py` | LAN auth (PBKDF2 password, per-device sessions, rate limit, Host/Origin guards) / atomic JSON persistence / updater SHA256SUMS + Ed25519 verification. |
| `tests/` | `test_protocol.py` (protocol, framing, MockTransport, safety guards) and `test_server.py` (slot invariants, auth middleware, scheduler, updater signing). |
| `.github/workflows/build-portable.yml` | CI test job + macOS/Windows portable release builds triggered on `v*` tags. |

---

## 3. Critical Hardware & Protocol Constraints (Do Not Violate)

When reviewing code or proposing improvements, keep these real hardware limits in mind:

1. **BLE is write-only for pixels**: The `64×64` panel has no framebuffer readback command. Live screen mirroring in the UI is tracked via `state.now_playing` + WebSocket broadcasts across all connected clients.
2. **Sliding window MUST stay `swnd = 1`**: Setting `swnd > 1` wedges the device's BLE RX buffer. Only `ys_l_fast` / `conservative` / `safe_ack` profiles with `swnd = 1` are reliable. `swnd > 1` profiles live in `EXPERIMENTAL_PROFILES` and are refused by `BleTransport.set_profile()` (MockTransport only).
3. **Zero-Flicker Double-Buffering (`Slot 1 ↔ Slot 2` + `Slot 3` RAM alerts)**:
   - Normal uploads (`GIF`, `Clock`, `Weather`, `Calendar`, `Canvas`) write silently (`show_now=False`) to the inactive slot (`state.next_back_slot()`), then switch atomically via `cmd_dispatch_program(slot)` + `cmd_pgm_play(model=1, index=slot - 1)`. This prevents the hardware from flashing its built-in factory intro screen during transfers.
   - Temporary alerts (Drink Water, Webhooks, Meeting Alerts) use **RAM Slot 3** (`data_save=1`) and restore `state.active_slot` + delete Slot 3 when finished or dismissed.
4. **On-Device Persistent Schedules**: Stored in hardware Flash Slots `4..8` (`SCHEDULE_SLOTS`) via `encode_period_pro_tlv()` (`TLV 0x16`), intended for autonomous offline date/weekday/time switching without the Mac running. **Disabled by default** (`DEVICE_SCHEDULE_ENABLED`, opt in with `LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1`): on EXYC-A V2.8.7 the flashed schedule showed the factory logo and left Slot 2 switching broken even after `delete_all` + power cycle. They never overlap live Slots 1↔2 or alert Slot 3. The slot map is defined ONLY at the top of `app/server.py` (`LIVE_SLOTS`, `ALERT_SLOT`, `SCHEDULE_SLOTS`, `BENCHMARK_SLOT`); all live uploads must go through `present_program()`.
5. **Graceful BLE Disconnect Required**: Abruptly killing the process without calling `transport.disconnect()` can leave the hardware in a half-open BLE state requiring a 3-second USB power cycle.
6. **`pgm_play` selects by LIST POSITION, not slot id** (verified on EXYC-A V2.8.7): `cmd_pgm_play(model=1, index)` plays the `index`-th program in the panel's internal list; `cmd_dispatch_program(id)` switches by id but only temporarily (the panel falls back to the `pgm_play` selection). `pgm_play(model=2, ids)` is rejected. So keep Slot 1 and Slot 2 as the first two list entries, written in that order after any wipe. **Never write a RAM program (`data_save=1`) over a slot holding a Flash program**: it leaves a dead list entry that shifts every later switch until `delete_all`. Live slots are always Flash; RAM is only for alert Slot 3, cleared first. **Recovery** (verified on hardware): the panel's own Format Flash command (TLV `0x08` value `03`, a normal SET frame) resets a scrambled program list; it erases every stored program. It is exposed as `cmd_format_flash()` and the Mac-only **Repair Display** button (`POST /api/display/repair`).
7. **Never touch OTA firmware commands (`cmd_type = 4`)**: Risk of permanently bricking the LED panel. `build_frame()` raises if asked to build one.

---

## 4. Development & Verification Commands

```bash
# Run protocol tests
.venv/bin/pytest -q tests/

# Syntax checks (same checks CI runs)
.venv/bin/python -m py_compile app/server.py app/smart_features.py desktop_app.py build_portable.py
node --check app/static/app.js

# Run local web server (same features as the desktop app; HTTPS)
.venv/bin/python app/server.py --port 18420

# Isolated development build (own data dir, port 18429, local intelligence on)
./scripts/loy-next.sh            # start;  ./scripts/loy-next.sh import  copies production settings in
```

**Features and profiles** (`app/release_config.py`): the desktop app and the headless server start with the same `standard` feature set (security, TLS, actions, events, context, dev tasks, notifications, Deck Studio, Pixel Display). Code reads features from one `Features` object (`Features.from_env()`, fail-closed dependencies in one place); `DeskOS` takes it as `features=`. Opt-in only: `LOY_ENABLE_LOCAL_INTELLIGENCE=1` (audio, meeting notes, assistant, macOS banners), `LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=1`, `LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1`. Any `LOY_NEXTGEN_*=0` turns one feature off; `LOY_RELEASE_PROFILE=legacy` turns them all off (`nextgen_rc` is an old name for `standard`). Tests call `create_app()` without a profile, so features there are off unless a test sets them.

---

## 5. Security, Privacy & Repo Rules

- **Zero PII / secrets in Git**: Never commit local user paths, BLE MAC addresses/serial numbers, GitHub PATs (`.github_token`), LAN auth files (`.lan_auth.json`), or personal schedules/configs.
- **Persistent macOS `.app` data**: Frozen macOS builds store user data in `~/Library/Application Support/LOY Studio` (never inside `.app/Contents/MacOS/`) so in-app updates never wipe settings or break codesigning.
- **No external stock images or unnecessary dependencies**: Keep the app lightweight, offline-capable, and dependency-minimal.

---

## 6. How to Give Useful Feedback on This Repo

When asked to review LOY Studio, focus on:
1. **Architecture & Maintainability**: `app/server.py` (~3,500 lines) and `app/static/app.js` (~2,500 lines) have grown organically — identify clean module boundaries, state-management improvements, and dead code without breaking the PyInstaller bundle.
2. **BLE Reliability & Concurrency**: Locking around `state.lock`, reconnect/disconnect edge cases, timeout recovery, and Slot 1/2/3 state consistency.
3. **Security & Networking**: LAN auth middleware, WebSocket token validation, in-app updater integrity (`swap.sh` / `swap.bat`), and XSS/input sanitization in the web UI.
4. **UX & Cross-Device Sync**: Latency, error surfacing, mobile touch ergonomics, and keeping Mac / Menu Bar / iPhone / Matter bridge states in sync.
5. **Testing Gaps**: High-value `MockTransport` + `aiohttp.test_utils.TestClient` integration tests beyond `tests/test_protocol.py`.
