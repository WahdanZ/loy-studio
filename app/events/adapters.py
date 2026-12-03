"""
Initial Real Event Adapters for LOY Studio DeskOS (PR 2A).

Bridges real DeskOS sources into `EventStore`:
1. Scene changes
2. Automation / DeskOS activity
3. Calendar planned events (including updates & cancellations without duplicates)
4. Claude Code sessions
5. LOY alerts (backed by NotificationLifecycle)
6. Device connect / disconnect
7. Authorized command lifecycle (`command.requested` / `command.completed`)
"""
from __future__ import annotations

import hashlib
from typing import Any, Callable, Dict, List, Optional

from app.events.models import EventInput, EventRecord
from app.events.store import EventStore


def _stable_calendar_uid(item: Dict[str, Any]) -> str:
    if item.get("uid") or item.get("id"):
        return str(item.get("uid") or item.get("id"))[:96]
    # Fallback stable key from title + day bucket when Mac EventKit omits uid
    title = str(item.get("title") or "").strip().lower()
    day_bucket = int(item.get("startsAt", 0)) // 86_400_000
    return hashlib.sha256(f"{day_bucket}:{title}".encode("utf-8")).hexdigest()[:24]


class DeskEventBridge:
    """Adapter layer connecting DeskOS runtime events to `EventStore` + live WS fan-out."""

    def __init__(
        self,
        store: EventStore,
        *,
        on_event: Optional[Callable[[EventRecord], None]] = None,
        clock_ms: Optional[Callable[[], int]] = None,
    ) -> None:
        self.store = store
        self._on_event = on_event
        self._clock_ms = clock_ms
        self._last_claude_states: Dict[str, str] = {}
        self._active_alert_ids: set[str] = set()

    def _now_ms(self) -> int:
        if self._clock_ms is not None:
            return int(self._clock_ms())
        import time

        return int(time.time() * 1000)

    def _emit(self, rec: Optional[EventRecord], inserted: bool = True) -> Optional[EventRecord]:
        if rec is not None and inserted and self._on_event is not None:
            self._on_event(rec)
        return rec

    # 1. Scene changes
    def record_scene_change(
        self,
        *,
        scene: Optional[str],
        label: str,
        previous_scene: Optional[str],
        reason: str,
        by: str,
        manual: bool,
    ) -> EventRecord:
        now = self._now_ms()
        rec, ins = self.store.append(
            EventInput(
                event_type="scene.changed",
                source="desk_os",
                source_event_id=f"scene:{now}:{scene or 'none'}:{by}",
                kind="observed",
                category="scene",
                status="completed",
                privacy="room_safe",
                title=label or "Scene cleared",
                subtitle=reason,
                occurred_at=now,
                observed_at=now,
                payload={"scene": scene, "previous_scene": previous_scene, "by": by, "manual": manual},
            ),
            now_ms=now,
        )
        self._emit(rec, ins)
        return rec

    # 2. Automation & DeskOS activity
    def record_activity(
        self,
        *,
        what: str,
        why: str,
        by: str = "system",
        scene: Optional[str] = None,
        category: str = "automation",
        privacy: str = "room_safe",
    ) -> EventRecord:
        now = self._now_ms()
        rec, ins = self.store.append(
            EventInput(
                event_type="automation.activity",
                source="desk_os",
                source_event_id=f"act:{now}:{hashlib.sha1(f'{what}|{why}|{by}'.encode()).hexdigest()[:12]}",
                kind="observed",
                category=category,
                status="completed",
                privacy=privacy,
                title=what,
                subtitle=why,
                occurred_at=now,
                observed_at=now,
                payload={"by": by, "scene": scene},
            ),
            now_ms=now,
        )
        self._emit(rec, ins)
        return rec

    # 3. Calendar planned events (supports create, update, and cancellation without duplicates)
    def sync_calendar_agenda(
        self,
        agenda: List[Dict[str, Any]],
        *,
        source: str = "calendar",
        now_ms: Optional[int] = None,
    ) -> List[EventRecord]:
        now = self._now_ms() if now_ms is None else int(now_ms)
        emitted: List[EventRecord] = []
        seen_uids: set[str] = set()
        for item in agenda:
            if not isinstance(item, dict):
                continue
            uid = _stable_calendar_uid(item)
            seen_uids.add(uid)
            rec = self.store.upsert_calendar_item(
                source=source,
                calendar_uid=uid,
                title=str(item.get("title") or ""),
                starts_at=int(item.get("startsAt", 0)),
                ends_at=int(item.get("endsAt", 0)),
                privacy="personal",
                now_ms=now,
            )
            if rec is not None:
                self._emit(rec, True)
                emitted.append(rec)

        # Any previously scheduled future item missing from the latest calendar sync was cancelled
        for existing_uid in self.store.active_calendar_uids(source, now_ms=now):
            if existing_uid not in seen_uids:
                rec = self.store.cancel_calendar_item(source=source, calendar_uid=existing_uid, now_ms=now)
                if rec is not None:
                    self._emit(rec, True)
                    emitted.append(rec)
        return emitted

    # 4. Claude Code sessions
    def sync_claude_sessions(self, sessions: List[Dict[str, Any]]) -> List[EventRecord]:
        now = self._now_ms()
        emitted: List[EventRecord] = []
        current_ids: set[str] = set()
        for s in sessions:
            if not isinstance(s, dict):
                continue
            sid = str(s.get("id") or s.get("project") or "")[:64]
            if not sid:
                continue
            current_ids.add(sid)
            st = str(s.get("state") or "idle")
            if self._last_claude_states.get(sid) == st:
                continue
            self._last_claude_states[sid] = st
            proj = str(s.get("project") or sid)[:80]
            rec, ins = self.store.append(
                EventInput(
                    event_type="claude.session.updated",
                    source="claude_code",
                    source_event_id=f"claude:{sid}:{st}:{now}",
                    kind="observed",
                    category="developer",
                    status="active" if st in ("working", "waiting", "attention") else "completed",
                    privacy="personal",
                    title=f"Claude Code · {proj}",
                    subtitle=f"Session {st}",
                    occurred_at=now,
                    observed_at=now,
                    workspace_id=proj,
                    correlation_id=f"claude:{sid}",
                    payload={"session_id": sid, "project": proj, "state": st},
                ),
                now_ms=now,
            )
            if ins:
                self._emit(rec, True)
                emitted.append(rec)
        for gone in list(self._last_claude_states.keys()):
            if gone not in current_ids:
                del self._last_claude_states[gone]
        return emitted

    # 5. LOY alerts (via NotificationLifecycle)
    def sync_alerts(self, alerts: List[Dict[str, Any]]) -> List[EventRecord]:
        now = self._now_ms()
        emitted: List[EventRecord] = []
        active_now: set[str] = set()
        for a in alerts:
            if not isinstance(a, dict) or not a.get("id"):
                continue
            aid = str(a["id"])
            active_now.add(aid)
            if aid not in self._active_alert_ids:
                rec, _ = self.store.transition_notification(
                    notification_id=aid,
                    state="received",
                    source="loy_alerts",
                    category="notification",
                    title=str(a.get("title") or "LOY Alert"),
                    subtitle=str(a.get("detail") or a.get("subtitle") or ""),
                    privacy="personal",
                    now_ms=now,
                )
                self._emit(rec, True)
                emitted.append(rec)
        for ended in self._active_alert_ids - active_now:
            rec, _ = self.store.transition_notification(
                notification_id=ended,
                state="expired",
                source="loy_alerts",
                category="notification",
                now_ms=now,
            )
            self._emit(rec, True)
            emitted.append(rec)
        self._active_alert_ids = active_now
        return emitted

    def record_alert_dismissed(self, alert_id: str, *, device_id: Optional[str] = None) -> EventRecord:
        now = self._now_ms()
        rec, _ = self.store.transition_notification(
            notification_id=alert_id,
            state="dismissed_loy",
            source="loy_alerts",
            category="notification",
            device_id=device_id,
            now_ms=now,
        )
        self._emit(rec, True)
        return rec

    # 6. Device connect / disconnect
    def record_device_connection(self, display: Dict[str, Any], *, connected: bool) -> EventRecord:
        now = self._now_ms()
        did = str(display.get("id") or "")
        name = str(display.get("name") or "Display")
        ev_type = "device.connected" if connected else "device.disconnected"
        rec, ins = self.store.append(
            EventInput(
                event_type=ev_type,
                source="device_hub",
                source_event_id=f"dev:{did}:{ev_type}:{now}",
                kind="observed",
                category="device",
                status="active" if connected else "completed",
                privacy="room_safe",
                title=f"{name} {'connected' if connected else 'disconnected'}",
                subtitle=str(display.get("kind") or "display"),
                occurred_at=now,
                observed_at=now,
                device_id=did,
                payload={"kind": display.get("kind"), "role": display.get("role")},
            ),
            now_ms=now,
        )
        self._emit(rec, ins)
        return rec

    # 7. Authorized command lifecycle
    def record_command_lifecycle(
        self,
        *,
        display: Dict[str, Any],
        request_id: str,
        action_id: str,
        status: str,
        error: Optional[str] = None,
        summary: str = "",
    ) -> EventRecord:
        now = self._now_ms()
        did = str(display.get("id") or "")
        dname = str(display.get("name") or did)
        ev_type = "command.completed" if status in ("succeeded", "failed", "rejected") else "command.requested"
        rec, ins = self.store.append(
            EventInput(
                event_type=ev_type,
                source="command_router",
                source_event_id=f"cmd:{request_id}:{status}",
                kind="observed",
                category="security" if status == "rejected" else "developer",
                status=status,
                privacy="personal",
                title=f"Command {action_id} ({status})",
                subtitle=summary or (f"By {dname}" if not error else f"{dname} · {error}"),
                occurred_at=now,
                observed_at=now,
                correlation_id=request_id,
                device_id=did,
                payload={"action_id": action_id, "status": status, "error": error},
            ),
            now_ms=now,
        )
        self._emit(rec, ins)
        return rec
