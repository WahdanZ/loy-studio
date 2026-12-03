# Target Architecture & Protocol Evolution

- **Baseline:** `main` @ `d089df3` (`v4.6.0`)
- **Guiding Principle:** Incremental evolution of the existing Python `aiohttp` + `pywebview` hub and Kotlin/Compose Android clients. **No rewrite.** Reuse `app/desk_os.py`, `app/desk_rules.py`, `app/desk_layout.py`, `app/desk_hub.py`, `app/security.py`, `StandByScreen.kt`, `MomentPolicy.kt`, `StackLogic.kt`, `Agenda.kt`, and `LoyNotificationListener.kt`.

---

## 1. System Architecture

```mermaid
flowchart TD
    subgraph Inputs["Scoped Input Adapters"]
        MacOS["macOS NSWorkspace + Opt-in AX"]
        IDE["IDE / CLI / Claude Code / Flutter"]
        Cal["EventKit / ICS Calendar"]
        AndNotif["Android LoyNotificationListener (Opt-in)"]
    end

    subgraph Hub["Mac Hub (Python aiohttp + DeskOS)"]
        Sec["app/security/ — TLS, Pairing, Per-Device Scopes"]
        Ctx["app/context/ — Pure Context Engine + desk_rules.py"]
        Act["app/actions/ — Action Registry + Command Router + Idempotency"]
        Evt["app/events/ — Normalized Event Bus + SQLite Store + Timeline"]
        Notif["Notification Policy & Inbox Engine"]
        Orch["Display Orchestrator — Capability & Privacy Projection"]
    end

    subgraph Surfaces["Capability-Based Surfaces"]
        A17["Galaxy A17 (19.5:9) — Information / StandBy"]
        Flip5["Galaxy Z Flip5 (~22:9) — Scoped Control Deck"]
        LED["64x64 LED (BLE) — Ambient Signal"]
        TV["TV / Browser (/display) — Room-Safe Read-Only"]
        EInk["E-Ink (Future) — Slow Refresh"]
    end

    MacOS --> Ctx
    IDE --> Evt
    IDE --> Act
    Cal --> Evt
    AndNotif -->|"Source-Redacted over WSS"| Notif

    Sec --- Hub
    Ctx --> Orch
    Ctx --> Act
    Act --> Evt
    Notif --> Evt
    Evt --> Orch
    Notif --> Orch

    Orch -->|"Personal Projection (WSS)"| A17
    Orch -->|"Scoped Actions + Inbox (WSS)"| Flip5
    Orch -->|"64x64 Double-Buffer / Slot 3"| LED
    Orch -->|"Room-Safe Projection (WSS)"| TV
    Orch -->|"Static Refresh"| EInk
```

---

## 2. Additive Module Boundaries (Reconciled with Existing Repo)

| New Package / Module | Responsibility | Existing Code Reused |
| :--- | :--- | :--- |
| `app/security/` | Local TLS cert manager (`tls.py`), per-device capability scopes (`scopes.py`), pairing rate-limiter & revocation | `app/security.py` (`LanAuthStore`, `LoginRateLimiter`, `host_allowed`, `same_origin`), `app/desk_os.py` join flow |
| `app/context/` | Pure context ranking (`engine.py`), monotonic `context_revision`, debounce, profile lock, `NSWorkspace` foreground observer | `app/desk_rules.py` (`RULES`, `active_rule`, `_reason`), `app/smart_features.py` |
| `app/actions/` | Typed `ActionRegistry`, `CommandRouter`, idempotency ledger, trusted workspace/task runner (`flutter_task.py`) | `app/desk_hub.py` (`DECK_KINDS`, `run_deck`, `media`) |
| `app/events/` | Versioned event envelope, SQLite bounded store (`store.py`), stream sequence & delta broadcaster, planned vs observed timeline projection | `app/desk_os.py` (`activity`, `agenda`), `app/smart_features.py` (EventKit/ICS) |
| `app/integrations/` | Health/permission registry & typed adapters (Claude Code, Flutter/Gradle, Git/ADB, Calendar, CoreAudio) | `app/desk_hub.py` (`claude_sessions`, `mac_stats`, `mac_music`) |
| `mobile/android/desk/` | Responsive Portrait+Landscape StandBy, Flip5 Adaptive Control Deck, Keystore token storage, TLS-pinned `HubClient` | `StandByScreen.kt`, `MomentPolicy.kt`, `StackLogic.kt`, `Agenda.kt`, `HubClient.kt`, `HostServer.kt` |
| `mobile/android/app/` | Extend `LoyNotificationListener` with per-app opt-in, `onNotificationRemoved`, source redaction, and Desk OS bridge | `LoyNotificationListener.kt`, `DisplayHub.kt` |

---

## 3. Wire Protocol Reconciliation (`/api/desk/ws` v0 → v1)

Existing clients speak **v0** (`hello {token}` → `state`, `layout`, `feed`, `tap`, `signal`, `admin`, `ai.transcription`).
We evolve `/api/desk/ws` **additively** via explicit version negotiation on `hello`:

1. **Authenticated Transport First:** `wss://` with pinned hub SPKI fingerprint (established during 6-digit pairing).
2. **Versioned Hello:**
   - Client sends `{"type":"hello","v":1,"versions":[1,0],"token":"...","capabilities":["deck","inbox"],"cursor":{"context":17,"events":221}}`.
   - Legacy v0 clients omit `versions` and receive read-only/legacy v0 projection (no P1+ privileged actions).
   - v1 clients receive `hello.ack` with negotiated `v: 1`, server-derived `scopes`, `privacy_class`, and authoritative snapshots/deltas.
3. **Streamed Snapshots + Deltas:**
   - Streams: `context`, `events`, `inbox`, `room`.
   - Monotonic `seq` per stream. Clients ignore `seq <= last_seq` and request resync on gaps (`seq > last_seq + 1`).
4. **Typed Commands (`command.request` / `command.result`):**
   - `request_id` (UUID), `action_id`, typed `args`, `context_revision`, `issued_at`, `expires_at`, optional `confirmation_token`.
   - Hub validates authenticated device `scopes`, schema, expiry, `context_revision`, idempotency, and workspace registration.
   - Lifecycle states: `accepted` → `running` → `succeeded` | `failed` | `cancelled` | `unknown` (after crash).
5. **Privacy Projection Before Serialization:**
   - `display_projection(device, stream_item)` strips private calendar titles, notification bodies/senders, and repo/terminal details before sending to `room.safe` (TV/Browser/LED) surfaces.

---

## 4. Architecture Decision Records (ADRs)

Detailed ADRs are stored in `docs/next-generation/adrs/`:
- **ADR-001:** Local TLS & SPKI Pinning for `/api/desk/ws` (`adrs/ADR-001-transport-auth.md`)
- **ADR-002:** SQLite Bounded Event Store & Snapshot/Delta Sync (`adrs/ADR-002-events-timeline.md`)
- **ADR-003:** Semantic-First Adaptive Touch Bar vs Native Mirror (`adrs/ADR-003-touchbar-semantic-first.md`)
- **ADR-004:** Source-Redacted Unified Notifications & Ack/Dismiss Separation (`adrs/ADR-004-notifications-privacy.md`)
- **ADR-005:** Locally Registered Trusted Developer Tasks (`adrs/ADR-005-trusted-tasks.md`)
