# PR 1A Independent Security Review — P1 Security & Action Core (Mac Hub)

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p1-security-core` (uncommitted working tree on top of `main` @ `d089df3`)
- **Scope Reviewed:**
  - `app/security_core/{__init__,tls,scopes,pairing}.py`
  - `app/actions/{__init__,registry}.py`
  - `app/desk_os.py` & `app/server.py` (complete `git diff`)
  - `tests/test_p1_security_core.py`
  - `docs/next-generation/{threat-model.md,adrs/ADR-001-transport-auth.md,adrs/ADR-005-trusted-tasks.md,pr-1a-plan.md}`
- **Feature Flags:** `LOY_NEXTGEN_SECURITY=0`, `LOY_NEXTGEN_ACTIONS=0`, `LOY_NEXTGEN_TLS=0` (all **OFF by default**).

---

## 1. Implementation Summary & Architecture Compliance

PR 1A introduces the Mac-side P1 security primitives as additive modules without modifying existing `app/security.py` imports, BLE transport (`swnd=1`, Slot 1↔2/3), or legacy v4.6 behavior when flags are off:
- **TLS & Trust Establishment (`app/security_core/tls.py`):** ECDSA P-256 self-signed cert (`0o600` private key, 397-day validity, SANs), SPKI `SHA-256` fingerprint, TLS 1.2+ `SSLContext`, 30-day renewal check, out-of-band `loy-pair://v1` QR URI, and `HMAC-SHA256` SPKI-bound 6-digit SAS.
- **Scopes & Privacy Projection (`app/security_core/scopes.py`):** Least-privilege scopes, `room_safe` vs `personal` server-side redaction prior to JSON serialization, and `desk_os.json` v1→v2 migration with `0o600` `.v4.bak` backup.
- **Pairing Rate Limiter (`app/security_core/pairing.py`):** Bounded sliding-window per-IP throttle + token redaction helper.
- **Action Registry & Command Router (`app/actions/registry.py`):** Allowlist-only semantic actions (rejecting `shell`, `bash`, `exec`, `keystroke`, `agent.approve`), SQLite WAL bounded `IdempotencyLedger` with `payload_hash` conflict rejection and crash-recovery `unknown` transition, and fail-closed `CommandRouter`.

**Compliance Verdict:** Compliant with ADR-001, ADR-005, and `threat-model.md` **after fixing all 8 Critical/High findings below**.

---

## 2. Security Findings & Resolutions

| ID | Severity | Location | Finding & Reproduction | Resolution (Applied in PR 1A) | Status |
| :--- | :---: | :--- | :--- | :--- | :---: |
| **F-01** | **Critical** | `app/desk_os.py:300,1045`, `app/server.py:4648` | **Unvalidated / Replayable QR `pairNonce`:** `pairing_qr_payload()` generated a QR `nonce` but never stored or consumed it; `/api/desk/join` ignored `pairNonce`, allowing replay or bypassing QR trust. | Added bounded single-use `self._qr_nonces` store with expiry. `request_join()` atomically pops and validates `pairNonce`, rejecting unknown, expired, or replayed nonces (`400`). Verified by `test_qr_nonce_single_use_and_sas_downgrade_prevention`. | **Fixed & Verified** |
| **F-02** | **Critical** | `app/desk_os.py:1032`, `app/server.py:4689` | **Active WS Survives Token Rotation / Revocation:** `rotate_display_token()` updated `tokenHash` without closing the active WS, and `handle_desk_ws` never re-checked the device's `tokenHash` on subsequent frames. | `rotate_display_token()` now closes and pops any active WS in `self.conns`. `handle_desk_ws` re-verifies device presence and `hmac.compare_digest(current.tokenHash, auth_token_hash)` on every frame, closing `4003` (`session_revoked`) on mismatch. | **Fixed & Verified** |
| **F-03** | **Critical** | `app/desk_os.py:1087,1243`, `app/server.py:4702` | **Plaintext Downgrade on `tap` and `admin`:** When `security_enabled=True` + `tls_spki` set, `command.request` required TLS, but `tap` (`scene`/`deck`/`media`/`led`) and `admin` still executed over plaintext `ws://`. | Passed `is_tls=bool(req.secure)` to `handle_tap` and `handle_admin`; in TLS security mode, plaintext privileged `tap` and `admin` messages are unconditionally rejected with `tls_required`. | **Fixed & Verified** |
| **F-04** | **High** | `app/desk_os.py:318` | **SAS Downgrade via Omitted `clientNonce`:** With `security_enabled=True` and `tls_spki` set, omitting `clientNonce` fell back to an unbound random 6-digit code, defeating MITM detection. | When `security_enabled and tls_spki`, `request_join()` now fails closed (`400`) unless a valid single-use `pairNonce` OR a `clientNonce` (≥16 chars) is supplied. | **Fixed & Verified** |
| **F-05** | **High** | `app/desk_os.py:390`, `app/server.py:4663` | **Unbound `GET /api/desk/join/{id}` Polling:** Any LAN host knowing/guessing a join ID could poll `join_status` from a different IP than the initiator. | `join_status()` now enforces `requester_ip == j["ip"]` in security mode, returning `{"status": "denied"}` without leaking or consuming the token on IP mismatch. | **Fixed & Verified** |
| **F-06** | **High** | `app/desk_os.py:888,1255` | **Read-Only `room_safe` Devices Could Spoof Meetings & Dismiss Alerts:** `handle_signal` and `handle_tap(kind="alert")` lacked scope checks, allowing a TV/browser to trigger `Meeting` scene or dismiss personal alerts. | Enforced `SCOPE_CONTROL_SCENE` on `handle_signal` and `SCOPE_READ_PERSONAL` on `tap(kind="alert")` when `security_enabled=True`. | **Fixed & Verified** |
| **F-07** | **High** | `app/desk_os.py:996,1087` | **`role="remote"` vs `admin.remote` Scope Desync:** Removing `admin.remote` via `set_display_scopes` left `role="remote"`, allowing continued `handle_admin` execution. | Synchronized `role` and `SCOPE_ADMIN_REMOTE` across `set_display_scopes`, `set_display_role`, and `handle_admin` (which now requires both). | **Fixed & Verified** |
| **F-08** | **High** | `app/actions/registry.py:325`, `app/server.py:4965` | **`context_revision` Silently Skipped When Provider Missing:** `create_app()` omitted `context_revision_fn`, and `CommandRouter` skipped the check when `None`. | `CommandRouter` now fails closed (`context_unavailable`) when `require_context_revision=True` and `context_revision_fn is None`; `create_app()` wires `context_revision_fn=lambda: desk.context_revision`. | **Fixed & Verified** |
| **F-09** | **Production Rollout Blocker** | `app/server.py:5039`, `desktop_app.py:96` | **Live TLS Listener Binding Deferred:** `ensure_hub_tls_identity()` and `build_ssl_context()` are implemented and tested, and `handle_desk_ws` checks `req.secure`, but `server.py:main()` and `desktop_app.py` do not yet bind a live HTTPS/WSS `TCPSite`. | Reclassified as a **Production Rollout Blocker**. Production feature flags remain disabled until live WSS listener binding and Android E2E integration pass physical-device testing in PR 1C. | **Open (Production Rollout Blocker — PR 1C)** |
| **F-10** | **Medium** | `app/security_core/pairing.py:26` | **Unbounded Rate-Limiter Map Growth:** High-volume spoofed-IP join attempts could grow `_hits` dict unboundedly. | Added `MAX_TRACKED_IPS = 512` stale-eviction cap in `PairingRateLimiter`. | **Fixed** |
| **F-11** | **Low** | `app/desk_os.py:287` | **SQLite Ledger Connection Not Closed on Shutdown:** `IdempotencyLedger` stayed open across `DeskOS.stop()`. | Closed `command_router.ledger` cleanly in `DeskOS.stop()`. | **Fixed** |
| **F-12** | **Low** | `app/security_core/tls.py:100` | **OpenSSL CLI Version Assumption:** `-addext` requires OpenSSL ≥ 1.1.1 (verified `OpenSSL 4.1.0` on target Mac). | Documented requirement; fails closed with clear `RuntimeError` if `openssl` is missing. | **Accepted / Documented** |

---

## 3. Verification & Test Evidence

| Suite | Command | Exact Result |
| :--- | :--- | :--- |
| **Python Full Suite** | `.venv/bin/pytest -q tests/` | **137 passed, 0 failed, 0 skipped** (`8.93s` — 125 baseline + 12 PR 1A security/negative/migration tests) |
| **Python & JS Syntax** | `py_compile` (8 modules) + `node --check app/static/*.js` | **0 errors** |
| **Android `:desk` Baseline** | `./gradlew -Dorg.gradle.java.home=.../openjdk-22.0.2/Contents/Home :desk:testDebugUnitTest --no-daemon --rerun-tasks` | **61 passed, 0 failed, 0 skipped** (17 suites) |
| **Android `:intelligence` Baseline** | Same JDK 22 override, `:intelligence:testDebugUnitTest` | **7 passed, 0 failed, 0 skipped** (1 suite) |
| **Android `:app` Baseline** | Same JDK 22 override, `:app:testDebugUnitTest` | **23 passed, 1 pre-existing failure, 0 skipped** (`AlertRendererTest > framesMatchTheMac` at `AlertRendererTest.kt:26` on `main @ d089df3` — Track 01 LED golden mismatch, NOT a PR 1A regression) |

---

## 4. Migration Behavior & Rollback

- **Migration:** On first load with `LOY_NEXTGEN_SECURITY=1`, `desk_os.json` is atomically backed up to `desk_os.json.v4.bak` (`0o600`), upgraded to `schemaVersion: 2`, preserves all displays/tokens/scenes/rules/layouts/deck, and assigns conservative default scopes (`browser` → `read.room_safe`; `android` → `read.personal`, `control.scene`).
- **Rollback:** Keep or reset `LOY_NEXTGEN_SECURITY=0`, `LOY_NEXTGEN_ACTIONS=0`, `LOY_NEXTGEN_TLS=0` (default). Restore `desk_os.json.v4.bak` if reverting schema. Rollback disables all P1+ commands completely; it never downgrades P1+ actions to plaintext.

---

## 5. Production-Readiness Assessment

- **PR 1A Merge/Commit Readiness:** **READY** (feature-flagged OFF by default, all Critical/High review findings fixed and covered by adversarial negative tests, 137/137 Python tests passing).
- **Enabling Secure Mode by Default:** **NOT YET READY** — blocked until **PR 1B (Android Security Client)** and **PR 1C (End-to-End TLS Listener + Physical Galaxy A17 / Flip5 Validation + Browser/TV Strategy)** are completed and verified on hardware.
