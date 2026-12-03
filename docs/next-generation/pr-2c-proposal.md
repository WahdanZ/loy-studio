# PR 2C Proposal — Trusted Developer Workspace & Flutter Vertical Slice

- **Proposed Branch:** `feat/nextgen-p2-dev-vertical-slice` (stacked on PR 2B, **not started**)
- **Feature Flag:** `LOY_NEXTGEN_DEV_TASKS=0` (OFF by default; requires `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_TLS=1`, `LOY_NEXTGEN_ACTIONS=1`, `LOY_NEXTGEN_EVENTS=1`, `LOY_NEXTGEN_CONTEXT=1`)
- **Primary ADR:** [ADR-005-trusted-tasks.md](adrs/ADR-005-trusted-tasks.md)

---

## Goal

Deliver the first end-to-end **developer task vertical slice**: tapping **Run Flutter Tests** (`dev.flutter.run_tests`) on the Android Adaptive Touch Bar executes a locally registered, allowlisted Flutter test runner on the Mac (never arbitrary shell execution), streams structured progress/result events into `EventStore`, updates the Android Adaptive Touch Bar + Workday Timeline, and flashes a Track 01 pass/fail badge on the 64×64 LED panel (`ALERT_SLOT = 3`, preserving `swnd = 1` and Slot `1 ↔ 2` invariants).

## Planned Scope

1. **Local Trusted Workspace Registry (`app/actions/workspaces.py`):** User registers a local workspace root on the Mac (loopback-only), explicitly allowlisting safe parameterized tasks (e.g., `flutter test` via `fvm` / `flutter` binary with no shell interpolation, bounded timeout, and sanitized summary output).
2. **IntegrationActionProvider Wiring:** When a registered Flutter workspace is active, `dev.flutter.run_tests` flips from `maturity="future", available=False` to `maturity="implemented", available=True` (still requiring `developer.task.run` scope + current `context_revision` + idempotency key).
3. **Structured Output & Multi-Surface Feedback:** Emits `developer.task.started` / `developer.task.completed` into `EventStore` (storing only structured pass/fail counts & duration — never raw env/secrets), updates Android command feedback & timeline, and triggers a non-destructive LED pass/fail alert.
4. **Tests & Rollback:** Full pytest + Android unit tests covering workspace allowlist enforcement, path-traversal/shell-injection rejection, scope/TLS enforcement, timeout cancellation, and flag-off preservation.
