# LOY Studio Next-Generation — Release Blockers

- **Updated:** 2026-12-03 (`feat/nextgen-p8-release-stabilization`)
- **Policy:** Do not enable `LOY_NEXTGEN_*` flags globally by default or merge to `main` until all **Release-Blocking** items below are resolved.

---

## 1. Release-Blocking Hardware & Verification Gates

| ID | Blocker | Severity | Current Status | Resolution Path |
| :--- | :--- | :---: | :--- | :--- |
| **RB-01** | **Physical Samsung Galaxy A17 (`SM-A175F`) E2E Validation** | High | **Open** | Pair isolated `LOY Next` on physical A17 over pinned TLS/WSS; verify StandBy portrait/landscape, Deck Studio sync, Notifications, and cold-restart persistence. |
| **RB-02** | **Physical 64×64 BLE LED Panel Hardware Regression** | High | **Open (Required for P8)** | Power on the 64×64 LED panel (disconnect from any other phone/app holding GATT, keep in Mac Bluetooth range), then connect and verify Slot 1↔2 Flash + Slot 3 RAM (`swnd=1`), P7 clocks/dev/agent/notif/focus/recording/ambient playback, measured BLE latency/throughput, brightness, interrupted uploads, reconnect restoration, and Android coexistence. |
| **RB-03** | **Full P1–P5 Acceptance Matrix on Physical Devices** | High | **Partial** | Core Flip5 flows passed (`device-validation.md`), but physical-device cert rotation, mid-session device revocation, live Android `NotificationListenerService` source-dismiss, and multi-device concurrent sync remain untested on hardware. |

---

## 2. Tracked Pre-Existing & Experimental Risks (Non-Blocking for Dev Checkpoints, Tracked for Release)

| ID | Item | Severity | Current Status | Notes |
| :--- | :--- | :---: | :--- | :--- |
| **RB-04** | **Pre-existing `:app` `AlertRendererTest > framesMatchTheMac` Failure** | Medium | **Resolved (P7)** | Fixed root cause in `AlertRenderer.kt` to match Track 01 Mac contract (`#E2E9ED`/`#60717E`, `y=41/52/46` + `42/53/47`, `FONT_3X5` for `> 9` chars) without modifying `alerts_golden.json`. `:app:testNextgenDebugUnitTest` now passes 100%. |
| **RB-05** | **Experimental Native macOS Touch Bar Private SPI Fragility** | Low (Isolated) | **Contained** | Uses private `DFRFoundation` / `SkyLight` SPIs; may break on future macOS updates. Strictly opt-in (`LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=0` by default, `--native-touchbar`), isolated behind `touchbar.native.{view,interact}` scopes, and gracefully falls back to `Semantic` mode on helper failure. |
| **RB-06** | **Android Camera QR Pairing Scanner** | Medium | **Deferred** | SPKI-bound SAS pairing is verified on physical Flip5; native camera QR scanner UI remains to be wired before general release. |
| **RB-07** | **Android Backup Exclusions for Isolated `LOY Next` Prefs & Vault** | High | **Resolved (P8)** | Added explicit `<exclude domain="sharedpref">` rules for `desk_panel_next.xml`, `desk_panel_secrets_next.xml`, and `desk_panel_secrets.xml` in `data_extraction_rules.xml` and `full_backup_content.xml`. Verified by `test_rb07_android_backup_exclusions_cover_stable_and_nextgen_vaults`. |
