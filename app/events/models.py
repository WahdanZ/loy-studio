"""
Typed, versioned event model, privacy sanitization, and notification lifecycle definitions
for LOY Studio Next-Generation Unified Event Engine (PR 2A / ADR-002).
"""
from __future__ import annotations

import time
import uuid
from dataclasses import dataclass, field
from typing import Any, Dict, FrozenSet, Optional

EVENT_SCHEMA_VERSION = 1

PRIVACY_LEVELS: FrozenSet[str] = frozenset({"public", "room_safe", "personal", "sensitive"})
EVENT_KINDS: FrozenSet[str] = frozenset({"planned", "observed"})
EVENT_CATEGORIES: FrozenSet[str] = frozenset(
    {"scene", "automation", "calendar", "developer", "notification", "device", "security"}
)
NOTIFICATION_STATES: FrozenSet[str] = frozenset(
    {"received", "updated", "acknowledged", "dismissed_loy", "dismissed_source", "expired"}
)

# Keys stripped from stored event payloads by default so raw notification bodies,
# credentials, raw audio, and sensitive dev output are never persisted accidentally.
SENSITIVE_PAYLOAD_KEYS: FrozenSet[str] = frozenset(
    {
        "body",
        "raw_body",
        "text_body",
        "message_body",
        "notification_body",
        "token",
        "access_token",
        "refresh_token",
        "auth_token",
        "secret",
        "password",
        "passwd",
        "authorization",
        "cookie",
        "private_key",
        "api_key",
        "raw_audio",
        "audio_pcm",
        "audio_bytes",
        "stdout_raw",
        "stderr_raw",
        "env",
    }
)


# Explicit per-event-type payload allowlists (strictly preferred over denylist-only filtering).
# Any key not in the event type's allowlist is dropped before persistence so free-text
# notification bodies, credentials, raw audio, or arbitrary nested fields cannot leak into SQLite.
ALLOWED_PAYLOAD_FIELDS: Dict[str, FrozenSet[str]] = {
    "scene.changed": frozenset({"scene", "previous_scene", "by", "manual"}),
    "automation.activity": frozenset({"by", "scene", "idx"}),
    "calendar.event.planned": frozenset({"calendar_uid", "starts_at", "ends_at"}),
    "calendar.event.updated": frozenset({"calendar_uid", "starts_at", "ends_at"}),
    "calendar.event.cancelled": frozenset({"calendar_uid"}),
    "claude.session.updated": frozenset({"session_id", "project", "state"}),
    "device.connected": frozenset({"kind", "role"}),
    "device.disconnected": frozenset({"kind", "role"}),
    "command.requested": frozenset({"action_id", "status"}),
    "command.completed": frozenset({"action_id", "status", "error"}),
    "notification.received": frozenset({"app", "category", "priority", "safe_flag", "group_key"}),
    "notification.updated": frozenset({"app", "category", "priority", "safe_flag", "group_key"}),
    "notification.acknowledged": frozenset({"app", "by"}),
    "notification.dismissed_loy": frozenset({"app", "by"}),
    "notification.dismissed_source": frozenset({"app"}),
    "notification.expired": frozenset({"app"}),
    "context.changed": frozenset({"bundle_id", "app_name", "profile_id", "context_revision", "manual_override"}),
    "developer.task.started": frozenset({"task_id", "action_id", "workspace_id", "workspace_name", "status"}),
    "developer.task.completed": frozenset({"task_id", "action_id", "workspace_id", "workspace_name", "status", "passed", "failed", "skipped", "duration_ms", "exit_code"}),
    "developer.task.failed": frozenset({"task_id", "action_id", "workspace_id", "workspace_name", "status", "passed", "failed", "skipped", "duration_ms", "exit_code"}),
    "developer.task.cancelled": frozenset({"task_id", "action_id", "workspace_id", "workspace_name", "status", "passed", "failed", "skipped", "duration_ms", "exit_code"}),
}


def sanitize_payload(
    payload: Optional[Dict[str, Any]],
    *,
    event_type: Optional[str] = None,
    max_str_len: int = 160,
) -> Dict[str, Any]:
    """
    Return a storage-safe copy of `payload`.
    Enforces an explicit per-event-type allowlist when `event_type` is provided,
    and strips sensitive keys recursively as defense-in-depth.
    Only scalar JSON values (str, int, float, bool, None) are permitted in persisted payloads.
    """
    if not isinstance(payload, dict):
        return {}
    allowed = ALLOWED_PAYLOAD_FIELDS.get(event_type or "") if event_type is not None else None
    out: Dict[str, Any] = {}
    for k, v in payload.items():
        key = str(k)
        if key.lower() in SENSITIVE_PAYLOAD_KEYS:
            continue
        if event_type is not None and (allowed is None or key not in allowed):
            continue
        if isinstance(v, str):
            out[key] = "".join(ch for ch in v[:max_str_len] if ch >= " " or ch == "\t")
        elif isinstance(v, (int, float, bool)) or v is None:
            out[key] = v
        # Nested dicts/lists are intentionally omitted from persisted event payloads
        # to prevent accidental leakage of raw bodies/credentials in nested structures.
    return out


@dataclass(frozen=True)
class EventInput:
    """Input envelope for appending an immutable event to the unified event store."""

    event_type: str
    source: str
    source_event_id: str
    kind: str = "observed"
    category: str = "automation"
    status: str = "completed"
    privacy: str = "personal"
    title: str = ""
    subtitle: str = ""
    occurred_at: Optional[int] = None
    observed_at: Optional[int] = None
    ends_at: Optional[int] = None
    correlation_id: Optional[str] = None
    causation_id: Optional[str] = None
    device_id: Optional[str] = None
    workspace_id: Optional[str] = None
    payload: Dict[str, Any] = field(default_factory=dict)
    event_id: Optional[str] = None
    schema_version: int = EVENT_SCHEMA_VERSION

    def normalized(self, now_ms: Optional[int] = None) -> "EventInput":
        now = int(time.time() * 1000) if now_ms is None else int(now_ms)
        kind = self.kind if self.kind in EVENT_KINDS else "observed"
        category = self.category if self.category in EVENT_CATEGORIES else "automation"
        privacy = self.privacy if self.privacy in PRIVACY_LEVELS else "personal"
        return EventInput(
            event_type=str(self.event_type or "unknown")[:80],
            source=str(self.source or "desk_os")[:64],
            source_event_id=str(self.source_event_id or uuid.uuid4().hex)[:160],
            kind=kind,
            category=category,
            status=str(self.status or "completed")[:40],
            privacy=privacy,
            title=str(self.title or "")[:160],
            subtitle=str(self.subtitle or "")[:240],
            occurred_at=int(self.occurred_at) if self.occurred_at is not None else now,
            observed_at=int(self.observed_at) if self.observed_at is not None else now,
            ends_at=int(self.ends_at) if self.ends_at is not None else None,
            correlation_id=str(self.correlation_id)[:128] if self.correlation_id else None,
            causation_id=str(self.causation_id)[:128] if self.causation_id else None,
            device_id=str(self.device_id)[:64] if self.device_id else None,
            workspace_id=str(self.workspace_id)[:128] if self.workspace_id else None,
            payload=sanitize_payload(self.payload, event_type=str(self.event_type or "unknown")[:80]),
            event_id=str(self.event_id or uuid.uuid4().hex)[:64],
            schema_version=int(self.schema_version or EVENT_SCHEMA_VERSION),
        )


@dataclass(frozen=True)
class EventRecord:
    """Immutable persisted event row with strictly monotonic `seq`."""

    seq: int
    event_id: str
    schema_version: int
    event_type: str
    source: str
    source_event_id: str
    occurred_at: int
    observed_at: int
    ends_at: Optional[int]
    correlation_id: Optional[str]
    causation_id: Optional[str]
    device_id: Optional[str]
    workspace_id: Optional[str]
    privacy: str
    kind: str
    category: str
    status: str
    title: str
    subtitle: str
    payload: Dict[str, Any]

    def to_dict(self) -> Dict[str, Any]:
        return {
            "seq": self.seq,
            "event_id": self.event_id,
            "schema_version": self.schema_version,
            "event_type": self.event_type,
            "source": self.source,
            "source_event_id": self.source_event_id,
            "occurred_at": self.occurred_at,
            "observed_at": self.observed_at,
            "ends_at": self.ends_at,
            "correlation_id": self.correlation_id,
            "causation_id": self.causation_id,
            "device_id": self.device_id,
            "workspace_id": self.workspace_id,
            "privacy": self.privacy,
            "kind": self.kind,
            "category": self.category,
            "status": self.status,
            "title": self.title,
            "subtitle": self.subtitle,
            "payload": dict(self.payload),
        }


def is_visible_to_privacy_class(event_privacy: str, privacy_class: str) -> bool:
    """Return True if an event with `event_privacy` may be delivered to `privacy_class`."""
    if privacy_class == "personal":
        return event_privacy in ("public", "room_safe", "personal")
    # Strict room_safe default: never expose personal or sensitive events.
    return event_privacy in ("public", "room_safe")


def project_event_for_privacy(event: EventRecord, privacy_class: str) -> Optional[Dict[str, Any]]:
    """
    Project an event for a target `privacy_class`.
    Returns None if the event must be completely hidden from this client.
    For `room_safe` calendar events, titles/subtitles are redacted to generic "Busy".
    """
    if not is_visible_to_privacy_class(event.privacy, privacy_class):
        if privacy_class == "room_safe" and event.category == "calendar" and event.privacy == "personal":
            # Calendar availability is allowed in room_safe mode only as generic "Busy"
            # with zero title, subtitle, or personal metadata.
            return {
                "seq": event.seq,
                "event_id": event.event_id,
                "schema_version": event.schema_version,
                "event_type": event.event_type,
                "source": "calendar",
                "source_event_id": event.source_event_id,
                "occurred_at": event.occurred_at,
                "observed_at": event.observed_at,
                "ends_at": event.ends_at,
                "correlation_id": None,
                "causation_id": None,
                "device_id": None,
                "workspace_id": None,
                "privacy": "room_safe",
                "kind": event.kind,
                "category": "calendar",
                "status": event.status,
                "title": "Busy",
                "subtitle": "",
                "payload": {},
            }
        return None
    return event.to_dict()
