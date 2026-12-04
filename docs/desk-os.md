# Desk OS: one hub, many displays

Status: all four phases built (scenes + live sync, smart rules, layout editor, discovery + alerts), 2026-11-28.
Replaces the "phone app with a Mac feed" model of Desk Panel v1.

## Goal

The desk is one connected system. LOY Studio on the Mac is the **hub**. Every screen is a
**display**: the LOY LED panel, phones running the LOY Studio app's **LOY Desk** part, any browser
(old tablet, laptop, TV), and the Mac itself. One **desk state** lives on the hub; every display
shows it, and any display can change it. **Scenes** set every display at once, **rules** switch
scenes by themselves, and **alerts** go only to the screens that should get them.
When an Android phone holds the Bluetooth link to the LED panel, LOY Desk drives it in-process
through `DisplayHub` inside the same LOY Studio app.

## Decisions

| Question | Decision |
|---|---|
| Who connects to whom | **Displays connect to the hub** (one WebSocket each). Instant updates; browsers can be displays. The phone's own Wi-Fi API (v1) is retired once this works. |
| Meetings | **Both calendars.** The hub reads the Mac calendar (EventKit/ICS, already in LOY Studio). A phone sends only "meeting started / ended" signals; titles never leave the phone. |
| Build order | Scenes + live sync, then smart rules, then the layout editor, then discovery + alerts. |
| Mac off | A phone falls back to its own dashboard (today's Desk Panel features). |

## Concepts

- **Display**: anything that renders the desk. Says what it can show (`caps`): `pixels64` (LED),
  `cards` (phone, browser), `menubar` (Mac). Has a name, a token, and a layout per scene.
- **Desk state** (on the hub): `scene`, `mode` (coding, on_air, focus, break, away, night or none),
  `meeting` (title only for Mac-calendar meetings, ends at), `agenda` (today's Mac-calendar meetings
  that haven't ended: `title` cut to 24 characters, `startsAt`, `endsAt`; up to 20),
  `timer` (phase, ends at), `alerts`,
  `led` (`connected`, `powerOn`, `brightness`, `name`, `nowPlaying`, `preview` — built-in `/gifs/…`,
  `/user_gifs/…`, `/api/hw_clock_preview/…`, or a `data:` URI up to 200 KB), `music`, `stats`,
  `sessions`.
- **Scene**: a named set of "what each display does": per display a card layout, the LED's GIF or
  off/dim, and Mac actions (Do Not Disturb via a Shortcut the user picks). Built in: Coding,
  Meeting, Focus, Break, Away, Night. Users can add more.
- **Signal**: something that happened: calendar start/end (Mac or phone), call/camera active,
  front app, Mac idle/locked, time of day, timer end, Claude Code session waiting, a tap on a display.
- **Rule**: `when <signal> [and <condition>] → scene or alert`, with an "until it ends" option
  that returns to the earlier scene.
- **Alert**: a short, routed message ("Claude needs you", "Meeting in 5 min"). Goes to displays
  by rule (for example phone + LED), uses LED alert Slot 3, clears itself.

### Who wins (priority)

1. A scene you pick by hand stays until you pick another, or until a higher rule starts.
2. Meeting, from a rule.
3. Focus timer.
4. Night / Away.
5. Automatic Coding (front app).

When a rule's signal ends ("until it ends"), the hub goes back to the scene before it, unless you
changed it by hand meanwhile.

## Protocol (display ↔ hub)

Transport: WebSocket `GET /api/desk/ws` on LOY Studio (port 18420, LAN mode). JSON messages.

Pairing (once per display):
1. The display finds the hub (mDNS `_loystudio._tcp`, or typed address, or a QR code on the Mac).
2. It sends `POST /api/desk/join {name, kind, caps}` → the hub answers with a 6-digit code and a
   join id. The Mac shows "Galaxy A17 wants to join. Code 482 913. Allow?".
3. On Allow, `GET /api/desk/join/{id}` returns the display token (32 random bytes). Denied or
   timed out after 2 minutes → refused.

Then every connection: `hello {token}` first, or the socket closes.

| Hub → display | Display → hub |
|---|---|
| `state` (whole desk state, on connect and on change) | `hello {token, caps, screen}` |
| `layout` (this display's cards for the current scene) | `tap {kind: scene / mode / deck / media / timer / alert, …}` |
| `feed` (Mac stats, music, sessions, every 3 s while shown) | `signal {kind: meeting_started / meeting_ended / charging …}` |
| `alert {id, text, level, until}` / `alert_clear {id}` | `ack {id}` |

A display can only send taps and signals. It can't change rules, layouts or deck commands; those
are Mac-only (`/api/desk/*` admin routes stay loopback-only).

## Phase 1: how to use it

1. Open LOY Studio on the Mac › **Device** › **Desk**. It shows a link like
   `http://192.168.1.10:18420/display`.
2. **A phone:** LOY Desk › Settings › **LOY Studio on the Mac** › type the Mac's address ›
   **Connect**. **Any other screen:** open the link in its browser › **Join the desk**.
3. On the Mac, the request appears with a code. Check it matches the screen, tap **Allow**.
4. Tap a scene anywhere (Mac, phone, browser): every display and the LED panel follow. The focus
   timer runs on the Mac and counts down on every screen.

Code: `app/desk_os.py` (hub), `app/static/desk.js` (Desk card), `app/static/display.*` (browser
display), `mobile/android/desk/…/hub/HubClient.kt` (phone link). Tests: `tests/test_desk_os.py`.
While connected, the phone's own calendar feeds the hub's Meeting rule instead of switching the
phone alone.

## Phase 2: rules

LOY Studio › Device › Desk › **Rules**. Every 15 s the hub looks at the signals and picks the
highest rule that is on:

| Rule | Signal | Scene | On by default |
|---|---|---|---|
| Meeting in a calendar | A meeting running in the Mac calendar (EventKit or the ICS link in Settings › Sources), or a phone saying "meeting until X" (no title) | Meeting | yes |
| In a call | Camera on, a Zoom call, or a call app in front (LOY Studio's `detect_mac_context`) | Meeting | yes |
| Away from the Mac | No mouse or keyboard for 10 min (adjustable) | Away (LED: away GIF) | yes |
| Night | Night hours, 22:00–07:00 (adjustable) | Night (LED off) | yes |
| Coding app in front | VS Code, Xcode, Android Studio and others | Coding | no |
| Claude Code needs you | A session's tool call has waited 2 min (likely a permission prompt) | Alert banner on displays | yes |

- A rule acts when it **starts** (or another rule takes over) and when it **ends** (the desk goes
  back to the scene from before). A scene picked by hand stays until a meeting, call or night starts; app rules (coding) and Away never replace it.
- The focus timer outranks Away, Night and Coding; a meeting or call stops it.
- Rules turn on when the first display joins, so a LOY Studio user without displays sees no change.
  While they run, LOY Studio's older LED-only context switching (legacy Mac Context, Settings › Advanced) steps aside; on start, a saved Mac Context setup is moved into these rules (`fold_mac_context` in `app/desk_rules.py`).
- Code: `app/desk_rules.py` (pure rules), `DeskOS.evaluate` in `app/desk_os.py`, `desk_signals()` in
  `app/server.py`. Tests: `tests/test_desk_rules.py`.

## Phase 3: layouts

LOY Studio › Device › Desk › **Layouts**. Pick a display and a scene, then:

- **Drag** a card onto another to move it before that one, or use ◀ ▶.
- **Resize** with ↔ (1–4 columns) and ↕ (1–3 rows); **✕** removes; **+ Card** adds.
- **Reset** goes back to the built-in layout; **Use in every scene** copies it to all six.

A layout is an ordered list of cards on a 4-column grid. Every screen places them the same way:
each card in the first free spot that fits ("dense" packing: `place()` in `app/desk_layout.py`,
`DeskGrid.place` on the phone, `grid-auto-flow: dense` in the browser), so the editor's preview is
what the screen shows, and the grid stretches to fill a phone, a tablet or a TV. Changes reach the
screen at once when its scene is on. The editor only offers cards that display can show (a browser
has no phone calendar, notes or phone music). On a phone, a short card switches to a one-line form.

Built-in layouts are in `DEFAULTS` in `app/desk_layout.py`. An optional `led` ("LED panel") card
is available in the layout editor for both phones and browsers to mirror the live 64×64 LED
animation with square pixels (`image-rendering: pixelated` in browsers, `ImageDecoder` /
`BitmapFactory` on Android). Tests: `tests/test_desk_layout.py`, `DeskGridTest.kt`,
`LedMirrorTest.kt`.

An optional `agenda` ("Today's meetings") card, phones only, lists the rest of today's meetings
from **both** calendars: the Mac's (the `agenda` field) and the phone's own. The merge runs on the
phone, so the phone calendar never leaves it. A Mac meeting with the same title (ignoring case,
first 24 characters) and a start within 5 minutes of a phone meeting is shown once, marked
"Phone + Mac". The meeting line uses the same merged list. Tests: `AgendaTest.kt`,
`HubDeskAgendaTest.kt`, `tests/test_desk_rules.py`.

## Phase 4: discovery and alerts

**Finding the Mac.** While LOY Studio runs in Wi-Fi (LAN) mode on a Mac, it announces itself with
Bonjour as `_loystudio._tcp` (macOS's own `dns-sd`, wrapped so the announcement ends with LOY
Studio, even after a crash). A phone that has not joined yet looks for it while the dashboard is in
front: the dashboard shows "LOY Studio found: <Mac> · Join the desk", and Settings lists it with a
**Connect** button. Joining still needs **Allow** on the Mac with matching codes.

**Alerts.** Short messages that go only to some screens:

| Alert | When | LED text |
|---|---|---|
| Claude Code needs you | A session's tool call has waited 2 min | CLAUDE / NEEDS YOU |
| Meeting soon | 5 min before a meeting: the Mac calendar (with its title), or a phone's calendar (start time only) | MEETING / IN 4 MIN |

- Each display has an **Alerts** switch in the Desk card (phones on, browsers off by default).
- **LED panel flashes new alerts** (10 s in alert Slot 3, then back to what played) and **Phones
  buzz on new alerts**: switches in Rules. Each alert flashes and buzzes once.
- Tap an alert (✕) on any screen to close it everywhere; it comes back only as a new alert.

Code: `meeting_soon_alerts`/`claude_alerts` in `app/desk_rules.py`, routing in `DeskOS.state_msg`,
`desk_led_alert` and `_desk_mdns_start` in `app/server.py`, `HubFinder.kt` on the phone. Tests:
`tests/test_desk_rules.py`.

## Build plan

| Phase | What | Done when |
|---|---|---|
| 1. Scenes + live sync (done) | `app/desk/` (state, scenes, displays, ws). Join flow with approval on the Mac. Browser display at `/display`. Desk Panel connects as a WebSocket client and renders `state` + `layout`. LED follows the scene. Scene bar in LOY Studio. | Changing a scene on the Mac, phone or browser shows on all of them within 1 s. Tests for state, priority and join. |
| 2. Smart rules (done) | Rule engine with the built-in rules (meeting, call active, Claude waiting, timer, idle/locked, night, front app), on/off toggles in LOY Studio. Phone calendar signals. | Each rule tested with fake signals; meeting start/end round trip works on the emulator. |
| 3. Layout editor (done) | Per display, per scene card grid in LOY Studio (drag on, drag off, resize). Phone and browser render the grid. | Moving a card on the Mac moves it on the phone live. |
| 4. Discovery + alerts (done) | Hub advertises `_loystudio._tcp` (`dns-sd -R`); phone finds it (NsdManager). Alert routing + LED Slot 3 alert + phone buzz. | A new phone shows "Found LOY Studio, Connect" with no typing; "Claude needs you" reaches only phone + LED. |

What stays from v1: the phone's cards and pages, the LED mode GIFs, the Mac feed (stats, music,
Claude Code sessions), the Control deck (Mac-defined buttons, no shell), the focus timer and notes.

## Remote mode

Each joined display has a `role`: `"display"` (default) or `"remote"`, saved in `desk_os.json`.
**Only the Mac can grant or revoke remote rights** (`POST /api/desk/admin/displays/{id}/role`,
toggled with the **Remote** checkbox next to **Alerts** in the Desk card).

- Every `state` message includes `"you": {"id", "name", "role"}` so a phone knows whether the Mac
  granted remote rights.
- Connected remotes also receive live `admin_state` messages (the hub's public view, stripped of
  deck command `kind`/`value`, `deckKinds`, and `lastAction`).
- Remotes can send `{"type": "admin", "action": ...}` over `/api/desk/ws` for:
  - `join` (`id`, `allow`) — newly allowed screens always start with role `"display"`
  - `layout` (`display`, `scene`, `items` or `null`)
  - `alerts` (`display`, `on`)
  - `rules` (`patch`)
  - `remove` (`display`) — refused for displays with role `"remote"`
- Remotes can never edit deck commands, grant roles, or remove another remote; refused calls reply
  with `{"type": "admin_error", "error": "..."}`.
- On Android (`LOY Desk`), first open shows a **Display / Remote / Host** picker (Host is "Coming
  soon", switchable in Settings). When **Remote** is picked and granted by the Mac, LOY Desk shows
  the Remote control screen (`Now`, `Join requests`, `Screens` with alerts and remove) with Apps
  one swipe away. Layouts and rules are edited only in Deck Studio and Automations on the Mac; the
  hub still accepts the `layout` and `rules` admin actions for older phones. A phone **Host** (no
  Mac) keeps its own `Layouts` and `Rules` tabs.
- Each phone is a **Display** (glanceable, e.g. Galaxy A17) or a **Controller** (control deck
  first, e.g. Galaxy Z Flip5), with a separate **Shared room privacy** switch. StandBy pages follow
  the preset unless the user picks their own list. Older roles move once on upgrade
  (`RoleMigration`): interactive control → Controller; information, hybrid, ambient and shared room
  → Display, keeping the pages the phone showed; shared room also turns privacy on.

## Host on a phone

In **LOY Desk**, picking **Host** runs the Desk OS hub directly on the Android phone with no Mac
needed:

- **Same protocol, port 18420**: `HostServer` (NanoHTTPD + WebSocket) serves `/display` (copied
  from `app/static/display.*` at build time), `POST /api/desk/join`, `GET /api/desk/join/{id}`, and
  `GET /api/desk/ws`. Existing phones (`HubClient.kt`) and browsers (`display.js`) join and sync
  unchanged.
- **Discovery & lifecycle**: announces `_loystudio._tcp` (TXT `path=/display`) via `NsdManager`
  while hosting (`HubFinder` ignores its own announcement) and runs a `specialUse` foreground
  service ("Hosting the desk") so the server stays up when the screen turns off.
- **Storage & security**: persists to `filesDir/desk_host.json` with SHA-256 token hashes only
  (never raw tokens). Only the host can grant/revoke Remote rights or remove a remote.
- **Phone-side features**: scenes, focus timer, per-display layouts (Mac-only cards hidden from
  the catalog; `led` mirror card supported), Meeting (this phone's calendar + other phones' signals)
  and Night rules, Meeting soon alerts, and in-process LED control via `DeskLedRegistry.led` (Night
  turns the LED off; leaving Night turns it back on; `state` includes `"led"` and `HostServer`
  serves `/gifs/<name>` from APK assets so browser displays mirror the LED too; LED Slot 3 alert
  flashes are Mac-only for now).
- **Dashboard + controls**: "This phone shows the desk too" is on by default, putting the desk
  dashboard on page 0 and Host controls one tap (**Host**) or swipe away.
