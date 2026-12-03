# ADR-001: Authenticated Local TLS, Trust Establishment & Security Core

- **Date:** 2026-12-02 (Updated after P0 Conditional Approval)
- **Status:** Approved (with authenticated trust-establishment requirements)
- **Context:** `app/server.py` (`desktop_app.py:96`) serves `/api/desk/ws` and `/api/desk/join*` over plaintext `http://`/`ws://`, and Android `network_security_config.xml:5` permits all cleartext traffic. Expanding remote Mac control (Flip5 developer tasks, system actions) over plaintext LAN exposes pairing tokens and commands to passive sniffing and active MITM.

---

## 1. Decision: Local Hub TLS Identity

1. **Key & Certificate Generation:** On first startup with `LOY_NEXTGEN_TLS=1` (or PR 1A security core enabled), the Mac hub generates an ECDSA P-256 private key and self-signed X.509 certificate stored in `~/Library/Application Support/LOY Studio/tls/` (`hub.key` with `0o600`, `hub.crt` with `0o644`), valid for **397 days** (Apple/browser max leaf lifetime) with SANs for `localhost`, `127.0.0.1`, `::1`, local hostname `.local`, and active LAN IP.
2. **SPKI Fingerprint:** The canonical host identity is `spki_sha256` = Base64-encoded `SHA-256` of the certificate's SubjectPublicKeyInfo (DER).
3. **Zero Plaintext Control Fallback:** All Next-Gen v1 control operations (`command.request`, scope grants, token rotation) require an authenticated TLS (`wss://` / `https://`) session. Plaintext HTTP/WS requests attempting v1 commands are **unconditionally rejected** (`tls_required` / `downgrade_rejected`).

---

## 2. Authenticated Initial Trust Establishment (No Blind Network TOFU)

**Invariant:** A client MUST NEVER trust a certificate fingerprint received solely through unauthenticated mDNS (`_loystudio._tcp`) or an unverified network response.

### Primary Mechanism: Out-of-Band QR Verification
1. The Mac Studio displays a pairing QR code encoding:
   `loy-pair://v1?host=<ip>&port=<tls_port>&spki=<spki_sha256>&nonce=<128-bit-b64url>&exp=<unix_ts>`
2. The Android client scans the QR out-of-band (visual channel), extracts `spki`, and connects over TLS **pinning the TLS peer's SPKI against the QR-provided `spki`**. Any MITM cert mismatch aborts the handshake before sending `nonce` or device metadata.
3. The Mac owner explicitly clicks **Allow** and selects the device's capability scopes (e.g., Info vs. Scoped Control).

### Fallback Mechanism: Out-of-Band Cryptographically Bound 6-Digit SAS (and PAKE Evaluation)
When QR scanning is unavailable (e.g., headless screen or browser):
1. Client connects over TLS, observes the peer certificate's `observed_spki`, and initiates `POST /api/desk/join` with a fresh client random `client_nonce` (128-bit).
2. Hub generates `join_id` and `server_nonce` (128-bit) and computes a **Short Authentication String (SAS)** bound to the hub's actual SPKI:
   `sas_code = digits6(HMAC-SHA256(key=join_id, msg=spki_sha256 || client_nonce || server_nonce))`
3. **Both** the Mac and the joining device independently compute `sas_code` from their view of `spki_sha256`, `join_id`, `client_nonce`, and `server_nonce`, and display it side-by-side.
4. Because `sas_code` commits to `spki_sha256`, an active LAN MITM substituting its own certificate produces a **different 6-digit code** on the device than on the Mac; the user rejects the mismatch and the join fails closed.
5. **PAKE Evaluation (SPAKE2+):** Pure-Python + Kotlin SPAKE2+ was evaluated as an alternative. Out-of-band QR + SPKI-bound SAS achieves equivalent MITM resistance with **zero new cryptographic runtime dependencies** (stdlib `hmac`/`hashlib` + `cryptography`/TLS peer cert), while keeping the protocol slot open for SPAKE2+ if password-only zero-display pairing is ever needed.

---

## 3. Lifecycle: Renewal, Identity Changes, Revocation, Replay & Downgrade

| Lifecycle Event | Required Behavior |
| :--- | :--- |
| **Certificate Renewal** | Within 30 days of expiry, hub generates a replacement key/cert (`next_spki`) and broadcasts `host.cert_rotation {next_spki, effective_at}` over already-authenticated `wss://` channels. Paired clients dual-pin `(current_spki, next_spki)` until rotation completes, then drop the old pin. |
| **Host Identity Change** | If a hub presents an unknown `spki_sha256` (e.g., new Mac or deleted `tls/` dir), clients **fail closed** (`Host identity changed — re-pair required`), refuse to send tokens or commands, and require explicit local re-pairing. |
| **Token Revocation & Rotation** | Each device has a unique `device_id` and 32-byte random token stored as `SHA-256(token)` on the hub and in Android Keystore-backed encrypted storage on the phone. Revoking a device immediately closes its WS (`4003`), deletes its `tokenHash`, and rejects all subsequent requests. Token rotation issues a new token over the active authenticated `wss://` link with atomic hash replacement. |
| **Replay Protection** | Every `command.request` includes `request_id` (UUID), `issued_at`, `expires_at` (≤15s), `context_revision`, and typed `args`. The hub maintains a bounded durable idempotency ledger keyed by `(device_id, request_id)` storing `payload_hash` and status. Retries with identical hash return cached status; differing hash returns `409 idempotency_conflict`; expired timestamps return `400 command_expired`. |
| **Downgrade Prevention** | Protocol version is negotiated in `hello {versions: [1, 0]}` over TLS. v1 commands are refused on plaintext connections and on v0 sessions. Clients paired for v1 pin `require_tls = true` per hub and refuse silent downgrade to `ws://`. |
| **Migration (v4.6 → Next-Gen)** | Before mutating `desk_os.json`, create `desk_os.json.v4.bak` (`0o600`). Preserve existing `displays`, `scenes`, `customScenes`, `sceneLedMap`, `rules`, `layouts`, and `deck`. Assign conservative default scopes (`browser` → `["read.room_safe"]`; existing `android` → `["read.personal", "control.scene"]`, requiring explicit Mac grant for `control.deck` / `developer.task.run`). Existing phones require one-time authenticated TLS trust confirmation before using v1 control. |

---

## 4. Secure Browser / PWA / TV Compatibility

- **No Insecure Bypass:** Browsers, PWAs, and TVs (`/display`) NEVER bypass authentication or command authorization.
- **Read-Only Default:** Browser/TV displays default to `scopes = ["read.room_safe"]` and `privacy_class = "room_safe"` (stripping private calendar titles, notification bodies/senders, and developer logs server-side).
- **TLS Compatibility:** The Mac hub serves `/display` over `https://` using the local hub certificate (with a guided one-click local trust note in Studio Settings). Legacy localhost-only Mac UI (`127.0.0.1`) remains bound to loopback and never exposes LAN control without TLS + device auth.
