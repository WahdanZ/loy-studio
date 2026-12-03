# PR-8 Review — Release Stabilization & Production Readiness (`v5.0.0-rc.1`)

- **Branch:** `feat/nextgen-p8-release-stabilization` (stacked on P7 `eca35c6`, **uncommitted** awaiting approval)
- **Go / No-Go Verdict:** **NO-GO for Public General Release / CONDITIONAL GO for Internal RC Testing** (see `docs/next-generation/release-readiness.md`).

## Summary of P8 Stabilization Work
1. **Consolidated Audit (`277 files, +31,911 / -247` vs `v4.6.0`):** Inventoried all 15 feature flags, verified zero TV/E-Ink/new-feature creep, confirmed zero critical/high code security defects.
2. **Resolved RB-07 (Android Backup Exclusions):** Added `<exclude>` rules for `desk_panel_next.xml` and `desk_panel_secrets_next.xml` in `data_extraction_rules.xml` & `full_backup_content.xml`, verified by `test_rb07_android_backup_exclusions_cover_stable_and_nextgen_vaults`.
3. **Confirmed RB-04 Resolved:** Both `prod` and `nextgen` Android variants pass `AlertRendererTest > framesMatchTheMac` with untouched `alerts_golden.json`.
4. **Coherent Release Config (`app/release_config.py`):** Clean `legacy` (default OFF) vs `nextgen_rc` profiles; experimental flags (`LOY_EXPERIMENTAL_NATIVE_TOUCHBAR`, `LOY_EXPERIMENTAL_DEVICE_SCHEDULE`) never auto-enabled.
5. **Safe Migration & Rollback (`app/migration.py`):** Verified synthetic v4.6 → v5.0 migration preserving layouts/GIFs/workspaces while stripping legacy tokens/passwords, refusing in-place overwrite, creating timestamped backups, and rolling back cleanly.
6. **Reproducible RC Artifacts (`dist/v5.0.0-rc.1/`):** Built `loy-next-5.0.0-rc.1-android-debug.apk` (`140 MB`), `loy-studio-5.0.0-rc.1-macos-src.tar.gz` (`1.2 MB`), and `SHA256SUMS.txt` (honestly labeled debug/unsigned; no signing credentials invented).
7. **Complete Automated Test Matrix:** **197 Python tests passed**, **13/13 desktop JS files passed**, **all 4 Android Gradle unit suites (`prod`, `nextgen`, `:desk`, `:intelligence`) passed**.
8. **Honest Open Hardware Blockers:** **RB-01** (Galaxy A17), **RB-02** (64×64 BLE LED), **RB-03** (remaining Flip5 physical acceptance matrix), and **RB-06** (Camera QR scanner) remain explicitly **Open** until physical hardware is connected and tested.
