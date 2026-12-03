# PR-8 Plan — Release Stabilization & Production Readiness (`v5.0.0-rc.1`)

- **Branch:** `feat/nextgen-p8-release-stabilization` (stacked on P7 `eca35c6`, **uncommitted** awaiting review)
- **Feature Freeze:** Strictly enforced — zero TV, E-Ink, new AI features, new integrations, or extra display modes.
- **Target Version:** `v5.0.0-rc.1` (incremented from stable `v4.6.0` @ `main d089df3`).

## Stabilization Scope
1. **Consolidated Audit (`277 files changed, +31,911 / -247` vs `v4.6.0`):** Audit all 15 feature flags, security boundaries, lifecycle cleanup, persistence, and dead/duplicate code.
2. **Release Blocker Reconciliation (`release-blockers.md`):**
   - **Close RB-07:** Add explicit `<exclude>` rules for `desk_panel_next.xml` and `desk_panel_secrets_next.xml` in `data_extraction_rules.xml` and `full_backup_content.xml`, verified by automated XML assertions.
   - **Confirm RB-04 Resolved:** Both `prod` and `nextgen` Android variants pass `AlertRendererTest > framesMatchTheMac` with untouched golden fixtures.
   - **Honest Physical Hardware Accounting:** Keep **RB-01** (physical Galaxy A17), **RB-02** (physical 64×64 BLE LED), **RB-03** (full Flip5/multi-device physical acceptance matrix), and **RB-06** (Camera QR scanner) explicitly **Open** until physical hardware is connected and tested.
3. **Coherent Release Configuration (`app/release_config.py`):** Group 15 internal flags into `legacy` (production default, all OFF), `nextgen_rc` (9 standard flags), optional local intelligence (4 flags), and strictly opt-in experimental (2 flags, never auto-enabled).
4. **Safe Migration & Rollback (`app/migration.py`):** Non-destructive v4.6 → v5.0 migration preserving user layouts, clocks, GIFs, automations, and workspaces while stripping legacy plaintext credentials, requiring secure TLS/SAS re-pairing, creating timestamped backups, and supporting verified rollback.
5. **Reproducible RC Packaging (`dist/v5.0.0-rc.1/`):** Android `nextgen` debug RC APK + macOS source tarball + SHA-256 checksums + honest signing/notarization requirements.
6. **Final Test Matrix & Go/No-Go Decision:** Run full Python, JS, and Android (`prod`, `nextgen`, `:desk`, `:intelligence`) suites and produce an honest release-readiness report.
