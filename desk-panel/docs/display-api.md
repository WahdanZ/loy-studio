# Wi-Fi Display API (v1)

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

## Try it

```bash
curl http://192.168.1.20:8787/api/v1/info
curl -X POST http://192.168.1.20:8787/api/v1/pair -d '{"code":"339116","client":"my script"}'
curl -X POST http://192.168.1.20:8787/api/v1/mode -H "Authorization: Bearer <token>" -d '{"mode":"on_air"}'
```

## Adding a display in Desk Panel

Desk Panel is a client of this same API: **Settings › Displays › Add a display**, type the other
phone's address and code. From then on, every mode you tap goes to that phone too.

## Ideas for v2

Push instead of polling (a WebSocket or Server-Sent Events), text and image content (not only
modes), and discovery with mDNS (`_deskpanel._tcp`) so no one types an IP address.
