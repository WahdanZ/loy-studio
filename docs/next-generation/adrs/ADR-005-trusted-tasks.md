# ADR-005: Generic Locally Registered Trusted Developer Tasks

- **Date:** 2026-12-02 (Updated after PR 2C implementation)
- **Status:** Implemented behind `LOY_NEXTGEN_DEV_TASKS=0` (PR 2C, awaiting review)
- **Context:** Flip5 needs to trigger real developer workflows (starting with `dev.tests.run` for Flutter in Slice 1) without introducing remote shell execution, arbitrary filesystem access, or hardcoded machine-specific paths.
- **Decision:**
  1. **Generic Configuration-Driven Registry:** Introduce a Mac-owned local workspace & task registry (`~/Library/Application Support/LOY Studio/workspaces.json`, loopback-admin editable only) allowing the user to register any trusted local project directory with an opaque `workspace_id`, label, kind (`flutter`, `gradle`, etc.), and allowlisted typed tasks (`dev.tests.run`, `dev.build`, `dev.stop`). **Never hardcode an absolute project path in code.**
  2. **Typed Command Execution:** Remote clients send only semantic `action_id` + `workspace_id` + `context_revision` + `request_id`.
  3. **Safe Process Execution:** Hub canonicalizes (`Path.resolve()`) the registered workspace path, verifies it exists and matches the registry, and executes fixed trusted executable + argument arrays (`shell=False`, e.g., `[flutter_bin, "test", "--machine"]`) with scrubbed environment variables, single-flight concurrency per workspace, bounded timeout (default 300s), explicit cancellation (`SIGTERM` → `SIGKILL` process group), and sanitized summary parsing (no raw stdout/code on shared displays).
  4. **Prohibited Actions:** Never allow remote clients to pass executables, shell strings, arbitrary CLI flags, or filesystem paths, and never expose AI agent approval commands.
- **Consequences:** Works generically for any registered local Flutter/developer project with zero shell-injection surface and full auditability.
