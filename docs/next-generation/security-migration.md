# Security Migration & Rollback Guide (v4.6 → Next-Generation P1)

- **Applies To:** PR 1A (`168241b`), PR 1B (`b282619`), PR 1C (`feat/nextgen-p1-security-integration`)
- **Default State:** All Next-Gen security flags (`LOY_NEXTGEN_SECURITY`, `LOY_NEXTGEN_ACTIONS`, `LOY_NEXTGEN_TLS`) remain **OFF (`0`) by default** until physical-device acceptance criteria are met and rollout is explicitly approved.

---

## 1. What Is Preserved Across Migration

| Asset | Storage Location | Migration Behavior |
| :--- | :--- | :--- |
| **Desk scenes, custom scenes, LED GIF mappings** | `desk_os.json` | Preserved untouched (`schemaVersion: 2`); automatic `desk_os.json.v4.bak` (`0o600`) created before first write |
| **Per-display layouts & automation rules** | `desk_os.json`, `work_schedule.json`, `smart_config.json` | Preserved untouched |
| **Built-in clocks, 52 GIFs & user art** | `gifs/`, `app/user_gifs/`, `local_library.json` | Preserved untouched |
| **BLE 64×64 LED panel (`swnd=1`, Slot 1↔2/3)** | `protocol/`, `app/server.py` | Preserved untouched |
| **Android non-sensitive preferences & StandBy** | `desk_panel.xml` | Preserved untouched (`city`, `hour12`, `appearance`, `standbyMode`, `standbyPages`, `focusMinutes`, `notes`) |
| **Android sensitive credentials** | `desk_panel.xml` → `desk_panel_secrets.xml` (Keystore AES-256-GCM) | Migrated idempotently on launch; plaintext keys deleted **only after** encrypted write + round-trip decrypt verify; `desk_panel_secrets.xml` excluded from Android cloud backup & device transfer |
| **Offline Local AI (Sherpa-ONNX)** | `mobile/android/intelligence/` | Preserved untouched |

---

## 2. Re-Pairing & Trust Upgrade Rules

1. **No Silent Promotion:** An existing plaintext (`http://`/`ws://`) pairing NEVER automatically becomes a trusted secure (`https://`/`wss://`) connection. Migrated legacy hubs retain `requireTls = false` and `spkiPin = null`.
2. **Conservative Scope Assignment:** On Mac migration (`LOY_NEXTGEN_SECURITY=1`), existing `browser` displays default to `["read.room_safe"]`; existing `android` displays default to `["read.personal", "control.scene"]`. Privileged scopes (`control.deck`, `developer.task.run`) must be explicitly granted on the Mac.
3. **Authenticated Re-Pairing (When Enabling TLS):**
   - Mac displays a pairing QR code (`GET /api/desk/admin/pairing-qr`) committing to `spki_sha256` + single-use `pairNonce` + 120s `exp`.
   - Android pairs via **Secure QR** (or **Secure SAS** fallback verifying the SPKI-bound 6-digit code side-by-side).
   - Once paired with `requireTls = true`, Android refuses silent downgrade to `ws://`.

---

## 3. Rollback Procedure (Zero Plaintext Downgrade)

1. **Disable Flags on Mac:** Unset or set `LOY_NEXTGEN_SECURITY=0`, `LOY_NEXTGEN_ACTIONS=0`, `LOY_NEXTGEN_TLS=0` and restart LOY Studio.
2. **Optional Schema Restore:** If reverting to an older binary, restore `desk_os.json.v4.bak` → `desk_os.json` (`0o600`).
3. **Android Behavior on Rollback:**
   - Securely paired (`requireTls = true`) hubs will **not** silently fall back to plaintext; `HubClient` surfaces `MigrationRequired` and requires the user to explicitly tap **Forget old pairing** before re-pairing over legacy LAN.
   - Non-sensitive Android settings, StandBy, BLE, and offline transcription remain 100% intact.
