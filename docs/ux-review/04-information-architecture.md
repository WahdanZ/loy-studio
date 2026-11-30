# 04 · Information Architecture

[← Index](README.md)

## What needs separating

| Responsibility | Today | Should be |
|---|---|---|
| Daily control (scene, timer, override, power) | Split across Now Playing (LED only) and Displays (scene bar) | One place: **Home** |
| Device management (connect, status, capabilities, permissions, remove) | Displays cards + Device workspace + sidebar footer + top pill | **Screens** (list → detail) |
| Desk scenes (definition: what each screen shows per scene) | Implicit: layouts per scene in Layouts tab, LED GIF hard-coded per scene (`desk_os.py`) | Scene editor inside **Automations › Scenes** *or* Screens (see options) |
| Screen customization (layouts) | Displays › Layouts + inline chips | Layout Builder, opened from a screen or a scene |
| Content libraries | Gallery (3 segments) + Home Quick Moods + Favorites | **Library** |
| Content creation | Create Studio (6 pill tabs) | **Studio** |
| Automation | 24h Schedule (hidden) + Auto Routines + Displays › Rules + Device HW schedules | **Automations** |
| System integrations (calendar, weather, transit, webhook, Matter, Claude Code, deck) | Spread across Auto Routines and Displays › Deck | Automations › Sources (inputs) and Screens › Deck (outputs) |
| Settings (LAN, updates, BLE, diagnostics, repair) | Device workspace | **Settings** |

## Option A — Conservative evolution

Keep the 5-item structure. Fix the worst problems without moving concepts between screens.

```
Now Playing        (+ scene strip on top, + "why" line)
Displays           (tabs: Displays · Layouts · Rules · Deck — chips removed from cards)
Gallery            (unchanged segments; "Tools" one-shots moved here as "Widgets")
Create Studio      (unchanged)
Auto Routines      (+ "24h Schedule" as a 3rd segment; Pomodoro removed)
─────
Settings           (renamed "Device & Phone QR", now in nav)
```

| | |
|---|---|
| Advantages | Smallest diff. Existing users find everything where it was. Fixes UX-06, 09, 10, 12, 15, 21. |
| Disadvantages | Keeps two automation homes (Auto Routines vs Displays › Rules), so UX-02 isn't solved. Home still duplicates the LED card. "Displays" still means three things. |
| Learning curve | None |
| Scalability | Poor: every new device type adds a card with more chips. Every new integration adds a card in Auto Routines. |
| Implementation | Small (≈1–2 weeks, mostly `index.html`/`app.js` moves) |
| Impact on existing users | Minimal |

## Option B — Product-centric redesign (**recommended**)

Organize around the user goals in [02](02-product-identity.md): run the desk daily, manage screens, automate, make content, configure.

```
DESK
  Home            what's happening now · scene strip · every screen live · focus · activity ("why")
  Screens         list (LED panel, phones, browsers, menu bar) → detail per screen
                    detail: preview · power/brightness · current content/override · layout per scene
                            (→ Layout Builder) · alerts · role/permissions · troubleshooting · Advanced
  Automations     Rules (one list: Calendar, Call, Away, Night, Coding app, Claude Code, Time-of-day…)
                  Scenes (define the 6+ scenes: LED content, Mac actions, default layouts)
                  Activity (history: what changed, by which rule/person)
CONTENT
  Library         Clocks · Animations & modes · My creations · Widgets · Games
                    every item: preview + "Show on ▾" (defaults to LED panel) + "Use in scene…"
  Studio          Draw · Animate · Import (photo/video/sequence) · Text & QR · Generate (FX/avatar)
─────────────
Settings          General · Phone & LAN access · Integrations (calendar, weather, transit, webhook, Matter, deck)
                  · Updates · Advanced (BLE profile, benchmark, diagnostics, repair, experimental)
```

Global, outside the tree: connection status in the sidebar footer, ⌘K command palette, attention badge (join requests, failures) on Screens.

| | |
|---|---|
| Advantages | One home per concept. Daily use = Home + menu bar only. Automation is explainable (one rule list + Activity). Scales: a new device type = a new Screens row with capability-filtered controls; a new integration = a rule trigger + a Settings › Integrations entry. |
| Disadvantages | Moves things that existing users know (Quick Moods → Library, Schedule → Rules, Device → Settings/Screens). Needs a state-model change to explain overrides (SM-1/SM-2). Merging Schedule rules into one Rules list is semantically non-trivial (BE-2), so phase it. |
| Learning curve | Low for new users (labels match intent). One-time relearning for existing users. Mitigate with a "What moved" sheet and redirects from old `data-ws` ids. |
| Scalability | High |
| Implementation | Medium–Large. The shell and moves are frontend-only. "Why" and overrides need small backend additions. The unified rules engine is optional and can come last. |
| Impact on existing users | Moderate, mitigated by the migration matrix below and by keeping every feature. |

## Option C — Workspace-based architecture

Three top-level workspaces with a switcher (like Figma's file vs community, or Raycast's modes). Each has its own sidebar.

```
[ Desk ]   Now · Scenes · Automations · Activity
[ Studio ] Library · Draw · Animate · Import · Generate
[ Setup ]  Screens · Layouts · Integrations · Phone access · Updates · Advanced
```

| | |
|---|---|
| Advantages | Very clean separation of daily vs creative vs configuration. Studio can take a full-bleed creative layout. |
| Disadvantages | Screens are split from daily control, but people adjust a screen *while using* the desk (brightness, override), so they'd need to switch workspaces. Two-level navigation for an app with ~6 real destinations is heavier than needed. Mobile has to flatten it anyway. |
| Learning curve | Medium (mode switcher is a new concept) |
| Scalability | High |
| Implementation | Large (three shells, deeper routing) |
| Impact on existing users | High |

## Decision

**Option B**, borrowing one idea from C: **Studio gets a focused full-width layout** (the sidebar collapses to icons while in Studio).

Why this, based on the evidence:
- The Critical findings (UX-01, UX-02) are model problems. Option A can't fix them, because it keeps two automation homes and the LED-vs-desk split.
- Workflow counts ([10](10-workflow-validation.md)): Option B reduces navigation transitions in 10 of 18 scenarios and increases them in none (#11 and #16 add one click each, without extra navigation). Option C ties or loses against B in the daily ones (#5 change one device, #11 brightness), because device control lives in Setup.
- Desk OS's own architecture (one desk state, displays with capabilities, rules with priority, scenes) maps 1:1 onto Home / Screens / Automations. The UI ends up matching the backend rather than fighting it.

**How to verify it's better:** run the 18 scenarios in [10](10-workflow-validation.md) as an unmoderated task test with 5 participants per persona (P1, P2), current vs prototype. Measure success rate, time on task, and the "why did it change?" comprehension question (#8). Accept B if success is ≥ the current build on all daily tasks and better on #4, #5, #8, #14 and #17.

## Feature migration matrix

Every feature from [01](01-discovery-and-inventory.md) has a destination. **Nothing is removed.** "Hidden" = moved behind Advanced/Experimental, still functional. Old `data-ws` ids redirect to new routes (task P2-03).

| ID | Feature | Current location | New location | Action | Notes |
|---|---|---|---|---|---|
| F01 | LED live preview | Home hero; Displays LED card | Home screen tile; Screens › LED detail; menu bar | Keep, unify into one component | `ScreenPreview` component |
| F02 | Power | Home ×2; Displays; menu bar; Matter | Screens › detail switch; Home tile quick action; menu bar | Merge | Single switch pattern |
| F03 | Brightness | Home; Displays; menu bar; Matter | Screens › detail; Home tile popover; menu bar | Merge | |
| F04 | One-Tap Switcher | Home | Library › Pinned (shown on Home as "Pinned content" row, max 6) | Merge with F05/F06 | User-editable pins |
| F05 | Quick Moods | Home | Library › Animations & modes; pins on Home | Move + rename | Sending from here = LED override (SM-1) |
| F06 | Favorites / Recently sent | Home | Library › My creations (favorites); Automations › Activity (recent) | Split | |
| F07 | Drink Water / Auto-Cycle / Sync RTC / Exit Clock/Game | Home hero | Drink water → Library › Widgets & a Rule; Auto-Cycle → Screens › LED › Content "Cycle"; Sync RTC → automatic on connect + LED › Advanced; Exit Clock/Game → implicit when sending new content, plus LED › Advanced | Move | Check: is Sync RTC already automatic on connect? (Requires testing) |
| F08 | Desk scenes | Displays scene bar | Home scene strip; menu bar; Automations › Scenes (edit) | Move | |
| F09 | Desk focus timer | Displays | Home; menu bar | Move | |
| F10 | Sleep/Wake desk | Displays | Night scene in the strip + Home "Sleep" action | Merge | |
| F11 | Linked/independent toggle | Displays | Removed as a mode → replaced by explicit per-screen override | Replace | Behavior preserved via "Show on: LED only" |
| F12 | Send text to LED | Displays LED card | Studio › Text (quick field also in LED detail) | Keep in both | |
| F13 | Top bar Send Canvas | Global | Studio toolbar | Move | |
| F14 | Schedule badge | Top bar | Home activity line ("Schedule: Deep Focus until 12:00") | Replace | |
| F15 | Connection pill | Top bar | Sidebar footer status + Screens badge | Move | |
| F16 | Scan/Connect/Simulator | 3 places | Screens › "Add screen" › LED panel; first-run card; Settings › Advanced › Simulator | Merge | |
| F17 | Rotation/mirror | Device | Screens › LED › Display | Move | |
| F18 | BLE profile/benchmark/diagnostics | Device | Settings › Advanced › Bluetooth | Move/hide | |
| F19 | Repair Display | Device | Screens › LED › Troubleshoot | Move | Custom destructive dialog |
| F20 | HW RTC day/night & power window | Device | Screens › LED › Advanced › "Panel's own schedule (works without Mac)" | Move/hide | Show conflict note with Night rule |
| F21 | Join requests | Displays | Global attention: Screens badge, Home banner, menu bar | Promote | |
| F22 | Screen cards | Displays | Screens list + detail | Restructure | Chips removed |
| F23 | Layout editor | Displays › Layouts | Layout Builder (from screen detail or scene editor) | Rebuild | Draft + Save/Cancel |
| F24 | Remote role | Card checkbox | Screens › detail › Permissions | Move | Dialog lists exact rights |
| F25 | Phone/LAN access | Device | Settings › Phone & LAN access | Move | |
| F26 | Updates | Device | Settings › Updates | Move | |
| F27 | Matter | CLI only | Settings › Integrations › Google Home (status + start instructions) | Surface | Map to scenes (BE-4) |
| F28 | RTC clocks + layers | Gallery › Live Clocks | Library › Clocks (inspector holds colors/layer) | Move | |
| F29 | Firmware faces | Gallery | Library › Clocks › "Built-in panel faces" (collapsed) | Hide | Rename, drop "TLV 0x33" |
| F30 | GIF pack / games / online search | Gallery | Library › Animations & modes; Library › Games; Library › "Search online" (opt-in) | Move | |
| F31 | My Library / Flash slots | Gallery | Library › My creations; slots → Settings › Advanced › Panel storage | Split | |
| F32–F37 | Create Studio tools | Create pills | Studio modes: Draw (F32, F33 stamps/templates), Animate (F34), Import (F35, sequence), Text & QR (F36), Generate (F37) | Regroup | |
| F38 | 24h Schedule | Hidden workspace | Automations › Rules (Time-of-day rules) + timeline view | Move | Phase 1: separate "Time schedule" section in Automations; phase 4: unified engine |
| F39 | Flash schedule to device | Schedule | Screens › LED › Advanced › Experimental (only if server flag on) | Hide | |
| F40 | Mac Context Auto-Mode | Auto Routines | Automations › Rules presets (Call → Meeting, IDE → Coding, Idle → Away) | Merge into F41 | Conflicting duplicate settings resolved (one idle threshold) |
| F41 | Desk Rules | Displays › Rules | Automations › Rules | Move | |
| F42 | Weather clock | Auto Routines | Library › Clocks › Weather (send) + Settings › Integrations › Weather (city, refresh) | Split | |
| F43 | Transit clock | Auto Routines | Library › Clocks › Transit + Settings › Integrations › Transit | Split | |
| F44 | Webhook tester | Auto Routines | Settings › Integrations › Webhook (docs + test) | Move | |
| F45 | Hydration | Auto Routines; Home | Automations › Rules › "Every N min: Drink water alert" + Library › Widgets | Merge | |
| F46 | Tools one-shots | Auto Routines › Tools | Library › Widgets (status card, countdown, scoreboard, system stats, now playing, mic visualizer) | Move | Pomodoro retired → F09 |
| F47 | Control deck | Displays › Deck | Screens › Deck (shared by all screens; per-screen visibility via layout) | Move | |
| F48 | Claude Code | Card + rule | Library › Widgets card (for layouts) + Rules trigger | Keep | |
| F49 | Mac music & stats | Cards + Tools | Card catalog for layouts + Library › Widgets | Keep | |
| S1 | Menu bar | LED modes | Scenes, focus, resume automatic, per-screen power, joins, open | Restructure | One implementation |
