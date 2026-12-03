# PR 1C Security Review & Consolidated P1 Security Completion Report

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p1-security-integration` (stacked on PR 1A `168241b` and PR 1B `b282619`, uncommitted)
- **Feature Flags:** `LOY_NEXTGEN_TLS=0`, `LOY_NEXTGEN_SECURITY=0`, `LOY_NEXTGEN_ACTIONS=0` (**OFF by default**).

---

## 1. PR 1C Implementation Summary & Real Production Bug Caught

1. **Production HTTPS/WSS Listener Integration (Resolving F-09):**
   - `app/server.py`: `create_app()` initializes `HubTlsIdentity` + `SSLContext` (`DESK_TLS_ID_KEY`, `DESK_TLS_CTX_KEY`) when `LOY_NEXTGEN_TLS=1` and fails closed if TLS setup fails. `main()` and `desktop_app.py:_run_server_thread()` bind `web.TCPSite(..., ssl_context=ssl_ctx)` with **no parallel unsecured LAN endpoint**.
   - Bonjour mDNS (`_desk_mdns_start`) advertises `tls=1` TXT record alongside `path=/display`; `handle_desk_admin_state` reports `tlsEnabled` and `https://` `lanUrl`; `handle_desk_admin_pairing_qr` returns both `loy-pair://v1?...` URI and inline PNG `qrDataUrl`.
2. **Real Production Bug Discovered & Fixed (`truststore` + `aiohttp` Server TLS — Race-Free):**
   - Running the real production E2E HTTPS/WSS test after `test_desktop_app.py` revealed that `desktop_app.py:29` (`truststore.inject_into_ssl()`) replaces `ssl.SSLContext` with a client-only wrapper that breaks `aiohttp` server TLS sockets (`ServerDisconnectedError`), and setting `.minimum_version` / `.verify_mode` / `.check_hostname` on an `_original_SSLContext` instance triggers `RecursionError` in `ssl.py` `super(SSLContext, SSLContext)`.
   - Fixed cleanly without any global SSL monkeypatching or race conditions in `app/security_core/tls.py` via `_new_openssl_context()` and `build_local_client_ssl_context()`: uses `truststore._api._original_SSLContext` directly and sets C-level `_ssl._SSLContext.{minimum_version,verify_mode,check_hostname}.__set__(ctx, ...)` without ever calling `truststore.extract_from_ssl()` or mutating `ssl.SSLContext`. Unrelated HTTPS clients continue using `truststore` untouched.
3. **Desktop Loopback Clients TLS Integration (`desktop_app.py` & `macos/menubar_app.py`):**
   - Updated `desktop_app.py` (`_run_server_thread`, `_post_local_async`, `_status_line`, `_install_macos_menubar`, `_sync_scene_checks`, `main`) and `macos/menubar_app.py` (`_local_endpoint`, `_post`, `_get`) to use `https://127.0.0.1:<port>` with `build_local_client_ssl_context(cert_path)` (`CERT_REQUIRED`, `check_hostname=True`, trusting ONLY the generated local hub certificate) when `LOY_NEXTGEN_TLS=1`, and to preserve legacy `http://` when disabled.
   - No unverified SSL context or disabled cert validation is used anywhere. Verified by `test_desktop_loopback_clients_secure_and_legacy_modes` (including fail-closed check when `ssl_ctx=None` and multi-threaded concurrency check under active `truststore.inject_into_ssl()`).
4. **Deferred / Pending Scope (Honestly Tracked):**
   - **Android Camera QR Scanning:** Deferred to a future UX polish PR; QR URI paste/intent + SPKI-bound SAS verification is implemented and tested.
   - **Physical Hardware Validation:** Galaxy A17, Z Flip5, and 64×64 LED were disconnected (`adb devices -l` showed only `emulator-5554 offline`). Hardware validation remains **Pending** in `docs/next-generation/device-validation.md`; all `LOY_NEXTGEN_*` flags remain **OFF by default**.

---

## 2. Browser, PWA, Smart TV, E-Ink & Android Host Compatibility Strategy

Because browsers, Smart TVs, and PWAs cannot implement native Android SPKI pinning, they follow a strict least-privilege compatibility model with **zero plaintext privileged-control fallback**:

| Client Surface | Transport & Trust Model | Allowed Capabilities | Status |
| :--- | :--- | :--- | :---: |
| **Native Android (`LOY Desk`)** | `https://` + `wss://` with out-of-band QR / SPKI-bound SAS + strict OkHttp SPKI pinning (`TlsPinning.kt`) + Keystore vault | Full server-authorized scopes (`read.personal`, `control.scene`, `control.deck`, `developer.task.run`, `admin.remote`) | **Supported (PR 1B/1C)** |
| **Desktop Mac Studio UI** | Loopback `127.0.0.1` only (never exposed unauthenticated to LAN) | Loopback admin (`/api/desk/admin/*`) | **Supported** |
| **Browser `/display` & PWA** | `https://` + `wss://` using the hub's local certificate (user accepts local hub cert once in browser or installs local hub root cert on personal Mac/iPad) | Defaults strictly to `read.room_safe` (`privacy_class = room_safe`); zero private calendar titles, zero notification bodies, zero privileged Mac commands | **Supported (Read-Only Room-Safe)** |
| **Smart TV Browser** | `https://` + `wss://` read-only display token (or isolated local read-only display profile); never granted `control.deck` or `developer.task.run` | Strictly `read.room_safe` (clock, generic schedule, ambient status only) | **Restricted (Read-Only Room-Safe)** |
| **Future E-Ink Display** | Authenticated `https://` pull or hub-pushed static render over local TLS | Strictly `read.room_safe` / slow-refresh static agenda | **Deferred (P9)** |
| **Android Host Mode (`HostServer.kt`)** | Existing NanoHTTPD local phone-hosted hub remains supported for Mac-off fallback; TLS server cert support on Android Host is deferred until after Mac P1 rollout | Phone-local scenes/timers/layouts only (never Mac commands) | **Temporarily Legacy-Only (Mac-Off Fallback)** |

---

## 3. Reproducible Java Toolchain & Pre-Existing `AlertRendererTest` Corrective Plan

- **Reproducible Java Toolchain:** The Gradle build failed previously because `~/.gradle/gradle.properties` pinned `org.gradle.java.home` to JBR 17 while `@capacitor/android` compiles with `JavaVersion.VERSION_21`. Standardize on **JDK 21 LTS** (or OpenJDK 22 via `-Dorg.gradle.java.home` / Gradle Java Toolchain `JavaLanguageVersion.of(21)` in CI & developer docs) rather than machine-specific paths.
- **Separate Corrective Change for `AlertRendererTest > framesMatchTheMac` (Not Mixed Into PR 1C):**
  - **Confirmed Root Cause:** `mobile/android/app/src/main/java/io/github/wahdanz/loystudio/protocol/AlertRenderer.kt:71-74` still renders pre-Track-01 text offsets (`y=38/49/43`, `WHITE=(255,255,255)`), whereas `mobile/test/fixtures/alerts_golden.json` was regenerated from Track 01 `app/smart_features.py:546-555` (`y=41/52/46`, `_PAL["fg"]`, `3x5` fallback for `>9` chars).
  - **Corrective Plan:** Open a small, isolated follow-up PR updating `AlertRenderer.kt` to match Track 01 `render_notification_frames()` coordinates/colors (without touching `alerts_golden.json`), then verify all 24 `:app:testDebugUnitTest` cases pass.

---

## 4. Consolidated P1 Security Completion Report (PR 1A + PR 1B + PR 1C)

- **PR 1A (`168241b`):** Mac hub TLS identity, QR URI + single-use nonces, SPKI-bound SAS, per-IP rate limiting, least-privilege scopes, `room_safe` server-side projection, allowlisted `ActionRegistry`, SQLite `IdempotencyLedger`, fail-closed `CommandRouter`, all 8 feature-flag combinations tested.
- **PR 1B (`b282619`):** Android Keystore AES-256-GCM `SecureVault`, idempotent migration, Android backup exclusions, `TlsPinning` + live ECDSA P-256 `wss://` handshake test, `HubCapabilities` enforcement across `HubClient`, native Track 01 Compose pairing & security state UI.
- **PR 1C (current uncommitted branch):** Production HTTPS/WSS `TCPSite` binding in `app/server.py` & `desktop_app.py` (resolving **F-09**), `truststore` server-TLS compatibility fix, production E2E HTTPS/WSS lifecycle test (`tests/test_p1c_e2e_tls.py`), migration/rollback runbook, and browser/TV/E-Ink compatibility strategy.
- **Remaining Gates Before Enabling Secure Mode by Default:**
  1. Execute physical Galaxy A17 (`SM-A175F`), Z Flip5, and 64×64 LED E2E checklist in `docs/next-generation/device-validation.md` and capture real device screenshots.
  2. Optional: add Android camera QR scanner widget alongside existing URI entry + SAS pairing.

---

## 5. Complete Test Evidence

- **Python Full Suite (`.venv/bin/pytest -q tests/`):** **141 passed, 0 failed, 0 skipped** (125 baseline + 14 PR 1A + 2 PR 1C tests: full production HTTPS/WSS E2E lifecycle + desktop loopback secure/legacy & race-free `truststore` concurrency regression tests).
- **Syntax Checks:** `py_compile` (`desktop_app.py`, `macos/menubar_app.py`, `app/security_core/tls.py`, `app/server.py`) → **0 errors**.
- **Android `:desk`:** **69 passed, 0 failed, 0 skipped** (19 suites, including GCM tamper test & real live `wss://` handshake).
- **Android `:intelligence`:** **7 passed, 0 failed, 0 skipped** (1 suite).
- **Android `:app`:** **23 passed, 1 pre-existing failure** (`AlertRendererTest > framesMatchTheMac`, root cause documented above).
