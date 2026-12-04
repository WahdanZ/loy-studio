"""Meetings recorded on a LOY Desk phone, saved into the Mac's meeting store.

The phone sends its own meeting record (`meeting_notes.json` shape). It becomes a
session (transcript lines as segments) plus a meeting artifact (summary, notes, to-dos).
The session id is derived from the phone's meeting id, so sending again replaces it.
"""

from __future__ import annotations

import re
from typing import Any, Dict, List

from app.audio_intelligence.store import AudioSessionStore

MAX_LINES = 20_000
MAX_LINE_CHARS = 4_000
MAX_TEXT_CHARS = 100_000
MAX_TODOS = 500
_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")


def _text(v: Any, limit: int) -> str:
    return str(v if v is not None else "").strip()[:limit]


def _ms(v: Any) -> int:
    try:
        n = int(v)
    except (TypeError, ValueError):
        return 0
    return n if 0 <= n < 10**14 else 0


def meeting_import_record(meeting: Dict[str, Any]) -> Dict[str, Any]:
    """Validate a phone meeting and turn it into store rows. Raises ValueError(code)."""
    mid = str(meeting.get("id") or "").strip()
    if not _ID.match(mid):
        raise ValueError("bad_id")
    started = _ms(meeting.get("startedAt"))
    if started == 0:
        raise ValueError("bad_start")
    ended = _ms(meeting.get("endedAt")) or started
    if ended < started:
        ended = started
    raw_lines = meeting.get("transcript")
    raw_lines = raw_lines if isinstance(raw_lines, list) else []
    if len(raw_lines) > MAX_LINES:
        raise ValueError("too_long")
    segments: List[Dict[str, Any]] = []
    for line in raw_lines:
        if not isinstance(line, dict):
            continue
        text = _text(line.get("text"), MAX_LINE_CHARS)
        if not text:
            continue
        ts = _ms(line.get("ts"))
        offset = max(0, ts - started) if ts >= started else 0
        segments.append({"seq": len(segments), "start_ms": offset, "end_ms": offset, "text": text, "language": ""})
    # Each line ends where the next one starts.
    for a, b in zip(segments, segments[1:]):
        a["end_ms"] = max(a["start_ms"], b["start_ms"])
    if segments:
        segments[-1]["end_ms"] = max(segments[-1]["start_ms"], ended - started)

    session_id = f"phone-{mid}"
    raw_todos = meeting.get("todos")
    raw_todos = raw_todos if isinstance(raw_todos, list) else []
    todos = []
    for i, t in enumerate(raw_todos[:MAX_TODOS]):
        if not isinstance(t, dict):
            continue
        desc = _text(t.get("text"), 300)
        if not desc:
            continue
        todos.append({
            "item_id": f"{session_id}-todo-{_ms(t.get('id')) or i + 1}",
            "description": desc,
            "confirmed": True,
            "completed": bool(t.get("done")),
        })
    return {
        "session_id": session_id,
        "title": _text(meeting.get("title"), 120) or "Meeting",
        "started_at_ms": started,
        "ended_at_ms": ended,
        "segments": segments,
        "summary": _text(meeting.get("summary"), MAX_TEXT_CHARS),
        "notes": _text(meeting.get("manualNotes"), MAX_TEXT_CHARS),
        "summary_source": _text(meeting.get("summarySource"), 40),
        "todos": todos,
    }


def store_imported_meeting(store: AudioSessionStore, rec: Dict[str, Any]) -> Dict[str, Any]:
    """Write (or replace) one imported meeting. Idempotent by session id."""
    sid = rec["session_id"]
    saved = store.save_session(
        session_id=sid,
        title=rec["title"],
        source="phone",
        processor_id="android",
        model_id="android",
        language="",
        started_at_ms=rec["started_at_ms"],
        ended_at_ms=rec["ended_at_ms"],
        duration_ms=rec["ended_at_ms"] - rec["started_at_ms"],
        segments=rec["segments"],
        bookmarks=[],
        raw_audio_retained=False,
    )
    if rec["summary"] or rec["notes"] or rec["todos"]:
        store.save_meeting_artifact(
            artifact_id=f"{sid}-notes",
            session_id=sid,
            transcript_revision=1,
            model_id="android",
            runtime=rec["summary_source"] or "phone",
            payload={"executive_summary": rec["summary"], "notes": rec["notes"], "decisions": []},
            action_items=rec["todos"],
            reviewed=True,
        )
    return saved
