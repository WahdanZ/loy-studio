# PR 2C Plan — Intelligent Developer Workspace (`dev.tests.run`)

- **Branch:** `feat/nextgen-p2-developer-workspace` (stacked on PR 2B `12eb61b`, **uncommitted**, awaiting review)
- **Feature Flag:** `LOY_NEXTGEN_DEV_TASKS=0` (**OFF by default**; fails closed unless `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_TLS=1`, and `LOY_NEXTGEN_ACTIONS=1` are also enabled)
- **Primary ADR:** [ADR-005-trusted-tasks.md](adrs/ADR-005-trusted-tasks.md)

---

## Architecture Delivered

1. **Generic Local Trusted Workspace Registry (`app/actions/workspaces.py`):**
   - Persisted to `DATA_DIR/workspaces.json` (`0o600`), loopback-admin editable only.
   - Validates `pubspec.yaml`, discovers FVM (`.fvmrc` / `.fvm/fvm_config.json`) and executable Flutter SDK binaries, requires explicit `trusted=True` approval before execution, and redacts all local filesystem paths from remote/event payloads.
2. **Safe Flutter Task Runner (`app/actions/dev_runner.py`):**
   - Executes fixed argument-vector `[flutter_bin, "test", "--machine"]` (`shell=False`, `start_new_session=True`, scrubbed env).
   - Rejects arbitrary CLI flags/paths from remote clients, enforces single-flight concurrency per workspace, bounded timeout, and safe process-group cancellation (`SIGTERM` → `SIGKILL` targeting ONLY the LOY-started `pgid`).
   - Parses Flutter NDJSON machine output into structured counts (`passed`, `failed`, `skipped`, `progress_pct`, `duration_ms`) without storing or streaming raw stdout/stderr.
3. **Full Cross-Surface Integration:**
   - **Context Engine (`IntegrationActionProvider`):** Enables `dev.tests.run` only when Android Studio profile is active, a trusted valid workspace is selected (prompting workspace selector when ambiguous), no conflicting task is running, and the display holds `developer.task.run`. Flips to `dev.tests.cancel` while running.
   - **Android Control Deck (`AdaptiveTouchBarView.kt`) & Information Surface (`StandByDeveloperPage`):** Displays trusted workspace, ambiguous workspace selector, live progress bar/counts, result summary, and cancel control on any supported Android device (not hardcoded to A17 or Flip5).
   - **Unified Events, Notifications & LED:** Emits correlated `developer.task.started` / `completed` / `failed` / `cancelled` events, generates low-priority pass / attention-priority fail LOY notifications, and triggers non-destructive temporary LED alerts (`ALERT_SLOT = 3`, respecting meeting/call holds so prior scenes/clocks/GIFs restore automatically).
   - **Desktop UI (`app/static/automations.js`):** Loopback workspace registration, explicit trust approval/revocation, active workspace selection, live task status & cancel inside the existing Automations view.
