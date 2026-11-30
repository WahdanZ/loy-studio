# 09 · Design System

[← Index](README.md) · Canonical tokens: [`prototype/tokens.css`](prototype/tokens.css) · Reference components: [`prototype/proto.css`](prototype/proto.css)

Constraints honoured: plain CSS custom properties, no build step, no framework. Works in pywebview (WebKit), mobile Safari/Chrome, Android WebView (Capacitor) and the Android Compose app (port the values to `Theme.kt`).

## 1. Tokens (summary; full file is canonical)

| Group | Tokens | Rules |
|---|---|---|
| **Neutrals** | `--n-0 … --n-9` | Never used directly by components. Map to semantic tokens. |
| **Surfaces** | `--bg-app`, `--bg-sidebar`, `--bg-surface`, `--bg-raised`, `--bg-hover`, `--bg-pressed`, `--bg-selected`, `--bg-overlay`, `--bg-led` | `--bg-led` is always `#000`: pixel previews must match the panel. |
| **Borders** | `--border-subtle` (6%), `--border-default` (10%), `--border-strong` (18%) | One border per container. No double borders from nesting. |
| **Text** | `--text-primary` 16.3:1, `--text-secondary` 9.5:1, `--text-tertiary` 6.0:1, `--text-disabled` (decorative only), `--text-on-accent` 5.2:1, `--text-link` | Ratios computed on `--bg-surface` at this commit; `--text-tertiary` is 5.7:1 on `--bg-raised` |
| **Accent** | `--accent-fill`, `--accent-fill-hover`, `--accent-text`, `--accent-ring` | One accent. Primary buttons, selection, focus. |
| **Status** | `--status-{online,warning,danger,offline}` + `-bg` | Status ≠ scene. Status always comes with a text label, never color alone. |
| **Scene hues** | `--scene-{coding,meeting,focus,break,away,night}` | Dots, stripes, phone banners. **Never as small text** (UX-05). Values match `desk_os.py` except Night: `#334155` → `#6366F1`, so Night is visible. |
| **Type** | `--text-xs 11` · `sm 12` · `md 13` (body) · `lg 15` · `xl 17` · `2xl 22` · `display 28`; weights 400/500/600/700 | Replaces 16 ad-hoc sizes (UX-40) |
| **Space** | `--space-1 … 10` = 2, 4, 8, 12, 16, 20, 24, 32, 40, 56 | 4px grid |
| **Radius** | `xs 4` · `sm 6` (controls) · `md 8` (cards, tiles) · `lg 12` (dialogs, device frames) · `full` (switches, dots) | Replaces 17 radii |
| **Size** | `--control-h-{sm 24, md 28, lg 36}`, `--touch-target 44`, `--sidebar-w 220`, `--sidebar-w-compact 64`, `--inspector-w 320`, `--toolbar-h 52` | Coarse pointers lift controls to ≥36px |
| **Elevation** | `--shadow-popover`, `--shadow-dialog` | Only floating layers get shadows. Cards are flat. |
| **Motion** | `--dur-fast 120`, `--dur-base 180`, `--dur-slow 260`, `--ease-standard`, `--ease-exit` | Motion only for state change (switch, toast in, menu). `prefers-reduced-motion` zeroes durations. |
| **Focus** | `--focus-ring` (2px gap + 2px accent ring) | Applied via `:focus-visible` on every interactive element (UX-33) |

**Light/dark:** `[data-theme]` on `<body>`; default follows `prefers-color-scheme`, user override in Settings › General.

## 2. Components

Each entry lists its responsibility, interaction states, and which existing classes in `app/static/style.css` it replaces.

| Component | Responsibility | States | Replaces (current classes) |
|---|---|---|---|
| **Button** `.btn` + `.primary` `.danger` `.danger-fill` `.ghost` `.sm` `.lg` `.icon` | Actions. Max one `.primary` per view. | default, hover, active, focus-visible, disabled, loading (spinner + `aria-busy`) | `.btn`, `.quick-mode-btn`, `.emoji-btn`, `.anim-emoji-btn`, `.sched-day-btn`, inline-styled buttons |
| **Switch** `.switch[role=switch]` | Binary settings that apply immediately | off, on, focus, disabled | checkbox toggles in `desk.js` rules/alerts/remote; `.toggle` patterns in index.html |
| **Segmented control** `.seg` + `role=tablist` | 2–6 peer views or modes | selected, hover, focus | `.seg-bar/.seg-btn`, `.pill-bar/.pill`, `.desk-tabs/.desk-tab` (3 tab styles today → 1) |
| **Input / Select** | Text, number, time, select | default, focus, invalid (`aria-invalid` + message), disabled | global `input`/`select` rules |
| **Badge** `.badge` + status variants | Short status, never decorative | — | `.badge`, `.desk-badge`, decorative header badges (removed) |
| **Status dot** `.dot` | Online/offline at a glance, always paired with text | online, warning, danger, offline | `.conn-dot`, `.desk-dot` |
| **Nav item** `.nav-item` | Sidebar navigation; `aria-current="page"` | default, hover, current, with count | `.nav-item`, `.dock-item`, `.dock-fab` |
| **Tab bar** `.tabbar` | Phone navigation, 5 items, no FAB | current, count | `.mobile-dock` (+ JS clone in `desk.js:93`) |
| **List / row** `.list` `.list-row` | Default container for collections (rules, screens, settings) | hover, selected, focus | `.sched-card` stacks, `.pkt-row`, many `.card` uses |
| **Panel** `.panel` | One flat container per group. **Never nested.** | — | `.card` (and card-in-card) |
| **Tile** `.screen-tile`, `.lib-item`, `.pin` | Repeated visual objects with preview | hover, selected, focus | `.clock-card`, `.art-tile`, `.pin-tile`, `.desk-display-card` |
| **Screen preview** `.led`, `.phone-frame`, `.mini-grid` | Pixel-exact LED or layout thumbnail, with states `off`, `dim`, `disconnected`, `screen-off` | 4 states | `.led-bezel`, `.desk-bezel`, `.desk-mini-grid/tile`, `.led-clock-overlay` |
| **Callout** `.callout` + `attention` `warning` `danger` | Inline banners that need action (join, disconnected, conflict) | — | `.desk-join-banner`, `.desk-alert-banner`, `.transfer-bar` banners |
| **Menu** `.menu` | Action lists, "until" choices, overflow | item hover/focus, checked | none (new) |
| **Dialog** `.dialog` `role=alertdialog` | Confirm destructive or permission changes, with a specific verb button and consequence text | — | `confirm()` ×5 (UX-22) |
| **Sheet** `.dialog.sheet` | Multi-step flows (Add screen) | — | — |
| **Inspector** `.inspector` | Properties of the selected item. Right column ≥1100px, overlay below. | open/closed | Gallery settings panel, schedule rule cards |
| **Toast** `.toast` | Success confirmation, optional Undo. Max 2 visible, 4.5 s. Errors are **not** toast-only (UX-27). | — | `#toast` |
| **Empty state** `.empty` | Title + one sentence + one action | — | ad-hoc muted text |
| **Tooltip** | Native `title` for icon buttons + `aria-label`. A custom tooltip only where keyboard users need it (Layout Builder handles). | — | — |
| **Loading** | Inline spinner in buttons; skeleton tiles for Library; per-screen "Sending…" overlay on previews during BLE upload (reuses `/api/transfer` progress) | — | `.tile-progress`, `.sending`, `.transfer-bar` |
| **Device frame** `.device-frame` | Layout Builder stage | portrait/landscape | — |
| **Command palette** `.palette` | ⌘K search and commands | — | — |

**Focus and selected states:** focus = `--focus-ring` (keyboard only). Selected = `--bg-selected` fill + `aria-selected`/`aria-current`/`aria-pressed`. Selected tiles in a grid add a 1px accent border. Focus and selected must look different.

## 3. Existing components: consolidate vs keep

| Keep and restyle | Consolidate | Remove |
|---|---|---|
| Pixel canvas + touch gestures (`.canvas-viewport`), LED clock overlay logic, storyboard grid, `transfer-bar` progress (restyle as callout + preview overlay), auth modal (restyle as dialog) | 3 tab styles → `.seg`. 4 tile styles → `.tile` family. 2 dot styles → `.dot`. `.card`/`.card-header` → `.panel` + `.section-head`. `desk.js` `h()` helper and `app.js` `$()` helpers → one `ui.js` with `h`, `icon`, `toast`, `dialog`, `menu`. | Radial body glow, glass `backdrop-filter` on cards, decorative badges, emoji icons in chrome, 186 inline `style=` in `index.html` and 73 `style:` in `desk.js` (migrate to classes; add a lint check: `grep -c 'style="' app/static/index.html` must not grow) |

## 4. Product vocabulary

| Use | Don't use (today's variants) | Meaning |
|---|---|---|
| **Desk** | — | Everything LOY Studio controls |
| **Scene** | mode, work mode, quick mood, one-tap | Named desk state: Coding, Meeting, Focus, Break, Away, Night |
| **Screen** | display (in UI), device (ambiguous) | Anything that shows the desk: LED panel, phone, browser, menu bar |
| **Desk Panel** / **LED panel** | Mock Display, YS-64x64, device | The 64×64 Bluetooth panel (user-renamable) |
| **Override** | independent, linked | Content on one screen that differs from the scene, with an "until" |
| **Rule** | routine, auto-mode, schedule rule, zero-touch | When → Then → Until |
| **Automatic / Manual** | via Mac, Auto | Who set the current scene |
| **Library** | gallery, explore, my library | All content |
| **Studio** | create studio | Making content |
| **Show on …** | send, flash, apply, sync & send | Put content on a screen now |
| **Use in scene** | pin to switcher | Make content a scene's default |
| **Host** | Mac gateway, server | The device running the hub (Mac or Host phone) |
| **Panel clock** | RTC, hardware RTC | The panel's own clock |
| **Repair panel** | Format Flash | Destructive recovery |
| Advanced only: BLE profile, slots, TLV, MCU, firmware face | — | Protocol terms never appear outside Settings › Advanced |

## 5. State-model changes required

Separate from UI work, these are needed for the redesign to be truthful. Each is small and additive; none changes BLE behaviour or existing API contracts (new fields only).

| ID | Change | Why | Backend touchpoints | Compatibility |
|---|---|---|---|---|
| **SM-1** | `led.override = {content, label, until, by}` in desk state. LED-only sends (`/api/gif_pack/send`, clocks, canvas, menu bar, Matter) set it; a scene change clears it. | UX-01: one truth, explicit override | `app/server.py` `present_program()` call sites + `desk_os.py` state | Additive field. Old clients ignore it. |
| **SM-2** | Manual scene gets `until: next | ts | keep`. Hub reverts at `ts`; `next` means the next rule transition wins. | UX-08 | `desk_os.py` scene setter + rule evaluation | Default `keep` = today's behaviour |
| **SM-3** | Activity log: ring buffer (last 200) of `{t, what, why, by, scene}` exposed in admin state; written by rules, manual changes, timer, LED overrides, failures | Scenario #8, UX-27 | `desk_os.py`, `server.py` scheduler | New endpoint field |
| **SM-4** | `lastSeen` per display | UX-24 | `desk_os.py` connect/disconnect | Additive |
| **SM-5** | `capabilities` in `/api/status` (server: `mac_context`, `calendar`, `device_schedule_enabled`, `pillow`, `ffmpeg`, `lan`, `updater`; phone localapi: the ported subset) | UX-04, UX-13, Windows | `server.py`, `mobile/localapi/server.js` | Additive |

## 6. Backend items (optional, documented consequences)

| ID | Change | Consequence if done | If not done |
|---|---|---|---|
| BE-1 | Expose capability flags (= SM-5) | — | UI can't hide unsupported features |
| BE-2 | Merge `work_schedule` time rules into `desk_rules` with user-ordered priority | Changes semantics of "top match wins" vs desk priority. Needs a migration of `work_schedule.json` → rules, and keeping `/api/work_schedule*` as a compatibility shim. | Phase-1 UI shows both in one list with a fixed policy (desk rules outrank time rules) |
| BE-3 | Remove Mac Context Auto-Mode duplicates (map to desk rules, single idle threshold) | Users with different BRB/Away thresholds get the desk rule value. Show a one-time notice. | Two engines keep racing (UX-02) |
| BE-4 | Matter switches → desk scenes | Google Home routines change all screens, not just the LED | Voice changes desync phones |
