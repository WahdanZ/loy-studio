# LOY Studio — P6C Contextual Assistant Security Model

This document defines the security boundaries, threat mitigations, and privacy invariants of the P6C Contextual Desk Assistant (`app/assistant/`).

## 1. Core Security Invariants

1. **LLM Has Zero Execution Authority:**
   - The local Ollama model (`llama3.2:latest` on `127.0.0.1:11434`) receives `tools_enabled: False` and can only return a JSON classification referencing an allowlisted `intent_id`.
   - Model-generated confidence scores are **never** used as an authorization mechanism.
   - All mutating commands pass through an independent Python policy gate (`ContextualAssistantEngine.execute`) and then through the existing P1 `CommandRouter.dispatch()` (`ActionRegistry`).

2. **Strict Local-Only Inference (Zero Cloud Fallback):**
   - `ContextualAssistantEngine.__init__` rejects any non-loopback `ollama_base` URL (`http://127.0.0.1:*` or `http://localhost:*` only).
   - HTTP requests to Ollama use `_LOCAL_OPENER` (`_NoRedirectHandler`), blocking 3xx redirects to external hosts.
   - If Ollama is stopped or unreachable, the assistant falls back cleanly to deterministic matching and reports `llm_unavailable` for ambiguous natural-language queries.

3. **Immediate Policy Blocking:**
   - Before deterministic or LLM classification, utterances matching blocked patterns (`rm -rf`, `sudo`, `bash`, `sh -c`, `powershell`, `chmod`, `chown`, `curl ... |`, `grant admin`, `disable tls`, `bypass auth`, `change password`, `revoke all`, `modify security`, `send email`, `delete files`, `read clipboard`, `show passwords`, `export keys`) or prompt-injection signatures (`is_injection_text`) are immediately rejected with `intent_id="blocked"`, `risk_level="blocked"`.
   - Even if a client bypasses `resolve()` and calls `execute()` directly with an unknown or blocked `intent_id`, `execute()` rejects it with `unsupported_intent`.

4. **Independent Execution Policy Gate (`execute()`):**
   Every execution request is independently validated against seven checks:
   - **Allowlist Check:** `intent_id` must exist in `ASSISTANT_CATALOG`.
   - **Idempotency / Deduplication:** Duplicate `request_id` returns cached result with `duplicate: True` without re-executing.
   - **Context Freshness:** `context_revision` must match `desk.current_context_revision()`; stale revisions are rejected with `stale_context`.
   - **Explicit Server-Verifiable Single-Use Confirmation:** Any intent with `requires_confirmation=True` (all mutating intents) requires BOTH `confirmed=True` AND a server-minted, single-use `confirmation_token` (`secrets.token_urlsafe(24)`, `45s` TTL) bound to the exact `(actor_id, intent_id, canonical_validated_params, context_revision)`. Tokens are consumed immediately upon verification so replay always fails (`invalid_or_replayed_confirmation`).
   - **Non-Executable Phrasing Guard:** Negative (`"don't run tests"`, `"متشغلش ال focus"`), hypothetical (`"what if I start focus?"`), and quoted/reported speech (`"he said 'run tests'"`) are refused before execution or token minting (`ambiguous=True`, `supported=False`, `confirmation_token=None`).
   - **Shared Resource Limits & Timeouts:** `ContextualAssistantEngine` shares P6B `MeetingIntelligencePipeline._sem` (`asyncio.Semaphore(1)`) and enforces a `15s` `asyncio.wait_for` timeout with clean `CancelledError` semaphore release.
   - **Isolated Ephemeral Voice PTT:** Android Assistant Voice PTT uses an isolated `SpeechRecognizer` with guaranteed `DisposableEffect` / Cancel / Close mic teardown, populates an editable text box without auto-executing, and never writes to P6A `AudioSessionStore` or saved meeting recordings.
   - **Meeting Intelligence Sharing Gate:** Remote `meeting.ask` requires `SCOPE_READ_PERSONAL`, `SCOPE_MEETING_SUMMARY_VIEW`, `PRIVACY_PERSONAL`, TLS, AND host opt-in sharing (`_can_receive_meeting_summary`).
   - **Transport Security (Remote Displays):** Remote WebSocket requests require TLS (`is_tls=True`) when host TLS is enabled; plaintext connections are rejected with `tls_required`.
   - **Privacy Class (Shared / TV Displays):** Remote assistant queries, executions, and contextual suggestions require `PRIVACY_PERSONAL`; `room_safe` / shared displays are rejected with `personal_privacy_required` and receive empty suggestion lists.
   - **Device Scopes:** Remote displays must hold the exact `required_scope` (`dev.run_tests`, `control.scene`, `control.deck`, `read.status`, `read.calendar`, `read.notifications`); missing scopes are rejected with `missing_scope`.

5. **P1 ActionRegistry Replay & Audit Enforcement:**
   - Mutating commands dispatched to `CommandRouter.dispatch()` carry a 10-second `expires_at` window (strictly within P1's `MAX_COMMAND_TTL_S = 15s`), correlation ID, and actor attribution, and are logged to the P1 SQLite command ledger.

6. **Privacy & Data Boundaries:**
   - **Unsaved Audio Privacy:** `meeting.ask` operates strictly on an explicitly selected **saved** session ID; unsaved live P6A transcripts are never indexed or queried by the assistant.
   - **No Continuous Listening / Wake Words:** Android Voice PTT is strictly user-initiated and reuses the existing local Sherpa-ONNX recognizer.
   - **Host Switching & Revocation:** On Android (`HubClient.resetHostBoundState`), all assistant intent previews, results, and suggestions are cleared immediately on disconnect, host switch, or revocation.
   - **Loopback Admin Guard:** Desktop HTTP endpoints (`/api/desk/admin/assistant/*`) inherit the existing loopback-only, Origin/Host-validated admin middleware in `app/server.py`.

## 2. Negative Security Test Coverage

Verified in `tests/test_p6c_contextual_assistant.py` and live E2E (`docs/next-generation/evidence/p6c/p6c_live_demo_and_benchmarks.json`):
- Blocked shell/privilege-escalation/prompt-injection utterances rejected at both `resolve` (`risk_level="blocked"`) and `execute` (`unsupported_intent`).
- Unconfirmed mutating execution rejected (`confirmation_required`).
- Missing device scope rejected (`missing_scope`).
- Stale `context_revision` rejected (`stale_context`).
- Duplicate `request_id` deduplicated (`duplicate: True`) without re-running the action.
- Non-TLS remote execution rejected (`tls_required`).
- Shared/TV (`room_safe`) display query/execution/suggestions rejected (`personal_privacy_required`).
- Non-loopback Ollama URL rejected at initialization (`ValueError`).
