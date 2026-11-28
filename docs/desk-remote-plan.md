# Plan: Remote mode (and the role picker)

Goal: when **LOY Desk** opens the first time, you pick what this phone is: **Display**,
**Remote** or **Host** (Host is built later, see `docs/desk-host-plan.md`; show it as
"Coming soon" for now). You can change it in Settings.

- **Display**: what LOY Desk does today (shows the desk).
- **Remote**: controls a desk hosted by the Mac (LOY Studio desktop): scenes, the focus timer,
  allowing new screens, each display's layout and alerts switch, the rules. It shows a control
  screen instead of the dashboard.

Security rule: **only the Mac grants remote rights**, with a "Remote" checkbox per display in the
Desk card. A remote can never change what deck buttons run on the Mac, never grant remote rights,
and never remove another remote.

---

## Facts (checked 2026-11-28)

- Worktree `~/desk-panel`, branch `feat/desk-panel`. One Android app: LOY Studio
  (`mobile/android`, `:app`) with the Desk part in the `:desk` library module
  (`mobile/android/desk`, package `io.github.wahdanz.deskpanel`). Kotlin 1.9.25, Compose BOM
  2024.12.01, compiler 1.5.15. **Don't change these.**
- Build: `cd mobile/android && ./gradlew -Dorg.gradle.java.home=/Users/ahmedwahdan/Library/Java/JavaVirtualMachines/openjdk-22.0.2/Contents/Home :desk:testDebugUnitTest :app:assembleDebug`
  (Capacitor 7 needs JDK 21+; the user's default is pinned to 17).
- Python hub (the Mac): `app/desk_os.py` (class `DeskOS`: `state_msg(display)`,
  `broadcast_state()`, `public()`, `request_join`, `answer_join`, `set_layout`,
  `set_display_alerts`, `update_rules`, `remove_display`, `handle_tap`, `handle_signal`),
  `app/desk_layout.py`, `app/desk_rules.py`. Server routes in `app/server.py`
  (`handle_desk_ws` reads `{"type": "signal"}` and `{"type": "tap"}`; admin routes under
  `/api/desk/admin/*` are loopback-only). Desk card UI: `app/static/desk.js`
  (`displaysBlock`, `layoutBlock`, `rulesBlock`). Protocol: `docs/desk-os.md`.
- Phone side: `hub/HubClient.kt` (WebSocket; `tap()`, `signal()`), `hub/HubDesk.kt` (parses
  `state`), `DeskController.kt`, `ui/DeskPanelApp.kt`, `ui/SettingsScreen.kt`, `data/Prefs.kt`.
- Tests: `~/loy-studio/.venv/bin/python -m pytest -q tests/` (80 pass today; Desk OS tests are
  `tests/test_desk_os.py`, `test_desk_rules.py`, `test_desk_layout.py`).

Rules: commits under the user's identity only (no `Co-Authored-By`, no "Generated with"); never
install/reinstall/force-stop LOY Studio on the user's phone without asking (use `emulator-5554`);
never grant permissions; plain, short English in the UI.

---

## Steps

### 1. Hub: a remote role (Python)

1. Each display gets `"role"`: `"display"` (default) or `"remote"`. Save it in `desk_os.json`.
2. `DeskOS.set_display_role(display_id, role)` (Mac only) + route
   `POST /api/desk/admin/displays/{id}/role {"role": "remote"|"display"}`. Broadcast after.
3. `state_msg(display)` adds `"you": {"id", "name", "role"}` for that display.
4. Remotes also get a live admin view: after every `broadcast_state()`, send each connected
   remote `{"type": "admin_state", ...}` = `public()` **without** deck commands (send only
   `id/label/emoji` per deck button), without `deckKinds`, without `lastAction`.
   `request_join` must trigger a broadcast too (schedule it on the running loop), so remotes see
   join requests at once. `set_layout` must also broadcast.
5. `DeskOS.handle_admin(display, msg)`: ignored (reply `{"type":"admin_error","error":"Remote
   rights needed"}`) unless `display["role"] == "remote"`. Actions (validate like the Mac routes):
   - `join` `{id, allow}` → `answer_join` (always role `display`)
   - `layout` `{display, scene, items|null}` → `set_layout`
   - `alerts` `{display, on}` → `set_display_alerts`
   - `rules` `{patch}` → `update_rules` (it already validates)
   - `remove` `{display}` → `remove_display`, refused for displays with role `remote`
   Errors go back as `admin_error` to that display only. Scenes and the timer stay `tap` messages.
6. `handle_desk_ws`: route `{"type": "admin"}` to `handle_admin`.
7. Tests in `tests/test_desk_os.py` (or a new `tests/test_desk_remote.py`): a display can't use
   admin; a remote can allow a join, change a layout, switch a rule, toggle alerts; it can't
   change deck commands, grant roles, or remove a remote; remotes receive `admin_state` (no deck
   `kind`/`value` inside) when a join request arrives.

### 2. Mac Desk card

In `displaysBlock` (`app/static/desk.js`), a **Remote** checkbox next to **Alerts** with a confirm
the first time ("Galaxy A17 can then change scenes, layouts and rules, and allow new screens.").
Bump `desk.js?v=` in `app/static/index.html`.

### 3. Phone: role picker

1. `Prefs.role`: `"display"` | `"remote"` | `"host"`, unset on a fresh install.
2. First open (role unset): a full-screen picker like the mockup: three options with one line
   each; Host shows "Coming soon" and can't be picked yet. Settings gets the same choice.
3. `HubDesk` parses `you.role`. If the user picks Remote but the hub says `display`, show:
   "On the Mac, tick Remote next to <this phone> in LOY Studio › Device › Desk." The phone still
   works as a display meanwhile.

### 4. Phone: Remote screen

When role = Remote and the hub granted it, `DeskPanelApp` shows `ui/RemoteScreen.kt` instead of
the dashboard pager (Apps stays one swipe away; Settings as today). Sections, top to bottom:
1. **Now**: hub name, scene (+ "Automatic: <reason>"), scene buttons, focus timer start/stop.
2. **Join requests**: name, kind, code, **Allow** / **Deny** (admin `join`).
3. **Displays**: dot (online), name, kind, **Alerts** switch, **Layout** button, Remove (not for
   remotes).
4. **Layout** (opens for one display): scene tabs; the card list with ◀ ▶ ↔− ↔+ ↕− ↕+ ✕;
   "+ card" chips for cards that display can show (use `catalog` from `admin_state`);
   **Reset**. Send each change at once (admin `layout`).
5. **Rules**: master switch, one switch per rule, alert LED / buzz switches (admin `rules`).
Parse `admin_state` in a new `hub/AdminState.kt`; send admin messages with a new
`HubClient.admin(action) { … }`. Show `admin_error` as a short message.

### 5. Verify

1. Python tests green (80 + new). `./gradlew :desk:testDebugUnitTest :app:assembleDebug` green.
2. Emulator end-to-end against a test hub
   (`LOY_DATA_DIR=<scratch dir> ~/loy-studio/.venv/bin/python app/server.py --port 18431 --strict-port`;
   the emulator reaches it at `10.0.2.2:18431`): join, tick Remote with
   `POST /api/desk/admin/displays/<id>/role`, pick Remote on the phone; then from the phone:
   change the scene, allow a join started with `POST /api/desk/join`, change another display's
   layout, turn a rule off. Check each on `GET /api/desk/admin/state`.
3. Update `docs/desk-os.md` (a "Remote mode" section) and `mobile/android/desk/README.md`.
4. Commit per step. Report what passed, what didn't, what wasn't checked.
