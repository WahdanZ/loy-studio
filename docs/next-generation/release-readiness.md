# LOY Studio `v5.0.0-rc.1` — Release Readiness Report & Go / No-Go Decision

- **Date:** 2026-12-03
- **Candidate Branch:** `feat/nextgen-p8-release-stabilization` (stacked on P0–P7, uncommitted)
- **Baseline:** `main` @ `d089df3` (`v4.6.0`)

---

## Executive Recommendation: **NO-GO for Public General Release / CONDITIONAL GO for Internal RC Testing**

### Why **CONDITIONAL GO** for Internal RC (`LOY Next` isolated environment)
- **Software & Security Core Ready:** All **197 Python regression tests**, **13/13 desktop JS syntax checks**, and **all 4 Android Gradle unit test suites** (`:app:testProdDebugUnitTest`, `:app:testNextgenDebugUnitTest`, `:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest`) pass with zero failures.
- **High-Severity Code Blockers Resolved:** **RB-04** (Android/Mac LED golden parity) and **RB-07** (Android backup exclusions for `desk_panel_next.xml` and `desk_panel_secrets_next.xml`) are resolved and regression-tested.
- **Zero Impact on Stable Installation:** Production defaults remain `legacy` (all `LOY_NEXTGEN_*` OFF), `~/Library/Application Support/LOY Studio` and Android `io.github.wahdanz.loystudio` are untouched, and non-destructive migration + rollback (`app/migration.py`) is verified.

### Why **NO-GO** for Public General Release (Mandatory Open Blockers)
Per the Release Acceptance Criteria (*"No unresolved critical or high-severity release-blocking defects; supported hardware workflows demonstrated"*), **3 High-severity physical hardware blockers** remain **Open**:
1. **RB-01 (High — Open):** Physical Samsung Galaxy A17 (`SM-A175F`) Information Display pairing and E2E validation not yet executed (device not connected).
2. **RB-02 (High — Open):** Physical 64×64 BLE LED panel hardware validation not yet executed (`BleTransport.scan(timeout=8.0)` found `0` devices; panel offline/out of range).
3. **RB-03 (High — Partial):** Remaining physical Galaxy Z Flip5 acceptance items (cert rotation, mid-session revocation, live `NotificationListenerService` source-dismiss, Flip5 P6C Assistant overlay/PTT UI, and multi-device concurrent sync across A17 + Flip5 + LED) remain pending device availability/unlock.
4. **Release Signing & Notarization (Required for Public Distribution):** `dist/v5.0.0-rc.1/` contains debug-signed Android APK and unsigned macOS source tarball; Apple Developer ID signing/notarization and Android release keystore signing have not yet been executed (no signing credentials invented).

---

## Consolidated Technical Audit Findings (P0–P7 Diff: 277 Files, +31,911 / -247)

| Severity | Finding | Status | Resolution |
| :---: | :--- | :---: | :--- |
| **High** | **RB-07:** Isolated `LOY Next` prefs/vault (`desk_panel_next.xml`, `desk_panel_secrets_next.xml`) missing from Android backup exclusion XMLs | **Resolved (P8)** | Added explicit `<exclude>` rules in `data_extraction_rules.xml` & `full_backup_content.xml` + automated test in `test_p8_release_stabilization.py`. |
| **Medium** | **RB-04:** Pre-existing Android `AlertRendererTest > framesMatchTheMac` Track 01 mismatch | **Resolved (P7)** | Aligned `AlertRenderer.kt` to Mac Track 01; both `prod` and `nextgen` pass with untouched golden JSON. |
| **Medium** | 15 internal `LOY_NEXTGEN_*` / `LOY_EXPERIMENTAL_*` env vars lacked a coherent release profile | **Resolved (P8)** | Added `app/release_config.py` (`legacy` default, `nextgen_rc` standard + optional local intelligence, experimental strictly opt-in). |
| **Medium** | No automated v4.6 → v5.0 migration/rollback tool stripping legacy plaintext credentials | **Resolved (P8)** | Added `app/migration.py` with token stripping, `requiresRepairing=True`, timestamped backup, and verified rollback. |
| **Low** | `aiohttp` `NotAppKeyWarning` on 3 legacy background task keys in `app/server.py:5470-5472` | **Tracked** | Non-functional deprecation warning; safe to clean up post-RC. |
| **Low** | Untracked `LOY-Studio-Handoff/` and compiled binary `macos/loy_touchbar_bridge` in local working tree | **Contained** | Strictly excluded from git commits and RC tarballs. |

---

## Release Candidate Artifacts (`dist/v5.0.0-rc.1/`)

| Artifact | Size | SHA-256 | Signing Status |
| :--- | ---: | :--- | :--- |
| `loy-next-5.0.0-rc.1-android-debug.apk` | 140 MB | `3f012dd2951ee075309809c7d34c262220d492b965172c14a067701123f9a348` | Debug-signed RC (release keystore required for Play/public release) |
| `loy-studio-5.0.0-rc.1-macos-src.tar.gz` | 1.2 MB | `b0aaf252621720181ccd2a2f80d9d406fa6a6492f25e5bc423dc5a539b053013` | Unsigned source archive (Apple Developer ID + notarization required for `.dmg`/`.app` release) |
| `SHA256SUMS.txt` | 209 B | Verified via `shasum -a 256` | Reproducible |
