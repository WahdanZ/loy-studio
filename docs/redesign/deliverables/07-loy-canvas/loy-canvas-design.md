# Track 07 — LOY Canvas: Large-Screen TV & Monitor Workspace (Design Concept)

- **Status:** Design Concept & Interactive Lab Extension (separate future implementation track — no production TV code modified)
- **Shared Foundation:** [Track 01 Shared LOY Design Language](../01-design-language/design-language.md) & [tokens.json](../01-design-language/tokens.json)
- **Interactive Prototype:** [LOY_Design_Lab_v2_Refined.html](../01-design-language/LOY_Design_Lab_v2_Refined.html) (scroll to **LOY Canvas · 16:9 TV & Monitor**)

---

## 1. Product Vision: One Identity, Three Surfaces

| Surface | Form Factor | Viewing Distance | Interaction Model | Primary Strength |
| :--- | :--- | :--- | :--- | :--- |
| **Physical LED** | `64×64` RGB matrix | 1–2 m | Glanceable output; remote control | Iconic status, true-black `#000000`, autonomous RTC |
| **LOY Desk (Phone)** | Portrait / Landscape OLED | 0.4–1.5 m | Swipeable full-screen StandBy pages + Control Deck | Focused single-purpose nightstand & desk controller |
| **LOY Canvas (TV / Monitor)** | `16:9` 1080p / 4K | **2–4 m** | Mac Layout Builder (primary) + TV D-pad remote | **Multi-widget Smart Workspace + Digital Art Frame** |

> **Core Rule:** Never upscale the phone interface onto a TV. LOY Canvas combines **Apple StandBy restraint**, a **digital art frame**, and a **configurable multi-widget workspace** — balancing information density with generous negative space and 2–4 m legibility.

---

## 2. Five Configurable Workspace Presets

| Preset | Purpose | Default Composition (16:9 Grid) |
| :--- | :--- | :--- |
| **Workspace** (Default) | Daily home-office overview | Clock (`10:09` + week strip), Weather, Calendar + Workday Timeline (2-col span), Claude Code, Music, Mac Stats, Connected Devices |
| **Ambient** | Digital art frame & calm background | Full-bleed pixel/ambient artwork (with nearest-neighbor option for 64×64 art) + discreet corner clock, weather, and subtle scene indicator |
| **Developer** | Active engineering & monitoring | Claude Code active sessions (2-col span), Build / CI status *(future)*, Mac CPU/RAM/Disk, Git activity *(future)*, Workday Timeline |
| **Focus** | Distraction-free deep work | Oversized Focus countdown ring, current task, next meeting countdown, quiet mute badge — minimal chrome |
| **Custom** | User-authored grid | Configurable 2 / 3 / 4-column grid edited from LOY Studio on the Mac with drag-and-drop, column/row spanning, and saved presets |

---

## 3. Canvas Layout Builder (Mac-Hosted Configuration)

All layout editing happens in **LOY Studio on the Mac** (extending `app/static/builder.js` in Track 07) — never forcing complex layout editing with a TV remote:
- **Grid Columns:** `2`, `3`, or `4` columns (with optional 6-column sub-grid on 4K displays).
- **Widget Spanning:** Widgets support `1×1`, `2×1` (wide, e.g., Workday Timeline or Claude Code), `1×2` (tall), and `full-width` spans.
- **Reusable Presets:** Save named workspaces (`Home Office`, `Deep Focus`, `Evening Lounge`, `Guest Mode`) and assign them per display independently.
- **Per-Scene Automatic Switching:** Each TV binds a workspace preset per active Desk OS scene:

| Active Scene | Default LOY Canvas Experience |
| :--- | :--- |
| **Morning** | Workspace (Weather, Calendar, Time, Daily Briefing *(future)*) |
| **Coding** | Developer Workspace (Claude Code, Mac Stats, Timeline) |
| **Meeting** | Meeting Focus (On Air badge, Meeting Countdown, Agenda) |
| **Focus** | Focus Workspace (Large countdown ring, current task, next meeting) |
| **Break** | Ambient (Relaxing artwork + Music) |
| **Evening** | Ambient (Photos *(future)*, Music, discreet clock) |
| **Night** | Red Night dimmed clock (`#070000` / `#BD352E`) or automatic screen-off |

---

## 4. Widget Catalog & Honest Capability Boundary

| Category | Existing LOY Data Sources (Ready to Reuse) | Future Integrations (Clearly Labeled) |
| :--- | :--- | :--- |
| **Time** | Clock, World / UTC Clock, Focus Countdown | Custom Event Countdowns |
| **Productivity** | Calendar, Up Next, Workday Timeline, Notes | Tasks / Reminders |
| **Development** | Claude Code Sessions (`desk_hub.py`) | CI Build Status, GitHub Activity |
| **System** | Mac CPU, RAM, Disk, Connected Displays | Live Network Throughput |
| **Entertainment** | Mac Music / Now Playing | Album Artwork, Audio Visualizer |
| **Environment** | Open-Meteo Weather, Connected Devices | Matter / Smart Home Sensors |
| **Travel** | Berlin BVG / S-Bahn Transit (`app/transit.py`) | Multi-city Transit |
| **Creative** | 64×64 LED Mirror, Local 52-GIF Library | Personal Photos Slideshow |
| **Personal** | — | News, Daily Briefings |

---

## 5. TV Ergonomics, Privacy, Navigation & Panel Safety

1. **1080p & 4K Scaling + Overscan Safe Area:**
   - Outer safe padding: **5% TV title-safe margin** (`96×54 px` at 1080p; `192×108 px` at 4K) so nothing clips on overscanned TVs.
   - Viewing-distance typography (2–4 m): hero numerals `72–140 px` (1080p baseline, `tnum`), widget values `40–56 px`, body/metadata minimum `22–26 px`, eyebrow labels `16–18 px` uppercase tracked.
   - Layout scales proportionally via CSS container queries (`cqw`) / viewport units so 1080p and 4K render identical visual hierarchy.
2. **Remote-Control (D-Pad) Navigation:**
   - Predictable spatial focus order (left/right/up/down), high-contrast `3 px` focus ring (`--accent-ring`), `OK/Select` to toggle focus/music/preset, `Back` to dismiss overlays or exit menus.
3. **Guest Privacy Mode:**
   - One-tap toggle (from Mac or TV remote) that immediately masks sensitive personal data across all widgets:
     - Calendar meeting titles → `"Busy · 10:30–11:00"`
     - Claude Code project/branch names → `"Active session"`
     - Personal notes → hidden / replaced with ambient art
4. **OLED / TV Panel Care & Idle Behavior:**
   - Slow pixel drift (±6 px every 2 minutes), automatic idle dimming after configurable timeout, zero-blue/zero-white **Red Night** mode, and optional scheduled screen-off (or HDMI-CEC standby where supported).
5. **Architecture Reuse (Future Track 07 Implementation):**
   - Reuses existing local-first WebSocket `/display` (`app/static/display.html`, `display.js`, `display.css`) and additive `desk_os.py` `layout_msg["canvas"]` schema — zero new frontend build frameworks required.
