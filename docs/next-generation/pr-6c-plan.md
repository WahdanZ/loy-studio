# PR-6C Plan — Local-First Contextual Desk Assistant

- **Branch:** `feat/nextgen-p6-contextual-assistant` (stacked on P6B `77953c5`)
- **Feature Flag:** `LOY_NEXTGEN_ASSISTANT=1` (strictly **OFF** by default; enabled only inside isolated `scripts/loy-next.sh`)
- **Scope:** Fast, reliable, local-first Contextual Desk Assistant connecting existing LOY capabilities (`ActionRegistry`, Context Engine, Developer Workspace, EventStore, Notification Engine, P6A/P6B local audio & meeting intelligence) through natural-language commands, deterministic contextual suggestions, and explicit user authorization.

## 1. Reuse & Architecture Decisions
- **Zero duplicate automation engines:** All mutating actions dispatch exclusively through the existing P1 `ActionRegistry` / `CommandRouter` (`app/actions/registry.py`) with 10s TTL (within `MAX_COMMAND_TTL_S = 15s`), scoped authorization, idempotency ledger, and audit logging.
- **Zero duplicate LLM runtimes:** Natural-language fallback and grounded meeting Q&A reuse the P6B loopback-only Ollama runtime (`http://127.0.0.1:11434`, `llama3.2:latest`, `_LOCAL_OPENER` blocking 3xx redirects, `tools_enabled: False`).
- **Zero duplicate STT engines:** Android Voice Push-to-Talk reuses the existing Sherpa-ONNX `LiveCaptionsScreen` (`:intelligence` module); no wake-word detection or continuous background listening is added.
- **5 Additional Semantic Actions Registered in `DeskOS.register_semantic_actions`:**
  - `timer.focus_stop` (`control.scene`)
  - `media.volume_up` (`control.deck`)
  - `media.volume_down` (`control.deck`)
  - `context.profile_set` (`control.scene`)
  - `context.profile_auto` (`control.scene`)

## 2. Two-Path Intent Resolution
1. **Path 1 — Fast Deterministic Matcher (`<1 ms`):** Regex/keyword matching for English, German, and Egyptian Arabic + English code-switching across 24 cataloged intents.
2. **Path 2 — Local Loopback Ollama Fallback (`~700–1000 ms` warm):** Invoked only when deterministic matching does not match; returns structured JSON (`intent_id`, `params`, `ambiguous`, `clarification`) constrained to the 24-intent allowlist. The LLM has zero executable tools.

## 3. Deterministic Contextual Suggestions
- Implemented in `app/assistant/suggestions.py` (`ContextualSuggestionEngine`).
- Purely deterministic rules (no continuous LLM polling):
  1. Failed Flutter/developer test run → inspect latest test results (`info.dev_latest`).
  2. Upcoming meeting within 10 minutes (respecting manual profile override) → switch to Meeting profile (`context.profile_set`).
  3. Active Focus timer while desk is in another scene → switch to Focus scene (`scene.focus`).
  4. Completed saved P6A transcript without P6B meeting notes → generate/ask meeting notes (`meeting.ask`).
- Controls: `dismiss`, `snooze` (1–480 min), global `enabled` toggle, automatic suppression during quiet hours (`scene == "night"`) and on non-personal/shared displays (`room_safe`).

## 4. UI Integration
- **Desktop (`app/static/assistant.js`, `app/static/index.html`):** Topbar `✦ Assistant (⌘J)` modal next to `⌘K` (zero new sidebar navigation items). Provides natural-language input, searchable command catalog, local Ollama status, deterministic contextual suggestions with Dismiss/Snooze/Preview, explicit Intent Preview + Confirmation dialog, and execution results.
- **Android (`HubClient.kt`, `DeskPanelApp.kt`, `StandByScreen.kt`):** Docked topbar `✦ Assistant` pill (personal displays only) opening an inline overlay with active context/workspace, Voice PTT shortcut, quick chips, text input, Intent Preview + Confirmation, and Execution Result banner. Assistant state clears immediately on host switch or revocation (`resetHostBoundState`).

## 5. Non-Goals (Explicitly Excluded)
- No autonomous multi-step agent loops.
- No continuous microphone listening or wake-word detection.
- No arbitrary shell commands, file deletion, password access, or security policy mutations.
- No automatic external actions (email, Slack, Jira, GitHub pushes).
- No cloud LLM fallback.
- No P7 TV implementation in this PR.
