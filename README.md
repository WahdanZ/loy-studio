# LOY Studio — Offline `64×64` LED Pixel Display Controller & Desk Hub

A 100% local, privacy-first desk hub and pixel studio for **`64×64` RGB LED Matrix Displays** over **Bluetooth Low Energy (BLE)**. One desk **scene** drives the LED panel, spare phones and any browser screen together, with automations that explain themselves. Control it from the Mac app, the menu bar, any phone on your Wi-Fi, or Google Home — with zero cloud accounts, zero telemetry, and zero external dependencies.

---

## Live `64×64` Display Showcase

| Live Weather + Panel Clock | Synthwave Sun Clock |
| :---: | :---: |
| <img src="docs/screenshots/display_weather.jpg" width="360" alt="Live Weather + panel clock on 64x64 LED Display" /> | <img src="docs/screenshots/display_synthwave.jpg" width="360" alt="Synthwave Sun Clock on 64x64 LED Display" /> |

| Coding Scene (`</CODE>`) | Meeting Scene (ON AIR) |
| :---: | :---: |
| <img src="docs/screenshots/display_coding.jpg" width="360" alt="Coding scene on 64x64 LED Display" /> | <img src="docs/screenshots/display_onair.jpg" width="360" alt="ON AIR meeting scene on 64x64 LED Display" /> |

### Workday Calendar · 24h Day Bar

Your whole day on the panel, from the Mac Calendar or any Google / Outlook `.ics` link: two 12-hour bars (1 pixel = 12 minutes), the meeting in progress in amber, finished meetings dimmed, and a red line for *now*. The bottom row shows the meeting in progress, then the next one (red when it starts within 10 minutes). The panel clock keeps ticking on top.

<img src="docs/screenshots/panel_calendar_day.png" width="560" alt="Calendar day bar on the 64x64 panel: meeting in progress page and next meeting page" />

<sub>Rendered from the app's own drawing code with a sample day (10:30, a 10:15–12:15 review in progress, 13:00 dev sync next).</sub>

---

## App Screenshots

The app is organised around your desk: **Home · Screens · Automations** for the desk, **Library · Studio** for content, and **Settings**. Every screenshot below is the real app running on the built-in panel simulator.

### Home: what your desk is doing, at a glance

The current scene and *why* it is on (manual, a rule, or the focus timer), one-tap scenes with an "until" menu, every screen with a live preview, the focus timer, today's meetings and recent activity.

![Home: desk scene, scene strip, screens, focus timer and activity](docs/screenshots/desktop_home.png)

### Screens: the LED panel and every joined display

| A joined display and its layout per scene | The LED panel: power, brightness, LED-only actions, content per scene |
| :---: | :---: |
| ![Screens: a browser display with its per-scene layouts](docs/screenshots/desktop_screens.png) | ![Screens: LED panel detail](docs/screenshots/desktop_screens_led.png) |

| Layout Builder: drag, resize, undo, then Save | A new screen asks to join (approve on the Mac) |
| :---: | :---: |
| ![Layout Builder with card catalog, canvas and tile properties](docs/screenshots/desktop_builder.png) | ![Home with a join request banner and Allow / Deny](docs/screenshots/desk_mac_join.png) |

### Automations: one place, with a visible priority

Desk rules, desk alerts, the 24h schedule, Mac Context and live sources each fold into a section whose title line still tells you its state. The **Now** line says which engine is in charge, and the **Activity** tab explains every change.

| Rules (all sections collapsed) | Activity: what changed and why |
| :---: | :---: |
| ![Automations with collapsible sections](docs/screenshots/desktop_automations.png) | ![Automations activity log](docs/screenshots/desktop_activity.png) |

### Library and Studio

| Library: 15 panel clocks, 52 GIFs & games, your saved art | Studio: pixel editor, animation, photo/video, text & QR |
| :---: | :---: |
| ![Library: the 52 GIFs & games tab](docs/screenshots/desktop_library.png) | ![Studio pixel editor](docs/screenshots/desktop_studio.png) |

| Command palette (⌘K): scenes, focus, navigation |
| :---: |
| <img src="docs/screenshots/desktop_palette.png" width="720" alt="Command palette filtered to scenes" /> |

### Phone (PWA over local Wi-Fi)

| Home | Automations | Studio |
| :---: | :---: | :---: |
| <img src="docs/screenshots/mobile_home.png" width="260" alt="Phone Home with scenes and screens" /> | <img src="docs/screenshots/mobile_automations.png" width="260" alt="Phone Automations with collapsed sections" /> | <img src="docs/screenshots/mobile_create.png" width="260" alt="Phone Studio pixel editor" /> |

### Desk OS: phones and browsers as desk screens

LOY Studio on the Mac runs the desk. Old phones (the LOY Desk Android app) and any browser at `/display` join it and show the scene, a clock, a focus timer, Mac music and stats, Claude Code sessions, and a live copy of the LED panel. See [docs/desk-os.md](docs/desk-os.md).

| Phone: Coding scene | Phone: Pixel look (LED-style screen) |
| :---: | :---: |
| <img src="docs/screenshots/desk_phone_coding.jpg" width="420" alt="LOY Desk phone showing the Coding scene with Claude Code sessions, Mac stats and the LED mirror card" /> | <img src="docs/screenshots/desk_phone_pixel.jpg" width="420" alt="LOY Desk phone in Pixel look with a dot-matrix clock" /> |

| Phone: Focus timer, Mac music, LED mirror | Any browser at `/display` |
| :---: | :---: |
| <img src="docs/screenshots/desk_phone_focus.jpg" width="420" alt="LOY Desk phone showing the focus timer, Mac music and the LED mirror card" /> | <img src="docs/screenshots/desk_browser_display.jpg" width="420" alt="Browser desk display showing the focus timer, Mac music, Mac stats and the LED mirror card" /> |

### StandBy Mode & Unified 64×64 Visual Language

Landscape + charging automatically turns LOY Desk into a calm nightstand display (**Clock**, **Today & Workday Timeline** with independent Smart Stacks, **Control Deck**, plus opt-in **Focus**, **Music**, **Pixel**, and **Developer** pages) with **Dark**, **Light**, **Red Night**, and **Adaptive** (`TYPE_LIGHT` sensor hysteresis) themes, a **1-tap Wi-Fi Device Switcher** (remembering previously paired hubs) across every StandBy page, and a quick **CC Live Captions** shortcut. All 20 physical 64×64 LED work modes (`09`..`28`), borderless alerts, Weather Clock, and Calendar Timeline share the same semantic palette on true `#000000` unlit negative space.

| StandBy: Digital Clock (Samsung SM-A175F) | StandBy: 5×7 Pixel Clock |
| :---: | :---: |
| <img src="docs/redesign/deliverables/03-samsung-live/01_standby_clock_v2.png" width="420" alt="StandBy Digital Clock on Samsung SM-A175F" /> | <img src="docs/redesign/deliverables/03-samsung-live/01b_standby_pixel_clock.png" width="420" alt="StandBy 5x7 Pixel Clock on Samsung SM-A175F" /> |

| StandBy: Today Week Strip & Workday Timeline | StandBy: Semantic Control Deck |
| :---: | :---: |
| <img src="docs/redesign/deliverables/03-samsung-live/02_standby_today_timeline.png" width="420" alt="StandBy Today Week Strip and Workday Timeline on Samsung SM-A175F" /> | <img src="docs/redesign/deliverables/03-samsung-live/03_standby_deck_v2.png" width="420" alt="StandBy Semantic Control Deck on Samsung SM-A175F" /> |

<img src="docs/redesign/deliverables/02-physical-led-panel/all_52_gifs_after.png" width="760" alt="Unified 52-GIF 64x64 LED Catalog" />

---

## Supported Display Hardware

- **Display Panel**: `64×64` RGB LED Pixel Matrix (`4,096` addressable LEDs, Bluetooth LE `YS*` / `EXYC-A` compatible panels)
- **On-Device Capabilities**:
  - A built-in clock that keeps ticking with the Mac off
  - Static pixel artwork, multi-frame **animated GIFs**, and **layered clock + GIF** compositing (animated background behind the clock or masked inside the digits)
  - Built-in panel clock faces, brightness (`0–15`), orientation, screen power, arcade games, and a room-audio mic visualizer

---

## Key Features

- **One desk, one scene**:
  - Six scenes (`Coding`, `Meeting`, `Focus`, `Break`, `Away`, `Night`) switch the LED panel and every joined screen together.
  - Pick a scene **until** the next automatic change, **for 1 hour**, **until tomorrow morning**, or **until you change it**. A held scene keeps lower rules out; a meeting or call still breaks through, and the held scene comes back afterwards. **Resume automatic** hands control back.
  - Anything sent only to the panel (a GIF, clock, text or canvas) shows as an **LED override** ("LED only: Ship It") that clears on the next scene change, so the app never contradicts itself.
  - Choose what the panel shows in each scene under **Screens › LED panel › Content per scene** (or "Use in scene" on any Library GIF), and switch back to the built-in animation anytime.
- **Screens**:
  - The LED panel and every phone or browser display in one list, with online / last-seen state.
  - **Layout Builder** per display and scene: drag to move, resize handles, steppers, keyboard moves, undo / redo, and nothing reaches the screen until **Save**.
  - **Control Deck**: buttons on your screens that run actions on the Mac (open an app or URL, run a Shortcut, media keys).
  - New screens join with a 6-digit code you approve on the Mac (Home banner, Screens badge and menu bar).
- **Automations with one visible priority**:
  - Desk rules (meeting from the Mac or a phone calendar, call, away, night, coding app in front) plus Claude Code and meeting-soon alerts, which can flash the panel and buzz phones.
  - The **24h schedule** (visual timeline, per-day rules, brightness, presets) waits while a Desk rule is active and shows as an LED override when it applies. Mac Context auto-switching steps aside while Desk rules are on.
  - Collapsible sections with live status lines, a **Now** line naming the engine in charge, and an **Activity** log of the last 200 changes and their reasons.
  - Live sources: **Workday Calendar · 24h day bar**, keyless Open-Meteo **Pixel Weather**, **Transit** departures (BVG), the `POST /api/notify` **alert webhook**, and hydration reminders.
- **Library**:
  - **15 panel clocks**: Synthwave Sunset, Neon Ring, Sci-Fi HUD, Hacker Terminal, Retro Handheld, Starlight Night, Arcade Board, Heartbeat EKG, Gradient Pill, Flip Cards, Cyber Frame, Giant Stacked, HH:MM + Sec, Date + Time and Minimal Big, each combinable with an animated GIF behind or inside the digits.
  - **52 built-in GIFs**: work modes, pixel art and the new **Pixel Pack Vol 1** (northern lights, deep-sea jellyfish, rainy window, synthwave highway, build-passed and more), plus arcade games (with an on-screen controller; the keyboard only drives the panel while it is open), and your saved creations.
- **Studio** (multi-touch pixel editor):
  - `64×64` canvas with pen, line, shapes, fill and picker (keyboard shortcuts `P E L R C G I`), **Full Draw** mode, palettes, symmetry and onion skinning.
  - Movable text and animated emojis, pixel-art templates, an animation storyboard with one-tap looping scenes, a neon-sign builder, GIF export, and **Photo / Video-to-LED**.
  - Multi-finger drawing, 2-finger pinch on text and emojis, and 2-finger tap to undo.
- **Everywhere you are**:
  - **Mac app** (`pywebview`) with a native **menu bar**: scenes with a ✓ on the current one, Resume Automatic, Start Focus, LED-only clocks, brightness, power, join requests, and "Open Section" deep links.
  - **Phone PWA** over local Wi-Fi with a 5-tab bar (Home · Screens · Auto · Library · Settings). Phones only see what they can use: desk management stays on the Mac.
  - **LOY Desk** (Android): a spare phone as an always-on desk screen and home app, with a Pixel look, burn-in care, and Display, Remote and Host roles (Host runs the desk on the phone itself, no Mac). See [mobile/android/desk/README.md](mobile/android/desk/README.md).
  - **Google Home / Nest Hub** through a local **Matter** bridge: `Desk Display` (on/off + brightness), **On Air Mode** and **Coding Mode** (they switch the desk scene), plus **Synthwave Clock** and **Weather Clock** for the panel.
- **LOY Intelligence (100% Offline Local AI & Live Captions)**:
  - Dedicated Android library module (`mobile/android/intelligence/`) powered by **Sherpa-ONNX v2.0.3** (native C++ ONNX Runtime via JNI) and **Silero VAD v5** — zero cloud APIs, zero recurring costs, works in Airplane Mode.
  - On-demand Model Manager with SHA-256 verification and resumable downloads: **NVIDIA Parakeet TDT 0.6B v3** (English & German with native punctuation), **Meta Omnilingual 300M CTC** (Arabic, German & English in one model), and **Whisper Tiny / Base / Small / Large V3 Turbo** (INT8).
  - **Live Captions** across Portrait, Landscape/StandBy OLED mode, and connected TV/browser displays at `/display` (Bottom / Top / Full-screen overlay, S/M/L/XL sizing, automatic Arabic RTL) over opt-in, per-display authorized `ai.transcription` WebSocket sync.
  - **Offline Meeting Notes recording** automatically uses your selected local AI model with zero raw audio retention. See [docs/intelligence/README.md](docs/intelligence/README.md).
- **Calm, accessible UI**: dark and light themes, design tokens (`app/static/tokens.css`), WCAG AA contrast, visible focus rings, keyboard-operable dialogs and menus, focus kept through live refreshes, and a ⌘K command palette (⌘1–⌘6 jump between sections).

---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Backend Gateway** | Python 3.12, **aiohttp** (HTTP + WebSockets) |
| **Bluetooth LE Transport** | **Bleak** (macOS CoreBluetooth) with reliable ACK-paced streaming & auto-reconnect |
| **Desk OS hub** | `app/desk_os.py` (scenes, holds, LED overrides, activity log, joins) + `app/desk_rules.py` + `app/desk_layout.py` |
| **Graphics & Media Engine** | **Pillow (PIL)** for `64×64` rendering, clock compositing, quantization & GIF encoding; optional **FFmpeg** for video import |
| **Frontend UI / PWA** | Vanilla **HTML5 / CSS3 / JavaScript** (zero build step, no framework), design tokens, Canvas 2D LED simulator, Service Worker PWA |
| **Portable Desktop App** | **Python (`pywebview` + PyInstaller)** self-contained `.app` (macOS) & `.exe` (Windows) with a native menu bar |
| **Smart Home Bridge** | **Matter** (`@matter/main` + Node.js) for local Google Home / Nest Hub control |
| **Android** | Kotlin + Jetpack Compose (**LOY Desk**) + **LOY Intelligence** (`Sherpa-ONNX` / ONNX Runtime C++ + Silero VAD) inside a Capacitor app |
| **CI/CD Releases** | **GitHub Actions** automated testing & portable builds for macOS & Windows |
| **Testing** | **pytest**: protocol, server (MockTransport + aiohttp TestClient), Desk OS rules and holds, auth & updater signing |

---

## Project Structure

```text
.
├── app/                # Python BLE gateway, Desk OS hub, creative engine & smart automations
│   └── static/         # Web UI: home.js, screens.js, builder.js, automations.js, ui.js, tokens.css, app.js
├── protocol/           # BLE framing, codecs, display commands & transport layer
├── gifs/               # Built-in 64×64 pixel-art & work-mode animated GIFs
├── matter/             # Local Matter bridge for Google Home / Nest Hub
├── macos/              # Standalone menu bar script, launchd plist template & loy_ctl.sh helper
├── mobile/             # Android app (Capacitor), LOY Desk (:desk) & LOY Intelligence local AI (:intelligence)
├── desktop_app.py      # Portable desktop launcher (pywebview) + native macOS menu bar
├── build_portable.py   # PyInstaller builder for macOS (.app) & Windows (.exe)
├── .github/workflows/  # CI/CD release pipeline (macOS & Windows)
├── poc/                # Command-line controller (loy_cli.py)
├── tools/              # Pixel-art GIF generators & utility scripts
├── docs/               # Desk OS guide, LOY Intelligence architecture & benchmarks, UX redesign ADR & review, plans
├── docs/screenshots/   # README screenshots
└── tests/              # Automated pytest suite
```

Design background: [docs/adr-001-ux-redesign.md](docs/adr-001-ux-redesign.md) (decisions) and [docs/ux-review/](docs/ux-review/README.md) (the full review, prototype and migration matrix).

---

## Quick Start

```bash
# 1. Create virtualenv & install dependencies
python3.12 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt

# 2. Run unit tests
pytest -q tests/

# 3. Start LOY Studio (localhost only, or add --lan for password-protected Wi-Fi phone access)
python app/server.py --lan --port 18420

# 4. Optional: start Google Home / Nest Hub local Matter bridge
cd matter && npm install && cd ..
./macos/loy_ctl.sh matter

# 5. Optional: launch the standalone menu bar script or enable auto-start at login
./macos/loy_ctl.sh menubar
./macos/loy_ctl.sh install-login

# 6. Optional: trigger a temporary alert from any script
./macos/loy_ctl.sh notify "BUILD OK" "ALL PASS" success
```

No panel yet? Click **Simulator** in the sidebar to drive a virtual `64×64` panel.

---

## Security & Updates

- **Phone / LAN access** is refused until you set a Wi-Fi password on the Mac (6+ characters). Wrong passwords are rate-limited, and changing the password signs every phone out. Each phone gets its own session, which you can sign out from **Settings › Signed-in Phones**. Password, session, updater and desk-management endpoints only work from the Mac itself.
- **Browser safety:** requests from other websites (cross-site / DNS-rebinding) are rejected, and the UI ships with a strict Content-Security-Policy.
- **In-app updates** are verified before install: every release publishes `SHA256SUMS`, and the app refuses a zip that does not match. To also require a signature, run `python tools/sign_release.py keygen`, put the secret in the `LOY_UPDATE_SIGNING_KEY` GitHub Actions secret, and paste the public key into `app/update_signing.py`.

## Display Program Slots

| Slot | Use |
| :--- | :--- |
| 1 ↔ 2 | Live double-buffer (upload hidden slot, then switch: no flicker) |
| 3 | Temporary alerts (RAM only) |
| 4 – 8 | On-device Flash schedule (experimental, off by default: `LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1`) |
| 9 | Throughput benchmark scratch (RAM only) |

If a switch shows a new image for a moment and then jumps back, the panel's program list is out of order: use **Screens › LED panel › Advanced panel maintenance › Repair panel** on the Mac (also in **Settings › Display & BLE Settings**). It runs the panel's own Format Flash, which erases the stored images, then send something new.
