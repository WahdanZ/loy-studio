# 12 · Accessibility & Regression Checklist

[← Index](README.md)

## A. Accessibility (WCAG 2.2 AA)

| ✓ | Check | How |
|---|---|---|
| ☐ | Text contrast ≥4.5:1 (≥3:1 for ≥18.66px bold) in dark **and** light | Token ratios in [09](09-design-system.md). Spot-check with a contrast tool on every screen. |
| ☐ | Non-text contrast ≥3:1 for switches, focus ring, selected borders, status dots | Same |
| ☐ | Status never communicated by color alone (dot + text; scene dot + name) | Visual review |
| ☐ | Every interactive element reachable and operable by keyboard; no keyboard trap except modal dialogs (Esc closes) | Tab through each route |
| ☐ | Visible `:focus-visible` ring on all controls; focus returns to the trigger after dialogs and menus | |
| ☐ | Layout Builder fully usable without drag (select, ⌥+arrows, steppers, Delete) | |
| ☐ | Studio tools have names (`aria-label`) and shortcuts listed in tooltips | |
| ☐ | Icon-only buttons have `aria-label`; decorative SVGs `aria-hidden` | `grep -n 'class="btn[^"]*icon' ` review |
| ☐ | Switches use `role="switch"` + `aria-checked`; tabs use `role="tablist"/"tab"` + `aria-selected`; current nav uses `aria-current="page"` | |
| ☐ | Live regions: toasts `aria-live="polite"`; errors also inline on the control | |
| ☐ | LED/phone previews have text alternatives ("Desk Panel: Coding") | |
| ☐ | Touch targets ≥44×44 on coarse pointers (tab bar, scene strip, switches) | Mobile emulation |
| ☐ | Respects `prefers-reduced-motion` (durations → 0) and `prefers-color-scheme` | |
| ☐ | Zoom 200%: no loss of content at 1280×800 (sidebar collapses, inspector overlays) | |
| ☐ | VoiceOver (macOS pywebview/WebKit) reads the Home now-block as "Your desk is in Coding, Automatic, A coding app is in front" | Manual |
| ☐ | Language attribute set; no emoji in control labels (screen readers announce emoji names) | |

## B. Regression: functionality that must survive (from the migration matrix)

Run each item on the redesigned build with MockTransport, plus the marked ones (🔌) on a real panel.

**Connection & panel**
- ☐ Scan, connect, disconnect, simulator 🔌
- ☐ Power on/off, brightness 1–15, rotation, mirror 🔌
- ☐ BLE profile switch (only verified profiles selectable), benchmark, packet diagnostics
- ☐ Repair Display runs Format Flash only after the dialog confirms 🔌
- ☐ Panel-side day/night brightness and power window save
- ☐ Offline schedule hidden unless `LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1`
- ☐ No flicker on content switch (Slot 1↔2 double-buffer unchanged) 🔌
- ☐ Alerts on Slot 3 restore the previous content **and the override** if one was active 🔌

**Desk**
- ☐ Six scenes switch LED + all screens; Night turns the panel off; leaving Night turns it on 🔌
- ☐ Focus timer: focus → break → end on every screen
- ☐ Join request → Allow/Deny; code shown; remote role grant/revoke; remove display
- ☐ Layout per display per scene: add, remove, resize, reorder, reset, copy to scenes; saved via the existing endpoint
- ☐ Alerts on/off per display; phone buzz
- ☐ Control deck: add, edit, remove buttons; actions run on the Mac; last action shown
- ☐ Rules: each of the 7 desk rules toggles; night hours and away minutes save; LED flash and phone buzz toggles
- ☐ Claude Code sessions, Mac stats and Mac music cards still populate on phones

**Content**
- ☐ All 15 hardware clocks with colors and GIF layer (behind/mask) 🔌
- ☐ Built-in panel faces by number
- ☐ GIF pack (all 40), hardware games with the controller, online GIF search (opt-in)
- ☐ Library save, delete, favorites; flash slot show/delete/loop
- ☐ Pixel editor tools, palettes, recent colors, undo/redo, Full Draw, multi-touch, 2-finger undo
- ☐ Emoji/text stamps with motion, templates, storyboard, onion skin, animated scenes, neon sign
- ☐ Image Studio, Video (FFmpeg), Text, QR, image sequence, procedural FX, avatar
- ☐ Export GIF

**Automation & integrations**
- ☐ 24h schedule rules: days, windows, content, brightness, test on panel, reorder, duplicate, delete, presets, apply now, auto on/off
- ☐ Mac context: call → Meeting, IDE → Coding, idle → Away (single threshold after BE-3), calendar 5-min alert, workday clock, calendar picker, ICS URL
- ☐ Weather clock (city, refresh), Transit clock (search, nearby, direction, refresh), Webhook `POST /api/notify`, Hydration reminder
- ☐ Status card, countdown, scoreboard, Mac stats/now-playing widgets, room mic visualizer, auto-cycle

**Platform**
- ☐ LAN: password set/clear, rate limit, sessions list and sign-out, QR; phones locked until a password exists
- ☐ Updates: check, token, apply with SHA256 (and signature if configured)
- ☐ Menu bar: all actions work with the window closed; app quit disconnects BLE gracefully 🔌
- ☐ Capacitor app: no visible control returns 501
- ☐ Android LOY Desk Display/Remote/Host roles unchanged; `/display` joins the Android host
- ☐ Matter bridge power/brightness/scenes

**Data**
- ☐ Existing `desk_os.json`, `work_schedule.json`, `smart_config`, library and auth files load without migration loss (test with copies of v4.4.11 files)
- ☐ Frozen macOS build keeps data in `~/Library/Application Support/LOY Studio`

## C. Automated checks to add

- `node --check app/static/*.js` (exists in CI) + Playwright route smoke (P6-02)
- Inline-style budget: `grep -c 'style="' app/static/index.html` ≤ previous value
- `grep -n 'confirm(' app/static/*.js` → empty
- Unit tests for SM-1…SM-4 in `tests/test_desk_os.py`
