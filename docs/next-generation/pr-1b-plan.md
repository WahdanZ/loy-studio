# PR 1B Implementation Plan — Android Security Client

- **Branch:** `feat/nextgen-p1-android-security` (stacked on PR 1A `168241b`)
- **Feature Flag / Rollout:** Secure pairing is opt-in via QR/SAS pairing; existing plaintext pairings are preserved as read-only/legacy until explicitly migrated via authenticated trust establishment (never silently promoted to trusted secure connections).

---

## 1. Exact File-by-File Plan

| File | Responsibility |
| :--- | :--- |
| `mobile/android/app/src/main/res/xml/data_extraction_rules.xml` | API 31+ backup rules excluding `desk_panel_secrets.xml` from cloud backup and device-to-device transfer |
| `mobile/android/app/src/main/res/xml/full_backup_content.xml` | API 26–30 backup rules excluding `desk_panel_secrets.xml` |
| `mobile/android/app/src/main/AndroidManifest.xml` | Reference `data_extraction_rules` and `full_backup_content` |
| `mobile/android/desk/src/main/java/io/github/wahdanz/deskpanel/security/SecureVault.kt` | Platform Android Keystore AES-256-GCM (`KeyGenParameterSpec`, `AES/GCM/NoPadding`, random 12-byte IV) with injectable `SecretCipher` for unit testing, idempotent plaintext→encrypted migration (deletes plaintext only after verified decrypt), and graceful `KeystoreUnavailable` / `KeyInvalidated` recovery |
| `mobile/android/desk/src/main/java/io/github/wahdanz/deskpanel/security/TlsPinning.kt` | `PairingQrUri` parser/validator, `SpkiSas` (`HMAC-SHA256` matching Python `app/security_core/tls.py`), `TlsPinning.spkiSha256()`, pinned `OkHttpClient` (`PinMismatchException`, dual-pinning for cert renewal, zero trust-all, zero plaintext downgrade) |
| `mobile/android/desk/src/main/java/io/github/wahdanz/deskpanel/hub/HubCapabilities.kt` | Server-authoritative capability flags parsed from `hello.ack` / `state.you.scopes` (generic for all phones & tablets) |
| `mobile/android/desk/src/main/java/io/github/wahdanz/deskpanel/data/Prefs.kt` | Delegate `hubToken`, `savedHubs` (with `spkiPin`, `nextSpkiPin`, `requireTls`), and `meetingAiApiKey` to `SecureVault`; preserve all non-sensitive preferences untouched |
| `mobile/android/desk/src/main/java/io/github/wahdanz/deskpanel/hub/HubClient.kt` | Extend existing client with `wss://` + SPKI pinning, `hello` v1 negotiation, `host.cert_rotation`, `session_revoked`, `joinWithQrUri()`, `joinWithSas()`, downgrade refusal, and explicit security `Link` states (`CertMismatch`, `HostIdentityChanged`, `PairingExpired`, `Revoked`, `MigrationRequired`) |
| `mobile/android/desk/src/main/java/io/github/wahdanz/deskpanel/ui/SecurePairingSection.kt` | Native Compose pairing & trust UI (Track 01 tokens, responsive phone/tablet portrait+landscape, QR/SAS pairing, explicit security state banners, capability badges) wired into `SettingsScreen.kt` |
| `mobile/android/desk/src/test/java/io/github/wahdanz/deskpanel/security/SecureVaultTest.kt` | Encryption, idempotent migration, plaintext deletion after verify, Keystore failure recovery, preference preservation |
| `mobile/android/desk/src/test/java/io/github/wahdanz/deskpanel/security/TlsPinningAndLiveWssTest.kt` | Real live `wss://` handshake against local ECDSA P-256 TLS server, pin match/mismatch, dual-pin cert renewal, downgrade rejection, QR/SAS cross-language verification, revocation, malformed JSON |

## 2. Trust Model (Aligned with ADR-001)
1. **No trust-all / no blind discovery trust:** mDNS `_loystudio._tcp` is discovery only.
2. **Authenticated trust establishment:**
   - **QR flow:** `loy-pair://v1` scanned out-of-band provides `spki` + single-use `nonce` + `exp`; `OkHttpClient` pins `spki` before sending any request.
   - **SAS fallback:** Client inspects peer TLS leaf SPKI, generates a 128-bit `clientNonce`, and computes the 6-digit `HMAC-SHA256` SAS bound to `(joinId, observedSpki, clientNonce, serverNonce)` for visual comparison with the Mac.
3. **Zero silent downgrade:** Once a hub is saved with `requireTls = true`, `HubClient` refuses `http://`/`ws://` connections.
4. **Explicit failure states:** Certificate mismatch, host identity change, expiry, revocation, and Keystore invalidation surface clear native banners requiring deliberate user action.
