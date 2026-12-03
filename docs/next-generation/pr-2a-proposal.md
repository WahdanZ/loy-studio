# PR 2A Proposal — Unified Event Engine (Not Yet Implemented)

- **Status:** Proposed (awaiting PR 1C approval; zero PR 2A code written)
- **Prerequisite:** PR 1A + PR 1B + PR 1C security foundation (`ADR-001`, `ADR-002`).
- **Feature Flag:** `LOY_NEXTGEN_EVENTS=0` (OFF by default until verified).

---

## 1. Scope of PR 2A

1. **Bounded SQLite Event Persistence (`app/events/store.py`):**
   - Local SQLite WAL store (`~/Library/Application Support/LOY Studio/desk_events.db`, `0o600`, zero new dependencies).
   - Configurable bounded retention (default 14 days for metadata; **zero persistence** for private notification bodies by default) with explicit user purge.
2. **Versioned Event Contracts (`app/events/models.py`):**
   - Shared envelope (`v: 1`, `id`, `revision`, `stream`, `seq`, `kind: planned|observed`, `source`, `category`, `status`, `timestamp_utc`, `duration_ms`, `correlation_id`, `privacy`, `expires_at`, typed `payload`).
   - Strict separation between **planned** schedule events (Calendar/EventKit) and **observed** activity (scenes, builds, test runs, agent status, alerts).
3. **Event Deduplication & Upsert:**
   - Stable `(source, source_key)` upsert semantics preventing duplicate timeline entries, notification storms, or ID-reuse collisions.
4. **Snapshot + Delta Synchronization & Reliable Reconnect:**
   - Monotonic `seq` per stream (`events`, `inbox`, `room`).
   - Clients send `cursor: {stream: last_seq}` in `hello`; hub replays bounded retained deltas or returns an atomic authoritative snapshot on gap recovery.
   - Reconnect never re-executes commands and never causes UI flicker or scroll-anchor resets.
5. **Timeline & Notification Lifecycle Foundations:**
   - Correlated progress/result grouping (`correlation_id`), tombstone removals (`source_state`), and independent LOY inbox acknowledgment (`inbox_state: unread|acknowledged|hidden`).

## 2. How PR 2A Enables Downstream Milestones

- **PR 2B (Context Engine & Adaptive Touch Bar):** Publishes `context` stream deltas with monotonic `context_revision` and explainable reasons, feeding Flip5 profiles and `CommandRouter` stale-context checks.
- **PR 2C (First Developer Vertical Slice):** Correlates `dev.tests.run` command start/progress/result into one unified observed event that updates Flip5, A17 Dev/Timeline, LED Slot 3, and Inbox without duplicates.
- **P3 (Unified Notifications):** Reuses the exact same event bus, dedup, privacy projection, and `source_state` vs `inbox_state` separation when extending `LoyNotificationListener.kt`.
- **P6/P9 (Multi-Display):** Projects the single event store per device capability and privacy class (`personal` on A17/Flip5, `room_safe` on TV/LED/E-Ink).
