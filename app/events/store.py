"""
Bounded local SQLite WAL Event Store & Projections (PR 2A / ADR-002).

- WAL mode, 0o600 permissions, versioned migrations (`schema_migrations`).
- Transactional writes with `(source, source_event_id)` deduplication.
- Separates immutable historical events (`events`) from mutable projections
  (`calendar_items`, `notification_states`).
- Configurable retention window (`retention_days`) and row cap (`max_rows`),
  tracking `min_retained_seq` for exact retention-gap recovery.
"""
from __future__ import annotations

import json
import os
import sqlite3
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from app.events.models import (
    EVENT_SCHEMA_VERSION,
    NOTIFICATION_STATES,
    EventInput,
    EventRecord,
    project_event_for_privacy,
    sanitize_payload,
)

DEFAULT_MAX_ROWS = 10_000
DEFAULT_RETENTION_DAYS = 14
CURRENT_DB_SCHEMA_VERSION = 1

_MIGRATION_V1_SQL = """
CREATE TABLE IF NOT EXISTS schema_migrations (
    version INTEGER PRIMARY KEY,
    applied_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS store_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS events (
    seq INTEGER PRIMARY KEY AUTOINCREMENT,
    event_id TEXT NOT NULL UNIQUE,
    schema_version INTEGER NOT NULL,
    event_type TEXT NOT NULL,
    source TEXT NOT NULL,
    source_event_id TEXT NOT NULL,
    occurred_at INTEGER NOT NULL,
    observed_at INTEGER NOT NULL,
    ends_at INTEGER,
    correlation_id TEXT,
    causation_id TEXT,
    device_id TEXT,
    workspace_id TEXT,
    privacy TEXT NOT NULL,
    kind TEXT NOT NULL,
    category TEXT NOT NULL,
    status TEXT NOT NULL,
    title TEXT NOT NULL,
    subtitle TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    UNIQUE(source, source_event_id)
);

CREATE INDEX IF NOT EXISTS idx_events_occurred_at ON events(occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_events_category_occurred ON events(category, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_events_privacy_seq ON events(privacy, seq);
CREATE INDEX IF NOT EXISTS idx_events_correlation ON events(correlation_id);
CREATE INDEX IF NOT EXISTS idx_events_kind_status ON events(kind, status, occurred_at);

CREATE TABLE IF NOT EXISTS calendar_items (
    source TEXT NOT NULL,
    calendar_uid TEXT NOT NULL,
    title TEXT NOT NULL,
    starts_at INTEGER NOT NULL,
    ends_at INTEGER NOT NULL,
    status TEXT NOT NULL,
    privacy TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    last_seq INTEGER NOT NULL,
    PRIMARY KEY (source, calendar_uid)
);

CREATE INDEX IF NOT EXISTS idx_calendar_starts ON calendar_items(status, starts_at);

CREATE TABLE IF NOT EXISTS notification_states (
    notification_id TEXT PRIMARY KEY,
    source TEXT NOT NULL,
    category TEXT NOT NULL,
    title TEXT NOT NULL,
    subtitle TEXT NOT NULL,
    state TEXT NOT NULL,
    privacy TEXT NOT NULL,
    received_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    acknowledged_at INTEGER,
    dismissed_loy_at INTEGER,
    dismissed_source_at INTEGER,
    expires_at INTEGER,
    last_seq INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_notifications_state ON notification_states(state, updated_at DESC);
"""


def _row_to_event(row: sqlite3.Row) -> EventRecord:
    try:
        payload = json.loads(row["payload_json"]) if row["payload_json"] else {}
    except Exception:
        payload = {}
    return EventRecord(
        seq=int(row["seq"]),
        event_id=str(row["event_id"]),
        schema_version=int(row["schema_version"]),
        event_type=str(row["event_type"]),
        source=str(row["source"]),
        source_event_id=str(row["source_event_id"]),
        occurred_at=int(row["occurred_at"]),
        observed_at=int(row["observed_at"]),
        ends_at=int(row["ends_at"]) if row["ends_at"] is not None else None,
        correlation_id=row["correlation_id"],
        causation_id=row["causation_id"],
        device_id=row["device_id"],
        workspace_id=row["workspace_id"],
        privacy=str(row["privacy"]),
        kind=str(row["kind"]),
        category=str(row["category"]),
        status=str(row["status"]),
        title=str(row["title"]),
        subtitle=str(row["subtitle"]),
        payload=payload if isinstance(payload, dict) else {},
    )


class EventStore:
    """Thread-safe, bounded SQLite WAL event store with snapshot/delta sync & projections."""

    def __init__(
        self,
        db_path: Path,
        *,
        max_rows: int = DEFAULT_MAX_ROWS,
        retention_days: int = DEFAULT_RETENTION_DAYS,
    ) -> None:
        self.db_path = Path(db_path)
        self.max_rows = max(10, int(max_rows))
        self.retention_days = max(1, int(retention_days))
        self._lock = threading.RLock()
        self._writes_since_checkpoint = 0
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(
            str(self.db_path),
            timeout=10.0,
            check_same_thread=False,
            isolation_level=None,  # explicit BEGIN IMMEDIATE transactions
        )
        self._conn.row_factory = sqlite3.Row
        self._init_db()
        try:
            os.chmod(self.db_path, 0o600)
        except OSError:
            pass

    def _init_db(self) -> None:
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL;")
            self._conn.execute("PRAGMA synchronous=NORMAL;")
            self._conn.execute("PRAGMA foreign_keys=ON;")
            self._conn.execute("PRAGMA busy_timeout=5000;")
            self._apply_migrations()

    def _apply_migrations(self) -> None:
        self._conn.execute("BEGIN IMMEDIATE;")
        try:
            self._conn.execute(
                "CREATE TABLE IF NOT EXISTS schema_migrations ("
                "version INTEGER PRIMARY KEY, applied_at INTEGER NOT NULL)"
            )
            row = self._conn.execute("SELECT COALESCE(MAX(version), 0) AS v FROM schema_migrations").fetchone()
            cur_v = int(row["v"]) if row else 0
            if cur_v < 1:
                for stmt in _MIGRATION_V1_SQL.strip().split(";"):
                    s = stmt.strip()
                    if s:
                        self._conn.execute(s)
                self._conn.execute(
                    "INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES (?, ?)",
                    (1, int(time.time() * 1000)),
                )
                self._conn.execute(
                    "INSERT OR IGNORE INTO store_meta(key, value) VALUES ('min_retained_seq', '0')"
                )
            self._conn.execute(
                "INSERT OR IGNORE INTO store_meta(key, value) VALUES ('store_epoch', ?)",
                (uuid.uuid4().hex,),
            )
            self._conn.execute("COMMIT;")
        except Exception:
            self._conn.execute("ROLLBACK;")
            raise

    def schema_version(self) -> int:
        with self._lock:
            row = self._conn.execute("SELECT COALESCE(MAX(version), 0) AS v FROM schema_migrations").fetchone()
            return int(row["v"]) if row else 0

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    def latest_seq(self) -> int:
        with self._lock:
            row = self._conn.execute("SELECT COALESCE(MAX(seq), 0) AS s FROM events").fetchone()
            return int(row["s"]) if row else 0

    def min_retained_seq(self) -> int:
        with self._lock:
            row = self._conn.execute(
                "SELECT value FROM store_meta WHERE key = 'min_retained_seq'"
            ).fetchone()
            return int(row["value"]) if row else 0

    def store_epoch(self) -> str:
        with self._lock:
            row = self._conn.execute(
                "SELECT value FROM store_meta WHERE key = 'store_epoch'"
            ).fetchone()
            return str(row["value"]) if row else ""

    def row_count(self) -> int:
        with self._lock:
            row = self._conn.execute("SELECT COUNT(*) AS c FROM events").fetchone()
            return int(row["c"]) if row else 0

    def _append_in_tx(self, norm: EventInput) -> Tuple[EventRecord, bool]:
        """Insert into `events` inside an already-open `BEGIN IMMEDIATE` transaction."""
        existing = self._conn.execute(
            "SELECT * FROM events WHERE source = ? AND source_event_id = ?",
            (norm.source, norm.source_event_id),
        ).fetchone()
        if existing is not None:
            return _row_to_event(existing), False

        payload_json = json.dumps(norm.payload, separators=(",", ":"), sort_keys=True)
        cur = self._conn.execute(
            """
            INSERT INTO events (
                event_id, schema_version, event_type, source, source_event_id,
                occurred_at, observed_at, ends_at, correlation_id, causation_id,
                device_id, workspace_id, privacy, kind, category, status,
                title, subtitle, payload_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                norm.event_id,
                norm.schema_version,
                norm.event_type,
                norm.source,
                norm.source_event_id,
                norm.occurred_at,
                norm.observed_at,
                norm.ends_at,
                norm.correlation_id,
                norm.causation_id,
                norm.device_id,
                norm.workspace_id,
                norm.privacy,
                norm.kind,
                norm.category,
                norm.status,
                norm.title,
                norm.subtitle,
                payload_json,
            ),
        )
        seq = int(cur.lastrowid)
        self._enforce_bounds_in_tx(norm.observed_at)
        row = self._conn.execute("SELECT * FROM events WHERE seq = ?", (seq,)).fetchone()
        return _row_to_event(row), True

    def _maybe_checkpoint_wal(self) -> None:
        self._writes_since_checkpoint += 1
        if self._writes_since_checkpoint >= 250:
            self._writes_since_checkpoint = 0
            try:
                self._conn.execute("PRAGMA wal_checkpoint(PASSIVE);")
            except sqlite3.Error:
                pass

    # --- Append immutable event with (source, source_event_id) deduplication ---
    def append(self, event: EventInput, *, now_ms: Optional[int] = None) -> Tuple[EventRecord, bool]:
        """
        Append an immutable event transactionally.
        Returns `(record, inserted)`. If `(source, source_event_id)` already exists,
        returns the existing record with `inserted=False` without advancing `seq`.
        """
        norm = event.normalized(now_ms=now_ms)
        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE;")
            try:
                rec, inserted = self._append_in_tx(norm)
                self._conn.execute("COMMIT;")
            except Exception:
                self._conn.execute("ROLLBACK;")
                raise
            if inserted:
                self._maybe_checkpoint_wal()
            return rec, inserted

    def _enforce_bounds_in_tx(self, now_ms: int) -> int:
        """Prune expired and excess rows across events AND projections inside an active tx."""
        cutoff_ms = int(now_ms) - (self.retention_days * 86_400 * 1000)
        deleted = 0

        # 1. Retention age prune for historical events
        age_row = self._conn.execute(
            "SELECT MAX(seq) AS max_del FROM events WHERE observed_at < ?",
            (cutoff_ms,),
        ).fetchone()
        max_del = int(age_row["max_del"]) if age_row and age_row["max_del"] is not None else 0
        if max_del > 0:
            cur = self._conn.execute("DELETE FROM events WHERE seq <= ?", (max_del,))
            deleted += int(cur.rowcount or 0)
            self._bump_min_retained_seq_in_tx(max_del + 1)

        # 2. Row cap prune for historical events
        cnt_row = self._conn.execute("SELECT COUNT(*) AS c FROM events").fetchone()
        count = int(cnt_row["c"]) if cnt_row else 0
        if count > self.max_rows:
            excess = count - self.max_rows
            cap_row = self._conn.execute(
                "SELECT seq FROM events ORDER BY seq ASC LIMIT 1 OFFSET ?",
                (excess - 1,),
            ).fetchone()
            if cap_row is not None:
                cut_seq = int(cap_row["seq"])
                cur = self._conn.execute("DELETE FROM events WHERE seq <= ?", (cut_seq,))
                deleted += int(cur.rowcount or 0)
                self._bump_min_retained_seq_in_tx(cut_seq + 1)

        # 3. Retention cleanup for ended/cancelled calendar projections & terminal notifications
        self._conn.execute("DELETE FROM calendar_items WHERE ends_at < ?", (cutoff_ms,))
        self._conn.execute(
            "DELETE FROM notification_states WHERE updated_at < ? "
            "AND state IN ('dismissed_loy', 'dismissed_source', 'expired')",
            (cutoff_ms,),
        )
        return deleted

    def _bump_min_retained_seq_in_tx(self, new_min: int) -> None:
        row = self._conn.execute("SELECT value FROM store_meta WHERE key = 'min_retained_seq'").fetchone()
        cur = int(row["value"]) if row else 0
        if new_min > cur:
            self._conn.execute(
                "INSERT OR REPLACE INTO store_meta(key, value) VALUES ('min_retained_seq', ?)",
                (str(new_min),),
            )

    def prune(self, *, now_ms: Optional[int] = None) -> int:
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE;")
            try:
                deleted = self._enforce_bounds_in_tx(now)
                self._conn.execute("COMMIT;")
                return deleted
            except Exception:
                self._conn.execute("ROLLBACK;")
                raise

    # --- Mutable projection: Calendar planned events (atomic event + projection write) ---
    def upsert_calendar_item(
        self,
        *,
        source: str,
        calendar_uid: str,
        title: str,
        starts_at: int,
        ends_at: int,
        privacy: str = "personal",
        now_ms: Optional[int] = None,
    ) -> Optional[EventRecord]:
        """
        Atomically upsert a planned calendar item and append its immutable event.
        Rejects stale/out-of-order source updates (`now_ms < existing.updated_at`).
        """
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        clean_title = str(title or "").strip()[:160]
        if not clean_title or ends_at <= starts_at:
            return None
        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE;")
            try:
                existing = self._conn.execute(
                    "SELECT * FROM calendar_items WHERE source = ? AND calendar_uid = ?",
                    (source, calendar_uid),
                ).fetchone()
                if existing is not None:
                    if now < int(existing["updated_at"]):
                        self._conn.execute("COMMIT;")
                        return None
                    if (
                        existing["status"] == "scheduled"
                        and existing["title"] == clean_title
                        and int(existing["starts_at"]) == int(starts_at)
                        and int(existing["ends_at"]) == int(ends_at)
                    ):
                        self._conn.execute("COMMIT;")
                        return None

                ev_type = "calendar.event.planned" if existing is None else "calendar.event.updated"
                src_ev_id = f"{calendar_uid}:{ev_type}:{starts_at}:{ends_at}:{hash(clean_title) & 0xFFFFFFFF:x}"
                norm = EventInput(
                    event_type=ev_type,
                    source=source,
                    source_event_id=src_ev_id,
                    kind="planned",
                    category="calendar",
                    status="scheduled",
                    privacy=privacy,
                    title=clean_title,
                    subtitle="",
                    occurred_at=int(starts_at),
                    observed_at=now,
                    ends_at=int(ends_at),
                    correlation_id=calendar_uid,
                    payload={"calendar_uid": calendar_uid, "starts_at": int(starts_at), "ends_at": int(ends_at)},
                ).normalized(now_ms=now)
                rec, _ = self._append_in_tx(norm)
                self._conn.execute(
                    """
                    INSERT OR REPLACE INTO calendar_items
                    (source, calendar_uid, title, starts_at, ends_at, status, privacy, updated_at, last_seq)
                    VALUES (?, ?, ?, ?, ?, 'scheduled', ?, ?, ?)
                    """,
                    (source, calendar_uid, clean_title, int(starts_at), int(ends_at), privacy, now, rec.seq),
                )
                self._conn.execute("COMMIT;")
            except Exception:
                self._conn.execute("ROLLBACK;")
                raise
            self._maybe_checkpoint_wal()
            return rec

    def cancel_calendar_item(
        self,
        *,
        source: str,
        calendar_uid: str,
        now_ms: Optional[int] = None,
    ) -> Optional[EventRecord]:
        """Atomically mark a scheduled calendar item cancelled and emit `calendar.event.cancelled`."""
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE;")
            try:
                existing = self._conn.execute(
                    "SELECT * FROM calendar_items WHERE source = ? AND calendar_uid = ?",
                    (source, calendar_uid),
                ).fetchone()
                if existing is None or existing["status"] == "cancelled" or now < int(existing["updated_at"]):
                    self._conn.execute("COMMIT;")
                    return None
                src_ev_id = f"{calendar_uid}:cancelled:{now}"
                norm = EventInput(
                    event_type="calendar.event.cancelled",
                    source=source,
                    source_event_id=src_ev_id,
                    kind="planned",
                    category="calendar",
                    status="cancelled",
                    privacy=str(existing["privacy"]),
                    title=str(existing["title"]),
                    subtitle="Cancelled",
                    occurred_at=int(existing["starts_at"]),
                    observed_at=now,
                    ends_at=int(existing["ends_at"]),
                    correlation_id=calendar_uid,
                    payload={"calendar_uid": calendar_uid},
                ).normalized(now_ms=now)
                rec, _ = self._append_in_tx(norm)
                self._conn.execute(
                    "UPDATE calendar_items SET status = 'cancelled', updated_at = ?, last_seq = ? "
                    "WHERE source = ? AND calendar_uid = ?",
                    (now, rec.seq, source, calendar_uid),
                )
                self._conn.execute("COMMIT;")
            except Exception:
                self._conn.execute("ROLLBACK;")
                raise
            self._maybe_checkpoint_wal()
            return rec

    def active_calendar_uids(self, source: str, *, now_ms: Optional[int] = None) -> List[str]:
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        with self._lock:
            rows = self._conn.execute(
                "SELECT calendar_uid FROM calendar_items WHERE source = ? AND status = 'scheduled' AND ends_at > ?",
                (source, now),
            ).fetchall()
            return [str(r["calendar_uid"]) for r in rows]

    # --- Mutable projection: Notification lifecycle foundation ---
    def transition_notification(
        self,
        *,
        notification_id: str,
        state: str,
        source: str = "notifications",
        category: str = "notification",
        title: str = "",
        subtitle: str = "",
        privacy: str = "personal",
        expires_at: Optional[int] = None,
        device_id: Optional[str] = None,
        payload: Optional[Dict[str, Any]] = None,
        now_ms: Optional[int] = None,
    ) -> Tuple[EventRecord, Dict[str, Any]]:
        """
        Record a notification lifecycle transition (`received`, `updated`, `acknowledged`,
        `dismissed_loy`, `dismissed_source`, `expired`).
        Explicitly separates `acknowledged` from `dismissed_loy` and `dismissed_source`.
        """
        if state not in NOTIFICATION_STATES:
            raise ValueError(f"Unsupported notification state: {state}")
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        nid = str(notification_id).strip()[:128]
        if not nid:
            raise ValueError("notification_id is required")

        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE;")
            try:
                existing = self._conn.execute(
                    "SELECT * FROM notification_states WHERE notification_id = ?",
                    (nid,),
                ).fetchone()
                if existing is not None:
                    cur_state = str(existing["state"])
                    if now < int(existing["updated_at"]):
                        raise ValueError("Stale notification transition rejected")
                    if cur_state in ("expired", "dismissed_source") and state in ("received", "updated", "acknowledged"):
                        raise ValueError(f"Invalid notification transition {cur_state} -> {state}")

                eff_source = str(source or (existing["source"] if existing else "notifications"))
                eff_cat = str(category or (existing["category"] if existing else "notification"))
                eff_title = str(title or (existing["title"] if existing else "Notification"))[:160]
                eff_sub = str(subtitle if subtitle != "" else (existing["subtitle"] if existing else ""))[:240]
                eff_priv = str(privacy or (existing["privacy"] if existing else "personal"))
                eff_exp = expires_at if expires_at is not None else (existing["expires_at"] if existing else None)

                received_at = int(existing["received_at"]) if existing else now
                ack_at = existing["acknowledged_at"] if existing else None
                dloy_at = existing["dismissed_loy_at"] if existing else None
                dsrc_at = existing["dismissed_source_at"] if existing else None
                if state == "acknowledged":
                    ack_at = now
                elif state == "dismissed_loy":
                    dloy_at = now
                elif state == "dismissed_source":
                    dsrc_at = now

                ev_type = f"notification.{state}"
                src_ev_id = f"notif:{nid}:{state}:{now}"
                norm = EventInput(
                    event_type=ev_type,
                    source=eff_source,
                    source_event_id=src_ev_id,
                    kind="observed",
                    category=eff_cat,
                    status=state,
                    privacy=eff_priv,
                    title=eff_title,
                    subtitle=eff_sub,
                    occurred_at=now,
                    observed_at=now,
                    ends_at=eff_exp,
                    correlation_id=nid,
                    device_id=device_id,
                    payload=sanitize_payload(payload, event_type=ev_type),
                ).normalized(now_ms=now)
                rec, _ = self._append_in_tx(norm)
                self._conn.execute(
                    """
                    INSERT OR REPLACE INTO notification_states (
                        notification_id, source, category, title, subtitle, state, privacy,
                        received_at, updated_at, acknowledged_at, dismissed_loy_at,
                        dismissed_source_at, expires_at, last_seq
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        nid, eff_source, eff_cat, eff_title, eff_sub, state, eff_priv,
                        received_at, now, ack_at, dloy_at, dsrc_at, eff_exp, rec.seq,
                    ),
                )
                row = self._conn.execute(
                    "SELECT * FROM notification_states WHERE notification_id = ?", (nid,)
                ).fetchone()
                self._conn.execute("COMMIT;")
            except Exception:
                self._conn.execute("ROLLBACK;")
                raise
            self._maybe_checkpoint_wal()
            return rec, dict(row)

    def get_notification_state(self, notification_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM notification_states WHERE notification_id = ?", (notification_id,)
            ).fetchone()
            return dict(row) if row else None

    def query_notification_history(
        self,
        *,
        privacy_class: str = "personal",
        limit: int = 50,
    ) -> List[Dict[str, Any]]:
        """Return recent terminal notifications (`dismissed_loy`, `dismissed_source`, `expired`)."""
        with self._lock:
            rows = self._conn.execute(
                "SELECT * FROM notification_states "
                "WHERE state IN ('dismissed_loy', 'dismissed_source', 'expired') "
                "ORDER BY updated_at DESC LIMIT ?",
                (max(1, min(int(limit), 200)),),
            ).fetchall()
        out: List[Dict[str, Any]] = []
        for r in rows:
            if privacy_class == "room_safe" and r["privacy"] not in ("public", "room_safe"):
                continue
            out.append({
                "notification_id": str(r["notification_id"]),
                "source": str(r["source"]),
                "category": str(r["category"]),
                "title": str(r["title"]),
                "subtitle": str(r["subtitle"]),
                "state": str(r["state"]),
                "acknowledged": r["acknowledged_at"] is not None,
                "dismissed_loy": r["dismissed_loy_at"] is not None,
                "dismissed_source": r["dismissed_source_at"] is not None,
                "received_at": int(r["received_at"]),
                "updated_at": int(r["updated_at"]),
                "seq": int(r["last_seq"]),
            })
        return out

    # --- Queries, Snapshot, Delta Sync, and Common Timeline Projection ---
    def query_events(
        self,
        *,
        privacy_class: str = "personal",
        category: Optional[str] = None,
        kind: Optional[str] = None,
        since_ms: Optional[int] = None,
        limit: int = 100,
    ) -> List[Dict[str, Any]]:
        clauses: List[str] = []
        params: List[Any] = []
        if category:
            clauses.append("category = ?")
            params.append(category)
        if kind:
            clauses.append("kind = ?")
            params.append(kind)
        if since_ms is not None:
            clauses.append("occurred_at >= ?")
            params.append(int(since_ms))
        where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
        # Over-fetch slightly before privacy projection so filtered result honors `limit`.
        fetch_limit = max(1, min(int(limit), 500)) * 2
        with self._lock:
            rows = self._conn.execute(
                f"SELECT * FROM events {where} ORDER BY seq DESC LIMIT ?",
                (*params, fetch_limit),
            ).fetchall()
        out: List[Dict[str, Any]] = []
        for r in rows:
            proj = project_event_for_privacy(_row_to_event(r), privacy_class)
            if proj is not None:
                out.append(proj)
                if len(out) >= limit:
                    break
        return out

    def deltas_since(
        self,
        cursor: int,
        *,
        privacy_class: str = "personal",
        limit: int = 200,
        expected_epoch: Optional[str] = None,
    ) -> Dict[str, Any]:
        """Return monotonic delta events with `seq > cursor`, or signal resync on gap/epoch mismatch."""
        with self._lock:
            latest = self.latest_seq()
            min_seq = self.min_retained_seq()
            epoch = self.store_epoch()
            if expected_epoch and epoch and expected_epoch != epoch:
                return {
                    "resync_required": True,
                    "reason": "store_recreated",
                    "seq": latest,
                    "min_seq": min_seq,
                    "epoch": epoch,
                    "events": [],
                }
            if cursor > 0 and min_seq > 0 and cursor < (min_seq - 1):
                return {
                    "resync_required": True,
                    "reason": "retention_gap",
                    "seq": latest,
                    "min_seq": min_seq,
                    "epoch": epoch,
                    "events": [],
                }
            if cursor > latest:
                return {
                    "resync_required": True,
                    "reason": "cursor_ahead",
                    "seq": latest,
                    "min_seq": min_seq,
                    "epoch": epoch,
                    "events": [],
                }
            rows = self._conn.execute(
                "SELECT * FROM events WHERE seq > ? ORDER BY seq ASC LIMIT ?",
                (int(cursor), max(1, min(int(limit), 500))),
            ).fetchall()
        projected: List[Dict[str, Any]] = []
        for r in rows:
            proj = project_event_for_privacy(_row_to_event(r), privacy_class)
            if proj is not None:
                projected.append(proj)
        return {
            "resync_required": False,
            "seq": latest,
            "min_seq": min_seq,
            "epoch": epoch,
            "events": projected,
        }

    def timeline_projection(
        self,
        *,
        privacy_class: str = "personal",
        now_ms: Optional[int] = None,
        category: Optional[str] = None,
        limit: int = 100,
    ) -> Dict[str, Any]:
        """
        Common timeline projection separating:
        - `upcoming`: planned calendar items starting in the future (cancelled excluded)
        - `current`: active in-progress calendar items & un-dismissed notifications
        - `completed`: observed historical events (scenes, automations, dev, alerts, devices, security)
        """
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        with self._lock:
            seq = self.latest_seq()
            min_seq = self.min_retained_seq()
            cal_rows = self._conn.execute(
                "SELECT * FROM calendar_items WHERE status = 'scheduled' AND ends_at > ? ORDER BY starts_at ASC",
                (now,),
            ).fetchall()
            notif_rows = self._conn.execute(
                "SELECT * FROM notification_states WHERE state IN ('received', 'updated', 'acknowledged') "
                "ORDER BY updated_at DESC LIMIT 50"
            ).fetchall()

        upcoming: List[Dict[str, Any]] = []
        current: List[Dict[str, Any]] = []

        if category in (None, "", "calendar"):
            for r in cal_rows:
                item_title = "Busy" if (privacy_class == "room_safe" and r["privacy"] != "public") else str(r["title"])
                item = {
                    "id": f"cal:{r['calendar_uid']}",
                    "kind": "planned",
                    "category": "calendar",
                    "status": "active" if int(r["starts_at"]) <= now < int(r["ends_at"]) else "scheduled",
                    "title": item_title,
                    "starts_at": int(r["starts_at"]),
                    "ends_at": int(r["ends_at"]),
                    "privacy": "room_safe" if privacy_class == "room_safe" else str(r["privacy"]),
                    "seq": int(r["last_seq"]),
                }
                if int(r["starts_at"]) <= now < int(r["ends_at"]):
                    current.append(item)
                else:
                    upcoming.append(item)

        notifications: List[Dict[str, Any]] = []
        for r in notif_rows:
            if privacy_class == "room_safe" and r["privacy"] not in ("public", "room_safe"):
                continue
            if r["expires_at"] is not None and int(r["expires_at"]) <= now:
                continue
            n_item = {
                "notification_id": str(r["notification_id"]),
                "source": str(r["source"]),
                "category": str(r["category"]),
                "title": str(r["title"]),
                "subtitle": str(r["subtitle"]),
                "state": str(r["state"]),
                "acknowledged": r["acknowledged_at"] is not None,
                "dismissed_loy": r["dismissed_loy_at"] is not None,
                "dismissed_source": r["dismissed_source_at"] is not None,
                "received_at": int(r["received_at"]),
                "updated_at": int(r["updated_at"]),
                "seq": int(r["last_seq"]),
            }
            notifications.append(n_item)
            if category in (None, "", "notification", r["category"]):
                current.append(
                    {
                        "id": f"notif:{r['notification_id']}",
                        "kind": "observed",
                        "category": str(r["category"]),
                        "status": str(r["state"]),
                        "title": str(r["title"]),
                        "subtitle": str(r["subtitle"]),
                        "occurred_at": int(r["updated_at"]),
                        "seq": int(r["last_seq"]),
                    }
                )

        completed = self.query_events(
            privacy_class=privacy_class,
            category=category or None,
            kind="observed",
            limit=limit,
        )
        return {
            "v": EVENT_SCHEMA_VERSION,
            "seq": seq,
            "min_seq": min_seq,
            "privacy_class": privacy_class,
            "upcoming": upcoming,
            "current": current,
            "completed": completed,
            "notifications": notifications,
        }

    def snapshot(
        self,
        *,
        privacy_class: str = "personal",
        limit: int = 100,
        now_ms: Optional[int] = None,
    ) -> Dict[str, Any]:
        proj = self.timeline_projection(privacy_class=privacy_class, now_ms=now_ms, limit=limit)
        return {
            "type": "events.snapshot",
            "v": EVENT_SCHEMA_VERSION,
            "seq": proj["seq"],
            "min_seq": proj["min_seq"],
            "epoch": self.store_epoch(),
            "privacy_class": privacy_class,
            "timeline": {
                "upcoming": proj["upcoming"],
                "current": proj["current"],
                "completed": proj["completed"],
            },
            "notifications": proj["notifications"],
        }
