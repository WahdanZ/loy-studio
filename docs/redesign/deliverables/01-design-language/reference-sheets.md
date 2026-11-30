# Track 01 — Concrete Visual Comparisons & Reference Sheets

This document pairs **actual current repository output** (`feat/desk-pages` @ `a34679f503f16bde06c5974d36399cc15670d71c`) with the **Track 01 proposed shared language** and **baseline v2 prototypes** so every keep/refine/depart decision is grounded in visual evidence.

---

## 1. Current Repository 64×64 LED Output (Actual Renders)

Generated directly from `gifs/*.gif` and `app/smart_features.py` (nearest-neighbor 3× scale, zero edits to production code):

![Current repository 64x64 LED renders](evidence/current_repo_led_evidence.png)

### Key Visual Findings from Current Repo Output
1. **Cross-Surface Color Contradiction:** Current LED GIFs (`10_mode_coding.gif`, `47_coding_terminal.gif`) already render Coding in **green**, and `09_mode_deep_focus.gif` renders Focus in **cyan/blue** — contradicting `app/desk_os.py` and `app/static/tokens.css` (Coding = `#3B82F6` blue, Focus = `#A855F7` purple). Track 01 resolves this by making **Coding = Green (`#57D7A1`)** and **Focus = Blue (`#66B9F1`)** across both surfaces.
2. **Non-Black Backgrounds in Pack 1 Modes & Sleep:** `48_deep_focus_zen.gif`, `49_coffee_break_cozy.gif`, `50_build_successful.gif`, `51_on_air_neon.gif`, and `22_mode_sleep.gif` fill the background with dark tinted pixels (`#0B1218`, `#1A080A`, `#05081A`). On an emissive 64×64 LED matrix in a dark room, this dimly illuminates all 4,096 LEDs. Track 01 enforces `#000000` unlit negative space for all work modes, alerts, clocks, and Night.
3. **Perimeter Box & Tight Margins in `smart_features.py` Alerts:** The 2 px neon outer border (`Alert: Success`, `Alert: Error`, `Alert: Warning`) crowds 9-character 5×7 labels (`NEEDS YOU` leaves only 2 px inside the border). On `Weather BG`, `BERLIN` reaches `x = 62` (1 px from the right edge). Removing the heavy border and enforcing ≥ 2 px outer safe margins improves glanceability at 1–2 m.
4. **Strengths to Preserve:** `Calendar BG` (`render_calendar_clock_bg_gif`) cleanly separates the top RTC zone (`y = 4..28`) from the bottom 24h two-row bar (`y = 31..47`) and scrolling label (`y = 53`). Track 02 should preserve this full-day bar as an optional detailed view alongside a calmer "Next Meeting" glance view.

---

## 2. Track 01 Proposed 64×64 LED Reference Matrix (Dark / Day / Red Night)

All 10 canonical semantic states (**Coding, Meeting/On Air, Focus, Break, Away, Night, Success, Error, Attention, Offline**) rendered on true `#000000` negative space across **Dark**, **Day**, and **Red Night**:

![Track 01 proposed 64x64 LED reference matrix](evidence/track01_proposed_led_matrix.png)

### Validation Checks Demonstrated
- **Day Mode Never Turns LED White:** Row 2 (`DAY (#000 BG)`) warms primary foreground text to `#FFF4DC` and lifts muted elements to `#8D9AA1` while keeping all background pixels `#000000` (unlit).
- **Red Night Emits Zero Blue/White Light:** Row 3 (`RED NIGHT`) maps every foreground and accent token strictly into deep red (`#C7372C`, `#A52B20`, `#9E281F`, `#542018`, `#2E100D`) on `#000000`.
- **Non-Color Recognition:** In Row 3 (monochrome red), every state remains immediately distinguishable by icon silhouette + short uppercase label (`</>` Coding, dot+ring On Air, ring Focus, cup Break, door+arrow Away, crescent Night, check Passed, cross Failed, 8-ray spark Attention, slashed bars Offline).

---

## 3. Cross-Surface Palette & Contrast Reference Sheet

| Semantic Role | LED Dark (`#000`) | LED Day (`#000`) | LED Red Night (`#000`) | Phone Dark (`#1B1C21`) | Phone Light (`#FFFFFF`) | Phone Red Night (`#1B0504`) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Background / Canvas** | `#000000` | `#000000` | `#000000` | `#050507` | `#F0F0EC` | `#070000` |
| **Card / Tile Surface** | — (no boxes) | — (no boxes) | — (no boxes) | `#1B1C21` | `#FFFFFF` | `#1B0504` |
| **Primary Foreground** | `#E2E9ED` | `#FFF4DC` | `#A52B20` | `#F2F2F4` (15.1:1) | `#17191D` (17.6:1) | `#BD352E` |
| **Muted / Secondary** | `#60717E` | `#8D9AA1` | `#542018` | `#92939A` (5.6:1) | `#63656C` (5.9:1) | `#83251E` |
| **Track / Hairline** | `#202B31` | `#26333A` | `#2E100D` | `#31343A` | `#D1D2D5` | `#37100D` |
| **Coding (`green`)** | `#57D7A1` | `#57D7A1` | `#A92A1F` | `#57D7A1` | `#1E6F4B` (6.0:1) | `#A92A1F` |
| **Meeting (`red`)** | `#FA574F` | `#FA574F` | `#C7372C` | `#FA574F` | `#B42321` (6.1:1) | `#C7372C` |
| **Focus (`blue`)** | `#66B9F1` | `#66B9F1` | `#9E281F` | `#66B9F1` | `#235EA7` (6.6:1) | `#9E281F` |
| **Break (`amber`)** | `#EFB066` | `#EFB066` | `#9D291E` | `#EFB066` | `#995516` (5.7:1) | `#9D291E` |
| **Away (`slate`)** | `#60717E` | `#8D9AA1` | `#542018` | `#7A8A99` | `#52606D` (6.4:1) | `#73201A` |
| **Night (`red_night`)** | `#A52B20` (or Off) | `#A52B20` | `#A52B20` | `#A52B20` | `#7A231A` (9.3:1) | `#A52B20` |

---

## 4. Baseline v2 Prototype vs. Track 01 Refined Lab

Open [LOY_Design_Lab_v2_Refined.html](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/LOY_Design_Lab_v2_Refined.html) alongside the original [prototypes/LOY_Design_Lab.html](file:///Users/ahmedwahdan/loy-studio/docs/redesign/prototypes/LOY_Design_Lab.html) and [prototypes/LOY_Pixel_Clock_Prototype.html](file:///Users/ahmedwahdan/loy-studio/docs/redesign/prototypes/LOY_Pixel_Clock_Prototype.html) to verify:

| Comparison Area | Original `LOY_Design_Lab.html` | Track 01 `LOY_Design_Lab_v2_Refined.html` |
| :--- | :--- | :--- |
| **Control Deck Active Color** | Always blue (`var(--acc)`) even when Coding (green) is active. | Dynamically binds to each scene's canonical semantic color (`--c-coding`, `--c-meeting`, etc.) with high-contrast foreground. |
| **Control Deck Icons** | Raw emoji `☕` + mixed Unicode symbols (`‹/›`, `●`, `◎`, `↗`, `☾`) that break Red Night tinting. | Unified 24×24 monochrome SVG icon family (`stroke-width: 2`, `currentColor`) across Dark, Light, and Red Night. |
| **LED Reference Coverage** | 12 concepts (missing Away, Night, Error, Disconnected). | 16 concepts including Away, Night (Red Night), Build Failed (Error), and Disconnected / Stale. |
| **Capability Honesty** | Plain text footer note. | Explicit Rendering Strategy Badges (`RTC Candidate · Unverified Glyphs`, `RTC + Host Data BG`, `Host-Rendered Live`, `Host Asset Concept`, `Native GIF · Simulated`). |
| **Cross-Device Comparison** | One state at a time. | Live 10-state **Cross-Device Reference Matrix** showing LED 64×64 canvas + 24×24 SVG icon + active theme hex token simultaneously. |
| **Accessibility** | CSS media query only. | Interactive **Reduced Motion** toggle + Moment previews for Success, Error, and Attention. |
