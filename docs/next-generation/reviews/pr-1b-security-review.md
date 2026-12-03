# PR 1B Security Review & Implementation Report — Android Security Client

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p1-android-security` (stacked on PR 1A `168241b`, uncommitted)
- **Feature Flag / Rollout:** Secure pairing (QR / SPKI-bound SAS) is opt-in; existing plaintext pairings are preserved as legacy read-only/unpromoted connections until explicitly re-paired. Secure mode is **NOT** enabled by default.

---

## 1. Implementation Summary

1. **Keystore-Backed Credential Storage (`SecureVault.kt`, `Prefs.kt`, Backup Exclusions):**
   - Uses standard Android Keystore AES-256-GCM (`KeyGenParameterSpec`, `AES/GCM/NoPadding`, random 12-byte IV, 128-bit GCM tag — zero custom cryptography, zero deprecated dependencies).
   - Protects `hubToken`, `savedHubs` (tokens + SPKI pins + `requireTls`), and `meetingAiApiKey` inside dedicated `desk_panel_secrets.xml`, excluded from Android cloud backup and device transfer via `data_extraction_rules.xml` (API 31+) and `full_backup_content.xml` (API 26–30).
   - Safe, idempotent migration deletes plaintext keys from `desk_panel.xml` **only after** encrypted write and round-trip decrypt verification succeed.
   - Handles `KeyPermanentlyInvalidatedException` / Keystore unavailability cleanly by surfacing `VaultHealth.Unavailable` → `HubClient.Link.MigrationRequired` without crashing or silently falling back to plaintext.
   - Preserves all non-sensitive user preferences (`city`, `hour12`, `appearance`, `standbyMode`, `standbyPages`, `focusMinutes`, `notes`, etc.) untouched.

2. **Secure WSS Client & SPKI Pinning (`TlsPinning.kt`, `HubClient.kt`):**
   - Extends existing `HubClient` (no duplicate connection manager).
   - Strict `X509TrustManager` + `HostnameVerifier` verifying leaf certificate SPKI `SHA-256` against authenticated pinned set (`setOfNotNull(spkiPin, nextSpkiPin)`). **Never** trusts arbitrary certificates, **never** bypasses verification, **never** silently downgrades a `requireTls=true` hub to `http://`/`ws://`.
   - Supports `loy-pair://v1` out-of-band QR pairing (`joinWithQrUri`) and SPKI-bound 6-digit SAS fallback (`joinWithSas`), `hello` v1 negotiation, `hello.ack` capability sync, `host.cert_rotation` dual-pinning, and `session_revoked` / `4003` immediate credential wipe & `Link.Revoked` state.
   - Certificate mismatch / host identity change stops automatic reconnect and surfaces `Link.CertMismatch` / `Link.HostIdentityChanged`.

3. **Native Compose Pairing & Capability-Aware UI (`SecurePairingSection.kt`, `SettingsScreen.kt`, `HubCapabilities.kt`):**
   - Track 01 semantic tokens, responsive phone/tablet portrait & landscape layout (zero device-model hardcoding).
   - Explicit native UI cards for every security state: `Connected (TLS Pinned / Legacy LAN)` + server-granted capability pills, `Waiting for approval (SPKI-bound SAS)`, `CertMismatch`, `HostIdentityChanged`, `PairingExpired`, `Revoked`, `MigrationRequired`, and `Offline`.

---

## 2. Verification & Test Evidence

| Suite | Command | Result |
| :--- | :--- | :--- |
| **Python Full Suite** | `.venv/bin/pytest -q tests/` | **139 passed, 0 failed, 0 skipped** (`12.77s`) |
| **Android `:desk` Unit + Live WSS Integration** | `./gradlew -Dorg.gradle.java.home=.../openjdk-22.0.2/Contents/Home :desk:testDebugUnitTest --no-daemon --rerun-tasks` | **68 passed, 0 failed, 0 skipped** (19 suites — 61 baseline + 7 new security & live WSS tests) |
| **Android `:intelligence` Unit Tests** | Same JDK 22 override, `:intelligence:testDebugUnitTest` | **7 passed, 0 failed, 0 skipped** (1 suite) |
| **Real Live WSS Handshake (`TlsPinningAndLiveWssTest`)** | Live ECDSA P-256 `SSLServerSocket` (RFC 6455 over TLS 1.2+) ↔ OkHttp `TlsPinning.buildPinnedOkHttpClient()` | **Passed:** genuine pin connects & exchanges `hello.ack`; mismatched pin aborts with `PinMismatchException` (`certificate_unknown` TLS fatal alert); dual-pin renewal succeeds; `probePeerSpkiForSas` matches cert SPKI; `SpkiSas` matches Python PR 1A vector `203635` |
| **Pre-existing `:app` Failure Investigation** | `AlertRendererTest > framesMatchTheMac` (`AlertRendererTest.kt:26`) | **Root cause confirmed (not a PR 1A/1B regression):** `AlertRenderer.kt:71-74` still draws old pre-Track-01 text offsets (`y=38/49/43`, `WHITE`) while `mobile/test/fixtures/alerts_golden.json` reflects Track 01 borderless Mac frames (`y=41/52/46`, `_PAL["fg"]`). Left untouched per instructions. |

---

## 3. Visual Evidence & Remaining Blockers

- **Visual Reference (Simulated):** [prototypes/pr-1b-pairing-states.html](file://$HOME/loy-studio/docs/next-generation/prototypes/pr-1b-pairing-states.html) — clearly labeled simulated visual reference matching `SecurePairingSection.kt` Track 01 states.
- **Final PR 1B Security Review Verification:**
  - AES-256-GCM authenticated encryption verified with randomized IV + explicit ciphertext bit-flip tamper test (`ciphertextTamperingFailsAuthenticationSafely`).
  - `host.cert_rotation` restricted to already-authenticated `Link.Connected(secure=true)` sessions with monotonic `rotation_seq` anti-replay guard.
  - `HubCapabilities` enforced in `HubClient.tap()`, `HubClient.signal()`, and `HubClient.admin()` across Control Deck, StandBy, Scene, and RemoteScreen controls (while server remains authoritative).
  - **QR Pairing Distinction:** PR 1B implements `PairingQrUri` parsing, validation, manual URI entry, and SPKI-bound SAS fallback; live Android camera QR scanning is explicitly tracked as a follow-up enhancement.
- **Physical Device Validation (Scoped to PR 1C):**
  - Live Mac↔Android `wss://` pairing, reconnect, revocation, cert mismatch, migration, and real SM-A175F / Flip5 screenshots require binding the live TLS listener on the Mac (`F-09`) and installing the debug APK in **PR 1C**.
  - Camera QR scanner integration (ML Kit / ZXing) is currently text/URI paste + SAS fallback to avoid adding third-party camera SDK dependencies in PR 1B; can be added cleanly as an optional enhancement in PR 1C.
- **Migration & Rollback:**
  - Existing plaintext `hubToken` / `savedHubs` / `meetingAiApiKey` migrate automatically on first launch into `desk_panel_secrets.xml` (excluded from backups), preserving `requireTls = false` for legacy hubs.
  - Rollback: reverting PR 1B keeps non-sensitive preferences intact; users simply re-pair via standard LAN join.
