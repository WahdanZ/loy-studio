# Wi-Fi Display API (v1)

> Phone-to-phone only. LOY Studio on the Mac now uses Desk OS instead (../../docs/desk-os.md).

Desk Panel can act as a **display** for other apps on the same Wi-Fi: LOY Studio on the Mac,
another Desk Panel phone, or a script. It is **off by default**. Turn it on in
**Settings › Wi-Fi display › Let other apps add this phone as a display**. Settings then shows the
address (for example `http://192.168.1.20:8787`) and a 6-digit pairing code.

- Port `8787`, plain HTTP, JSON.
- Pair once with the code to get a token. Every other call needs `Authorization: Bearer <token>`.
- The code changes after each pairing. 5 wrong codes in a minute → wait a minute (HTTP 429).
- The API never shares calendar data. It only reads and sets the phone's mode.
- Plain HTTP on a local network: use it on a Wi-Fi you trust. **Forget paired apps** in Settings
  removes every token.
- Call it from a server or app, not from a web page (no CORS).

## GET /api/v1/info

No token needed. Tells a hub what this display is.

```json
{"api":1,"app":"Desk Panel","version":"0.1.0","name":"Galaxy A17","kind":"android-phone",
 "modes":["coding","on_air","focus","break"]}
```

## POST /api/v1/pair

```json
{"code":"339116","client":"LOY Studio (Mac)"}
```

`200 {"token":"<64 hex>","name":"Galaxy A17","api":1}`, `403` wrong code, `429` too many tries.

## GET /api/v1/status

```json
{"name":"Galaxy A17","mode":"on_air","modeLabel":"ON AIR"}
```

`mode` is `null` when no mode is set.

## POST /api/v1/mode

```json
{"mode":"break"}
```

`mode` is one of the ids from `/info`, or `null` to clear. Returns the new status. `400` for an
unknown mode, `401` without a valid token.

## For a hub: layout, feed and events

LOY Studio on the Mac uses these to run the phone as one of its displays
(`app/desk_hub.py`). All need the token.

### POST /api/v1/layout

Which cards the phone shows, and the Control deck buttons.

```json
{"cards": ["clock", "mode", "meeting", "mac_stats", "deck"],
 "deck": [{"id": "mute_mic", "label": "Mic", "emoji": "🎙"}]}
```

`cards` is a list of ids from `/info` (`cards`), or `null` to go back to the phone's own layout.
Pages with no card turned on are hidden. A deck button has only an id, a label and an emoji: what
it does stays on the hub.

### POST /api/v1/feed

Data for the Mac cards. Pushed every few seconds; after 60 s without a feed the cards say the
Mac is offline.

```json
{"hub": "MacBook Pro",
 "stats": {"cpu": 12, "ram": 61, "battery": 80, "charging": true, "diskFreeGb": 120},
 "music": {"app": "Spotify", "title": "…", "artist": "…", "playing": true},
 "sessions": [{"project": "desk-panel", "branch": "feat/desk-panel", "status": "working",
               "detail": "Bash", "minutesAgo": 0}]}
```

`status` is `working`, `waiting` or `idle`. Sessions carry no message content.

### GET /api/v1/events?wait=25

Long poll: waits up to `wait` seconds (max 25) for taps on the phone, then returns them.

```json
{"events": [
  {"type": "deck", "id": "mute_mic", "at": 1764320000000},
  {"type": "media", "action": "playpause", "at": 1764320000000},
  {"type": "mode", "mode": "on_air", "auto": true, "at": 1764320000000}
]}
```

- `deck`: a Control deck button, by id.
- `media`: Mac music, `playpause`, `next` or `previous`.
- `mode`: the phone picked a mode (a tap, the focus timer, or `auto: true` when a meeting starts
  or ends). The hub follows on the LED panel and the other displays.

Taps are kept only while a hub is polling (the last poll was under a minute ago) and for at most
30 s, so an old tap never runs later.

## Try it

```bash
curl http://192.168.1.20:8787/api/v1/info
curl -X POST http://192.168.1.20:8787/api/v1/pair -d '{"code":"339116","client":"my script"}'
curl -X POST http://192.168.1.20:8787/api/v1/mode -H "Authorization: Bearer <token>" -d '{"mode":"on_air"}'
```

## Adding a display in Desk Panel

Desk Panel is a client of this same API: **Settings › Displays › Add a display**, type the other
phone's address and code. From then on, every mode you tap goes to that phone too.

## QR code

With the Wi-Fi display on, Settings also shows a QR code: `deskpanel://add?u=<address>&c=<code>&n=<name>`.
Another phone's camera opens it in Desk Panel, which asks before adding the display.

## Ideas for later

Discovery with mDNS (`_deskpanel._tcp`) so the Mac finds phones without an IP address, and text
or image content pushed to a display (not only modes and cards).
