"""
Isolated SQLite store for P6A Local Audio Intelligence.

Privacy invariants:
- Stored in its own `audio_sessions.db` — NEVER written to the general `EventStore`.
- Default `raw_audio_retention = False` (zero raw audio persisted).
- Default `auto_save_transcripts = False` (sessions require explicit user Save; Discard wipes).
- Separate retention windows for transcripts and metadata.
- Zero transcript text written to logs.
"""
from __future__ import annotations

import json
import sqlite3
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional


@dataclass
class AudioPrivacyPrefs:
    raw_audio_retention: bool = False
    auto_save_transcripts: bool = False
    share_captions_to_personal_displays: bool = False
    share_meeting_summaries_to_personal_displays: bool = False
    transcript_retention_days: int = 30
    metadata_retention_days: int = 90

    def to_dict(self) -> Dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, raw: Optional[Dict[str, Any]]) -> "AudioPrivacyPrefs":
        if not isinstance(raw, dict):
            return cls()
        return cls(
            raw_audio_retention=bool(raw.get("raw_audio_retention", False)),
            auto_save_transcripts=bool(raw.get("auto_save_transcripts", False)),
            share_captions_to_personal_displays=bool(raw.get("share_captions_to_personal_displays", False)),
            share_meeting_summaries_to_personal_displays=bool(
                raw.get("share_meeting_summaries_to_personal_displays", False)
            ),
            transcript_retention_days=max(1, min(365, int(raw.get("transcript_retention_days", 30)))),
            metadata_retention_days=max(1, min(365, int(raw.get("metadata_retention_days", 90)))),
        )


class AudioSessionStore:
    def __init__(self, db_path: Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._init_db()

    def _conn(self) -> sqlite3.Connection:
        con = sqlite3.connect(str(self.db_path), timeout=5.0)
        con.row_factory = sqlite3.Row
        con.execute("PRAGMA foreign_keys = ON")
        return con

    def _init_db(self) -> None:
        with self._conn() as con:
            con.executescript(
                """
                CREATE TABLE IF NOT EXISTS privacy_prefs (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    payload TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS sessions (
                    session_id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    source TEXT NOT NULL,
                    processor_id TEXT NOT NULL,
                    model_id TEXT NOT NULL,
                    language TEXT NOT NULL,
                    started_at_ms INTEGER NOT NULL,
                    ended_at_ms INTEGER NOT NULL,
                    duration_ms INTEGER NOT NULL,
                    raw_audio_retained INTEGER NOT NULL DEFAULT 0,
                    created_at_ms INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS segments (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    session_id TEXT NOT NULL REFERENCES sessions(session_id) ON DELETE CASCADE,
                    seq INTEGER NOT NULL,
                    start_ms INTEGER NOT NULL,
                    end_ms INTEGER NOT NULL,
                    text TEXT NOT NULL,
                    language TEXT NOT NULL DEFAULT ''
                );
                CREATE TABLE IF NOT EXISTS bookmarks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    session_id TEXT NOT NULL REFERENCES sessions(session_id) ON DELETE CASCADE,
                    offset_ms INTEGER NOT NULL,
                    label TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS meeting_artifacts (
                    artifact_id TEXT PRIMARY KEY,
                    session_id TEXT NOT NULL UNIQUE REFERENCES sessions(session_id) ON DELETE CASCADE,
                    transcript_revision INTEGER NOT NULL DEFAULT 1,
                    model_id TEXT NOT NULL,
                    runtime TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'ready',
                    reviewed INTEGER NOT NULL DEFAULT 0,
                    payload_json TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS action_items (
                    item_id TEXT PRIMARY KEY,
                    session_id TEXT NOT NULL REFERENCES sessions(session_id) ON DELETE CASCADE,
                    artifact_id TEXT NOT NULL REFERENCES meeting_artifacts(artifact_id) ON DELETE CASCADE,
                    description TEXT NOT NULL,
                    owner TEXT,
                    deadline TEXT,
                    segment_seqs_json TEXT NOT NULL DEFAULT '[]',
                    confirmed INTEGER NOT NULL DEFAULT 0,
                    completed INTEGER NOT NULL DEFAULT 0,
                    updated_at_ms INTEGER NOT NULL
                );
                """
            )

    def get_privacy_prefs(self) -> AudioPrivacyPrefs:
        with self._conn() as con:
            row = con.execute("SELECT payload FROM privacy_prefs WHERE id = 1").fetchone()
            if not row:
                return AudioPrivacyPrefs()
            try:
                return AudioPrivacyPrefs.from_dict(json.loads(row["payload"]))
            except Exception:
                return AudioPrivacyPrefs()

    def save_privacy_prefs(self, prefs: AudioPrivacyPrefs) -> AudioPrivacyPrefs:
        with self._conn() as con:
            con.execute(
                "INSERT INTO privacy_prefs (id, payload) VALUES (1, ?) "
                "ON CONFLICT(id) DO UPDATE SET payload = excluded.payload",
                (json.dumps(prefs.to_dict()),),
            )
        return prefs

    def save_session(
        self,
        *,
        session_id: str,
        title: str,
        source: str,
        processor_id: str,
        model_id: str,
        language: str,
        started_at_ms: int,
        ended_at_ms: int,
        duration_ms: int,
        segments: List[Dict[str, Any]],
        bookmarks: List[Dict[str, Any]],
        raw_audio_retained: bool = False,
    ) -> Dict[str, Any]:
        now_ms = int(time.time() * 1000)
        clean_title = (title or "Untitled Session").strip()[:120] or "Untitled Session"
        with self._conn() as con:
            con.execute(
                """
                INSERT INTO sessions (
                    session_id, title, source, processor_id, model_id, language,
                    started_at_ms, ended_at_ms, duration_ms, raw_audio_retained, created_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(session_id) DO UPDATE SET
                    title = excluded.title,
                    ended_at_ms = excluded.ended_at_ms,
                    duration_ms = excluded.duration_ms
                """,
                (
                    session_id,
                    clean_title,
                    source,
                    processor_id,
                    model_id,
                    language,
                    int(started_at_ms),
                    int(ended_at_ms),
                    int(duration_ms),
                    1 if raw_audio_retained else 0,
                    now_ms,
                ),
            )
            con.execute("DELETE FROM segments WHERE session_id = ?", (session_id,))
            for seg in segments:
                con.execute(
                    "INSERT INTO segments (session_id, seq, start_ms, end_ms, text, language) VALUES (?, ?, ?, ?, ?, ?)",
                    (
                        session_id,
                        int(seg.get("seq", 0)),
                        int(seg.get("start_ms", 0)),
                        int(seg.get("end_ms", 0)),
                        str(seg.get("text", "")),
                        str(seg.get("language", language)),
                    ),
                )
            con.execute("DELETE FROM bookmarks WHERE session_id = ?", (session_id,))
            for bm in bookmarks:
                con.execute(
                    "INSERT INTO bookmarks (session_id, offset_ms, label, created_at_ms) VALUES (?, ?, ?, ?)",
                    (
                        session_id,
                        int(bm.get("offset_ms", 0)),
                        str(bm.get("label", "Bookmark"))[:120],
                        int(bm.get("created_at_ms", now_ms)),
                    ),
                )
        return self.get_session(session_id) or {}

    def get_session(self, session_id: str) -> Optional[Dict[str, Any]]:
        with self._conn() as con:
            row = con.execute("SELECT * FROM sessions WHERE session_id = ?", (session_id,)).fetchone()
            if not row:
                return None
            segs = [
                dict(r)
                for r in con.execute(
                    "SELECT seq, start_ms, end_ms, text, language FROM segments WHERE session_id = ? ORDER BY seq ASC",
                    (session_id,),
                ).fetchall()
            ]
            bms = [
                dict(r)
                for r in con.execute(
                    "SELECT offset_ms, label, created_at_ms FROM bookmarks WHERE session_id = ? ORDER BY offset_ms ASC",
                    (session_id,),
                ).fetchall()
            ]
            d = dict(row)
            d["raw_audio_retained"] = bool(d.get("raw_audio_retained"))
            d["segments"] = segs
            d["bookmarks"] = bms
            d["segment_count"] = len(segs)
            d["bookmark_count"] = len(bms)
            return d

    def list_sessions(self, query: str = "", limit: int = 50) -> List[Dict[str, Any]]:
        q = (query or "").strip()
        with self._conn() as con:
            if q:
                like = f"%{q}%"
                rows = con.execute(
                    """
                    SELECT DISTINCT s.* FROM sessions s
                    LEFT JOIN segments seg ON seg.session_id = s.session_id
                    LEFT JOIN bookmarks bm ON bm.session_id = s.session_id
                    WHERE s.title LIKE ? OR seg.text LIKE ? OR bm.label LIKE ?
                    ORDER BY s.started_at_ms DESC LIMIT ?
                    """,
                    (like, like, like, max(1, min(200, int(limit)))),
                ).fetchall()
            else:
                rows = con.execute(
                    "SELECT * FROM sessions ORDER BY started_at_ms DESC LIMIT ?",
                    (max(1, min(200, int(limit))),),
                ).fetchall()
            out: List[Dict[str, Any]] = []
            for r in rows:
                sid = r["session_id"]
                seg_rows = con.execute(
                    "SELECT text FROM segments WHERE session_id = ? ORDER BY seq ASC",
                    (sid,),
                ).fetchall()
                bm_cnt = con.execute(
                    "SELECT COUNT(*) AS c FROM bookmarks WHERE session_id = ?", (sid,)
                ).fetchone()["c"]
                item = dict(r)
                item["raw_audio_retained"] = bool(item.get("raw_audio_retained"))
                item["segment_count"] = len(seg_rows)
                item["bookmark_count"] = int(bm_cnt)
                preview = " ".join(sr["text"] for sr in seg_rows[:3]).strip()
                item["preview"] = preview[:220]
                out.append(item)
            return out

    def delete_session(self, session_id: str) -> bool:
        with self._conn() as con:
            cur = con.execute("DELETE FROM sessions WHERE session_id = ?", (session_id,))
            deleted = cur.rowcount > 0
        if deleted:
            # Flush WAL and reclaim freed SQLite pages at the application layer (not forensic SSD erasure).
            try:
                with self._conn() as con:
                    con.execute("PRAGMA wal_checkpoint(TRUNCATE)")
                    con.execute("VACUUM")
            except Exception:
                pass
        return deleted

    def purge_expired(self, now_ms: Optional[int] = None) -> Dict[str, int]:
        """Enforce separate transcript and metadata retention windows."""
        prefs = self.get_privacy_prefs()
        now = int(now_ms if now_ms is not None else time.time() * 1000)
        tx_cutoff = now - prefs.transcript_retention_days * 86_400_000
        meta_cutoff = now - prefs.metadata_retention_days * 86_400_000
        with self._conn() as con:
            seg_cur = con.execute(
                "DELETE FROM segments WHERE session_id IN "
                "(SELECT session_id FROM sessions WHERE ended_at_ms < ? AND source != 'phone')",
                (tx_cutoff,),
            )
            # Meetings sent from a phone stay until the user deletes them.
            sess_cur = con.execute("DELETE FROM sessions WHERE ended_at_ms < ? AND source != 'phone'", (meta_cutoff,))
            return {"purged_segments": seg_cur.rowcount, "purged_sessions": sess_cur.rowcount}

    def export_session(self, session_id: str, fmt: str = "md") -> Optional[tuple[str, str]]:
        sess = self.get_session(session_id)
        if not sess:
            return None
        f = (fmt or "md").lower()
        if f == "json":
            return "application/json; charset=utf-8", json.dumps(sess, indent=2, ensure_ascii=False)
        from_phone = sess["source"] == "phone"
        if f == "txt":
            lines = [
                f"{sess['title']} (from phone)" if from_phone else f"{sess['title']} ({sess['model_id']} · {sess['language']})",
                "-" * 60,
            ]
            art = self.get_meeting_artifact(session_id) if from_phone else None
            p = (art or {}).get("payload") or {}
            if p.get("executive_summary"):
                lines += ["SUMMARY", str(p["executive_summary"]), ""]
            if (art or {}).get("action_items"):
                lines.append("TO-DOS")
                lines += [f"[{'x' if ai['completed'] else ' '}] {ai['description']}" for ai in art["action_items"]]
                lines.append("")
            if p.get("notes"):
                lines += ["NOTES", str(p["notes"]), ""]
            if len(lines) > 2:
                lines.append("TRANSCRIPT")
            for seg in sess["segments"]:
                mm, ss = divmod(int(seg["start_ms"]) // 1000, 60)
                lines.append(f"[{mm:02d}:{ss:02d}] {seg['text']}")
            if sess["bookmarks"]:
                lines.append("")
                lines.append("Bookmarks:")
                for bm in sess["bookmarks"]:
                    mm, ss = divmod(int(bm["offset_ms"]) // 1000, 60)
                    lines.append(f"  - [{mm:02d}:{ss:02d}] {bm['label']}")
            return "text/plain; charset=utf-8", "\n".join(lines) + "\n"
        # Default: Markdown
        lines = [
            f"# {sess['title']}",
            "",
            f"- **Session ID:** `{sess['session_id']}`",
            "- **Source:** sent from a phone" if from_phone else
            f"- **Source:** `{sess['source']}` · **Processor:** `{sess['processor_id']}` · **Model:** `{sess['model_id']}` · **Language:** `{sess['language']}`",
            f"- **Duration:** `{sess['duration_ms'] / 1000.0:.1f}s` · **Raw Audio Retained:** `{sess['raw_audio_retained']}`",
            "",
            "## Transcript",
            "",
        ]
        for seg in sess["segments"]:
            mm, ss = divmod(int(seg["start_ms"]) // 1000, 60)
            lines.append(f"- **[{mm:02d}:{ss:02d}]** {seg['text']}")
        if sess["bookmarks"]:
            lines.extend(["", "## Bookmarks", ""])
            for bm in sess["bookmarks"]:
                mm, ss = divmod(int(bm["offset_ms"]) // 1000, 60)
                lines.append(f"- **[{mm:02d}:{ss:02d}]** {bm['label']}")
        art = self.get_meeting_artifact(session_id)
        if art:
            p = art.get("payload") or {}
            lines.extend([
                "",
                "## Meeting Intelligence",
                "",
                f"- **Model:** `{art['model_id']}` (`{art['runtime']}`) · **Reviewed:** `{art['reviewed']}`",
                "",
                f"### Executive Summary",
                "",
                str(p.get("executive_summary") or ""),
            ])
            if p.get("notes"):
                lines.extend(["", "### Notes", "", str(p["notes"])])
            if p.get("decisions"):
                lines.extend(["", "### Decisions", ""])
                for dec in p["decisions"]:
                    cites = ", ".join(f"#{s}" for s in dec.get("segment_seqs", []))
                    lines.append(f"- {dec.get('text', '')} *(refs: {cites})*")
            if art.get("action_items"):
                lines.extend(["", "### Action Items", ""])
                for ai in art["action_items"]:
                    chk = "x" if ai["completed"] else " "
                    conf = "confirmed" if ai["confirmed"] else "proposed"
                    own = f" · Owner: {ai['owner']}" if ai.get("owner") else ""
                    dl = f" · Due: {ai['deadline']}" if ai.get("deadline") else ""
                    lines.append(f"- [{chk}] {ai['description']} ({conf}{own}{dl})")
        return "text/markdown; charset=utf-8", "\n".join(lines) + "\n"

    # --- P6B Meeting Intelligence Artifacts & Action Items (strictly separate from transcript) ---

    def save_meeting_artifact(
        self,
        *,
        artifact_id: str,
        session_id: str,
        transcript_revision: int,
        model_id: str,
        runtime: str,
        payload: Dict[str, Any],
        action_items: List[Dict[str, Any]],
        reviewed: bool = False,
    ) -> Dict[str, Any]:
        now_ms = int(time.time() * 1000)
        with self._conn() as con:
            con.execute("DELETE FROM meeting_artifacts WHERE session_id = ?", (session_id,))
            con.execute(
                """
                INSERT INTO meeting_artifacts (
                    artifact_id, session_id, transcript_revision, model_id, runtime,
                    status, reviewed, payload_json, created_at_ms, updated_at_ms
                ) VALUES (?, ?, ?, ?, ?, 'ready', ?, ?, ?, ?)
                """,
                (
                    artifact_id,
                    session_id,
                    int(transcript_revision),
                    model_id,
                    runtime,
                    1 if reviewed else 0,
                    json.dumps(payload, ensure_ascii=False),
                    now_ms,
                    now_ms,
                ),
            )
            for ai in action_items:
                con.execute(
                    """
                    INSERT INTO action_items (
                        item_id, session_id, artifact_id, description, owner, deadline,
                        segment_seqs_json, confirmed, completed, updated_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        str(ai["item_id"]),
                        session_id,
                        artifact_id,
                        str(ai["description"])[:300],
                        (str(ai["owner"]).strip()[:80] or None) if ai.get("owner") else None,
                        (str(ai["deadline"]).strip()[:80] or None) if ai.get("deadline") else None,
                        json.dumps(ai.get("segment_seqs") or []),
                        1 if ai.get("confirmed") else 0,
                        1 if ai.get("completed") else 0,
                        now_ms,
                    ),
                )
        return self.get_meeting_artifact(session_id) or {}

    def get_meeting_artifact(self, session_id: str) -> Optional[Dict[str, Any]]:
        with self._conn() as con:
            row = con.execute("SELECT * FROM meeting_artifacts WHERE session_id = ?", (session_id,)).fetchone()
            if not row:
                return None
            ais = con.execute(
                "SELECT * FROM action_items WHERE session_id = ? ORDER BY rowid ASC", (session_id,)
            ).fetchall()
            items = []
            for a in ais:
                d = dict(a)
                d["segment_seqs"] = json.loads(d.pop("segment_seqs_json", "[]") or "[]")
                d["confirmed"] = bool(d["confirmed"])
                d["completed"] = bool(d["completed"])
                items.append(d)
            out = dict(row)
            out["reviewed"] = bool(out["reviewed"])
            out["payload"] = json.loads(out.pop("payload_json", "{}") or "{}")
            out["action_items"] = items
            return out

    def update_meeting_artifact(
        self,
        session_id: str,
        *,
        executive_summary: Optional[str] = None,
        reviewed: Optional[bool] = None,
        decisions: Optional[List[Dict[str, Any]]] = None,
    ) -> Optional[Dict[str, Any]]:
        cur = self.get_meeting_artifact(session_id)
        if not cur:
            return None
        payload = dict(cur["payload"])
        if executive_summary is not None:
            payload["executive_summary"] = str(executive_summary).strip()[:4000]
        if decisions is not None:
            payload["decisions"] = decisions
        new_reviewed = cur["reviewed"] if reviewed is None else bool(reviewed)
        now_ms = int(time.time() * 1000)
        with self._conn() as con:
            con.execute(
                "UPDATE meeting_artifacts SET payload_json = ?, reviewed = ?, updated_at_ms = ? WHERE session_id = ?",
                (json.dumps(payload, ensure_ascii=False), 1 if new_reviewed else 0, now_ms, session_id),
            )
        return self.get_meeting_artifact(session_id)

    def update_action_item(
        self,
        session_id: str,
        item_id: str,
        *,
        description: Optional[str] = None,
        owner: Any = ...,
        deadline: Any = ...,
        confirmed: Optional[bool] = None,
        completed: Optional[bool] = None,
    ) -> Optional[Dict[str, Any]]:
        with self._conn() as con:
            row = con.execute(
                "SELECT * FROM action_items WHERE session_id = ? AND item_id = ?", (session_id, item_id)
            ).fetchone()
            if not row:
                return None
            new_desc = row["description"] if description is None else (str(description).strip()[:300] or row["description"])
            new_owner = row["owner"] if owner is ... else ((str(owner).strip()[:80] or None) if owner else None)
            new_dl = row["deadline"] if deadline is ... else ((str(deadline).strip()[:80] or None) if deadline else None)
            new_conf = row["confirmed"] if confirmed is None else (1 if confirmed else 0)
            new_comp = row["completed"] if completed is None else (1 if completed else 0)
            now_ms = int(time.time() * 1000)
            con.execute(
                """
                UPDATE action_items
                SET description = ?, owner = ?, deadline = ?, confirmed = ?, completed = ?, updated_at_ms = ?
                WHERE session_id = ? AND item_id = ?
                """,
                (new_desc, new_owner, new_dl, new_conf, new_comp, now_ms, session_id, item_id),
            )
            upd = con.execute(
                "SELECT * FROM action_items WHERE session_id = ? AND item_id = ?", (session_id, item_id)
            ).fetchone()
            d = dict(upd)
            d["segment_seqs"] = json.loads(d.pop("segment_seqs_json", "[]") or "[]")
            d["confirmed"] = bool(d["confirmed"])
            d["completed"] = bool(d["completed"])
            return d

    def export_confirmed_actions(self, session_id: str, fmt: str = "md") -> Optional[tuple[str, str]]:
        sess = self.get_session(session_id)
        art = self.get_meeting_artifact(session_id)
        if not sess or not art:
            return None
        confirmed = [a for a in art.get("action_items", []) if a.get("confirmed")]
        if (fmt or "md").lower() == "json":
            return "application/json; charset=utf-8", json.dumps(
                {"session_id": session_id, "title": sess["title"], "confirmed_action_items": confirmed},
                indent=2,
                ensure_ascii=False,
            )
        lines = [f"# Confirmed Action Items — {sess['title']}", ""]
        if not confirmed:
            lines.append("_No confirmed action items yet._")
        for a in confirmed:
            chk = "x" if a["completed"] else " "
            own = f" · Owner: {a['owner']}" if a.get("owner") else " · Owner: Unassigned"
            dl = f" · Due: {a['deadline']}" if a.get("deadline") else ""
            cites = ", ".join(f"#{s}" for s in a.get("segment_seqs", []))
            lines.append(f"- [{chk}] {a['description']} ({own}{dl}; refs: {cites})")
        return "text/markdown; charset=utf-8", "\n".join(lines) + "\n"
