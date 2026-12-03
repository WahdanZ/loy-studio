# ADR-002: SQLite Bounded Event Store & Snapshot/Delta Sync

- **Date:** 2026-12-02
- **Status:** Implemented behind `LOY_NEXTGEN_EVENTS=0` (PR 2A, awaiting review)
- **Context:** `DeskOS.activity` (`app/desk_os.py`) was an in-memory `deque(maxlen=200)` lost on restart, and `broadcast_state()` pushed full state snapshots on every change without stream sequence numbers. Next-Gen Timeline and Unified Inbox require durable, correlated, deduplicated history and flicker-free incremental sync.
- **Decision:**
  1. Introduce `app/events/` (`models.py`, `store.py`, `adapters.py`) backed by Python's stdlib `sqlite3` (WAL mode, zero new dependencies) in `DATA_DIR/desk_events.db` (`0o600`) with versioned `schema_migrations`.
  2. Separate immutable historical events (`events` table with `UNIQUE(source, source_event_id)` and monotonic `seq`) from mutable projections (`calendar_items` for planned calendar updates/cancellations without duplicates, and `notification_states` separating `acknowledged` from `dismissed_loy` and `dismissed_source`).
  3. Enforce configurable bounded retention (default 14 days and 10,000 rows) tracking `min_retained_seq` in `store_meta`, and recursively strip sensitive keys (`body`, `raw_body`, `token`, `secret`, `password`, `raw_audio`, `stdout_raw`, etc.) before persistence.
  4. `/api/desk/ws` v1 sends `events.snapshot` or monotonic `events.delta` (with `events.resync_required` on retention gaps or bounded-queue backpressure overflow), enforcing strict `room_safe` projection and preserving full `v0` backwards compatibility.
- **Consequences:** Survives restarts cleanly, eliminates duplicate/flickering timeline entries, keeps storage footprint small (~456 KB per 1,000 events), and delivers sub-millisecond ingestion (~0.12 ms mean) and ~0.9 ms reconnect delta replay.
