# Plan: Host mode (a phone runs the desk)

Goal: in LOY Desk, role **Host** makes this phone the desk's hub, with no Mac needed. Other phones
(LOY Desk as Display or Remote) and any browser (`/display`) join it exactly as they join the
Mac today. The host phone drives the LED panel in-process (`DisplayHub`), runs scenes, the focus
timer, layouts, the phone-side rules and alerts, and announces itself on the Wi-Fi.

Build this **after** Remote mode (`docs/desk-remote-plan.md`): the host phone reuses the Remote
screen's controls for itself.

---

## Facts (checked 2026-11-28)

- Same app and toolchain as `docs/desk-remote-plan.md`: `mobile/android`, `:desk` module,
  Kotlin 1.9.25, Compose BOM 2024.12.01, JDK 22 flag for builds. **Don't change the toolchain.**
- The Mac hub is the reference implementation, and **the protocol must stay identical** so
  `HubClient.kt` and `app/static/display.js` work unchanged against either host:
  `docs/desk-os.md` (join flow, WebSocket messages), `app/desk_os.py` (`DeskOS`),
  `app/desk_layout.py` (catalog, defaults, `clean_items`, `place`), `app/desk_rules.py`
  (`active_rule`, `meeting_soon_alerts`, `clean_settings`), HTTP routes in `app/server.py`
  (`/display`, `POST /api/desk/join`, `GET /api/desk/join/{id}`, `GET /api/desk/ws`).
  Python tests show the expected behavior: `tests/test_desk_os.py`, `test_desk_rules.py`,
  `test_desk_layout.py`.
- The phone already has: `DeskGrid.place` (same packing as `desk_layout.place`), the calendar
  (`CalendarRepo`), `DeskLedRegistry.led` (LED in-process), `HubFinder` (Bonjour discovery of
  `_loystudio._tcp`).
- Browser display files: `app/static/display.html`, `display.js`, `display.css`.

Rules: as in the other plans (commits under the user's identity only, no AI co-author lines;
never install/reinstall/force-stop LOY Studio on the user's phone without asking; emulator only;
never grant permissions; plain, short English).

---

## Design decisions (already made)

- **Server library**: NanoHTTPD 2.3.1 with its WebSocket module
  (`org.nanohttpd:nanohttpd:2.3.1`, `org.nanohttpd:nanohttpd-websocket:2.3.1`): small, plain
  Java, no Kotlin version constraints. One port, **18420**, for HTTP and WebSocket, like the Mac.
- **Browser display files**: one source of truth in `app/static/`. A Gradle `Copy` task in
  `desk/build.gradle` copies `display.html|js|css` into `desk/src/main/assets/display/` (generated
  folder, git-ignored) before `preBuild`.
- **What a phone host can't do** (no Mac): Mac stats, Mac music, Claude Code sessions, the
  Control deck, the "in a call" / "away" / "coding app" rules. Its rules: Meeting (this phone's
  calendar, plus other phones' signals), Night hours, Meeting soon alert. Hide Mac-only cards in
  the layout catalog while a phone hosts.
- **Only one host at a time** on a desk: a phone set to Host does not join another hub. If a phone
  host and a Mac are both on the Wi-Fi, joining phones list both and the user picks.
- **Keeping it alive**: the host runs while LOY Desk is the home screen (always in front). Add a
  foreground service "Hosting the desk" (type `specialUse` with a short explanation property)
  so the server survives the screen turning off. Ask the user before adding a new foreground
  service type if Play-policy concerns come up; this app is sideloaded.

---

## Steps

### 1. Kotlin hub core (`:desk`, package `io.github.wahdanz.deskpanel.host`)

Port, keeping names close to Python so reviews are easy:
1. `HostLayout.kt` from `desk_layout.py`: catalog (with `kinds`), `DEFAULTS`, `default_items`,
   `clean_items` (reuse `DeskGrid.place`).
2. `HostRules.kt` from `desk_rules.py`: settings with defaults, `clean_settings`, `active_rule`
   (meeting, night), `meeting_soon_alerts`.
3. `HostDesk.kt` from `DeskOS`: displays (token **SHA-256 hash** only, never the token),
   joins (6-digit code, 2-minute expiry, max 5 pending), scene, manual flag, timer, rules
   evaluation (every 15 s and on signals), alerts with dismiss, per-display state messages,
   layouts per display and scene. Storage: a JSON file in the app's files dir
   (`Context.filesDir/desk_host.json`).
4. Unit tests that mirror the Python cases (join once, expiry, scene to all, timer
   focus→break→back, rule start/end and hand-over, manual pick sticks, alerts routing/dismiss,
   layout validation, dense packing).

### 2. Server (`host/HostServer.kt`)

NanoHTTPD on 18420:
- `GET /display` (no-cache) + `/static/display.js|css` from assets.
- `POST /api/desk/join`, `GET /api/desk/join/{id}`: same JSON as the Mac.
- `GET /api/desk/ws`: WebSocket; first message `hello {token}` within 10 s or close (4001/4003);
  then `state`, `layout`, and `tap`/`signal`/`admin` handling exactly like `handle_desk_ws`.
  Ping every 20 s.
- Keep request bodies small (≤ 64 KB) and run hub logic on one thread (a single-thread
  executor or a coroutine `Mutex`) so state changes never race.
- Integration test (JVM): start the server on a random port, join, approve, connect a WebSocket
  (OkHttp), tap a scene, see the state.

### 3. Announce and discovery

- `NsdManager.registerService` as `_loystudio._tcp` (port 18420, TXT `path=/display`) while
  hosting; unregister when not.
- `HubFinder` must ignore this phone's own announcement.

### 4. Host role in the app

1. Enable **Host** in the role picker (from the Remote plan).
2. Host screen = the Remote screen's controls (scenes, timer, join requests, displays, layouts,
   rules) driving `HostDesk` directly, plus: the join link (`http://<phone IP>:18420/display`),
   and a "This phone shows the desk too" switch that renders the host's own layout as the
   dashboard (default on: the host is usually the desk screen).
3. LED: `HostDesk` scene changes call `DeskLedRegistry.led?.mode(...)` (Night → power off,
   leaving Night → power on), alerts flash nothing on the LED in v1 (the Mac's Slot 3 flash has no
   in-process equivalent yet; note it as a follow-up).
4. The foreground service "Hosting the desk" while role = Host.

### 5. Verify

1. Unit + integration tests green; Python tests unchanged and green.
2. Emulator as host: from the Mac browser, open `http://localhost:<forwarded port>/display`
   (`adb -s emulator-5554 forward tcp:18420 tcp:18420`), join, allow on the emulator, change
   scenes on both sides, run the focus timer, edit the browser's layout on the emulator.
3. If possible, a second emulator or the Mac's test script as a second phone joining the host.
4. Update `docs/desk-os.md` ("Host on a phone") and `mobile/android/desk/README.md`.
5. Commit per step. Report what passed, what didn't, what wasn't checked (for example real-phone
   Bonjour and the LED).
