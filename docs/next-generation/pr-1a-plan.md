# PR 1A Implementation Plan — P1 Security & Action Core (Mac Hub)

- **Branch:** `feat/nextgen-p1-security-core`
- **Base Commit:** `main` @ `d089df3` (`v4.6.0`)
- **Feature Flags (OFF by default):**
  - `LOY_NEXTGEN_SECURITY=0` (enables per-device scopes, `room_safe` privacy projection, v1 `hello` negotiation, `desk_os.json` v2 migration with backup)
  - `LOY_NEXTGEN_ACTIONS=0` (enables `command.request` / `command.result` router over TLS-only v1 sessions)
  - `LOY_NEXTGEN_TLS=0` (enables local ECDSA P-256 TLS cert generation + `https://`/`wss://` listener)

---

## 1. Exact File-by-File Plan

### New Additive Modules (Zero Existing Import Conflicts)
Note: `app/security.py` already exists; to avoid breaking existing `from app.security import ...` imports, new P1 modules live in `app/security_core/` and `app/actions/`.

| File | Responsibility |
| :--- | :--- |
| `app/security_core/__init__.py` | Public exports for TLS, scopes, privacy projection, and pairing rate-limiting |
| `app/security_core/tls.py` | Local ECDSA P-256 self-signed cert manager via system `openssl` (`hub.key` `0o600`, `hub.crt` `0o644`, 397-day validity, SANs), SPKI `SHA-256` fingerprint extraction, `ssl.SSLContext` (TLS 1.2+), renewal window check (30 days) + `next_spki` rotation support, out-of-band QR URI generator (`loy-pair://v1?...`), and SPKI-bound 6-digit SAS (`HMAC-SHA256`) computation |
| `app/security_core/scopes.py` | Canonical capability scopes (`read.room_safe`, `read.personal`, `control.scene`, `control.deck`, `developer.task.run`, `admin.remote`), privacy classes (`room_safe`, `personal`), conservative default scopes per device kind, `desk_os.json` v1 → v2 migration + atomic `desk_os.json.v4.bak` backup (`0o600`), and server-side `project_state_for_device()` redactor |
| `app/security_core/pairing.py` | `PairingRateLimiter` (per-IP join request throttling), SPKI-bound SAS verification helper, and log-redaction utility |
| `app/actions/__init__.py` | Public exports for action registry and command router |
| `app/actions/registry.py` | Typed `ActionSpec`, allowlist-only `ActionRegistry` (explicit scope, risk, parameter validator; rejects shell/agent-approval action IDs), `IdempotencyLedger` (SQLite WAL-backed bounded ledger keyed by `(device_id, request_id)` with `payload_hash` conflict detection and crash-recovery `unknown` marking), and `CommandRouter` enforcing TLS-only, scope, expiry (≤15s), `context_revision`, rate-limit, and idempotency |
| `tests/test_p1_security_core.py` | Comprehensive security, negative, migration, and rollback test suite |

### Minimal Feature-Flagged Integration in Existing Files
| File | Exact Scoped Change |
| :--- | :--- |
| `app/desk_os.py` | Add optional `security_enabled`, `actions_enabled`, `command_router`, `tls_spki` wiring (all defaulting to existing v4.6 behavior when flags are off); backup `desk_os.json` on v2 migration; enforce per-device `scopes` in `handle_tap` & `layout_msg` when enabled; apply `project_state_for_device` in `state_msg` when enabled; add `set_display_scopes`, `rotate_display_token`, `handle_command_request`, and `pairing_qr_payload` |
| `app/server.py` | Apply `PairingRateLimiter` to `handle_desk_join`; pass `req.secure` (`is_tls`) and protocol version negotiation (`hello.v`) in `handle_desk_ws`; route `command.request` to `desk.handle_command_request` (rejecting plaintext/v0 downgrade); add loopback-only admin endpoints `POST /api/desk/admin/displays/{id}/scopes`, `POST /api/desk/admin/displays/{id}/rotate_token`, and `GET /api/desk/admin/pairing-qr` |

---

## 2. Security Tests & Migration Acceptance Criteria

1. **Authenticated Trust Establishment:**
   - QR URI includes `spki`, `nonce`, and `exp`; rejects expired/tampered nonces.
   - SPKI-bound SAS computes identical 6-digit code when Mac and client observe the same `spki_sha256`, and a **different** 6-digit code if a MITM substitutes a different certificate.
2. **Transport & Downgrade Prevention:**
   - `command.request` over plaintext (`is_tls=False`) or legacy `v=0` session is unconditionally rejected (`tls_required` / `downgrade_rejected`).
   - TLS `SSLContext` enforces TLSv1.2+ and `hub.key` file mode is `0o600`.
3. **Least Privilege & Privacy Projection:**
   - Browser/TV (`read.room_safe`) receives redacted `meeting`/`agenda` (zero private titles on the wire) and zero `deck` actions.
   - Device without `control.deck` or `developer.task.run` is denied with `scope_denied`.
   - `ActionRegistry` refuses to register arbitrary shell or `agent.approve` actions.
4. **Replay, Idempotency & Context Races:**
   - Duplicate `(device_id, request_id)` with same payload returns cached result without re-executing handler.
   - Duplicate `(device_id, request_id)` with different payload returns `idempotency_conflict`.
   - Expired `expires_at` (>15s or in past) returns `command_expired`.
   - Mismatched `context_revision` returns `stale_context`.
   - In-flight command recovered after restart transitions to `unknown` (never auto-replayed).
5. **Revocation, Rotation & Rate Limiting:**
   - Revoking a device closes its active WS and denies subsequent tokens.
   - Rotating a token invalidates the previous token immediately.
   - Rapid `/api/desk/join` requests from one IP hit `429` rate limit.
6. **Migration Acceptance:**
   - Loading a v4.6 `desk_os.json` creates `desk_os.json.v4.bak` (`0o600`), preserves all `displays`, `scenes`, `customScenes`, `sceneLedMap`, `rules`, `layouts`, and `deck`, assigns conservative scopes (`browser` → `read.room_safe`; `android` → `read.personal`, `control.scene`), and passes all 125 existing Python tests untouched.

---

## 3. Rollback Strategy

- Setting `LOY_NEXTGEN_SECURITY=0`, `LOY_NEXTGEN_ACTIONS=0`, and `LOY_NEXTGEN_TLS=0` immediately disables all PR 1A behavior and restores v4.6.0 read-only/legacy Desk OS semantics.
- `desk_os.json.v4.bak` provides a 1-command restoration of pre-migration settings.
- **Invariant:** Rollback disables P1+ commands entirely; it NEVER falls back to unauthenticated or plaintext execution of P1+ commands.

---

## 4. Explicitly Out of Scope for PR 1A

- Android production code (`Prefs.kt` Keystore migration, `HubClient.kt` SPKI pinning, `network_security_config.xml`) — scheduled after Mac Hub security core approval.
- Pre-existing `:app` `AlertRendererTest > framesMatchTheMac` golden failure.
- P2 unified SQLite event log / Today timeline UI, `NSWorkspace` foreground observer, and Flutter `dev.tests.run` adapter (PR 1B).
- Flip5 Adaptive Deck UI, A17 Dev/Timeline UI, LED Slot 3 task signal (PR 1C).
- P3 Notifications (`LoyNotificationListener`), P4 AX fallback, P6 Portrait, P7 Studio UI, P8 Local Intelligence, P9 E-Ink.
