# Track 01 — Shared LOY Design Language Contract

- **Status:** Draft for G1 Design Approval (no production files modified)
- **Repository:** `https://github.com/WahdanZ/loy-studio`
- **Audited Branch & Commit:** `feat/desk-pages` @ `a34679f503f16bde06c5974d36399cc15670d71c`
- **Master Plan Baseline Commit:** `35748508b8de0f7246ed5b553524309e60ad5723`
- **Machine-Readable Registry:** [tokens.json](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/tokens.json)
- **Visual Comparisons & Reference Sheets:** [reference-sheets.md](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/reference-sheets.md)
- **Refined Interactive Prototype:** [LOY_Design_Lab_v2_Refined.html](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/LOY_Design_Lab_v2_Refined.html)
- **Approval Gate Checklist:** [approval-checklist.md](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/approval-checklist.md)

---

## 1. Executive Summary & Architectural Principle

**One visual identity, two rendering systems, shared scene semantics.**

The **physical 64×64 RGB LED matrix** is the primary design surface. The **LOY Desk Android phone** (landscape StandBy + portrait/landscape Control Deck) is a separate surface that shares the same semantic registry (scene names, meanings, icon metaphors, priority/severity) without forcing identical RGB values, pixel geometry, or typography.

### Core Rendering Boundary Rules
1. **Shared meaning, distinct rendering:** A semantic token (e.g., `scene.coding`) resolves to an integer-grid emissive palette on `#000000` for the LED, and to scalable platform typography + surface-adapted contrast tokens on the phone.
2. **True-black LED negative space:** On the physical 64×64 matrix, negative space is **always `#000000` (unlit LEDs)** across Dark, Day, and Red Night appearances. Switching the phone to Light mode must **never** illuminate all 4,096 LEDs white or tinted.
3. **Honest hardware capability boundaries:** Software canvas/Pillow previews cannot reproduce the panel's internal firmware RTC ROM glyphs (`text_clock`, `font_size` 12/16/20/24). Every preview and lab asset must explicitly distinguish **Autonomous RTC (Unverified Glyphs)**, **RTC + Host BG**, **Host-Rendered Live**, and **Native GIF**.
4. **Never rely on color alone:** Especially because **Red Night** collapses all hues into monochrome red, every scene, status, and alert severity MUST carry a distinct silhouette/icon + short text label.

---

## 2. Repository Audit vs. Design Baseline v2

### 2.1 Current Repository Inventory (`feat/desk-pages` @ `a34679f5`)

| Area | Current Production Source | Verified Facts |
| :--- | :--- | :--- |
| **Catalog GIFs** | `app/catalog.py`, `gifs/` | 52 built-in 64×64 GIFs (`01_cyber_eyes.gif` .. `52_alien_wave.gif`). Includes Pixel Pack Vol. 1 as `41`..`52` (32 frames, 120 ms, 2.8–34.7 KB). |
| **Scene Registry** | `app/desk_os.py` (L48–55), `app/static/tokens.css` (L54–59) | 6 built-in scenes: `coding` (`#3B82F6`), `meeting` (`#EF4444`), `focus` (`#A855F7`), `break` (`#F59E0B`), `away` (`#64748B`/`#94A3B8`), `night` (`#6366F1`). |
| **Desk → LED Mode Map** | `app/server.py` (L4413–4419) | `away → 17_mode_away_brb.gif`, `coding → 10_mode_coding.gif`, `on_air → 11_mode_on_air_meeting.gif`, `focus → 09_mode_deep_focus.gif`, `break → 13_mode_coffee_break.gif`. Night rule powers LED off (`app/desk_rules.py` L21). |
| **Alert Styles** | `app/smart_features.py` (L526–597), `app/desk_rules.py` (L122–150) | 6 styles (`success`, `error`, `warning`, `meeting`, `water`, `info`) rendered as 10-frame 64×64 GIFs with a 2 px pulsing neon outer border; `desk_rules.py` emits `meeting_soon` (`level: info`, `style: meeting`) and `claude` (`level: attention`, `style: warning`). |
| **LED Program Slots** | `app/server.py` (L185–210) | Slots `1↔2` Flash double-buffer (`data_save=0`), Slot `3` RAM-only temporary alerts (`ALERT_SLOT`), Slots `4..8` experimental Flash schedules (OFF by default due to EXYC-A V2.8.7 firmware bug), Slot `9` benchmark scratch. |
| **RTC Clock Layouts** | `mobile/localapi/hwClocks.js`, `protocol/commands.py` (L686–937) | 15 named RTC layouts + custom `text_clock`. Supports multi-region `{YYYY}`, `{YY}`, `{MM}`, `{DD}`, `{hh}`, `{mm}`, `{ss}`, `{w}` + `bg_mode="behind"` (`type_bg=4`) or `"mask"` (`type_bg=1`). |
| **Bitmap Fonts (4 divergent tables)** | `app/server.py` (`_FONT_3X5`), `app/transit.py` (`FONT_3X5`), `app/smart_features.py` (`FONT_5X7`), `tools/generate_work_modes.py` (`FONT_5X7`), `PixelText.kt` (`PixelFont`) | `_FONT_3X5` in `server.py` is missing 8 letters (`J,K,L,Q,V,X,Y,Z`) and uses square `O`/`N`; `transit.py` has full A–Z with rounded `O`. `smart_features.py` and `PixelText.kt` diverge on `3`, `4`, `C`, `G`; both use slashed `0` whereas `LOY_Pixel_Clock_Prototype.html` uses hollow `0`. |
| **Android Themes** | `mobile/android/desk/.../ui/Theme.kt` | Only 2 palettes: `Palettes.Default` (OLED slate `#0F172A`, blue `#3B82F6`, pink `now` `#F472B6`) and `Palettes.Pixel` (retro amber `#FFB000` + neon green `#00FF66`). No Light, Red Night, or Adaptive theme. |
| **Browser Display** | `app/static/display.css`, `app/static/tokens.css` | Dark OLED default (`#000`, `#0F172A`), night mode is only `opacity: .35` (does NOT remove blue/white light!). |

### 2.2 Concrete Findings from Actual Repo Renders ([current_repo_led_evidence.png](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/evidence/current_repo_led_evidence.png))

1. **Existing Cross-Surface Color Contradiction Solved by v2:** Current LED GIFs (`10_mode_coding.gif`, `47_coding_terminal.gif`) already render Coding in **green**, and `09_mode_deep_focus.gif` renders Focus in **cyan/blue** — contradicting `desk_os.py` and `tokens.css` (which used Blue for Coding and Purple for Focus). Adopting `Coding = #57D7A1` (green) and `Focus = #66B9F1` (blue) aligns the entire ecosystem with the physical LED's natural semantics.
2. **Non-Black Backgrounds in Pixel Pack Vol. 1 Work Modes:** `48_deep_focus_zen.gif`, `49_coffee_break_cozy.gif`, `50_build_successful.gif`, and `51_on_air_neon.gif` (plus `22_mode_sleep.gif`) fill the 64×64 background with dark tinted pixels (`#0B1218`, `#1A080A`, `#05081A`). On a physical LED matrix in a dim room, this lights all 4,096 LEDs and causes gray/tinted haze. Track 01 mandates `#000000` for work modes, alerts, clocks, and Night.
3. **Cramped Margins on Current `smart_features.py` Alerts & Weather:** The 2 px neon border leaves only 2 px around 9-character 5×7 strings (`CLAUDE / NEEDS YOU`), and `BERLIN` on Weather BG reaches `x=62` (1 px from the right edge). Removing the heavy perimeter box on alerts and enforcing a strict ≥ 2 px outer safe margin (4 px preferred) restores calm legibility at 1–2 m.

### 2.3 Preserved Baseline Strengths & Documented Departures

| Item | Decision | Rationale |
| :--- | :--- | :--- |
| **v2 Semantic Hue Assignment** (`Coding #57D7A1`, `Focus #66B9F1`, `Meeting #FA574F`, `Break #EFB066`, `Away #60717E`, `Night #A52B20`) | **Preserve** | Resolves the current repo's LED-vs-Desk hue contradiction; calmer than raw `#00FF66`/`#FF0000` neon. |
| **True-Black LED Negative Space in Day/Light Mode** | **Preserve** | Prevents blinding 4,096-LED white glare and excessive power/heat. Day LED mode warms primary white to `#FFF4DC` and lifts muted text to `#8D9AA1` while keeping `#000000` background. |
| **Hollow `0` in `LOY_Pixel_Clock_Prototype.html`** | **Preserve (for Clocks & Calm Readouts)** | Cleaner, more architectural numeral rhythm than slashed `0`; keep slashed `0` optional only in dense terminal/code contexts if needed. |
| **Departure 1 — Control Deck Active Tile Color** | **Fix from Baseline** | `prototypes/LOY_Design_Lab.html` colored the active `Coding` tile blue (`var(--acc)`) while the LED showed green. Refined lab binds each active Control Deck tile to its own semantic scene color token (`--scene-coding`, `--scene-meeting`, etc.) with verified contrast. |
| **Departure 2 — Control Deck Icons (No Raw Emoji)** | **Fix from Baseline** | `prototypes/LOY_Design_Lab.html` used raw emoji `☕` for Break and inconsistent Unicode characters (`‹/›`, `●`, `◎`, `↗`, `☾`) for other scenes, breaking Red Night tinting. Replaced with a unified 24×24 monochrome SVG icon family (`stroke-width: 2`, rounded caps/joins). |
| **Departure 3 — Missing Reference States in Lab** | **Extend Baseline** | Baseline `LOY_Design_Lab.html` omitted LED concepts for **Away**, **Night**, **Build Failed (Error)**, and **Disconnected / Stale**. Added all four so the 8+ cross-device reference states can be inspected side-by-side in Dark, Day/Light, and Red Night. |
| **Departure 4 — Light Theme Green Contrast** | **Refine from Baseline** | Baseline Light green `#24734F` on `#FFFFFF` is ~5.6:1; darkened slightly to `#1E6F4B` (~6.0:1 on `#FFFFFF`, ~5.3:1 on `#F0F0EC`) so both text and white-on-green active buttons pass WCAG AA (≥ 4.5:1). |
| **Departure 5 — Explicit Rendering-Strategy Badges** | **Extend Baseline** | Upgraded plain text notes in the Lab into explicit badges (`RTC Candidate (Unverified)`, `RTC + Host BG`, `Host-Rendered Live`, `Host Asset Concept`, `Native GIF`) so no simulation is mistaken for verified firmware output. |

---

## 3. Canonical Semantic Registry

### 3.1 Scenes (`scenes[]` in `tokens.json`)

| Scene ID | Label (Phone / LED) | Icon Metaphor | LED Dark (`#000`) | Phone Dark (`#1B1C21`) | Phone Light (`#FFF`) | Red Night (`#000` / `#070000`) | Legacy Repo Color |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `coding` | Coding / `CODING` | Code brackets `</>` | `#57D7A1` | `#57D7A1` | `#1E6F4B` | `#A92A1F` | `#3B82F6` (blue) |
| `meeting` | Meeting / `ON AIR` | Live dot + broadcast ring | `#FA574F` | `#FA574F` | `#B42321` | `#C7372C` | `#EF4444` (red) |
| `focus` | Focus / `FOCUS` | Concentric target ring | `#66B9F1` | `#66B9F1` | `#235EA7` | `#9E281F` | `#A855F7` (purple) |
| `break` | Break / `BREAK` | Minimalist steaming cup | `#EFB066` | `#EFB066` | `#995516` | `#9D291E` | `#F59E0B` (amber) |
| `away` | Away / `AWAY` | Exit arrow / door | `#60717E` | `#7A8A99` | `#52606D` | `#542018` | `#64748B` (slate) |
| `night` | Night / `NIGHT` | Crescent moon | `#A52B20` (or LED Off) | `#A52B20` | `#7A231A` | `#A52B20` | `#6366F1` (indigo) |

### 3.2 Connection & Command Statuses

| Status ID | Label | Shape Cue (Non-Color) | Token |
| :--- | :--- | :--- | :--- |
| `online` | Connected | Filled dot | `green` |
| `reconnecting` | Reconnecting | Half-ring / spinner | `amber` |
| `offline` | Offline | Slashed signal / slashed circle | `slate` |
| `stale` | Stale data | Clock with alert dot | `amber` |
| `pending` | Sending | Dotted ring / subtle pulse | `blue` |
| `failed` | Failed | Cross in circle | `red` |
| `disabled` | Unavailable | Dimmed outline (≤ 45% opacity) | `slate` |

> **Truthful State Rule:** Both surfaces must show actual acknowledged state, never optimistic visual fiction. A disconnected LED or host must clearly display `offline` or `stale` rather than pretending live telemetry is current.

### 3.3 Alert Severities & Moments

| Severity | Priority | Non-Color Cue | Color Token | LED Behavior (Slot 3 RAM) | Phone Behavior (Moment) |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `urgent` | 5 | Live ring / bell | `red` | Breakthrough alert in Slot 3; restores prior live slot on expiry | Full-screen Moment, highest priority, explicit dismiss or expiry |
| `error` | 4 | Cross (`×`) in circle | `red` | High-contrast cross + 2-line 5×7/3×5 status | Full-screen Moment, persists until dismissed or expired |
| `attention` (`warning`) | 3 | 8-ray spark / `!` triangle | `amber` | High-visibility icon + calm pulse (e.g. `AGENT / NEEDS YOU`) | Full-screen Moment with quick acknowledge |
| `success` | 2 | Check (`✓`) in circle | `green` | Crisp check + `BUILD / PASSED` | Full-screen Moment, auto-dismisses cleanly |
| `info` | 1 | Info `i` in circle | `blue` | Concise status card | Subtle banner or brief Moment |

---

## 4. Surface-Specific Rendering & Contrast Rules

### 4.1 Physical 64×64 LED Matrix (Priority Surface)
- **Appearances:** `dark` (default), `day` (warmer primary white `#FFF4DC`, lifted muted `#8D9AA1`), `red_night` (strict red-only `#A52B20` / `#542018` / `#2E100D` — **zero blue, zero white**).
- **Negative space:** Always `#000000`. Tinted backgrounds are prohibited for clocks, work modes, live data, and alerts (ambient/creative art GIFs may use deep dark tones, but should still favor dark scenes for emissive clarity).
- **Hardware Brightness:** 1–15 integer steps (`cmd_set_brightness`). Low brightness (1–3) crushes very dark grays (`< #1C1C1C`) to black; structural tracks/dividers should stay at `#202B31` (Dark) or `#2E100D` (Red Night) minimum so they remain subtly visible without glowing.
- **No Anti-Aliasing:** Every host-rendered pixel asset and GIF uses hard integer edges (`Image.Dither.NONE`, nearest-neighbor scaling).
- **Linked Appearance Guard:** Switching the phone to Red Night must **not** silently alter the physical LED unless the user explicitly enables linked appearance or the Night scene/schedule activates.

### 4.2 LOY Desk Phone (Android StandBy & Control Deck)
- **Appearances:** `dark` (default OLED `#050507`), `light` (warm paper `#F0F0EC` with `#FFFFFF` tiles), `red_night` (`#070000` with `#BD352E` primary, `#83251E` muted, `#1B0504` tile), and `adaptive` (system Light/Dark, overridden by Red Night policy).
- **Contrast Minimums:**
  - Primary text on surface: ≥ 7:1 (Dark `#F2F2F4` on `#1B1C21` = 15.1:1; Light `#17191D` on `#FFFFFF` = 17.6:1).
  - Secondary/muted text on surface: ≥ 4.5:1 (Dark `#92939A` on `#1B1C21` = 5.6:1; Light `#63656C` on `#FFFFFF` = 5.9:1).
  - Active Control Deck tile text: Dark mode uses `#050507` on semantic fill (all ≥ 6.4:1); Light mode uses `#FFFFFF` on darkened semantic fill (all ≥ 5.2:1).
  - Red Night intentionally reduces luminance for dark-room preservation; contrast relies on bold primary values (≥ 28 sp in StandBy) and distinct icon silhouettes (`#BD352E` on `#070000` ≈ 3.8:1, acceptable for large StandBy display type; never use tiny muted text for critical controls in Red Night).
- **Red Night Media Policy:** Album artwork, Pixel Gallery GIFs, and Moments MUST be dimmed and monochrome-red tinted (or suppressed to silhouette/text) in Red Night so no white/blue pixels escape.
- **OLED Safety:** Combine 4 px / 60 s pixel drift with low brightness, dark surfaces, and optional screen-off periods; never rely on pixel shift alone.

---

## 5. Typography System

### 5.1 Host-Rendered 64×64 LED Bitmap Typography
1. **`FONT_3X5` (Micro / Dense Data):** 3×5 px cell, 4 px advance (1 px kerning). Fits 15 chars safely with 2 px outer margins. Used for transit rows, calendar labels, dates, and `scale=2` (6×10 px) mode titles (`CODING`, `DND`). Must unify `app/transit.py` (complete A–Z) with `app/server.py` (currently missing 8 letters).
2. **`FONT_5X7` (Primary Readout):** 5×7 px cell, 6 px advance (1 px kerning). Fits 10 chars safely across 64 px (`10 × 6 - 1 = 59 px`, leaving 2–3 px margin per side). Uses **hollow counter `0`** for clocks and calm readouts (matching `LOY_Pixel_Clock_Prototype.html`). Must unify discrepancies across `smart_features.py`, `generate_work_modes.py`, and `PixelText.kt` (`0, 3, 4, C, G`).
3. **Display Integer Multiples (`2×`, `3×`, `4×`):** Pure integer scaling of `FONT_5X7` or `FONT_3X5`. Example: `10:09` in `FONT_5X7` at `2×` = `50×14 px` (narrow 2 px colon); `10` / `09` stacked in `Monument` at `4×` = `44×28 px` each.
4. **Firmware RTC `text_clock` (UNVERIFIED):** Hardware RTC opcodes (`{hh}`, `{mm}`, `{ss}`, `{YYYY}`, `{MM}`, `{DD}`, `{w}`) render via the panel's internal ROM font at `font_size` 12, 16, 20, or 24. **Software previews are approximations only** until measured on physical EXYC-A hardware in Track 02/06.

### 5.2 Phone StandBy & Control Deck Typography
- **Primary UI & StandBy:** Android platform sans-serif (`Roboto`), tabular numerals (`fontFeatureSettings = "tnum"`) on all clocks, countdowns, and system metrics.
- **StandBy Primary Values:** Minimum `28 sp` for glanceability at 1.5–2 m; hero clock scales up to ~25% of landscape viewport width.
- **Pixel Clock Face:** Reuses `PixelText.kt` 5×7 dot-matrix (updated in Track 03 to support hollow `0` and Light/Red Night palettes).
- **Dynamic Font Scaling:** Must tolerate Android `fontScale` up to `1.5×` without overlap or clipping.

---

## 6. Shared Icon Family (Two Representations)

Every semantic icon exists in two native representations — **never raw OS emoji** on either surface:
1. **Phone / Desktop Vectors:** `24×24` SVG viewBox, `2 px` stroke, `stroke-linecap="round"`, `stroke-linejoin="round"`, `currentColor` inheritance so Dark, Light, and Red Night tint automatically.
2. **LED 64×64 Pixel Sprites:** Hand-tuned integer-pixel geometry (`16×16` for compact indicators, `24×24` to `36×36` for hero mode icons) drawn directly on `#000000` with zero anti-aliasing.

| Icon ID | Meaning | LED Pixel Motif (64×64) | Phone Vector Motif (24×24) |
| :--- | :--- | :--- | :--- |
| `scene.coding` | Active coding | `</>` bold 3 px diagonal strokes (`#57D7A1`) | `< / >` clean 2 px stroke |
| `scene.meeting` | On Air / busy | Solid 16 px dot (`#FA574F`) + optional subtle ring | Solid center dot + broadcast arcs |
| `scene.focus` | Quiet focus | 24 px progress/target ring (`#66B9F1`) | Concentric target circles |
| `scene.break` | Coffee / pause | Pixel mug + 2 steam wisps (`#EFB066`) | Rounded cup + handle + 2 steam curves |
| `scene.away` | Away / BRB | Door frame + exit arrow (`#60717E`) | Diagonal exit arrow (`↗`) or door-exit |
| `scene.night` | Night / dimmed | Crescent moon (`#A52B20`) | Crescent moon path |
| `alert.success` | Success / pass | Circle + bold checkmark (`#57D7A1`) | Circle + check |
| `alert.error` | Error / fail | Circle + bold `×` (`#FA574F`) | Circle + `×` |
| `alert.attention` | Warning / agent | 8-ray spark (`#EFB066`) | 8-ray spark / exclamation triangle |
| `status.offline` | Disconnected | Slashed signal bars (`#60717E`) | Slashed wifi / link-off |

---

## 7. Spacing, Safe Margins & Motion

### 7.1 Spacing & Safe Margins
- **LED 64×64:** Outer safe margin **≥ 2 px** (`x,y ∈ [2..61]`), **4 px preferred** (`[4..59]`). Minimum gap between icon and text label: **4 px**. Split RTC + host data layouts reserve `y = 2..28` for top RTC `{hh}:{mm}` and `y = 31..62` for host-rendered data (matching existing `smart_features.py` and `transit.py` contracts).
- **Phone:** `4 dp` spacing grid, `20 dp` outer StandBy padding, `48×48 dp` minimum touch targets (Control Deck tiles ≥ `72×64 dp`), `14–16 dp` corner radii.

### 7.2 Motion & Reduced Motion
- **LED 64×64:** Calm by default. Static clocks update only on the minute (no constant flashing colon). Animated loops target **100–120 ms/frame**, **≤ 32 frames**, and **< 16 KB** to keep BLE upload fast (~1–3 s) and flicker-free.
- **Phone:** `280 ms` horizontal/vertical paging, `240 ms` Moment fade, `600 ms` StandBy entry fade (`cubic-bezier(0.2, 0, 0, 1)`). Contextual controls fade out after `5 s` idle.
- **Reduced Motion:** Respect Android `ANIMATOR_DURATION_SCALE = 0` and CSS `prefers-reduced-motion: reduce` — replace slides with instant cuts or `120 ms` opacity fades, disable pulse effects, and pause ambient slideshows.

---

## 8. Compatibility, Migration & Candidate Files (For Future Tracks)

### 8.1 Non-Negotiable Compatibility Constraints
1. **Asset Identifiers Preserved:** All 52 filenames in `gifs/` (`01_cyber_eyes.gif` .. `52_alien_wave.gif`) and `GIF_CATALOG` keys remain valid so saved favorites, schedules, and `sceneLedMap` entries never break.
2. **Scene & Mode IDs Preserved:** `SCENES` IDs (`coding`, `meeting`, `focus`, `break`, `away`, `night`) and `MODE_TO_SCENE` / `DESK_MODE_GIFS` keys remain backward compatible.
3. **Wire & Layout Compatibility:** New appearance/token fields in `layout` or `state` WebSocket messages are strictly additive and optional; older Android/browser clients ignore unknown fields safely.
4. **LED Program Slot Semantics Preserved:** Live Slots `1↔2` stay Flash (`data_save=0`); Slot `3` stays RAM-only temporary alert (`ALERT_SLOT`); Slots `4..8` stay off by default unless experimental flag is set.
5. **Local-First & Permissions Preserved:** No new cloud services, no new Android permissions, no new frontend build framework.

### 8.2 Changed File Candidates (Do NOT Modify Until Track 01 Is Approved & Subsequent Tracks Authorized)

| Future Track | Candidate Files | Planned Alignment |
| :--- | :--- | :--- |
| **Track 02 (LED Overhaul)** | `app/smart_features.py`, `app/transit.py`, `app/server.py`, `tools/generate_work_modes.py`, `tools/generate_mode_pack_2.py`, `gifs/*` | Unify `FONT_3X5`/`FONT_5X7`, apply `#000000` + semantic palette to modes/alerts/weather/calendar, refine GIF pack while preserving all 52 IDs. |
| **Track 03 (Android Phone)** | `mobile/android/desk/.../ui/Theme.kt`, `PixelText.kt`, `DeskPanelApp.kt`, `DashboardScreen.kt`, `Cards.kt`, new `standby/` module | Add Light, Red Night, and Adaptive palettes; update `PixelFont` hollow `0`; implement 7-page StandBy & refined portrait/landscape Control Deck with SVG/ImageVector icons. |
| **Track 04 (Shared State)** | `app/desk_os.py`, `app/desk_rules.py`, `app/desk_layout.py` | Update `SCENES` default hex colors to v2 tokens, formalize Moment priority/dedup/restoration contract and explicit local-vs-managed appearance ownership. |
| **Track 05 (Desktop/Browser)** | `app/static/tokens.css`, `app/static/display.css`, `app/static/screens.js`, `app/static/builder.js` | Update `--scene-*` tokens in `tokens.css`, add true Red Night palette to `display.css` (replacing `opacity: .35`), expose strategy badges in previews. |

---

## 9. Risks & Unverified Hardware Assumptions

| # | Risk / Unverified Assumption | Impact | Verification Owner |
| :--- | :--- | :--- | :--- |
| **U1** | **Firmware RTC Glyph Metrics (`font_size` 12/16/20/24):** Exact pixel width, height, kerning, and vertical baseline of EXYC-A V2.8.7 internal ROM glyphs are unmeasured. | Software previews of RTC clocks (`Essential`, `Weather`, `Calendar`, `Transit`) may misalign with real hardware text. | Track 02 & Track 06 (physical panel photo capture) |
| **U2** | **Low-Brightness LED Gamma & Color Shift:** LED RGB color fidelity at brightness levels `1..3` (especially muted slate `#60717E` and Red Night `#A52B20`/`#542018`) is unverified on real LEDs. | Subtle tracks (`#202B31`) or Red Night secondary tones (`#542018`) may crush to off (`#000`) at brightness 1–2. | Track 02 & Track 06 (physical panel dark-room check at 1–2 m) |
| **U3** | **Samsung `TYPE_LIGHT` Sensor Hysteresis:** The 5 lux / 15 lux / 20 s thresholds for Adaptive Red Night are proposals only and unverified on the target Samsung SM-A175F. | False night switching or sluggish transitions under desk lamps. | Track 03 & Track 06 (real Samsung test) |
| **U4** | **Autonomous RTC Non-Text Features:** Analog hands (`Meridian`), minute rings (`Orbit`), day progress bars (`Dayline`), and dual timezones (`Dual`) cannot run autonomously on firmware RTC alone. | Must be explicitly labeled host-rendered or phone-only; never advertised as offline RTC. | Track 02 & Track 06 |
| **U5** | **BLE Upload Size & Flicker:** Refined 32-frame GIFs vs 10–16-frame GIFs transfer time and double-buffer smoothness on EXYC-A V2.8.7. | Oversized GIFs (> 20 KB) increase BLE switch latency. | Track 02 & Track 06 |
