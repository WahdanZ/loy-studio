# PR 2A Plan — Unified Event Engine, SQLite WAL Store & Snapshot/Delta Sync

- **Branch:** `feat/nextgen-p2-event-engine` (stacked on PR 1C `7262564`, uncommitted)
- **Feature Flag:** `LOY_NEXTGEN_EVENTS=0` (**OFF by default**)
- **Primary ADR:** [ADR-002-events-timeline.md](adrs/ADR-002-events-timeline.md)

---

## 1. Audit of Existing Event, Activity & Timeline Surfaces

| Existing Component | Current Mechanism | Limitations Resolved by PR 2A |
| :--- | :--- | :--- |
| `app/desk_os.py` (`self.activity`) | In-memory `deque(maxlen=200)` | Lost on Mac restart; untyped `{t, ts, what, why, by, scene}` dicts; no correlation or privacy class. Unified in PR 2A so `log_activity()` writes to `EventStore` and seeds `self.activity` on startup (no two permanent logs). |
| `app/desk_os.py` (`self.agenda`, `self.alerts`, `self.dismissed`) | In-memory lists overwritten every 15s in `evaluate()` | No calendar update/cancellation history; alert dismiss collapses LOY dismissal with source state. Resolved via `calendar_items` and `notification_states` projections. |
| `app/desk_os.py` (`broadcast_state()`) | Full-state push on every change | No monotonic `seq`, no cursor reconnect replay, no retention-gap recovery. Resolved via `/api/desk/ws` v1 `events.snapshot` / `events.delta` / `events.resync_required`. |
| `app/static/automations.js` | Renders `s.activity` list | Now renders a Track 01 **Unified Timeline** (`Upcoming`, `Current`, `Observed`) with notification `Ack` / `Dismiss in LOY` controls when `s.eventsEnabled` is true, preserving legacy Activity UI when `LOY_NEXTGEN_EVENTS=0`. |

---

## 2. Database Schema & Versioned Migrations (`desk_events.db`, `0o600`, WAL)

- `schema_migrations(version INTEGER PRIMARY KEY, applied_at INTEGER NOT NULL)` — versioned migrations (currently `v1`).
- `store_meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)` — persists `min_retained_seq` for exact retention-gap detection across restarts.
- `events` (immutable append-only history): `seq INTEGER PRIMARY KEY AUTOINCREMENT`, `event_id UNIQUE`, `schema_version`, `event_type`, `source`, `source_event_id`, `occurred_at`, `observed_at`, `ends_at`, `correlation_id`, `causation_id`, `device_id`, `workspace_id`, `privacy`, `kind`, `category`, `status`, `title`, `subtitle`, `payload_json`, `UNIQUE(source, source_event_id)`.
  - Indexes: `(occurred_at DESC)`, `(category, occurred_at DESC)`, `(privacy, seq)`, `(correlation_id)`, `(kind, status, occurred_at)`.
- `calendar_items` (mutable planned-calendar projection): `PRIMARY KEY(source, calendar_uid)` tracks `scheduled` / `cancelled` without duplicate timeline rows on updates or cancellations.
- `notification_states` (mutable notification lifecycle projection): `notification_id PRIMARY KEY` tracks `received_at`, `updated_at`, `acknowledged_at`, `dismissed_loy_at`, `dismissed_source_at`, `expires_at`, `state`, `last_seq` — keeping `acknowledged` strictly separate from `dismissed_source`.

---

## 3. Initial Real Adapters (`app/events/adapters.py`)

1. **Scene changes** (`DeskOS.set_scene` → `scene.changed`, `room_safe`).
2. **Automation / DeskOS activity** (`DeskOS.log_activity` → `automation.activity`, unified with `self.activity`).
3. **Calendar planned events** (`DeskOS.evaluate` → `calendar.event.planned` / `updated` / `cancelled`, `personal` with `"Busy"` redaction for `room_safe`).
4. **Claude Code sessions** (`DeskOS.evaluate` → `claude.session.updated`, `personal`).
5. **LOY alerts** (`DeskOS.evaluate` + `handle_tap` dismiss → `notification.received` / `dismissed_loy` / `expired`, `personal`).
6. **Device connect / disconnect** (`DeskOS.connect` / `disconnect` → `device.connected` / `device.disconnected`, `room_safe`).
7. **Authorized command lifecycle** (`DeskOS.handle_command_request` → `command.completed`, correlated by `request_id`).

---

## 4. Rollout & Rollback

- **Enable:** `LOY_NEXTGEN_EVENTS=1` (works standalone or alongside `LOY_NEXTGEN_TLS=1 LOY_NEXTGEN_SECURITY=1 LOY_NEXTGEN_ACTIONS=1`).
- **Rollback:** Unset `LOY_NEXTGEN_EVENTS` (or set `=0`) and restart. Legacy `DeskOS.activity`, `broadcast_state()`, and v0 WebSocket clients continue operating identically; `desk_events.db` is untouched and inert.
