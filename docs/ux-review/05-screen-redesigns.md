# 05 · Desktop Redesign: Screen by Screen

[← Index](README.md) · Visual side-by-side: [compare.html](compare.html) · Live: [prototype/index.html](prototype/index.html)

Each section follows the same pattern: **Before** (current screenshot + issues) → **Low-fi** (structure) → **High-fi** (prototype screenshot) → **Decisions** → **How to verify**.

---

## 1. Application shell

**Before:** `screenshots/current/d1440_wsHome.png`. 5 nav items. Top bar with schedule badge, connection pill and a global primary "Send Canvas". Sidebar footer with Scan, Simulator and Device. Two workspaces have no nav entry (UX-06, UX-21, UX-37).

**Low-fi**
```
┌──────────────┬──────────────────────────────────────────────┬───────────────┐
│ ▦ LOY Studio │ Title                        [actions]  ⌕ ⌘K │               │
│ DESK         ├──────────────────────────────────────────────┤  Inspector    │
│  ⌂ Home      │                                              │  (contextual: │
│  ▭ Screens ① │              content                          │  rule, library│
│  ≡ Automations│                                              │  item, scene) │
│ CONTENT      │                                              │               │
│  ▦ Library   │                                              │               │
│  ✎ Studio    │                                              │               │
│  ⚙ Settings  │                                              │               │
│ ● This Mac is│                                              │               │
│   the host   │                                              │               │
└──────────────┴──────────────────────────────────────────────┴───────────────┘
```

**High-fi:** `screenshots/proposed/d1440_home.png`, `d1280_home.png`, `d1920_home.png`.

**Decisions**
| Decision | Why |
|---|---|
| Two labelled groups, Desk and Content, with Settings pinned last | Matches the product model ([02](02-product-identity.md)). macOS source-list convention. |
| Attention badge on Screens (join requests) | Joins can't be missed from any screen (UX-18) |
| Sidebar footer = host status only ("This Mac is the host · 3 of 4 screens online") | Connection actions live where the device is (Screens) |
| No global primary action in the toolbar. Each view gets ≤1 primary. | UX-21 |
| ⌘K command palette (scenes, screens, navigation, focus) and ⌘1–6 for sections | Power-user speed (H7) without adding visible chrome |
| Inspector column (320px) only when something is selected | Keeps lists dense. Matches Finder/Xcode/Linear. |
| Breakpoints: ≥1100 full · 780–1099 icon rail + overlay inspector · <780 tab bar | UX-42 |

**Global vs per-screen controls:** global = navigation, host status, attention badges, command palette. Everything that changes a device, scene or rule is on its screen (and in the palette and menu bar).

**Keyboard shortcuts (proposal):** ⌘K palette · ⌘1–6 sections · ⌘⇧1–6 scenes 1–6 · ⌘⇧F start/stop focus · ⌘⇧A resume automatic · in Studio: B pencil, E eraser, L line, R rect, G fill, I pick, ⌘Z/⇧⌘Z · in Layout Builder: arrows select, ⌥+arrows move, Delete remove, ⌘S save, Esc cancel.

---

## 2. Home (was Now Playing)

**Before:** `d1440_wsHome.png`. LED hero with two power controls and 5 utility buttons, One-Tap Switcher (4), Quick Moods (13), Favorites, Recently Sent. **No scenes, no other screens, no automation state.** Shows "Now: Coding" while the desk is in Night (UX-01, UX-07, UX-28).

**Low-fi**
```
[ join request banner — Allow / Deny ]                     │ FOCUS     25:00 [Start]
Your desk is in                                            │ UP NEXT   15:00 Sprint planning
CODING                                                     │           → Meeting automatically
[Automatic] A coding app is in front (Xcode)   Why?        │ ACTIVITY  14:30 Coding · Rule …
[Coding][Meeting][Focus][Break][Away][Night]  ← ▾ “until”  │           13:58 Break ended …
Screens  3 online                    + Add screen  Manage ›│
[LED preview ⏻][Phone layout][Browser layout][Menu bar]    │
Pinned  (tap = show on Desk Panel)               Library › │
[◼][◼][◼][◼][◼][◼]                                          │
```

**High-fi:** `d1440_home.png` (automatic), `d1440_home_manual.png` (manual scene "For 1 hour" + **Resume automatic**), `d1440_home_meeting_rule.png` (calendar rule fired), `d1440_home_led_override.png` (LED-only override chip), `d1440_home_light.png`.

**Answers the brief's six questions:**
| Question | Where on Home |
|---|---|
| What is my desk doing? | Scene name, 28px, with stripe |
| What's on each screen? | Live previews: pixel-accurate LED, mini layout for phones and browsers |
| Which devices are online? | Dot + "3 online" |
| What scene is active? | Scene name + pressed state in the strip |
| What automation is running? | Badge "Automatic / Manual / Focus timer" + reason, "Why?" → rule. "Up next" predicts the next change. |
| What can I change now? | Scene strip, ▾ "until" menu, focus, LED power, pins |

**Decisions**
- **Scene strip with an "until" menu** (chevron per scene). Tap = "until the next automatic change". The chevron offers 1 hour / until tomorrow / until I change it (UX-08). In the prototype, "Simulate meeting" after choosing "Until I change it" shows the rule being skipped *and says so*.
- **Override chip on screen tiles** ("Override ✕"), so LED-only content is never silent (UX-01).
- **Pinned row replaces One-Tap Switcher + Quick Moods.** Content is pinned from the Library, so users choose what's on Home.
- Drink Water, Auto-Cycle, Sync RTC and Exit Clock/Game leave Home (migration matrix F07).

**Verify:** comprehension test. Show Home for 5 seconds and ask "What is the desk doing, and why?" Target ≥80% correct, vs current (expected low, because Home shows no scene).

---

## 3. Screens (was Displays + Device)

**Before:** `d1440_wsDesk.png`, `d1440_wsDevice.png`. One card per display with 10–13 chips. LED card duplicates Home. Device settings in a separate workspace. Remote, Alerts and Remove all inline on the card (UX-10, UX-16, UX-17, UX-24).

**Low-fi**
```
┌ Screens ─────────────┬ Desk Panel ───────────────────────────────────────┐
│ ▦ Desk Panel     ●   │ [LED preview]  Desk Panel                          │
│ ▯ Pixel 4a       ●   │                64×64 LED · EXYC-A   ● Online  BT    │
│ ◍ Kitchen iPad   ○   │ Display    Power ⏻  Brightness ───●── 12/15         │
│ ▭ Menu bar       ●   │            Showing: Coding · from scene [Show else…]│
│                      │ Content per scene  Coding ▸ </CODE>  [Change] …     │
│ [+ Add screen]       │ Troubleshoot  Reconnect · Sync clock · Repair…      │
│                      │ ▸ Advanced (rotation, mirror, panel schedule…)      │
└──────────────────────┴─────────────────────────────────────────────────────┘
```

**High-fi:** `d1440_screen_led.png`, `d1440_screen_led_advanced.png`, `d1440_screen_phone.png`, `d1440_screen_offline.png`, `d1440_remote_dialog.png`, mobile `m_portrait_screens.png` / `m_portrait_screen_phone.png`.

**Capability matrix (what each kind shows):**
| Control | LED panel | Phone (LOY Desk) | Browser `/display` | Menu bar | Host phone |
|---|---|---|---|---|---|
| Live preview | Pixel image | Mini layout | Mini layout (landscape) | Menu mock | Mini layout |
| Power / brightness | ✓ | — (phone handles dimming: burn-in care) | — | — | — |
| Content per scene | ✓ | — | — | — | — |
| Layout per scene | — | ✓ | ✓ | — | ✓ |
| Alerts | Flash | Show + vibrate | Show | Notification | Show |
| Role (Display / Remote) | — | ✓ | ✓ | — | Host-only |
| Troubleshoot | Reconnect, Repair | Offline help, re-pair | Offline help | — | — |
| Advanced | Rotation, mirror, panel schedule, experimental offline schedule | — | — | — | — |

Driven by a `caps` array per screen. Desk OS already has `caps` (`pixels64`, `cards`, `menubar`) in `docs/desk-os.md` › Concepts, so this needs no new concept.

**Scaling to 1, 2, 5+ screens:** the master list scales linearly. Home tiles wrap (`auto-fill, minmax(200px)`). Above 6 screens, Home groups tiles by kind and collapses offline ones into "2 offline". Multi-select in the list (⌘-click) enables bulk actions: power, alerts on/off, remove.

**Verify:** tasks #5, #11, #15, #16 in [10](10-workflow-validation.md). Target: no navigation outside Screens for any of them.

---

## 4. Desk scenes

**Before:** scenes exist only as 6 buttons on Displays. What a scene does to each screen is implicit: LED GIF hard-coded in `desk_os.py` (`mode`), layouts in another tab, Mac actions planned but not built.

**High-fi:** `d1440_scenes_edit.png` (Automations › Scenes + inspector).

**Experience**
| Step | Design |
|---|---|
| Activate | Home strip, menu bar, palette, phone "Scene buttons" card, Google Home |
| Understand what will happen | Scene card shows LED content + each screen's layout thumbnail + "Switched on by: …" (which rules) |
| Create | "New scene" (phase 4): name, color, LED content, start from an existing scene's layouts |
| Edit | Inspector: LED content (from Library), brightness, per-screen layout → Layout Builder, Mac action |
| Preview | "Preview now" applies it with "until next change", so it reverts on its own |
| Temporary override → return | "until" options. Activity records the return ("Meeting ended, back to Coding"). |
| Manual vs automatic | Badge on Home: Automatic (with rule) / Manual (with until + Resume) / Focus timer |

Requires SM-2 (custom scenes need `scenes[]` writable; today built-ins only).

---

## 5. Layout Builder

**Before:** `d1440_wsDesk_layouts.png`. ◀ ▶ ↔− ↔+ ↕− ↕+ ✕ glyph buttons. Every click saves live. No undo or cancel. A separate chip editor on the display card (UX-10, UX-11).

**Low-fi**
```
┌ Cards (filtered by device) ┬ [Coding|Meeting|Focus|Break|Away|Night]  ↶ ↷ More▾ ┬ Selected card ┐
│ ✓ Clock          2×2       │          ┌───────────────┐                        │ Clock         │
│ + Meeting        2×1       │          │ Clock 4×2   ◢ │                        │ Width  − 4 +  │
│ + Today's meetings 2×2     │          ├────┬──────────┤                        │ Height − 2 +  │
│ ✓ LED mirror     1×1       │          │LED │ Coding   │   (device frame,       │ Order earlier │
│ …                          │          ├────┴──┬───────┤    drag to move,       │       later   │
│                            │          │Claude │ Music │    ◢ to resize)        │ Remove card   │
│                            │          └───────┴───────┘                        │               │
└────────────────────────────┴───────────────────────────────── ● Unsaved [Cancel] [Save] ────────┘
```

**High-fi:** `d1440_builder.png`, `d1440_builder_dirty.png` (after a resize drag and a reorder drag: "● Unsaved"), `d1440_builder_saved.png`, `d1280_builder.png`, `m_portrait_builder.png`.

**Verified in the prototype** (`tools/capture_prototype.py`): drag the resize handle (Clock 2×2 → 4×2), drag a card onto another to reorder, Undo restores order, Save persists and marks the layout "Custom".

**Decisions**
| Decision | Why |
|---|---|
| Lives **outside** the screen detail as its own full-width view, opened from Screen detail *or* Scene editor | Both entry points are natural. One editor avoids duplication. Full width is needed for a device frame + catalog + props. |
| Draft model: Save / Cancel, dirty dot, discard confirmation on leave or scene switch | UX-11, UX-23 |
| Device-shaped frame (portrait phone 4×6, landscape browser 4×3) with overflow warning ("24 of 24 cells") | Users see what fits. Today overflowing cards silently fall off. |
| Catalog filtered by `kinds` | Never offer a card the device can't show |
| Keyboard parity: arrows select, ⌥+arrows move, Delete removes. Steppers for size. | WCAG 2.1.1, no drag required |
| "More ▾": copy to scene / every scene / reset to default | Replaces the `confirm()`-guarded "Use in every scene" |
| Templates (phase 4): save a layout as a template for any device of the same kind | Reuse across phones |

**Backend:** none. Save = the existing `POST /api/desk/admin/displays/{id}/layout` with the full item list. Undo is client-side.

---

## 6. Library (was Gallery + Quick Moods + Tools)

**Before:** `d1440_wsExplore.png`. 15 Send buttons, a separate settings panel with "Sync RTC & Send Selected", protocol jargon (UX-19, UX-30).

**High-fi:** `d1440_library.png`, `d1440_library_clock.png`, `m_portrait_library.png`.

**Content types, clearly separated:**
| Tab | Contains | Primary action |
|---|---|---|
| Clocks | 15 hardware RTC clocks (+ "Built-in panel faces" collapsed) | Show on ▾ / Use in scene |
| Animations & modes | Work modes (Coding, ON AIR…) and pixel-art GIFs | Show on ▾ / Use in scene / Pin |
| My creations | Saved Studio art, imports, favorites | Same + Edit in Studio |
| Widgets | Status card, countdown, scoreboard, Mac stats, now playing, mic visualizer, weather, calendar day bar, transit | Show on Desk Panel |
| Games | Hardware arcade games | Open controller (scoped keys, UX-03) |

"Templates" (starter pixel art) live in Studio › Start from. "Work modes" are just animations. The *scene* is the thing named Coding.

**Decisions:** single selection → inspector (preview, options, Show on, Use in scene, Pin). Double-click = show now. "Show" is explicitly an override ("until the scene changes"), with "Use in scene" offered as the way to make it permanent. That's the mental model fix for UX-01 in one sentence of microcopy.

---

## 7. Studio (was Create Studio)

**Before:** `d1440_wsCreate.png`. Six pill tabs, text tool buttons, duplicated palettes, two send buttons (UX-31).

**High-fi:** `d1440_studio.png` (canvas is drawable in the prototype: pencil, eraser, fill, pick).

| Area | Always visible | Contextual |
|---|---|---|
| Left rail | Tools (pencil, eraser, line, rect, fill, pick) with shortcuts | Text/emoji stamp tool when in Draw |
| Top bar | Mode (Draw · Animate · Import · Text & QR · Generate), Undo/Redo | — |
| Canvas | 64×64, pixel grid toggle, Full Draw (F) | Onion skin in Animate |
| Right inspector | Color + recent colors, brush size, mirror | Layers (phase 4), Import settings, FX params |
| Bottom | — | Frame strip + fps only in Animate |
| Primary | **Show on Desk Panel** (one) | Save to Library |

"Hardware preview" = the canvas is true black with the LED pixel grid. An optional "LED glow" preview mode emulates the panel's bleed. Layers are a phase-4 candidate: the current editor has none, and adding them touches `app.js` canvas code substantially.

---

## 8. Automations (was 24h Schedule + Auto Routines + Displays › Rules)

**Before:** `d1440_wsSchedule.png` (2,800px of rule cards), `d1440_wsLive.png`, `d1440_wsDesk_rules.png` (UX-02, UX-04, UX-32).

**High-fi:** `d1440_automations.png`, `d1440_automations_edit.png`, `d1440_activity.png`, `m_portrait_automations.png`.

**Mental model shown in the UI:** *When* (trigger) → *Then* (scene / alert / content on a screen) → *On* (targets) → *Until* (ends / dismissed / time / I change it). Order = priority. One sentence explains overrides: "A scene you pick by hand wins until its 'until' runs out."

| Concept | Where it appears |
|---|---|
| Trigger, condition, action, target | Rule sentence + inspector fields |
| Priority & conflict resolution | Order number, drag/Move up/down. Inline conflict note on overlapping time rules ("Night wins"). |
| Schedule | "Today" timeline of time rules, with a now line |
| Temporary override / manual | Home badge + "Resume automatic" |
| Execution history | "Last ran …" per rule + Activity tab |
| Pause / resume | Toolbar: Pause ▾ (1 h / until tomorrow / until I resume), badge "Running/Paused until …" |
| Failed execution | Activity row with ⚠ and reason ("Desk Panel not connected; will retry") |

**Phasing (important):** the backend has two engines today: `work_schedule` (LED content by time, "top match wins") and `desk_rules` (scene by signal, priority list). **Phase 1** shows both in this one list: Time rules come from `/api/work_schedule`, the rest from `/api/desk/admin/rules`, with a fixed policy that desk rules outrank time rules (matching today's real effect, where a scene change overrides LED content). **Phase 4** (optional, BE-2) moves time rules into `desk_rules` so the order is fully user-controlled. Mac Context Auto-Mode toggles are mapped to the equivalent desk rules and their duplicate thresholds removed (one idle threshold).
