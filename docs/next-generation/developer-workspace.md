# Intelligent Developer Workspace — Trust Boundary & Operations (`app/actions/`)

## 1. Explicit Trust Boundary

> **Important:** Executing `dev.tests.run` executes **trusted local project code** (Dart/Flutter unit and widget tests) under your local macOS user account. It is **not** a security sandbox.

LOY Studio enforces the following defense-in-depth controls:
- **Loopback-Only Registration:** Only the local Mac admin UI (`127.0.0.1` `/api/desk/admin/dev/*`) can register directories, approve/revoke trust, or remove workspaces. Remote Android clients can never supply paths, executables, shell strings, or arbitrary CLI arguments.
- **Explicit Trust Approval:** Newly registered workspaces default to `trusted = false` and cannot execute until explicitly approved on the Mac.
- **Strict Transport & Scope Enforcement:** `LOY_NEXTGEN_DEV_TASKS=1` fails closed unless `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_TLS=1`, and `LOY_NEXTGEN_ACTIONS=1` are enabled. Remote execution requires `developer.task.run` scope, pinned WSS, valid `context_revision`, and idempotency key (`request_id`).
- **Process Isolation for Cancellation:** Every task runs with `shell=False`, scrubbed environment variables, and `start_new_session=True`. Cancellation signals only LOY's own child `pgid` — never unrelated IDE or Flutter processes.
- **Privacy Redaction:** Local filesystem paths (`root_path`, `flutter_bin`) and raw stdout/stderr are never persisted into `desk_events.db` or sent to remote displays. `room_safe` displays see only generic status/progress with zero workspace names.
