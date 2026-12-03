# PR 2A Review — Unified Event Engine, Benchmarks & Verification

- **Date:** 2026-12-02
- **Branch:** `feat/nextgen-p2-event-engine` (stacked on PR 1C `7262564`, committed locally after final review fixes)
- **Feature Flag:** `LOY_NEXTGEN_EVENTS=0` (**OFF by default**)

---

## 1. Final PR 2A Review — Concrete Defects Found & Fixed

1. **Atomic Event + Projection Persistence:** Previously `upsert_calendar_item`, `cancel_calendar_item`, and `transition_notification` executed two separate SQLite transactions. Refactored to use `_append_in_tx()` so both the immutable `events` insert and the `calendar_items`/`notification_states` upsert commit atomically inside a single `BEGIN IMMEDIATE ... COMMIT` transaction.
2. **Explicit Per-Event Payload Allowlists (Replacing Denylist-Only Filtering):** Added `ALLOWED_PAYLOAD_FIELDS` in `app/events/models.py` so only explicitly allowlisted scalar fields per `event_type` can enter SQLite (dropping arbitrary nested dicts/lists and free-text bodies), while retaining `SENSITIVE_PAYLOAD_KEYS` as defense-in-depth.
3. **Mid-Snapshot Event Loss Window & DB Recreation Recovery:** `DeskOS.subscribe_events()` now registers the per-client subscription buffer (`initializing=True`) *before* computing/sending `events.snapshot` or catch-up deltas, deduplicating buffered events (`seq > delivered_seq`) before flushing. Added `store_epoch` UUID in `store_meta` so DB deletion/recreation triggers `events.resync_required` (`reason: "store_recreated"`).
4. **Immediate Scope Revocation on Active Subscriptions:** `DeskOS.set_display_scopes()` now immediately updates `self._event_subs[display_id]["privacy_class"]`, clears any queued personal deltas, and pushes `events.resync_required` (`reason: "scope_changed"`) + a freshly redacted `events.snapshot`.
5. **Stale/Invalid Transition Guards & Storage Lifecycle:** Rejected stale calendar/notification updates (`now_ms < updated_at`) and invalid notification resurrection (`expired` / `dismissed_source` → `received`). Extended `_enforce_bounds_in_tx()` to prune expired `calendar_items` and terminal `notification_states` alongside `events`, with periodic non-blocking `PRAGMA wal_checkpoint(PASSIVE)`.
6. **Desktop vs. Android Timeline Scope:** Desktop Unified Timeline is implemented in `app/static/automations.js` (live screenshot captured at `docs/next-generation/evidence/pr-2a-unified-timeline-desktop.png` from a real running `LOY_NEXTGEN_EVENTS=1` server). Android timeline integration is NOT part of PR 2A and is built in PR 2B.

---

## 2. Real Measured Benchmarks (MacBookPro18,3 M1 Pro, macOS 26.0, Python 3.12.16, SQLite WAL)

Executed live against `app.events.EventStore` on local APFS SSD (`PRAGMA journal_mode=WAL; synchronous=NORMAL;`):

| Benchmark | Workload | Measured Result |
| :--- | :--- | :--- |
| **Event Ingestion Latency** | 1,000 sequential transactional appends (with dedup check + bounds check) | **mean `0.123 ms`**, p50 `0.101 ms`, p95 `0.203 ms`, p99 `0.996 ms` (~8,130 events/s) |
| **Timeline Projection Query** | 200 iterations of `timeline_projection(limit=100)` over 1,000 rows | **mean `2.064 ms`**, p50 `2.014 ms`, p95 `2.429 ms` |
| **Reconnect Delta Sync** | 200 iterations of `deltas_since(cursor=900)` replaying 100 missed events | **mean `0.901 ms`**, p50 `0.844 ms`, p95 `1.135 ms` |
| **DB Size Growth (Checkpointed)** | 100 / 1,000 / 5,000 rows (with 5 indexes) | **`96.0 KB`** (`98,304 B`) / **`456.0 KB`** (`466,944 B`) / **`1.81 MB`** (`1,896,448 B`) |

---

## 3. Automated Test & Visual Evidence

- **Python Full Suite (`.venv/bin/pytest -q tests/`):** **150 passed, 0 failed, 0 skipped** (including 9 PR 2A suites in `tests/test_p2a_event_engine.py` covering atomic projections, allowlist sanitization, WAL & `0o600`, restart persistence, deduplication, concurrent reads/writes, retention pruning & gap recovery, DB recreation `store_epoch`, stale/invalid transition guards, live scope downgrade resync, calendar update/cancel, notification lifecycle separation, live WSS snapshot/delta/reconnect, `room_safe` filtering, v0 compatibility, and flag-off preservation).
- **Syntax Checks:** `py_compile` + `node --check app/static/automations.js` → **0 errors**.
- **Live Desktop UI Evidence:** `docs/next-generation/evidence/pr-2a-unified-timeline-desktop.png` (128 KB PNG captured from live `LOY_NEXTGEN_EVENTS=1` server with real Upcoming, Current, and Observed items).

---

## 4. Open Notes & Next Step

- **Desktop Timeline UI:** Wired into `app/static/automations.js` behind `s.eventsEnabled` (`LOY_NEXTGEN_EVENTS=1`) preserving Track 01 tokens. Full 7-section desktop navigation and Android timeline screen will consume these exact contracts in subsequent Phase 2/3 PRs.
- **Status:** Uncommitted on `feat/nextgen-p2-event-engine`, awaiting user review and approval before committing or starting PR 2B (Context Engine).
