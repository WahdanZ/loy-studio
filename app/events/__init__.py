"""
LOY Studio Next-Generation Unified Event Engine (PR 2A / ADR-002).

On in the standard release profile (`LOY_NEXTGEN_EVENTS`; see app/release_config.py).
"""
from __future__ import annotations

from app.events.adapters import DeskEventBridge
from app.events.notifications import (
    LOY_SELF_PACKAGES,
    NotificationEngine,
    NotificationRouter,
    NotificationRoutingConfig,
    RoutingDecision,
    is_sensitive_text,
    stable_notification_id,
)
from app.events.models import (
    EVENT_CATEGORIES,
    EVENT_KINDS,
    EVENT_SCHEMA_VERSION,
    NOTIFICATION_STATES,
    PRIVACY_LEVELS,
    SENSITIVE_PAYLOAD_KEYS,
    EventInput,
    EventRecord,
    is_visible_to_privacy_class,
    project_event_for_privacy,
    sanitize_payload,
)
from app.events.store import (
    CURRENT_DB_SCHEMA_VERSION,
    DEFAULT_MAX_ROWS,
    DEFAULT_RETENTION_DAYS,
    EventStore,
)

__all__ = [
    "CURRENT_DB_SCHEMA_VERSION",
    "DEFAULT_MAX_ROWS",
    "DEFAULT_RETENTION_DAYS",
    "DeskEventBridge",
    "EVENT_CATEGORIES",
    "EVENT_KINDS",
    "EVENT_SCHEMA_VERSION",
    "EventInput",
    "EventRecord",
    "EventStore",
    "NOTIFICATION_STATES",
    "PRIVACY_LEVELS",
    "SENSITIVE_PAYLOAD_KEYS",
    "is_visible_to_privacy_class",
    "project_event_for_privacy",
    "sanitize_payload",
]
