# LOY Studio Mobile (Capacitor)

iPhone / Android app that talks to the panel directly over BLE, with no Mac server.

## Status

| Step | State |
|---|---|
| 1. JS port of `protocol/` | ✅ done, byte-for-byte with Python (142 tests) |
| 2. Local `/api` layer so `app/static/` runs without the server | ⏳ next |
| 3. Capacitor iOS shell + real-panel test | ⏳ |
| 4. Android + Web Bluetooth PWA | ⏳ |

## Layout

- `protocol/`: zero-dependency ES modules (framing, commands, YSTP01 codec, decoder, transport)
- `protocol/adapters.js`: `CapacitorBleAdapter` (iOS/Android) and `WebBluetoothAdapter` (Chrome)
- `test/`: `node --test` suites; `fixtures/protocol_golden.json` comes from `tools/gen_js_fixtures.py`

## Commands

```bash
node --test mobile/test/
```

```bash
.venv/bin/python tools/gen_js_fixtures.py
```

Run the second command after any change to the Python `protocol/` package. CI fails if the fixtures are stale.

## Hardware rules carried over (CLAUDE.md)

- Stop-and-wait only (`swnd = 1`). The sliding-window profiles are refused by name.
- `buildFrame` refuses OTA `cmd_type 4`.
- A failed `connect()` disconnects before rethrowing.

## Known gaps vs Python

- **Text encoding:** non-ASCII characters in text programs become `?`. Python uses GB18030, which also encodes Chinese.
- **Image decoding:** this is left to the platform. Decode with canvas or `ImageDecoder`, then pass RGB frames to `framesToYstp01()`.
