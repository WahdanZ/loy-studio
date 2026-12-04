# Local Automation & Integrations (Privacy-First, Opt-In)

LOY Studio binds to `127.0.0.1:18420` by default (localhost-only). New headless installs serve **HTTPS**; the examples below use `http://`, which is what the `--lan` gateway LaunchAgent (`--http`) serves. See [HTTP or HTTPS](#5-http-or-https-upgrade-note). When started with `--lan`, all non-localhost API/WebSocket calls require the local pairing token (`X-LOY-Token: <token>` from `app/.pairing_token`). Never expose port `18420` to the public internet.

## 1. Local REST API (curl / Shell Scripts)

```bash
# Turn display on / off (from Mac)
curl -X POST http://127.0.0.1:18420/api/control \
  -H "Content-Type: application/json" \
  -d '{"action":"power","on":true}'

# Set brightness to 10/15
curl -X POST http://127.0.0.1:18420/api/control \
  -H "Content-Type: application/json" \
  -d '{"action":"brightness","level":10}'

# Send a Focus / Meeting status card
curl -X POST http://127.0.0.1:18420/api/widget_frame \
  -H "Content-Type: application/json" \
  -d '{"kind":"focus","title":"IN MEETING","subtitle":"ON CALL","accent":"#ef4444","send":true}'

# Switch to stored hardware slot 2
curl -X POST http://127.0.0.1:18420/api/control \
  -H "Content-Type: application/json" \
  -d '{"action":"dispatch_slot","slot":2}'
```

From another device on your local Wi-Fi (when `--lan` is enabled), add `-H "X-LOY-Token: $(cat app/.pairing_token)"`.

## 2. macOS Shortcuts & Focus Mode Automation

1. Open **Shortcuts** on macOS.
2. Add **Get Contents of URL**:
   - URL: `http://127.0.0.1:18420/api/widget_frame`
   - Method: `POST`
   - Request Body (JSON): `{"kind":"focus","title":"DEEP WORK","subtitle":"FOCUS MODE","accent":"#3b82f6","send":true}`
3. Bind to a keyboard shortcut or Focus Mode trigger.

## 3. Home Assistant (`rest_command`)

Add to Home Assistant `configuration.yaml` (replace `<MAC_LAN_IP>` and `<PAIRING_TOKEN>`):

```yaml
rest_command:
  loy_power_on:
    url: "http://<MAC_LAN_IP>:18420/api/control"
    method: POST
    headers:
      Content-Type: "application/json"
      X-LOY-Token: "<PAIRING_TOKEN>"
    payload: '{"action":"power","on":true}'
  loy_notify_text:
    url: "http://<MAC_LAN_IP>:18420/api/send_text"
    method: POST
    headers:
      Content-Type: "application/json"
      X-LOY-Token: "<PAIRING_TOKEN>"
    payload: '{"text":"{{ message }}","color":"#38bdf8","scroll":"left"}'
```

## 4. Optional Launch at Login (macOS LaunchAgent)

```bash
./macos/loy_ctl.sh install-login
```

The LaunchAgent starts the gateway with `--lan --http`, so the `http://` examples above work as they are.

## 5. HTTP or HTTPS (upgrade note)

- `app/server.py` with no scheme flag serves **HTTPS** with the hub's own certificate (`<data dir>/tls/hub.crt`). This is the default for new installs, and the Desk displays, Deck Studio and developer actions need it.
- `--http` serves plain HTTP. Features that need TLS (Desk display pairing, actions, Deck Studio, developer tasks) are off.
- **Upgrading an existing `--lan` gateway:** a gateway that already has saved settings but no hub certificate stays on HTTP after the upgrade, so Home Assistant and Shortcuts automations keep working. It prints a note at startup.

To switch an existing gateway to HTTPS:

1. Start it once with `--https` (or remove `--http` from `~/Library/LaunchAgents/com.loystudio.gateway.plist` and reload it with `launchctl unload` / `launchctl load`). The hub creates `tls/hub.crt`.
2. Change every automation URL from `http://` to `https://`.
3. Trust the hub certificate in each client: `curl --cacert app/tls/hub.crt ...`; in Home Assistant add `hub.crt` to the host's trusted certificates (`verify_ssl: false` also works but no longer checks the hub's identity); on macOS Shortcuts add `hub.crt` to the login keychain and trust it.

Once `tls/hub.crt` exists, the server stays on HTTPS unless you start it with `--http`.
