# Security & Privacy Threat Model

- **Baseline Audited:** `main` @ `d089df3` (`v4.6.0`, 2026-12-02)
- **Scope:** Local-first Mac Hub (`app/server.py`, `app/desk_os.py`, `app/desk_hub.py`, `app/security.py`), Android clients (`HubClient.kt`, `Prefs.kt`, `LoyNotificationListener.kt`, `HostServer.kt`), Browser/TV (`/display`), and 64×64 BLE LED panel.
- **Security Release Gate:** No expanded remote Mac control (P4/P5) may ship until P1 transport encryption, device scopes, idempotency, and negative tests are verified on physical Mac + Android hardware.

---

## 1. Assets & Trust Boundaries

1. **Mac Host Authority:** Ability to run registered developer tasks, open apps/URLs, run Shortcuts, control audio/media, and read local calendar / Claude Code session metadata.
2. **Device Credentials:** Per-device pairing tokens (`desk_os.json` `tokenHash`, Android `Prefs.kt` `hubToken` / `savedHubs`), LAN password hash (`.lan_auth.json`), optional AI API keys.
3. **Private User Data:** Calendar meeting titles, Android notification titles/senders, active workspace/repo names, live audio/transcriptions.
4. **Trust Boundaries:**
   - **Loopback (`127.0.0.1`):** Mac owner admin UI & menu bar (`/api/desk/admin/*`).
   - **Trusted Scoped Control Device (e.g., Flip5):** Authenticated, encrypted LAN client explicitly granted `control.deck` / `developer.task.run` scopes.
   - **Information Display (e.g., A17):** Authenticated, encrypted LAN client granted `read.personal` / `control.scene` (no privileged Mac actions by default).
   - **Shared / Room Surface (TV, Browser `/display`, 64×64 LED):** `room.safe` projection only — zero private calendar titles, zero notification bodies/senders, zero privileged actions.
   - **Untrusted LAN / mDNS:** Any other host on the Wi-Fi network; mDNS `_loystudio._tcp` is **discovery only, never trust**.

---

## 2. Threat Matrix & Required Mitigations

| # | Threat | Current Repo State (`d089df3`) | Required Mitigation (P1–P5) | Verification Test |
| :--- | :--- | :--- | :--- | :--- |
| **T1** | **LAN Eavesdropping / MITM / Rogue Hub** | **Vulnerable:** `/api/desk/ws` and `/api/desk/join` use plaintext HTTP/WS (`desktop_app.py:96`, `HubClient.kt:84`, `network_security_config.xml:5`). | Generate local hub TLS identity (ECDSA P-256 self-signed cert in `~/Library/Application Support/LOY Studio/tls/`, `0o600`). Serve `https://` + `wss://`. Display cert SHA-256 short fingerprint during 6-digit pairing; Android pins SPKI fingerprint per hub. Reject plaintext control endpoints. | Invalid/mismatched cert test; plaintext downgrade rejection test |
| **T2** | **Pairing Brute Force / Token Theft** | **Partial:** 6-digit code, 120s TTL, max 5 pending (`desk_os.py:259`), SHA-256 `tokenHash` on Mac, but **no per-IP join rate limit** and **plaintext `SharedPreferences` + `allowBackup="true"`** on Android (`Prefs.kt:63`, `AndroidManifest.xml:7`). | Add per-IP rate limiting on `/api/desk/join*`; store Android tokens in Keystore-backed encrypted prefs; set `allowBackup="false"` (or explicit `dataExtractionRules` excluding tokens); redact tokens from all logs; support instant per-device revocation + token rotation. | Brute-force 429 test; revoked token immediate WS close (`4003`); log redaction assertion |
| **T3** | **Role Escalation / TV Executing Mac Commands** | **Vulnerable:** `handle_tap` (`desk_os.py:1052-1088`) allows any paired display (`role="display"`, including browsers/TVs) to execute `deck`, `media`, `scene`, and `led` taps. | Introduce server-side per-device `scopes: set[str]` derived from authenticated device record (never client-claimed). Default browser/TV to `["read.room_safe"]`; A17 to `["read.personal", "control.scene"]`; Flip5 to explicitly granted `["read.personal", "control.scene", "control.deck", "developer.task.run"]`. Hub rejects unauthorized `command.request` with `403 / scope_denied`. | Adversarial scope test: TV/A17 sending `dev.tests.run` or `deck` denied |
| **T4** | **Replay / Reconnect Duplicate Execution** | **Vulnerable:** `handle_tap` has no `request_id`, `expires_at`, or idempotency record. Reconnect or retry could double-execute. | Every `command.request` carries `request_id` (UUID), `issued_at`, `expires_at` (≤15s), `context_revision`, and typed `args`. Hub persists bounded idempotency ledger keyed by `(device_id, request_id)` with SHA-256 `payload_hash`. Same ID + same hash returns cached status; same ID + different hash returns conflict; expired returns denied. Crash recovery marks in-flight tasks `unknown` (never auto-replayed). | Duplicate request test, payload-conflict test, expired command test, reconnect-no-rerun test |
| **T5** | **Command / Path Injection** | **Good baseline:** `desk_hub.py:227` uses `subprocess` argv lists without shell. Must be preserved as new developer actions are added. | Semantic `action_id` allowlist only. Registered workspaces live in Mac-owned local config with canonicalized `Path.resolve()`. Tasks execute fixed executable + validated argument array (`shell=False`), scrubbed environment, timeout, and output cap. Never accept executable paths, arbitrary flags, or shell strings from displays. | Fuzz tests with `../`, `; rm -rf`, `$(...)`, null bytes, unregistered `workspace_id` |
| **T6** | **Stale Context / Wrong-App Execution** | **Missing:** No `context_revision` check on commands. | Hub increments monotonic `context_revision` on every foreground app / profile change. `command.request` includes client's `context_revision`; hub re-checks active bundle ID + action availability immediately before execution. Mismatch returns `stale_context` (no silent fallback to wrong app). | App-switch-during-tap race test |
| **T7** | **Private Data Leakage on Shared Surfaces** | **Vulnerable:** `state_msg()` (`desk_os.py:492-493`) sends Mac calendar titles (`meeting`, `agenda`) to every display including browsers/TVs. | Server-side privacy projection before JSON serialization: `room.safe` strips calendar titles (replaces with `"Scheduled event"`), strips notification senders/bodies, strips repo/branch names, and strips raw terminal output. Unknown privacy class defaults to `private`. | Wire-level assertion that encoded TV/LED payloads contain zero private strings |
| **T8** | **AX Permission Misuse / Arbitrary UI Automation** | **Not yet implemented.** | Opt-in only; curated known action mappings only (never forward arbitrary AX actions or raw keystrokes from remote clients). Revalidate target process & enabled state right before invocation; degrade cleanly if permission revoked. | Revoked AX permission test → action visibly disabled |
| **T9** | **AI Agent Auto-Approval Abuse** | **Good baseline:** `claude_sessions` is read-only. | Maintain strict read-only status + optional "Open session window" action. **Never** add remote approve/deny macros for Claude Code / Codex tool permissions or broad filesystem access. | Negative test ensuring no `agent.approve` action exists in registry |
| **T10** | **DoS / Resource Exhaustion** | **Partial:** WS `max_msg_size=64KB` (`server.py:4643`), `WsFrameLimiter` on Android Host. | Enforce per-device command rate limits, max 1 concurrent task per workspace, bounded event/notification queues, bounded output summaries, and safe degraded mode. | Oversize payload, burst flood, and concurrent task rejection tests |

---

## 3. Migration & Rollback Strategy (No Unsafe Plaintext Downgrade)

1. **Backup before migration:** On first P1 startup, copy `desk_os.json` → `desk_os.json.v4.bak` (`0o600`).
2. **Schema migration (`desk_os.json` v1 → v2):**
   - Preserve existing `displays`, `deck`, `scenes`, `customScenes`, `sceneLedMap`, `rules`, `layouts`.
   - Assign conservative default scopes to existing displays (`android` → `["read.personal", "control.scene", "control.deck"]` only if explicitly confirmed or re-scoped; `browser` → `["read.room_safe"]`).
   - Require one-time local re-pair (or explicit TLS fingerprint trust confirmation on the phone) to enable the new `wss://` control channel.
3. **Rollback:**
   - Feature flag `LOY_NEXTGEN_ACTIONS=0` disables all P1+ typed actions and falls back to read-only display sync + existing BLE/StandBy.
   - **Invariant:** Rollback NEVER re-enables unauthenticated or plaintext remote command execution for P1+ developer/system actions.
