# LOY Studio — P6C Contextual Desk Assistant

The Contextual Desk Assistant (`app/assistant/`) provides a local-first natural-language command bar, deterministic contextual suggestions, and grounded meeting Q&A across Mac Desktop and paired personal Android displays (`LOY Next`).

- **Activation:** Gated behind `LOY_NEXTGEN_ASSISTANT=1` (OFF by default in production; enabled in `scripts/loy-next.sh`).
- **Execution Boundary:** Every mutating command executes strictly through the existing P1 `ActionRegistry` / `CommandRouter`. The local language model never executes commands and has no tools.

## Architecture Overview

```
User Utterance (Desktop ⌘J / Android Assistant Overlay / Voice PTT)
  │
  ▼
ContextualAssistantEngine.resolve()
  ├─► Immediate Policy Block (shell, rm -rf, sudo, security/policy edits, prompt injection) → risk_level="blocked"
  ├─► Path 1: Fast Deterministic Matcher (<1 ms, EN / DE / Egyptian AR + EN code-switching)
  └─► Path 2: Local Loopback Ollama Fallback (127.0.0.1:11434, llama3.2:latest, tools_enabled=False)
  │
  ▼
Typed ResolvedIntent { intent_id, params, context_revision, required_scope, requires_confirmation, risk_level }
  │
  ▼ (User previews intent and explicitly confirms mutating actions)
ContextualAssistantEngine.execute() — Independent Policy Gate
  ├─► Revalidates allowlist, request_id deduplication, context_revision freshness,
  │   explicit confirmation, device scope, PRIVACY_PERSONAL, and TLS transport
  ├─► Mutating intents ──► DeskOS CommandRouter.dispatch() (P1 ActionRegistry, 10s TTL, audit logged)
  ├─► Read-only intents ──► Direct authorized state snapshot (no side effects)
  └─► meeting.ask ──► P6B MeetingIntelligencePipeline.ask_meeting() (evidence-grounded)
```

## Complete Supported Command Catalog & Permission Matrix (24 Intents)

| Category | Intent ID | Description | Execution Path | Required Scope | Risk Level | Confirmation Required |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Developer** | `dev.tests.run` | Run Flutter tests in active trusted workspace | `ActionRegistry` | `dev.run_tests` | `medium` | **Yes** |
| **Developer** | `dev.tests.cancel` | Cancel active developer test run | `ActionRegistry` | `dev.run_tests` | `low` | **Yes** |
| **Developer** | `info.dev_latest` | Show latest developer test result | Read-only | `read.status` | `read_only` | No |
| **Developer** | `info.dev_workspace` | Show active trusted developer workspace | Read-only | `read.status` | `read_only` | No |
| **Focus & Scenes** | `timer.focus_25` | Start 25-minute focus session | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Focus & Scenes** | `timer.focus_stop` | Stop active focus timer | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Focus & Scenes** | `scene.coding` | Switch desk to Coding scene | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Focus & Scenes** | `scene.focus` | Switch desk to Focus scene | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Focus & Scenes** | `scene.meeting` | Switch desk to Meeting / On Air scene | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Focus & Scenes** | `scene.break` | Switch desk to Break scene | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Focus & Scenes** | `info.desk_status` | Show current scene, focus timer & online displays | Read-only | `read.status` | `read_only` | No |
| **Media & System** | `media.play_pause` | Toggle media playback | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Media & System** | `media.next` | Skip to next media track | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Media & System** | `media.prev` | Go to previous media track | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Media & System** | `media.mute_audio` | Mute/unmute Mac output audio | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Media & System** | `media.volume_up` | Increase Mac output volume (+6%) | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Media & System** | `media.volume_down` | Decrease Mac output volume (-6%) | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Display Controls** | `context.profile_set` | Override active app profile (`android_studio`, `vscode`, `browser`, `finder`, `media`, `meeting`, `generic`) | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Display Controls** | `context.profile_auto` | Restore automatic foreground app profile | `ActionRegistry` | `control.scene` | `low` | **Yes** |
| **Display Controls** | `led.toggle_power` | Toggle 64×64 LED matrix power | `ActionRegistry` | `control.deck` | `low` | **Yes** |
| **Information** | `info.next_meeting` | Show next calendar meeting | Read-only | `read.calendar` | `read_only` | No |
| **Information** | `info.app_context` | Show active foreground app & profile revision | Read-only | `read.status` | `read_only` | No |
| **Information** | `info.notifications_overview` | Show personal unread notification count | Read-only | `read.notifications` | `read_only` | No |
| **Information** | `info.displays_status` | Show paired display connection status | Read-only | `read.status` | `read_only` | No |
| **Meeting Q&A** | `meeting.ask` | Ask grounded question about an explicitly selected saved P6A/P6B meeting | `MeetingPipeline` | `read.status` | `read_only` | No |

*(Note: 24 core cataloged intents + `meeting.ask` when a saved meeting session is explicitly selected, totaling 24 catalog entries in `ASSISTANT_CATALOG`.)*

## Multilingual Support (Measured)

| Language | Deterministic Support | Example Utterances |
| :--- | :--- | :--- |
| **English** | Full (all 24 intents) | `"Run my Flutter tests"`, `"Start focus"`, `"Mute"`, `"Show latest test result"`, `"What's my next meeting?"` |
| **German** | Common core commands | `"Fokus starten"`, `"Stumm"`, `"Nächstes Meeting"`, `"Wechsle zu Coding"` |
| **Egyptian Arabic + EN Code-Switching** | Common core commands | `"شغل ال focus"`, `"ايه ال meeting الجاي"`, `"شغل التست"`, `"اكتم الصوت"` |

Natural-language phrasings not matched deterministically fall back to local Ollama (`llama3.2:latest`) when running on loopback; if Ollama is unavailable, the assistant degrades gracefully to deterministic-only matching without cloud fallback.

## Loopback Admin API Endpoints (Desktop)

- `GET /api/desk/admin/assistant/state` — returns `enabled`, `context_revision`, `catalog`, `suggestions`, `suggestions_enabled`, and local `llm` status.
- `POST /api/desk/admin/assistant/resolve` — `{ "utterance": "...", "selected_meeting_id": null, "use_llm": true }` → `{ "ok": true, "intent": { ... } }`.
- `POST /api/desk/admin/assistant/execute` — `{ "intent_id": "...", "params": {}, "context_revision": 1, "confirmed": true, "request_id": "..." }` → `{ "ok": true, "status": "succeeded", "summary": "..." }`.
- `POST /api/desk/admin/assistant/suggestions` — `{ "op": "dismiss" | "snooze" | "config", "suggestion_id": "...", "minutes": 30, "enabled": true }`.

## Deterministic Contextual Suggestions

Suggestions are computed purely from live LOY state with zero continuous LLM inference:
- **Failed Flutter Test Run (`dev_test_failed`):** Suggests viewing latest failed test output.
- **Meeting Approaching (`meeting_approaching`):** Within 10 minutes of start; automatically suppressed if a manual profile override is active.
- **Active Focus Timer (`focus_active`):** Suggests switching to Focus scene if desk is in another scene.
- **Unsummarized Saved Transcript (`transcript_unsummarized`):** Suggests generating/reviewing meeting notes for a saved P6A session lacking a P6B artifact.

All suggestions include a plain-language `reason`, support **Dismiss**, **Snooze**, and global disable, and are suppressed during quiet hours (`scene == "night"`) and on shared/TV (`room_safe`) displays.
