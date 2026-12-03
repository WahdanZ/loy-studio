# PR 1C Implementation Plan — End-to-End Security Integration

- **Branch:** `feat/nextgen-p1-security-integration` (stacked on PR 1B `b282619`)
- **Goal:** Wire the PR 1A TLS infrastructure into production `app/server.py` and `desktop_app.py` (resolving Production Rollout Blocker **F-09**), verify end-to-end against actual production `create_app()` + live HTTPS/WSS `TCPSite`, document browser/TV/PWA/E-Ink/Android-Host compatibility, document migration & rollback, and prepare the PR 2A proposal.
- **Default Flags:** `LOY_NEXTGEN_SECURITY=0`, `LOY_NEXTGEN_ACTIONS=0`, `LOY_NEXTGEN_TLS=0` remain **OFF by default** until explicit rollout approval.

## File-by-File Plan
| File | Scope |
| :--- | :--- |
| `app/server.py` | Bind `DESK_TLS_ID_KEY` & `DESK_TLS_CTX_KEY` in `create_app()` (fail closed if TLS init fails); pass `ssl_context` in `main()`; advertise `tls=1` in Bonjour mDNS TXT; expose `tlsEnabled` & `https://` `lanUrl` in `handle_desk_admin_state`; include optional `qrDataUrl` in `handle_desk_admin_pairing_qr` |
| `desktop_app.py` | Pass `ssl_context=app.get(DESK_TLS_CTX_KEY)` into `web.TCPSite` in `_run_server_thread` (never exposing a parallel unsecured LAN endpoint) |
| `tests/test_p1c_e2e_tls.py` | Production E2E TLS/WSS test suite booting real `create_app()` on live HTTPS/WSS `TCPSite` and testing fresh QR pairing, restart & host identity preservation, pin mismatch rejection, active WS revocation, replay/idempotency, read-only `room_safe` denial, live scope changes, and plaintext downgrade rejection |
| `docs/next-generation/security-migration.md` | Migration & rollback runbook preserving layouts, scenes, rules, BLE, clocks/GIFs, and offline intelligence |
| `docs/next-generation/device-validation.md` | Hardware validation checklist & truthful status (SM-A175F / Flip5 / LED) |
| `docs/next-generation/reviews/pr-1c-security-review.md` | PR 1C review + Consolidated P1 Completion Report + Browser/TV/PWA/E-Ink/Host compatibility strategy + Reproducible Java toolchain + AlertRendererTest corrective note |
| `docs/next-generation/pr-2a-proposal.md` | Concise PR 2A proposal (Unified Event Engine) — docs only |
