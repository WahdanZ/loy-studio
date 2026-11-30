# 11 · Implementation Roadmap & Engineering Backlog

[← Index](README.md)

**Rules for every PR:** small and independently reviewable. No change to BLE, slot logic (`present_program()`, `LIVE_SLOTS`, `ALERT_SLOT`), pairing/auth, or existing API shapes, except the additive fields listed in [09 › State model](09-design-system.md#5-state-model-changes-required). Keep `node --check app/static/*.js`, `py_compile`, and `pytest -q tests/` green. Bump `?v=` cache-busters in `index.html` when JS/CSS changes. No new runtime dependencies.

Effort: S ≤ 1 day · M 2–4 days · L 1–2 weeks. Priority: P0 must-have for the redesign, P1 high, P2 nice-to-have.

## Overview

| Phase | Goal | Tasks | Rough size |
|---|---|---|---|
| 0 Foundations | Tokens, `ui.js`, capability flags, decisions locked | P0-01 … P0-04 | ~1.5 weeks |
| 1 Quick wins | Remove the Critical/High issues that need no IA change | P1-01 … P1-08 | ~1.5 weeks |
| 2 Core navigation | New shell + routes + redirects | P2-01 … P2-04 | ~2 weeks |
| 3 Desk & devices | Home, Screens, overrides, Layout Builder | P3-01 … P3-06 | ~3–4 weeks |
| 4 Creative & automation | Library, Studio, Automations, Activity, custom scenes | P4-01 … P4-06 | ~4 weeks |
| 5 Cross-platform | Menu bar, phone tab bar, Capacitor gating, Android/`display` alignment, Matter | P5-01 … P5-05 | ~2–3 weeks |
| 6 Validation & polish | A11y, regression, usability test, performance | P6-01 … P6-04 | ~1.5 weeks |

```mermaid
gantt
  dateFormat X
  axisFormat %s
  section Foundations
  P0 tokens/ui.js/capabilities :0, 7
  section Quick wins
  P1 critical fixes            :3, 10
  section Navigation
  P2 shell + routes            :10, 20
  section Desk
  P3 Home/Screens/Builder/SM-1,2 :18, 38
  section Creative + Auto
  P4 Library/Studio/Automations :34, 56
  section Platforms
  P5 menu bar/phone/Android    :44, 60
  section Polish
  P6 a11y/regression/test      :56, 64
```
(Working days, one engineer. Indicative only.)

---

## Phase 0 — Design foundations

**P0-01 · Add design tokens alongside existing CSS** · S · P0
- Problem: 16 font sizes, 17 radii, 37 unique hex colors plus 90 `rgba()` literals (UX-40).
- Solution: add `app/static/tokens.css` (copy of `docs/ux-review/prototype/tokens.css`), load it before `style.css`, and alias old variables to new ones (`--accent: var(--accent-fill)`, `--text-muted: var(--text-tertiary)`…). No visual change yet beyond the contrast fixes from the aliasing.
- Files: `app/static/index.html`, `app/static/style.css`, `app/static/display.css`, `build_portable.py` (confirm `app/static` is bundled wholesale), `mobile/` asset copy if any.
- Deps: none. Risks: PyInstaller data list; the CSP must allow the new stylesheet (same origin, OK).
- Acceptance: app renders identically except muted text and accent buttons meet ≥4.5:1. New file is served in the frozen app.
- Testing: screenshot diff with `docs/ux-review/tools/capture_current.py` before/after; manual check in pywebview.

**P0-02 · Shared `ui.js` primitives** · M · P0
- Problem: two DOM helper styles (`app.js` `$`, `desk.js` `h`); native `confirm()`; toast-only feedback (UX-22, UX-27).
- Solution: `app/static/ui.js` exporting `h`, `icon`, `toast({msg, action})`, `dialog({title, body, confirm, danger})`, `menu(anchor, items)`, `switchEl`, matching `docs/ux-review/prototype/proto.js` helpers. Replace the 5 `confirm()` calls (`desk.js:431,447,519`; `app.js:1494,2514`).
- Acceptance: no `confirm(` left in `app/static/*.js`. Dialogs are keyboard-operable (Esc cancels, focus returns to the trigger).
- Testing: `node --check`; Playwright test opening each dialog.

**P0-03 · Capability flags (SM-5 / BE-1)** · S · P0
- Solution: `/api/status` adds `capabilities: {mac_context, calendar_eventkit, device_schedule, pillow, ffmpeg, lan, updater, matter}`. `mobile/localapi/server.js` returns its subset. UI helper `can(flag)`.
- Files: `app/server.py` (`handle_status`), `mobile/localapi/server.js`.
- Acceptance: `GET /api/status` includes `capabilities`; existing keys unchanged. Unit test in `tests/test_server.py`.
- Risks: none (additive).

**P0-04 · Decision record** · S · P0
- Solution: ADR in `docs/` accepting IA Option B, visual direction B, and the state-model items. Lists what's deferred (BE-2, custom scenes).
- Acceptance: owner sign-off before Phase 2.

## Phase 1 — Quick wins (no IA change)

| ID | Task | Files | Effort | Pri | Acceptance |
|---|---|---|---|---|---|
| P1-01 | **Scope game keys** to an explicit controller overlay; scope ⌘Z to Create (UX-03) | `app.js:963–973` | S | P0 | Arrow, Enter and Esc on Gallery send nothing unless the controller is open. Playwright: keypress on Gallery → no `/api/control` request. |
| P1-02 | **Hide "Flash to Display Memory"** unless `capabilities.device_schedule` (UX-04) | `index.html:733–745`, `app.js:2298` | S | P0 | Card absent by default. Present with env flag, with a warning dialog. |
| P1-03 | **Night badge contrast** and scene color as dot only; Night hue `#6366F1` (UX-05) | `desk.js:200–209`, `app/desk_os.py` scene list (color only), Android `Theme.kt` if mirrored | S | P0 | Badge text ≥4.5:1 in every scene. Color change noted in CHANGELOG. |
| P1-04 | **Add nav items** for 24h Schedule and Settings (Device) on desktop and phone; distinct icons (UX-06, UX-14) | `index.html:64–70, 1040–1046`, `desk.js:85–104` | S | P1 | Every workspace reachable from nav. No two nav items share an icon. |
| P1-05 | **Retire Pomodoro tool** → button that starts the Desk focus timer (UX-09) | `index.html:864–873`, `app.js:2454–2490` | S | P1 | One timer. Phones follow. |
| P1-06 | **Remove "Displays linked" toggle**; LED chips on the Displays card set the scene when the item has one, otherwise send LED-only with a visible "LED only" label (UX-12) | `desk.js:64, 156–174, 237–242` | S | P1 | No client-only mode. Behavior identical across reloads. |
| P1-07 | **Remove global "Send Canvas"** from the top bar (UX-21) | `index.html:102`, `app.js` handler | S | P1 | Send exists only in Create. |
| P1-08 | **Rename jargon** per vocabulary (UX-19): "Firmware Clock Faces (TLV 0x33)" → "Built-in panel faces"; drop decorative badges; "Sync RTC" → "Sync clock" | `index.html` | S | P1 | No "TLV", "MCU" or "RTC" outside Device › advanced sections. |

Testing for all of Phase 1: Playwright smoke over all workspaces; `pytest` green; manual BLE check on a real panel for P1-01 and P1-02 (only to confirm nothing is sent).

## Phase 2 — Core product navigation

**P2-01 · New shell (sidebar groups, toolbar, inspector slot, breakpoints)** · M · P0
- Problem: UX-06, 29, 37, 38, 42. Solution: replace `.app-shell` markup with the prototype shell structure. Workspaces keep their `id`s internally during transition.
- Files: `index.html` (shell), `style.css` (shell section), `app.js:117–135` (routing/titles).
- Acceptance: 3 breakpoints behave as in `screenshots/proposed/d1280_home.png`, `m_portrait_home.png`. Keyboard: Tab order sidebar → toolbar → content. `aria-current` on the active item.
- Risks: pywebview window min-size. Check 1024px width.

**P2-02 · Router + legacy redirects** · S · P0
- Solution: hash routes (`#home`, `#screens/{id}`, `#automations/{tab}`, `#library/{tab}`, `#studio/{mode}`, `#settings/{group}`). Map old `data-ws`/`data-jump` (`wsHome`→home, `wsDesk`→screens, `wsExplore`→library, `wsCreate`→studio, `wsLive`/`wsSchedule`→automations, `wsDevice`→settings). Menu bar "Open" can deep-link.
- Acceptance: every old `data-jump` still lands somewhere sensible. Back/forward works.

**P2-03 · "What moved" sheet** · S · P1 — shown once after update; lists the migration matrix in plain words; dismiss persists in `localStorage` (try/catch).

**P2-04 · Command palette** · S · P2 — ⌘K with scenes, focus, screens and navigation (prototype `openPalette`).

## Phase 3 — Desk & device experience

**P3-01 · SM-1 LED override + SM-2 scene "until"** · M · P0
- Problem: UX-01, UX-08. Solution: `desk_os.py` gets `led.override` and `manual_until`. All LED-only send handlers in `server.py` call `desk.set_led_override(...)` after a successful `present_program()`. A scene change clears it. The hub timer reverts `manual_until`.
- Files: `app/desk_os.py`, `app/server.py` (gif_pack, hw_text_clock, weather/calendar/transit clocks, upload_frames, send_text, notify excluded since alerts use Slot 3), `tests/test_desk_os.py`.
- Risks: alert restore must restore the *override* if one was active (Slot 3 path). Add a test.
- Acceptance: after `POST /api/gif_pack/send`, admin state shows `led.override.label`. After a scene change it's null. A scene set with `until` reverts at the time. Existing tests pass.
- Testing: new unit tests; MockTransport integration via `aiohttp.test_utils`.

**P3-02 · SM-3 activity log + SM-4 lastSeen** · S · P0 — ring buffer in `desk_os.py`, entries from rules, manual, timer, override, failure; `lastSeen` on disconnect. Tests.

**P3-03 · Home** · M · P0
- Solution: new `home.js` view: now-block (scene, source badge, why, Resume), scene strip with "until" menu, screen tiles (LED pixel preview from `now_playing.preview_url`; phone mini grids from layouts), pinned row, focus card, up next (from `agenda`), activity.
- Files: `app/static/home.js` (new), `index.html`, `style.css`. Retire `#wsHome` markup and `app.js` pin handlers (keep their API calls in a library helper).
- Acceptance: matches `d1440_home.png` structure. Scenario #4, #6, #8, #15 counts as in [10](10-workflow-validation.md). Live updates via existing `/ws` + desk admin polling (keep 2 s, or subscribe if admin WS exists).
- Risks: polling re-render must not steal focus (same guard as `desk.js:75`).

**P3-04 · Screens list + detail (capability-driven)** · L · P0
- Solution: `screens.js` with list/detail; LED detail absorbs Device › BLE connection, display settings, repair (dialog), panel schedule (Advanced); phone/browser detail = layout thumbnails, alerts, role dialog, remove dialog, offline help.
- Files: `app/static/screens.js` (new), `desk.js` (retire `displaysGrid`/`screenDisplayCard`), `index.html` (`#wsDevice` content moves), `app.js` device handlers moved, not rewritten.
- Acceptance: no Device workspace left except Settings items. Every Device control has a new home per the migration matrix (checklist in [12](12-accessibility-regression-checklist.md)).

**P3-05 · Layout Builder** · M · P0
- Solution: port the prototype builder (`viewBuilder`, `tilePointer`, `builderKey`) into `builder.js`. Save calls the existing layout endpoint once.
- Acceptance: drag reorder, handle resize, steppers, keyboard move/delete, undo/redo, Cancel/Save, discard guard, overflow warning. Remote displays see a change only after Save.
- Testing: port `docs/ux-review/tools/capture_prototype.py` builder steps to a Playwright test against the real server with 1 mock display joined.

**P3-06 · Join requests everywhere** · S · P1 — Home banner, Screens badge, menu bar item.

## Phase 4 — Creative & automation workspaces

| ID | Task | Effort | Pri | Notes / acceptance |
|---|---|---|---|---|
| P4-01 | **Library** (tabs, inspector, Show on ▾, Use in scene, Pin). Moves Gallery, Quick Moods, Tools one-shots, Weather/Transit/Calendar sends. | L | P0 | Every Gallery and Tools action reachable. "Show" sets an override (P3-01). Pins persisted server-side in `smart_config` or the library store. |
| P4-02 | **Studio shell** (tool rail, modes, inspector, frames only in Animate). Reuse the existing canvas and storyboard code. | L | P1 | Keyboard tool shortcuts. One "Show on Desk Panel". Existing multi-touch gestures unchanged. |
| P4-03 | **Automations › Rules (phase-1 merge in UI)**: one list from `/api/desk/admin/rules` + `/api/work_schedule`, fixed policy label, inspector editor, timeline, pause ▾ | L | P0 | 24h Schedule workspace removed. All schedule rule fields editable. Mac Context toggles shown as rule presets. |
| P4-04 | **BE-3: dedupe Mac Context vs desk rules** (single idle threshold, single coding detection), with a one-time notice | M | P1 | `smart_config` keys mapped. Migration test with old config files. |
| P4-05 | **Activity tab** + failure entries | S | P1 | Uses SM-3 |
| P4-06 | **Custom scenes** (SM-2 extension: writable scenes list; LED content per scene from Library) | L | P2 | Built-ins can't be deleted. Phones receive new scenes via existing `state` messages (verify Android handles unknown scene ids: Requires testing). |
| P4-07 | *(Optional)* **BE-2 unified rule engine** | L | P2 | Only after P4-03 has shipped and been used; migration + shim for `/api/work_schedule*` |

## Phase 5 — Cross-platform consistency

| ID | Task | Files | Effort | Pri | Acceptance |
|---|---|---|---|---|---|
| P5-01 | **Menu bar = scenes**: ✓ current scene, Resume automatic, Focus, LED power/brightness, joins, Open (deep links). One implementation. | `desktop_app.py:200–310`; `macos/menubar_app.py` (wrap or retire) | M | P0 | Menu changes desk scenes, never LED-only. Works when the window is closed. |
| P5-02 | **Phone tab bar** + remote subset; capability gating in Capacitor | `index.html`, `style.css`, `mobile/localapi/server.js` | M | P1 | No visible feature returns 501. |
| P5-03 | **Android LOY Desk wording + tokens** (Screens/Scene vocabulary, Night hue, "until" on scene tap in Remote) | `mobile/android/desk/src/main/java/.../ui/*.kt`, `strings.xml` | M | P1 | Strings match the vocabulary table. |
| P5-04 | **`/display`**: wake lock, reconnect overlay, burn-in drift, tokens | `app/static/display.*` (also copied into the Android host at build time) | S | P1 | Overlay appears within 3 s of a WS drop. The drift matches Android's. |
| P5-05 | **Matter → scenes** (BE-4) | `matter/bridge.mjs` | S | P2 | "Coding Mode" switch sets the desk scene. |

## Phase 6 — Validation & polish

- **P6-01 Accessibility pass** (S–M, P0): checklist in [12](12-accessibility-regression-checklist.md); VoiceOver + keyboard-only through scenarios 2, 4, 6, 10, 14, 16.
- **P6-02 Regression suite** (M, P0): Playwright smoke per route against a MockTransport server (CI job alongside the existing tests in `.github/workflows/build-portable.yml`); the migration matrix as a test list.
- **P6-03 Usability test** (M, P1): protocol in [10](10-workflow-validation.md#how-to-measure-it-properly).
- **P6-04 Performance** (S, P1): Home render ≤16 ms per update with 6 screens. Polling paused when the window is hidden (`visibilitychange`). No layout thrash in the builder drag.
