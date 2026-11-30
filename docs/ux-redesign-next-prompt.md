# Prompt: finish the LOY Studio UX redesign (medium fixes + collapsible Automations)

Copy everything below the line into Gemini (or any coding agent) opened at the repo root.

---

You are working in the **LOY Studio** repo (branch `feat/ux-redesign`, uncommitted work in the tree). It is a privacy-first controller for a 64×64 BLE LED panel: an `aiohttp` server (`app/server.py`), a Desk OS hub (`app/desk_os.py`) and a vanilla JS/CSS web UI (`app/static/`). Read `CLAUDE.md` first, then `docs/adr-001-ux-redesign.md` and `docs/ux-review/README.md`.

## Hard rules (do not break)

- Do not touch BLE protocol, `swnd = 1`, slot logic (`LIVE_SLOTS`, `ALERT_SLOT`, `SCHEDULE_SLOTS`, `present_program()`), OTA blocking, or pairing / LAN auth.
- No new runtime dependencies, no build step. Vanilla JS on `window.LOYUI` (`app/static/ui.js`) and the tokens in `app/static/tokens.css`.
- No `innerHTML` with data; build DOM with `LOYUI.h(...)`. No new inline `style=` attributes: add classes to `app/static/style.css`.
- `localStorage` only for per-viewer conveniences, every access in `try/catch`.
- Every changed JS/CSS file: bump its `?v=` in `app/static/index.html` and bump `CACHE_NAME` in `app/static/sw.js`.
- Small, targeted edits. Re-read a file right before editing it: someone else may be editing the same tree.
- Do **not** commit, push or open a PR. Leave the changes in the working tree.

## Part A — five fixes left over from the review

1. **Keyboard focus is lost every 2.5 s on Home and Screens.** `app/static/home.js` (`renderHome`) and `app/static/screens.js` (`render`) rebuild their whole mount with `replaceChildren` on every poll, so a focused scene button or list row disappears. Fix: give focusable elements a stable `data-focus-key` (for example `scene:coding`, `screen:led`, `screen:<id>`), remember the key of `document.activeElement` before re-rendering, and focus the matching new element afterwards. Do the same for any open `LOYUI.menu` anchor if it is affected.
2. **The Activity filter loses focus after each character.** `app/static/automations.js` `renderActivityPane` rebuilds the input on every `input` event. Build the card and input once and only re-render the list below it.
3. **Three loops ask for the same desk state.** `app/static/desk.js` `install()` still polls `/api/desk/admin/state` every 2 s for a legacy card that is hidden whenever `window.LOYDesk` works, and `home.js` polls every 2.5 s. Keep one poller (`home.js`'s `LOYDesk`). Stop the `desk.js` interval while its card is hidden. On non-Mac clients the admin endpoint answers 403 ("only available on the Mac…"): after that answer, stop polling it.
4. **Custom scenes are half-wired** (`app/desk_os.py`):
   - `handle_tap` accepts only built-in `SCENE_IDS`, so phones can't pick a custom scene. Use `self.all_scene_ids()`.
   - Validate custom scene colours with `^#[0-9a-fA-F]{6}$` in `add_custom_scene` **and** when loading `customScenes` from the store; fall back to `#3B82F6`.
   - `delete_custom_scene` must also drop that scene from every display's `layouts`.
   - Add tests in `tests/test_desk_os.py` for all three.
5. **The menu bar join notice never clears.** `desktop_app.py` `_sync_scene_checks` sets `status_mi` to "● N screen waiting to join" but never resets it when the count drops to 0. Restore the normal status text then (look at how `status_mi` is set elsewhere in `_install_macos_menubar`).

## Part B — collapsible sections in Automations › Rules

Today Automations › Rules is one long page: priority callout, Desk Rules, Desk Alerts, the 24h schedule (moved in from `#wsSchedule` by `mount24hScheduleIntoRules()`), then Mac Context, Weather, Transit, Alert Webhook and Hydration cards (`#liveRoutines` in `index.html`). Make it scannable:

- **Always visible, not collapsible:** the priority-policy callout and a one-line "Now" summary: which engine is in charge right now (active Desk rule, manual hold, focus timer, or the 24h rule currently applied).
- **Collapsible groups**, each a native `<details class="auto-section">` with a `<summary>`:
  1. Desk rules
  2. Desk alerts
  3. 24h schedule (the Experimental "Save to display memory" card goes in a nested `details.advanced` inside it)
  4. Mac Context
  5. Live sources (Weather, Transit, Calendar clock)
  6. Alert webhook
  7. Hydration
- **The summary must show state while collapsed**, on one line next to the title, e.g. `Desk rules · On · Active: Meeting`, `Desk alerts · LED on · Buzz off`, `24h schedule · On · 6 rules · Now: Lunch`, `Mac Context · Off — Desk rules in charge`. A user should be able to read the whole page collapsed.
- **Defaults:** Desk rules open; any group whose engine is in charge right now open; the rest closed. After that, remember each group's open/closed state per viewer in `localStorage` (key `loy_auto_sections_v1`, `try/catch`).
- **Survive the re-render:** `renderRulesPane` rebuilds its mount every 2.5 s. Keep open/closed state in a module variable and re-apply it, so a group never snaps shut while the user reads it. Prefer re-rendering only the inside of a group, not the `<details>` element itself.
- **Toolbar:** a small "Expand all / Collapse all" text button at the top right of the pane.
- **Accessibility and look:** native `<summary>` (keyboard and screen readers get it for free), a chevron icon from the SVG sprite that rotates when open, no rotation under `prefers-reduced-motion`, visible `:focus-visible` ring, no card-inside-card nesting (a group is a flat section with a divider, not a card wrapping cards). Use tokens only.
- **Nothing removed:** every control that is on the page today must still be reachable.

## Verify before you finish

```bash
.venv/bin/pytest -q tests/
.venv/bin/python -m py_compile app/server.py app/desk_os.py app/smart_features.py desktop_app.py build_portable.py
for f in app/static/*.js; do node --check "$f"; done
```

Then run a throwaway server that can't touch the real app's data or port (the real app uses 18420):

```bash
LOY_DATA_DIR="$(mktemp -d)" .venv/bin/python app/server.py --port 18432
```

Open `http://localhost:18432`, click **Simulator** in the sidebar, and check:

- Tab to a scene button on Home, wait 5 s: focus is still on it. Same for a row in Screens.
- Automations › Activity: type "led" in the filter without clicking again: all three letters land.
- Automations › Rules: collapse everything; every summary line still tells you the state. Reload: the open/closed choice is kept. Wait 10 s with a group open: it stays open.
- DevTools › Network: only one `/api/desk/admin/state` request every ~2.5 s.

Report back: what changed per file, test output, anything you could not verify (the macOS menu bar needs the built app).
