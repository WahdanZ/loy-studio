# Track 01 — G1 Design Approval Checklist

**Gate:** G1 — Shared LOY Design Language Approval  
**Scope:** Track 01 only (no production code modified, no production assets committed, Tracks 02–06 not started)  
**Audited Baseline:** `feat/desk-pages` @ `a34679f503f16bde06c5974d36399cc15670d71c`

---

## 1. Deliverable Completeness

- [x] **Design Language Contract:** [design-language.md](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/design-language.md)
- [x] **Machine-Readable Semantic Registry:** [tokens.json](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/tokens.json)
- [x] **Concrete Visual Comparisons & Reference Sheets:** [reference-sheets.md](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/reference-sheets.md)
- [x] **Real Repo Evidence (Actual Renders):** [current_repo_led_evidence.png](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/evidence/current_repo_led_evidence.png)
- [x] **Proposed LED 10-State Reference Matrix:** [track01_proposed_led_matrix.png](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/evidence/track01_proposed_led_matrix.png)
- [x] **Refined Interactive Design Lab:** [LOY_Design_Lab_v2_Refined.html](file:///Users/ahmedwahdan/loy-studio/docs/redesign/deliverables/01-design-language/LOY_Design_Lab_v2_Refined.html)
- [x] **Production Code Untouched:** Verified via `git status` (zero tracked files modified).

---

## 2. Semantic & Visual Sign-Off Criteria

| # | Check | Status | Reviewer Sign-Off |
| :-: | :--- | :--- | :---: |
| 1 | **Semantic Scene Hues:** Approve adopting `Coding = #57D7A1` (green), `Focus = #66B9F1` (blue), `Meeting = #FA574F` (red), `Break = #EFB066` (amber), `Away = #60717E` (slate), `Night = #A52B20` (deep red), resolving the current repo's LED-vs-Desk hue contradiction. | Proposed in `tokens.json` & `design-language.md` | [ ] |
| 2 | **True-Black LED Rule:** Approve `#000000` unlit negative space on the physical 64×64 LED across Dark, Day, and Red Night (white phone Light mode never illuminates LED background). | Verified in `track01_proposed_led_matrix.png` | [ ] |
| 3 | **Unified Icon Family (No Raw Emoji):** Approve dual-representation icon family (24×24 monochrome SVG for phone/desktop + integer-grid pixel sprites for LED) and removal of raw emoji (`☕`) from Control Deck/UI chrome. | Verified in `LOY_Design_Lab_v2_Refined.html` | [ ] |
| 4 | **Typography Unification:** Approve unifying the 4 divergent bitmap font tables (`FONT_3X5` + `FONT_5X7` with hollow `0` for clocks) in Tracks 02–03 while keeping platform sans + `tnum` on the phone. | Specified in `design-language.md` §5 | [ ] |
| 5 | **Red Night & Non-Color Cues:** Approve zero-blue/zero-white Red Night palettes across LED and phone (including media tinting/suppression) and distinct non-color silhouettes for all 10 states. | Verified in `track01_proposed_led_matrix.png` & Lab | [ ] |
| 6 | **Honest Capability Boundaries:** Approve explicit Rendering Strategy Badges distinguishing autonomous RTC (unverified ROM glyphs) from RTC+Host BG, Host-Rendered Live, and Native GIF. | Verified in `LOY_Design_Lab_v2_Refined.html` | [ ] |

---

## 3. Compatibility Constraints Verified

- [x] All 52 existing GIF filenames in `gifs/` (`01`..`52`) and `GIF_CATALOG` IDs remain preserved (aliases/refinements only in Track 02).
- [x] All 6 built-in scene IDs (`coding`, `meeting`, `focus`, `break`, `away`, `night`) and `DESK_MODE_GIFS` keys remain backward compatible.
- [x] Program slot map (`LIVE_SLOTS = (1, 2)` Flash double-buffer, `ALERT_SLOT = 3` RAM-only, `SCHEDULE_SLOTS = (4..8)` off by default) preserved untouched.
- [x] Additive-only WebSocket/config extensions; older Android/browser clients ignore unknown fields.
- [x] Local-first architecture, existing permissions, and zero new frontend build frameworks preserved.

---

## 4. Unverified Hardware & Device Assumptions (Deferred to Tracks 02, 03, 06)

1. **EXYC-A V2.8.7 Firmware RTC Glyphs (`font_size` 12/16/20/24):** Exact pixel dimensions, kerning, and baseline of firmware ROM glyphs are unmeasured. Software previews are approximations until photographed on physical hardware.
2. **Low-Brightness LED Gamma (Levels 1–3):** Muted tones (`#60717E`, `#202B31`, Red Night `#542018`) have not been verified on the physical LED panel at low brightness at 1–2 m distance.
3. **Samsung SM-A175F Ambient Light Sensor (`TYPE_LIGHT`):** The proposed `< 5 lux` / `> 15 lux` / `20 s` hysteresis thresholds for Adaptive Red Night have not been tested on the target phone.
4. **BLE Upload Timing & Flicker:** Refined 32-frame GIFs vs 10–16-frame GIFs upload latency and double-buffer swap behavior require physical BLE testing.

---

## 5. Open Decisions for User Before Authorizing Track 02 / Track 03

1. **Night Scene LED Default:** Confirm that the `Night` scene keeps the current default of **turning the physical LED panel off** (`desk_rules.py` L21), with **Red Night clock** (`#A52B20` on `#000000`) as an explicit user-selectable option rather than keeping the panel lit all night by default.
2. **Hollow `0` vs. Slashed `0` in `FONT_5X7`:** Confirm using **hollow `0`** (matching `LOY_Pixel_Clock_Prototype.html`) as the default for clocks and calm readouts across both LED host renders and Android `PixelText.kt`.
3. **Next Track Authorization:** Once this G1 checklist is approved, confirm whether to start **Track 02 (Physical LED Panel — priority track)** first, or launch **Track 02 + Track 03 (Phone StandBy)** in parallel on separate branches/worktrees.
