# 01 · Discovery, Feature Inventory & Current IA

[← Index](README.md)

## Review baseline

| Item | Value |
|---|---|
| Repository | `WahdanZ/loy-studio` |
| Branch / tag | `main` · `v4.4.11` |
| Commit | `36ae1bbce96a8b1c8504a71a6e83ddc7c34f30a8` (2026-11-29 19:25 +0100) |
| Run mode | `python3 app/server.py --port 18420` on Linux, `POST /api/connect {"mock": true}` (MockTransport, no hardware) |
| Simulated desk | 2 joined displays via the real join API: `Pixel 4a` (kind `android`) and `Kitchen iPad` (kind `browser`), approved through `/api/desk/admin/join/{id}`. Neither held a live WebSocket, so both show **Offline**. |
| Captured | 1440×900 (every workspace + sub-pane), 1280×800, 1920×1080, mobile portrait 390×844 @2x, mobile landscape 844×390 @2x, `/display` unpaired. Two sets: `screenshots/current-empty/` (no displays) and `screenshots/current/` (desk populated). Script: `tools/capture_current.py` (needs the server running with the mock display, see steps above). |
| Not run | pywebview shell (no macOS), native menu bar (`desktop_app.py` NSStatusBar and `macos/menubar_app.py` rumps), Android LOY Desk (Compose), Capacitor iOS/Android shell, Matter bridge, real BLE. These were reviewed from source and README screenshots only. |

**Confidence labels used throughout:** **Verified** = observed in the running app or read directly in source at this commit. **Inferred** = reasoned from source/docs, not exercised. **Requires testing** = needs a device, a real user, or macOS.

### Notable verified facts that shape the whole review

1. The local clock passed 22:00 during capture, and the Desk **Night rule activated automatically** between capture passes. That made one of the biggest problems visible without staging it: afterwards `GET /api/desk/admin/state` reported `scene: night` (LED should be off), while `GET /api/status` reported `now_playing: "On Air"` with `power_on: false`. The reason: I had sent ON AIR through `/api/gif_pack/send`, an LED-only path that skips Desk OS. **Two sources of truth disagreed, and the UI showed both** (Displays header: "Night · Auto"; LED card: "On Air", "Screen off").
2. Three independent automation engines can change the LED panel:
   - **24h Schedule**: `wsSchedule`, `/api/work_schedule*`. Time rules, "top match wins".
   - **Mac Context Auto-Mode**: Auto Routines › Routines. Auto ON AIR / Coding / BRB after *N* min idle.
   - **Desk OS Rules**: Displays › Rules. Meeting, call, away after *N* min, night, coding app, Claude, meeting soon.

   They define "night" three ways: Schedule "Night / Done 22:30–08:00", Rules "Night 22:00–07:00", Device › "Hardware On-Device RTC Schedules Night 22:00". They define idle two ways: Auto BRB after 5 min, Rules Away after 10 min.
3. There are two focus timers. Displays › "▶ Focus 25m" is the Desk OS timer (every display). Auto Routines › Tools › "Pomodoro Focus" is a hardware countdown on the LED only (`app.js:2463`).

## Feature inventory

Columns: **Where** = current location (workspace › section). **Freq** = expected frequency (D daily, W weekly, O occasional/setup, R rare/diagnostic; Inferred). **Platforms**: M = Mac app/web on Mac, P = phone/PWA over LAN (same `app/static` UI), C = Capacitor phone app (direct BLE, `mobile/`), A = Android LOY Desk, B = browser `/display`, MB = menu bar, G = Google Home via Matter. **Conf** = confidence in the *location and behavior* column.

### Daily control

| # | Feature | Where | Purpose | User | Freq | Depends on | Platforms | Overlaps | Conf |
|---|---|---|---|---|---|---|---|---|---|
| F01 | LED live preview ("bezel") with clock overlay | Now Playing › hero; Displays › LED card | Show what the panel plays (no readback; from `state.now_playing`) | All | D | WS `/ws`, `now_playing` | M P C | F35 LED mirror card | Verified |
| F02 | Power on/off | Now Playing hero (⏻ icon + "Off"); Displays LED card ("Screen on/off"); menu bars; Matter | Panel power | All | D | BLE | M P C MB G | 4 separate controls | Verified |
| F03 | Brightness 1–15 | Now Playing slider; Displays LED card slider; menu bar presets; Matter 0–100% | | All | D | BLE | M P C MB G | Duplicated | Verified |
| F04 | One-Tap Switcher (Calendar Clock, Weather Clock, ON AIR, Coding) | Now Playing | Pinned daily LED content | All | D | Calendar/Weather config | M P (C partial) | F05, F20, Displays chips, menu bar | Verified |
| F05 | Quick Moods (13 GIF/clock tiles) | Now Playing | One-tap LED work modes | All | D | GIF pack | M P C | Gallery GIFs, Displays "Send to LED panel" chips, menu bar "Work Modes" | Verified |
| F06 | Favorites / Recently Sent | Now Playing | Re-send | All | W | Library | M P C | Gallery › My Library | Verified |
| F07 | Drink Water, Auto-Cycle, Sync RTC, Schedule, Exit Clock/Game | Now Playing hero button row | Mixed utility actions | Power user | O | | M P | F27, F24 | Verified |
| F08 | Desk scenes: Coding, Meeting, Focus, Break, Away, Night | Displays › scene bar | One desk state for LED + every screen | Desk user | D | Desk OS | M, A (remote/host), MB? (no) | F05 (LED-only "modes" with the same names) | Verified |
| F09 | Focus timer (Desk OS) | Displays scene bar "▶ Focus 25m" | Focus/break on every display | Desk user | D | Desk OS | M A B | F29 Pomodoro (LED-only) | Verified |
| F10 | Sleep / Wake desk | Displays scene bar | Shortcut for Night scene | Desk user | D | | M | F08 Night chip (same effect, two buttons) | Verified |
| F11 | "Displays linked / LED independent" | Displays scene bar | Whether LED mode chips also set the desk scene | Desk user | O | **Client-only variable** (`desk.js:64`), not persisted, resets on reload | M | | Verified |
| F12 | Send text to LED | Displays LED card | Quick scrolling text | All | W | | M | F31 Text Studio | Verified |
| F13 | Top-bar "Send Canvas" | Global top bar (desktop) | Send current canvas from any screen | Creator | O | Canvas | M | F30 "Send Artwork to Display" | Verified |
| F14 | Top-bar schedule badge ("Schedule Paused/Active") | Global top bar (desktop only) | Status + only entry to `wsSchedule` besides 2 buttons | Power user | O | Schedule | M | | Verified |
| F15 | Connection pill | Global top bar | Status + jump to Device | All | D | | M P | Sidebar footer status | Verified |

### Devices & desk management

| # | Feature | Where | Purpose | User | Freq | Depends on | Platforms | Overlaps | Conf |
|---|---|---|---|---|---|---|---|---|---|
| F16 | BLE scan / connect / disconnect / Simulator | Sidebar footer; Device › Bluetooth; Displays LED card | Pair LED panel | All | O | Bleak | M C | 3 entry points | Verified |
| F17 | Rotation, mirror | Device › Display & BLE Settings | Panel orientation | Setup | R | | M C | | Verified |
| F18 | BLE profile, benchmark, packet diagnostics | Device › Display & BLE; Developer Mode | Transport tuning | Developer | R | | M C | | Verified |
| F19 | Repair Display (Format Flash) | Device › Display & BLE | Recover scrambled program list (destructive) | Support | R | | M | | Verified (native `confirm`) |
| F20 | Hardware On-Device RTC schedules (day/night brightness, power window) | Device › Display & BLE | Panel-side brightness/power windows | Setup | R | Firmware | M | F25 Night, F26 Night rule | Verified UI; behavior Inferred |
| F21 | Join requests (Allow/Deny with 6-digit code) | Displays › banner; toast | Approve phone/browser screens | Desk user | O | Desk OS | M, A remote | | Verified |
| F22 | Display cards (phone/browser): status, mini layout preview, per-card show/hide chips, Alerts, Remote, Resize/Order, Remove | Displays › Displays tab | Manage each screen | Desk user | W | | M | F23 layout editor duplicates show/hide | Verified |
| F23 | Layout editor (per display × per scene, 4-col grid, reorder/resize buttons, drag, reset, "Use in every scene") | Displays › Layouts | Card layout per screen per scene | Desk user | O | | M, A remote | F22 | Verified |
| F24 | Remote role (screen may change scenes/layouts/rules) | Displays card checkbox (native `confirm`) | Permissions | Desk user | R | | M | | Verified |
| F25 | Phone/LAN access: QR, URL, Wi-Fi password, signed-in phones, connected clients | Device › Connect from iPhone | LAN pairing for the PWA | Setup | O | `--lan` | M | Distinct from F21 display join | Verified |
| F26 | In-app updates (GitHub releases, token) | Device › In-App Updates; update banner | | All | O | | M | | Verified |
| F27 | Matter bridge (power, brightness, 4 scene switches) | No UI (CLI `loy_ctl.sh matter`) | Google Home control | Smart-home user | O | Node | G | F08 (exposes "On Air Mode"/"Coding Mode", the LED modes, not Desk scenes) | Inferred |

### Content: libraries & creation

| # | Feature | Where | Purpose | User | Freq | Depends on | Platforms | Overlaps | Conf |
|---|---|---|---|---|---|---|---|---|---|
| F28 | 15 hardware RTC clocks + colors + GIF layer (behind/mask) | Gallery › Live Clocks | Autonomous clocks | All | W | | M P C | One-Tap, menu bar | Verified |
| F29 | Firmware clock faces (TLV 0x33) | Gallery › Live Clocks | Built-in MCU faces by number | Developer | R | | M C | | Verified |
| F30 | GIF pack (work modes + pixel art), hardware arcade games, online GIF search (opt-in internet) | Gallery › GIFs & Games | | All | W | | M P C (search: M) | F05 | Verified |
| F31 | My Library (saved creations) + Hardware Flash Slots & Playlist | Gallery › My Library | User content, slot debugging | Creator / dev | O | | M C | F06 | Verified |
| F32 | Pixel editor: pen/erase/line/rect/circle/fill/pick, palettes, recent colors, undo/redo, Full Draw, canvas options, save | Create › Pixel & Colors | | Creator | O | | M P C | | Verified |
| F33 | Animated emojis, movable text/emoji with motion, starter templates | Create › Emoji, Text & Art | | Creator | O | | M P C | | Verified |
| F34 | Storyboard (frames, onion skin, speed), animated scenes, neon sign builder | Create › Animate | | Creator | O | | M P C | | Verified |
| F35 | Image Studio, Video Studio (FFmpeg) | Create › Photo / Video | Convert media | Creator | O | Pillow, FFmpeg | M (C: 501) | | Verified |
| F36 | Text Studio, QR Studio, Image Sequence | Create › Scroll Text & QR | | Creator | O | | M P | F12 | Verified |
| F37 | Procedural FX, Pixel Avatar | Create › FX & Avatar | | Creator | R | Pillow | M (C: 501) | | Verified |

### Automation & integrations

| # | Feature | Where | Purpose | User | Freq | Depends on | Platforms | Overlaps | Conf |
|---|---|---|---|---|---|---|---|---|---|
| F38 | 24h Schedule: rules (days, time window, content, brightness), presets, timeline, test on panel, reorder, "Auto" toggle | `wsSchedule` (no nav item; reached by top badge, Home "Schedule", Routines "Open 24h Timeline") | Time-based LED content | Power user | O | | M (C: 501) | F40 night, F26 | Verified |
| F39 | Flash schedule to display memory (Slots 4–8) | `wsSchedule` card with primary button | Offline schedules | Power user | R | **Disabled by default**: server returns 409 unless `LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1` (`server.py:3136`) | M | | Verified |
| F40 | Mac Context Auto-Mode (Zero-Touch, auto ON AIR, auto Coding, auto BRB idle, calendar 5-min alert, workday clock, calendar picker, ICS URL) | Auto Routines › Routines | Context → LED | Mac user | O | macOS EventKit | M | **Desk OS Rules F41** | Verified |
| F41 | Desk OS Rules (meeting, call, away, night, coding app, Claude Code, meeting soon; LED flash; phone buzz; night hours; away minutes) | Displays › Rules | Context → desk scene/alerts | Desk user | O | | M, A remote/host | F40, F38 | Verified |
| F42 | Pixel Weather + Clock (city, auto refresh) | Auto Routines › Routines | | All | O | Open-Meteo | M | One-Tap Weather | Verified |
| F43 | Transit Clock (BVG U/S-Bahn) | Auto Routines › Routines | | Berlin user | O | BVG API | M | | Verified |
| F44 | Alert Webhook (`POST /api/notify`) test form | Auto Routines › Routines | Script alerts | Developer | R | | M | `loy_ctl.sh notify` | Verified |
| F45 | Hydration reminder | Auto Routines › Routines; Home "Drink Water" | | All | O | | M (C: on phone natively) | F07 | Verified |
| F46 | Room mic & ambient, Pomodoro (LED-only), macOS stats & music widgets, Status card, Countdown & Scoreboard | Auto Routines › Tools | One-shot LED tools | Power user | O | | M P C (partial) | F09, Desk Mac cards | Verified |
| F47 | Control deck (buttons on displays → Mac actions: app, URL, Shortcut, media, mute, display sleep) | Displays › Deck | Stream-Deck-like | Desk user | O | macOS | M → A B | | Verified |
| F48 | Claude Code session monitoring | Desk card "Claude Code"; rule "Claude Code needs you" | | Developer | D | `desk_hub.py` | M → A B | | Verified (source) |
| F49 | Mac music & stats feed | Desk cards; Auto Routines › Tools widgets | | All | D | macOS | M → A B | F46 | Verified (source) |

### Other surfaces

| # | Surface | Role | Conf |
|---|---|---|---|
| S1 | Menu bar (two implementations): native NSStatusBar in `desktop_app.py:200–310` and rumps `macos/menubar_app.py` | LED-only quick control: clocks, ~22 "Work Modes", brightness, power. **It cannot switch Desk scenes.** Its "ON AIR" desyncs the phones. | Verified (source) |
| S2 | Browser display `/display` (`display.html/js/css`) | Passive card desk screen; join flow with code | Verified (unpaired), README screenshot |
| S3 | Android LOY Desk (`mobile/android/desk`, Compose) | Display / Remote / Host roles; pages Home/Focus/Mac/Apps; Pixel look; burn-in care; volume-key paging; host mode runs the hub on the phone | Inferred (source + README) |
| S4 | Capacitor phone app (`mobile/`) | Same `app/static` UI over a local JS API shim, direct BLE; **weather/calendar/schedule/automations/procedural/image/video/LAN/updater return 501**, but the UI still shows them (no capability gating in `app.js`) | Verified (source) |
| S5 | Matter bridge | Voice/tile control in Google Home | Inferred |
| S6 | Physical LED panel | Output; Slot 1↔2 live, 3 alerts | Verified (docs + mock) |

## Current information architecture

```mermaid
flowchart LR
  subgraph Shell[Desktop shell]
    SB[Sidebar: 5 items]:::nav
    TB[Top bar: title · Schedule badge · Connection pill · Send Canvas]
    FT[Sidebar footer: status · Scan · Simulator · Device & Phone QR]
  end
  SB --> H[Now Playing]
  SB --> D[Displays]
  SB --> G[Gallery]
  SB --> C[Create Studio]
  SB --> R[Auto Routines]
  TB -. hidden route .-> S[24h Schedule]
  FT -. hidden route .-> DEV[Device & Phone QR]
  TB -. hidden route .-> DEV
  H -. button .-> S
  R -. button .-> S
  H --> H1[LED hero: power ×2, brightness, 5 utility buttons]
  H --> H2[One-Tap Switcher ×4]
  H --> H3[Quick Moods ×13]
  H --> H4[Favorites · Recently Sent]
  D --> D0[Scene bar ×6 · Focus · Sleep · Linked]
  D --> D1[Tab: Displays — LED card + screen cards]
  D --> D2[Tab: Layouts]
  D --> D3[Tab: Rules]
  D --> D4[Tab: Deck]
  G --> G1[Seg: Live Clocks] & G2[Seg: GIFs & Games] & G3[Seg: My Library + Flash Slots]
  C --> C1[Pixel] & C2[Emoji/Text/Art] & C3[Animate] & C4[Photo/Video] & C5[Text & QR] & C6[FX & Avatar]
  R --> R1[Seg: Routines — Mac Context, Weather, Transit, Webhook, Hydration]
  R --> R2[Seg: Tools — Mic, Pomodoro, Stats, Status card, Countdown]
  S --> S1[Scheduler · Timeline · Flash to device · Rules list]
  DEV --> DV1[BLE] & DV2[Display & BLE settings · Repair · HW RTC schedules] & DV3[Phone LAN access] & DV4[Updates] & DV5[Developer diagnostics]
  classDef nav fill:#1e3a8a,color:#fff
```

**Mobile dock** (`index.html:1040`): Now · Gallery · **Create (FAB)** · Auto · Device. `desk.js:85–104` clones the Device item into a 6th "Displays" item only on the Mac, **with the same sliders icon** (verified in `m_portrait_home.png`). On a phone over LAN, Displays is hidden ("Manage the desk in LOY Studio on the Mac").

**Depth and visibility counts (verified):**
- 7 workspaces, but only 5 are in the sidebar. `wsSchedule` and `wsDevice` are reachable only through secondary buttons and badges.
- 4 nesting patterns are in use: sidebar → segmented bar (Gallery, Routines) → card; sidebar → pill tabs (Create); sidebar → desk tabs inside a card (Displays); sidebar → card-within-card (Displays › display cards › chip groups).
- The Displays workspace stacks all of these in one view: a header badge, a 6-scene bar, 3 extra actions, a link toggle, 4 tabs, up to N cards with 10–13 chips each, 2 checkboxes, 2 buttons, and Remove.
