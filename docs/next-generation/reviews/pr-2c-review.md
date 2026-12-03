# PR 2C Review — Intelligent Developer Workspace, Real Flutter Benchmark & Next Milestone Proposal

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p2-developer-workspace` (stacked on PR 2B `12eb61b`, committed locally after final review fixes)
- **Feature Flag:** `LOY_NEXTGEN_DEV_TASKS=0` (**OFF by default**; fails closed unless `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_TLS=1`, `LOY_NEXTGEN_ACTIONS=1`; optionally enhances Context & Event engines when enabled)

---

## 0. Final PR 2C Review — Hardening Fixes & Verification Path Distinction

### Concrete Defects Found & Fixed
1. **Executable Substitution Guard (`app/actions/workspaces.py`):** Recorded `trusted_bin_sha256` at trust-approval time and verified it on every workspace fetch/run, failing closed with `executable_changed` if the Flutter binary is modified or substituted after approval.
2. **Mid-Run Trust & Scope Revocation (`app/server.py`, `app/desk_os.py`):** Revoking workspace trust (`POST /api/desk/admin/dev/workspaces/{id}/trust` with `trusted=false`) or revoking `developer.task.run` scope from the triggering display now immediately cancels any active running test task.
3. **Bounded Stdout Processing (`app/actions/dev_runner.py`):** Increased subprocess `StreamReader` line limit (`256 KB`), handled `LimitOverrunError`/`ValueError` gracefully without crashing, and capped parsed NDJSON lines (`50,000`) while continuing to drain stdout cleanly.
4. **Trust Boundary Documentation:** Explicitly documented in `developer-workspace.md` and desktop UI that Flutter tests execute trusted local project code under the Mac user account (not a sandbox).

### Honest Distinction of End-to-End Verification Paths
1. **Direct Flutter Runner (`DeveloperTaskRunner` + real `$HOME/fvm/default/bin/flutter test --machine`):** **Verified live** (`status=succeeded`, `passed=1`, `failed=0`, `3.4 ms` start, `7.50 s` total).
2. **Production Authenticated WSS `command.request` Path (`dev.tests.run` / `dev.tests.cancel`):** **Verified live** over pinned HTTPS/WSS (`tests/test_p2c_developer_workspace.py`: passing suite, failing suite, meeting-hold LED suppression, cancellation, timeout, idempotency, `room_safe` redaction).
3. **Android UI Trigger (`AdaptiveTouchBarView` + `StandByDeveloperPage`):** **Unit-tested & compiled (`:desk:testDebugUnitTest` BUILD SUCCESSFUL)**; live physical Android tap-to-run remains **Pending hardware**.
4. **Physical 64×64 LED Hardware Output:** **64×64 alert frame rendering verified in Python**; live BLE hardware flash remains **Pending hardware**.

---

## 1. Real Measured Flutter SDK E2E Performance (`MacBookPro18,3` / `macOS 26.0`)

Executed live via `DeveloperTaskRunner` against `$HOME/fvm/default/bin/flutter test --machine` on a real Flutter package (`loy_real_flutter_demo`):

| Metric | Measured Result | Notes |
| :--- | :---: | :--- |
| **Task Subprocess Start Latency** | **`3.4 ms`** | Time from `start_tests()` to `status="running"` (`asyncio.create_subprocess_exec`) |
| **Real Flutter Test Completion** | **`7,501 ms`** (`7.50 s`) | Real `flutter test --machine` cold compile + execute (`status=succeeded`, `passed=1`, `failed=0`, `exit_code=0`) |
| **Progress Emit Throttling** | `200 ms` floor | Prevents WS/EventStore flooding on large suites while keeping UI responsive |

---

## 2. Capability Matrix (Implemented vs. Deferred vs. OS-Restricted)

| Capability | Status | Notes |
| :--- | :---: | :--- |
| Generic local Flutter workspace registration, validation & FVM discovery | **Implemented** | Loopback-only, `0o600`, zero hardcoded paths |
| `dev.tests.run` & `dev.tests.cancel` with `flutter test --machine` | **Implemented** | Real Flutter SDK verified; single-flight; safe `pgid` cancellation |
| Context-aware `Run Tests` / `Cancel` & ambiguous workspace selector | **Implemented** | Connected to `IntegrationActionProvider` & `AdaptiveTouchBarView` |
| Glanceable StandBy Developer surface (works on any Android device) | **Implemented** | Shows workspace, progress, passed/failed counts, duration, summary |
| Correlated EventStore lifecycle, LOY notifications & LED ambient frames | **Implemented** | Meeting-hold respected; 64×64 LED frames verified; physical LED hardware pending |
| `dev.flutter.hot_reload` / Run / Debug / IDE plugin | **Deferred** | Explicitly marked `available=False` (`integration_required`); never simulated |
| Physical Galaxy A17 / Z Flip5 / 64×64 LED live run | **Pending Hardware** | Hardware disconnected during session; remains mandatory P1/P2 release gate |
| Native macOS Touch Bar pixel mirroring | **OS-Restricted** | Documented negative feasibility on `MacBookPro18,3` / `macOS 26.0` |

---

## 3. Complete Test & Visual Evidence

- **Python Full Suite (`.venv/bin/pytest -q tests/`):** **158 passed, 0 failed, 0 skipped** (including 4 PR 2C suites in `tests/test_p2c_developer_workspace.py` covering workspace validation/trust/redaction, argument injection rejection, untrusted rejection, concurrent task protection, cancellation, timeout, full 10-step live WSS pass + fail + meeting-hold LED + notification + idempotency + `room_safe` redaction, and unsafe flag fail-closed).
- **Android Unit Tests (`:desk:testDebugUnitTest :intelligence:testDebugUnitTest`):** **BUILD SUCCESSFUL** (including `AdaptiveContextTest > parsesDevHubStatePersonalAndRoomSafe`).
- **Syntax Checks:** `py_compile` + `node --check app/static/automations.js` → **0 errors**.
- **Live Desktop UI Evidence:** `docs/next-generation/evidence/pr-2c-developer-workspace-desktop.png` (134 KB PNG captured from live desktop host showing Adaptive Context + Trusted Developer Workspaces).

---

## 4. Concise Proposal for Next Milestone — PR 3A: Unified Notification Center

- **Goal:** Build the privacy-first, source-redacted **Unified Notification Center** (ADR-004) on top of the PR 2A `notification_states` lifecycle (`received`, `updated`, `acknowledged`, `dismissed_loy`, `dismissed_source`, `expired`).
- **Scope:**
  1. Per-app/per-category routing rules & quiet/focus/meeting policies on the Mac (respecting `room_safe` vs `personal` privacy classes, zero raw notification bodies stored by default).
  2. Dedicated Android Notification Inbox drawer/sheet connected to the `AdaptiveTouchBarView` notification entry point (`Ack` vs `Dismiss in LOY` actions over WSS v1).
  3. Opt-in Android `NotificationListenerService` bridge (strictly off by default, source-redacted metadata only unless explicitly enabled per app, never mirroring OTP/banking/auth notifications).
  4. Desktop Notification Center panel integrated cleanly into the existing Studio UI + full automated privacy/routing tests.
