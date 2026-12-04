# Prompt: Mac notifications on the phone (LOY Desk)

Paste everything between the lines into Claude Code or Gemini, started in `~/desk-panel`
(or the LOY Studio repo after `feat/desk-panel` is merged). Written 2026-11-29; the design below was
decided with the user and isn't up for change.

---

You are working in the LOY Studio repo (Python aiohttp hub in `app/`, Android app in
`mobile/android` with the native Desk module `:desk`, package `io.github.wahdanz.deskpanel`).
Read `CLAUDE.md` and `docs/desk-os.md` first.

## Goal

Show notifications from chosen Mac apps (e.g. Slack, Mail, Teams) on the Desk OS phones: a
10-second banner, plus a **Mac notifications** card with the last few.

## Decided design (don't change it)

- **Source:** the macOS notification store, read-only:
  `~/Library/Group Containers/group.com.apple.usernoted/db2/db` (SQLite). LOY Studio needs
  **Full Disk Access** for this. There is no public API for other apps' notifications.
- **Which apps:** only the apps the user ticks on the Mac. Nothing else leaves the Mac. Off until
  the user turns it on and ticks at least one app.
- **Detail:** app name, title and message text (the user chose full text).
- **On the phone:** a banner at the top for 10 s (the same style as the Claude Code alert), plus
  an optional `mac_notifications` card ("Mac notifications") listing the last 5 (app, title, text,
  "3 min ago"). Phones only: browsers don't get the card.
- Sent only to paired displays over the existing Desk OS WebSocket. Never logged, never written
  to disk on the phone, and on the Mac only the last-seen record id is stored (no content).

## Step 0: check the store exists on this macOS (stop if it doesn't)

The format isn't documented and changes between macOS versions. On macOS 15 it was: table `app`
(`app_id`, `identifier` = bundle id) and table `record` (`rec_id`, `app_id`, `data` = binary
plist, `delivered_date` = seconds since 2001-01-01). `data` decodes with `plistlib` to a dict with
`app`, `date` and `req` → `titl` / `subt` / `body`.

1. Ask the user to run, in their own Terminal: `sqlite3 ~/Library/Group\ Containers/group.com.apple.usernoted/db2/db .schema`
   and paste the output. Your sandbox can't read the folder. If it says "not permitted", the
   Terminal needs Full Disk Access (System Settings › Privacy & Security › Full Disk Access).
   Never grant permissions yourself.
2. If the tables or columns differ from the above, adapt the reader to what's there. If there's
   no such database at all, stop and report. Don't invent another source.

## Step 1: hub (Python)

1. New `app/mac_notifications.py`:
   - `read_new(db_path, after_rec_id, allowed_bundle_ids, limit=20)` → a list of
     `{id, app, bundleId, title, subtitle, body, at}` (ms), oldest first. Open the DB read-only with
     `sqlite3.connect(f"file:{path}?mode=ro", uri=True)`; decode `data` with `plistlib`; skip apps
     not in the allow-list. Cut title to 80 and body to 300 characters.
   - `list_apps(db_path)` → `[{bundleId, name, count}]` of apps seen in the store, for the picker.
   - `status(db_path)` → `"ok"`, `"no_permission"` (`PermissionError` / `sqlite3` "unable to open"),
     `"not_found"` or `"unknown_format"`. Never raise into the caller.
   - Pure functions, so they can be tested against a temp SQLite file built in the test with the
     schema from step 0.
2. Settings: in `app/desk_rules.py` add an alert rule `{"id": "mac_notifications", "default": False,
   "label": "Mac notifications", ...}` to `ALERT_RULES`, and in `DEFAULT_SETTINGS`
   `"notifyApps": []` (bundle ids, at most 30), validated in `clean_settings`.
3. Polling: in `app/desk_os.py`, a loop every 5 s (not the 15 s rules loop) that, when the rule is
   on and `notifyApps` isn't empty, calls `read_new` in a thread
   (`asyncio.to_thread`), keeps the last 5 in memory and sends each new one to the displays:
   - as an alert: `{"id": "notif:<rec_id>", "kind": "mac_notification", "text": "<App> · <title>",
     "level": "info"}` that expires after 10 s (only to displays with Alerts on, like today),
   - and in every `state` message as `"notifications": [...]` (the last 5, newest first).
   On the first run start from the newest record id (don't replay old notifications). Store only
   that id in `desk_os.json`. Respect `alertBuzz`. Don't flash the LED for these (too many).
4. Admin API (loopback only, like the other `/api/desk/admin/*` routes):
   `GET /api/desk/admin/notifications/apps` → `{status, apps}` and the selected list via the
   existing rules save.
5. Mac UI `app/static/desk.js`, Rules tab: a "Mac notifications" toggle, the status line ("Allow
   Full Disk Access for LOY Studio in System Settings › Privacy & Security" when `no_permission`),
   and a checklist of apps from the endpoint. Plain, short English.
6. Card catalog, the same id everywhere: `app/desk_layout.py` `CARDS` gets
   `"mac_notifications": {"label": "Mac notifications", "kinds": ("android",), "size": (2, 2)}`;
   `hub/Cards.kt` `IDS`. Not in `host/HostLayout.kt` (a phone host has no Mac).
7. Tests (`tests/test_mac_notifications.py`, plus `tests/test_desk_rules.py`): reader against a
   temp DB (allow-list, cut lengths, after_rec_id, bad plist skipped, missing file →
   `not_found`), settings validation, the loop sends an alert once and expires it, and the first
   run doesn't replay.

## Step 2: phone (Android `:desk`)

1. `hub/HubDesk.kt`: parse `notifications` into `List<HubNotification(id, app, title, body, at)>`
   (bad items dropped). Unit test like `HubDeskAgendaTest.kt`.
2. Banner: the alert banner in `ui/DashboardScreen.kt` already shows hub alerts; make sure a
   `mac_notification` alert shows app · title and the body on a second line (one line, ellipsis)
   and goes away after 10 s or a tap.
3. Card: `DashCard("mac_notifications", DeskPage.MAC, title = "Mac notifications")` in
   `ui/Cards.kt` with a `MacNotificationsCard`: rows of app (dim), title, body (2 lines max),
   "3 min ago". Fit rows to `s.cellHeight` like `AgendaCard` does (measure; don't guess). Empty →
   "No Mac notifications".
4. Unit tests: parsing, and a small pure helper for "x min ago".

## Step 3: verify

1. `~/loy-studio/.venv/bin/python -m pytest -q tests/` and
   `cd mobile/android && ./gradlew -Dorg.gradle.java.home=<JDK 21+> :desk:testDebugUnitTest :app:assembleDebug`
   all green. Then `node --check app/static/desk.js`.
2. Emulator (`emulator-5554`, landscape `cyt_test` AVD) against a test hub
   (`LOY_DATA_DIR=<scratch> ~/loy-studio/.venv/bin/python app/server.py --port 18431 --strict-port`;
   the emulator reaches `10.0.2.2:18431`). Feed the loop from a temp DB with fake notifications
   (never the user's real store in screenshots), add the card with
   `POST /api/desk/admin/displays/<id>/layout`, and check the banner and the card.
3. Real Mac (only with the user): they grant LOY Studio Full Disk Access, tick one app, send
   themselves a test message, and check it reaches the A17. Ad-hoc signed builds may need Full
   Disk Access allowed again after each update.
4. Update `docs/desk-os.md` (the `notifications` field, the rule, the card) and
   `mobile/android/desk/README.md`.

## Rules

- Commits under the user's git identity only: no `Co-Authored-By`, no "Generated with" lines.
  `feat(desk-os): …` for Python/web, `feat(desk): …` for Android.
- Never install, reinstall or force-stop LOY Studio on the user's phone without asking. Use the
  emulator. Never grant permissions or change system settings yourself.
- Don't change Kotlin (1.9.25), AGP, Compose versions, minSdk or `capacitor.settings.gradle`.
  No new libraries (`sqlite3` and `plistlib` are in the Python standard library).
- Never commit real notification content, user paths, BLE addresses or secrets.
- Respect `CLAUDE.md` hardware rules (LED slots, `swnd = 1`, graceful BLE disconnect, no OTA).
- If a step can't be done as written, stop and say so; don't invent a different design.
- At the end report: what works (commands and results), screenshots of the banner and the card,
  what wasn't checked (the real Mac store, the A17), and the commit list.

---
