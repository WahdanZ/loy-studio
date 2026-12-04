"""
P3A Unified Notification Ingestion, Privacy Redaction & Routing Engine (ADR-004).

Reuses the PR 2A `EventStore` (`notification_states` + `events` tables) — no second database.
On in the standard release profile (`LOY_NEXTGEN_NOTIFICATIONS`; see app/release_config.py).

Privacy invariants:
- Default notification sharing is OFF; per-app opt-in allowlist is empty by default.
- Default mode shares minimal metadata (app name + category + count) without private previews.
- Sensitive content (OTP/2FA codes, passwords, financial/card numbers) is ALWAYS redacted
  and never persisted or forwarded to shared displays.
- Source device ownership is bound strictly to the authenticated WebSocket display ID
  (no cross-device impersonation), and LOY's own package is ignored to prevent feedback loops.
"""
from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass, field
from typing import Any, Dict, FrozenSet, List, Optional, Set, Tuple

from app.events.store import EventStore

LOY_SELF_PACKAGES: FrozenSet[str] = frozenset(
    {
        "io.github.wahdanz.loystudio",
        "io.github.wahdanz.deskpanel",
        "com.loy.studio",
    }
)

_OTP_RE = re.compile(r"\b(?:otp|code|verify|verification|pin|2fa|passcode|auth)\b.*\b\d{4,8}\b|\b\d{4,8}\b.*\b(?:otp|code|verify|verification|pin|2fa|passcode)\b", re.IGNORECASE)
_SECRET_RE = re.compile(r"\b(?:password|passwd|secret|cvv|routing|iban|api[_-]?key|bearer\s+[a-z0-9._-]+)\b", re.IGNORECASE)
_CARD_RE = re.compile(r"\b(?:\d{4}[\s-]?){3}\d{4}\b")


def is_sensitive_text(text: str) -> bool:
    """Return True if text appears to contain OTP/2FA codes, passwords, or payment/card details."""
    if not text:
        return False
    return bool(_OTP_RE.search(text) or _SECRET_RE.search(text) or _CARD_RE.search(text))


def stable_notification_id(source_device_id: str, source_package: str, source_key: str) -> str:
    """Deterministic, collision-resistant notification ID scoped to the owning source device."""
    digest = hashlib.sha256(f"{source_device_id}|{source_package}|{source_key}".encode("utf-8")).hexdigest()[:20]
    return f"android:{source_device_id[:12]}:{digest}"


PRIORITY_RANK: Dict[str, int] = {
    "low": 0,
    "normal": 1,
    "attention": 2,
    "high": 3,
    "urgent": 4,
}


def _in_quiet_hours(hour: int, start_h: int, end_h: int) -> bool:
    if start_h == end_h:
        return False
    if start_h < end_h:
        return start_h <= hour < end_h
    return hour >= start_h or hour < end_h


@dataclass
class NotificationRoutingConfig:
    sharing_enabled: bool = False  # OFF by default
    allowed_packages: Set[str] = field(default_factory=set)  # Per-app opt-in allowlist (empty by default)
    preview_packages: Set[str] = field(default_factory=set)  # Explicit per-app preview opt-in (personal only)
    allowed_categories: Set[str] = field(default_factory=set)  # Empty = all allowed categories
    min_priority: str = "low"  # low | normal | attention | high | urgent
    quiet_hours_enabled: bool = False
    quiet_start_hour: int = 22
    quiet_end_hour: int = 8
    quiet_in_meeting: bool = True
    quiet_in_focus: bool = True
    allow_source_dismiss: bool = False  # Explicit opt-in for remote source dismissal
    retention_days: int = 14
    per_device_routing: Dict[str, Dict[str, Any]] = field(default_factory=dict)
    os_focus_status: str = "unknown"  # Explicitly distinct from LOY Focus ("unknown" unless OS reports reliably)

    def to_dict(self) -> Dict[str, Any]:
        return {
            "sharing_enabled": self.sharing_enabled,
            "allowed_packages": sorted(self.allowed_packages),
            "preview_packages": sorted(self.preview_packages),
            "allowed_categories": sorted(self.allowed_categories),
            "min_priority": self.min_priority,
            "quiet_hours_enabled": self.quiet_hours_enabled,
            "quiet_start_hour": self.quiet_start_hour,
            "quiet_end_hour": self.quiet_end_hour,
            "quiet_in_meeting": self.quiet_in_meeting,
            "quiet_in_focus": self.quiet_in_focus,
            "allow_source_dismiss": self.allow_source_dismiss,
            "retention_days": self.retention_days,
            "per_device_routing": dict(self.per_device_routing),
            "os_focus_status": self.os_focus_status,
        }

    def update(self, patch: Dict[str, Any]) -> None:
        if "sharing_enabled" in patch:
            self.sharing_enabled = bool(patch["sharing_enabled"])
        if "allowed_packages" in patch and isinstance(patch["allowed_packages"], list):
            self.allowed_packages = {str(p).strip()[:120] for p in patch["allowed_packages"] if str(p).strip()}
        if "preview_packages" in patch and isinstance(patch["preview_packages"], list):
            self.preview_packages = {str(p).strip()[:120] for p in patch["preview_packages"] if str(p).strip()}
        if "allowed_categories" in patch and isinstance(patch["allowed_categories"], list):
            self.allowed_categories = {str(c).strip()[:40] for c in patch["allowed_categories"] if str(c).strip()}
        if "min_priority" in patch and str(patch["min_priority"]).lower() in PRIORITY_RANK:
            self.min_priority = str(patch["min_priority"]).lower()
        if "quiet_hours_enabled" in patch:
            self.quiet_hours_enabled = bool(patch["quiet_hours_enabled"])
        if "quiet_start_hour" in patch:
            self.quiet_start_hour = max(0, min(23, int(patch["quiet_start_hour"])))
        if "quiet_end_hour" in patch:
            self.quiet_end_hour = max(0, min(23, int(patch["quiet_end_hour"])))
        if "quiet_in_meeting" in patch:
            self.quiet_in_meeting = bool(patch["quiet_in_meeting"])
        if "quiet_in_focus" in patch:
            self.quiet_in_focus = bool(patch["quiet_in_focus"])
        if "allow_source_dismiss" in patch:
            self.allow_source_dismiss = bool(patch["allow_source_dismiss"])
        if "retention_days" in patch:
            self.retention_days = max(1, min(90, int(patch["retention_days"])))
        if "per_device_routing" in patch and isinstance(patch["per_device_routing"], dict):
            cleaned: Dict[str, Dict[str, Any]] = {}
            for did, cfg in patch["per_device_routing"].items():
                if isinstance(cfg, dict):
                    cleaned[str(did)[:64]] = {
                        "enabled": bool(cfg.get("enabled", True)),
                        "min_priority": str(cfg.get("min_priority", "low")).lower()
                        if str(cfg.get("min_priority", "low")).lower() in PRIORITY_RANK
                        else "low",
                    }
            self.per_device_routing = cleaned


@dataclass(frozen=True)
class RoutingDecision:
    deliver: bool
    mode: str  # full | redacted | ambient_only | suppressed
    reason: str


class NotificationRouter:
    """Routes notifications cleanly across personal displays, control decks, LED, and shared TVs."""

    def __init__(self, config: Optional[NotificationRoutingConfig] = None) -> None:
        self.config = config or NotificationRoutingConfig()

    def route(
        self,
        *,
        privacy: str,
        priority: str,
        package: str,
        scene: Optional[str],
        rule_now: Optional[str],
        destination_kind: str,  # android | browser | led | tv
        destination_privacy_class: str,  # personal | room_safe
        destination_device_id: Optional[str] = None,
        category: str = "notification",
        local_hour: Optional[int] = None,
    ) -> RoutingDecision:
        in_meeting = scene == "meeting" or rule_now in ("meeting", "call")
        in_focus = scene == "focus"
        prio_rank = PRIORITY_RANK.get(priority, 1)

        # Global category & priority filters
        if self.config.allowed_categories and category not in self.config.allowed_categories:
            return RoutingDecision(False, "suppressed", "category_filtered")
        if prio_rank < PRIORITY_RANK.get(self.config.min_priority, 0):
            return RoutingDecision(False, "suppressed", "below_min_priority")

        # Per-device routing override
        if destination_device_id and destination_device_id in self.config.per_device_routing:
            dev_cfg = self.config.per_device_routing[destination_device_id]
            if not dev_cfg.get("enabled", True):
                return RoutingDecision(False, "suppressed", "device_routing_disabled")
            if prio_rank < PRIORITY_RANK.get(str(dev_cfg.get("min_priority", "low")), 0):
                return RoutingDecision(False, "suppressed", "device_min_priority")

        # Quiet hours (non-urgent notifications suppressed on LED / redacted on personal)
        in_quiet = (
            self.config.quiet_hours_enabled
            and local_hour is not None
            and _in_quiet_hours(local_hour, self.config.quiet_start_hour, self.config.quiet_end_hour)
        )

        # 1. Shared TV / room_safe displays: never expose personal titles, senders, or previews
        if destination_privacy_class != "personal" or destination_kind == "tv":
            if privacy in ("public", "room_safe"):
                return RoutingDecision(True, "redacted", "room_safe_allowed")
            return RoutingDecision(False, "suppressed", "room_safe_privacy_filter")

        # 2. LED: ambient indicators only; never interrupt meetings, focus, or quiet hours unless urgent
        if destination_kind == "led":
            if in_meeting and self.config.quiet_in_meeting and priority != "urgent":
                return RoutingDecision(False, "suppressed", "meeting_quiet")
            if in_focus and self.config.quiet_in_focus and priority not in ("high", "urgent"):
                return RoutingDecision(False, "suppressed", "loy_focus_quiet")
            if in_quiet and priority != "urgent":
                return RoutingDecision(False, "suppressed", "quiet_hours")
            return RoutingDecision(True, "ambient_only", "led_ambient")

        # 3. Personal Android / control display: respect meeting/focus/quiet rules & per-app preview opt-in
        if in_quiet and priority not in ("high", "urgent"):
            return RoutingDecision(True, "redacted", "quiet_hours_redacted")
        if in_meeting and self.config.quiet_in_meeting and priority not in ("high", "urgent"):
            return RoutingDecision(True, "redacted", "meeting_low_interrupt")
        if package and package in self.config.preview_packages:
            return RoutingDecision(True, "full", "preview_opt_in")
        return RoutingDecision(True, "redacted", "default_minimal_metadata")


class NotificationEngine:
    """Unified notification ingestion & lifecycle coordinator backed by `EventStore`."""

    def __init__(
        self,
        store: EventStore,
        *,
        router: Optional[NotificationRouter] = None,
    ) -> None:
        self.store = store
        self.router = router or NotificationRouter()
        self._source_devices: Dict[str, Set[str]] = {}  # source_device_id -> active notification_ids
        self._unavailable_sources: Set[str] = set()  # disconnected source_device_ids (non-destructive)
        self._source_device_of_nid: Dict[str, str] = {}  # notification_id -> owning source_device_id
        self._source_meta: Dict[str, Tuple[str, str, str]] = {}  # nid -> (device_id, package, source_key)
        self._priority_of_nid: Dict[str, str] = {}  # nid -> priority
        self._pending_source_dismiss: Dict[str, int] = {}  # nid -> requested_at_ms

    def ingest_android_notification(
        self,
        *,
        authenticated_device_id: str,
        msg: Dict[str, Any],
        now_ms: int,
    ) -> Tuple[Optional[Dict[str, Any]], Optional[str]]:
        """
        Validate, redact, deduplicate, and persist an opt-in Android notification event.
        Returns `(result_dict, error_code)`.
        """
        if not self.router.config.sharing_enabled:
            return None, "sharing_disabled"

        action = str(msg.get("action") or "posted").strip().lower()
        if action not in ("posted", "updated", "removed"):
            return None, "invalid_action"

        pkg = str(msg.get("package") or "").strip()[:120]
        if not pkg:
            return None, "missing_package"
        # Prevent self-mirroring feedback loops
        if pkg in LOY_SELF_PACKAGES or str(msg.get("origin") or "").lower() == "loy":
            return None, "self_notification_ignored"

        # Per-application opt-in allowlist (empty by default -> fail closed)
        if pkg not in self.router.config.allowed_packages:
            return None, "package_not_allowed"

        source_key = str(msg.get("source_key") or "").strip()[:128]
        if not source_key:
            return None, "missing_source_key"

        # Bind source ownership strictly to the authenticated device ID (no impersonation)
        nid = stable_notification_id(authenticated_device_id, pkg, source_key)
        app_name = str(msg.get("app_name") or pkg.rsplit(".", 1)[-1])[:64]
        category = str(msg.get("category") or "notification")[:40]
        priority = str(msg.get("priority") or "normal").lower()
        if priority not in ("low", "normal", "high", "urgent", "attention"):
            priority = "normal"
        group_key = str(msg.get("group_key") or "").strip()[:96] or None

        if action == "removed":
            existing = self.store.get_notification_state(nid)
            if existing is None:
                return None, None
            rec, st = self.store.transition_notification(
                notification_id=nid,
                state="dismissed_source",
                source=f"android:{pkg}",
                category="notification",
                device_id=authenticated_device_id,
                payload={"app": app_name, "category": category, "priority": priority},
                now_ms=now_ms,
            )
            self._source_devices.setdefault(authenticated_device_id, set()).discard(nid)
            self._pending_source_dismiss.pop(nid, None)
            return {"record": rec, "notification": st, "event": "removed"}, None

        # Source-side & server-side data minimization:
        # Default mode stores ONLY app name + category (no private preview).
        # Even when preview is explicitly opted in for this package, sensitive content (OTP/passwords/cards) is redacted.
        raw_title = str(msg.get("title") or "").strip()[:120]
        raw_preview = str(msg.get("preview") or "").strip()[:160]
        if is_sensitive_text(raw_title) or is_sensitive_text(raw_preview):
            safe_title = app_name
            safe_sub = "Protected notification (content redacted)"
        elif pkg in self.router.config.preview_packages:
            safe_title = raw_title or app_name
            safe_sub = raw_preview or f"{app_name} notification"
        else:
            safe_title = app_name
            safe_sub = f"New {category} notification"

        self._unavailable_sources.discard(authenticated_device_id)
        existing = self.store.get_notification_state(nid)
        # Never resurrect a notification the user explicitly dismissed locally in LOY
        if existing is not None and existing["state"] == "dismissed_loy":
            return None, None
        target_state = "updated" if (existing is not None and existing["state"] in ("received", "updated", "acknowledged")) else "received"
        rec, st = self.store.transition_notification(
            notification_id=nid,
            state=target_state,
            source=f"android:{pkg}",
            category="notification",
            title=safe_title,
            subtitle=safe_sub,
            privacy="personal",
            device_id=authenticated_device_id,
            payload={
                "app": app_name,
                "category": category,
                "priority": priority,
                **({"group_key": group_key} if group_key else {}),
            },
            now_ms=now_ms,
        )
        self._source_devices.setdefault(authenticated_device_id, set()).add(nid)
        self._source_device_of_nid[nid] = authenticated_device_id
        self._source_meta[nid] = (authenticated_device_id, pkg, source_key)
        self._priority_of_nid[nid] = priority
        return {"record": rec, "notification": st, "event": target_state}, None

    def request_source_dismiss(self, notification_id: str, *, now_ms: int) -> Tuple[Optional[Dict[str, str]], Optional[str]]:
        """
        Initiate an explicit opt-in source dismissal request.
        Does NOT mark the notification dismissed yet — marks `pending_source_dismiss`
        and returns the target owning source device + source_key to await confirmation.
        """
        if not self.router.config.allow_source_dismiss:
            return None, "source_dismiss_disabled"
        meta = self._source_meta.get(notification_id)
        if meta is None:
            return None, "source_dismiss_unsupported"
        owner_dev, pkg, skey = meta
        if owner_dev in self._unavailable_sources:
            return None, "source_device_unavailable"
        self._pending_source_dismiss[notification_id] = now_ms
        return {
            "target_device_id": owner_dev,
            "notification_id": notification_id,
            "package": pkg,
            "source_key": skey,
        }, None

    def complete_source_dismiss_result(
        self,
        *,
        authenticated_device_id: str,
        notification_id: str,
        ok: bool,
        now_ms: int,
    ) -> Tuple[bool, Optional[str]]:
        """
        Handle explicit confirmation or failure from the owning source device.
        Validates source ownership; never marks dismissed if `ok` is False.
        """
        meta = self._source_meta.get(notification_id)
        if meta is None or meta[0] != authenticated_device_id:
            return False, "source_ownership_mismatch"
        self._pending_source_dismiss.pop(notification_id, None)
        if not ok:
            return False, "source_dismiss_failed"
        existing = self.store.get_notification_state(notification_id)
        if existing and existing["state"] != "dismissed_source":
            self.store.transition_notification(
                notification_id=notification_id,
                state="dismissed_source",
                device_id=authenticated_device_id,
                now_ms=now_ms,
            )
            self._source_devices.get(authenticated_device_id, set()).discard(notification_id)
        return True, None

    def mark_source_unavailable(self, device_id: str) -> bool:
        """
        Mark a disconnected source device as temporarily unavailable WITHOUT destroying
        the user's inbox or resurrecting locally dismissed notifications.
        """
        if self._source_devices.get(device_id):
            self._unavailable_sources.add(device_id)
            return True
        return False

    def reconcile_source_snapshot(
        self,
        *,
        authenticated_device_id: str,
        active_items: List[Dict[str, str]],
        now_ms: int,
    ) -> Dict[str, int]:
        """
        Reconcile active notifications when a source device reconnects.
        - Clears `source_unavailable` for `authenticated_device_id`.
        - Marks previously tracked notifications absent from `active_items` as `dismissed_source`.
        - Never resurrects notifications already in `dismissed_loy`.
        """
        self._unavailable_sources.discard(authenticated_device_id)
        still_active_nids: Set[str] = set()
        for item in active_items[:200]:
            pkg = str(item.get("package") or "").strip()[:120]
            skey = str(item.get("source_key") or "").strip()[:128]
            if pkg and skey:
                still_active_nids.add(stable_notification_id(authenticated_device_id, pkg, skey))

        tracked = set(self._source_devices.get(authenticated_device_id, set()))
        removed_count = 0
        for nid in tracked - still_active_nids:
            existing = self.store.get_notification_state(nid)
            if existing and existing["state"] in ("received", "updated", "acknowledged"):
                self.store.transition_notification(
                    notification_id=nid,
                    state="dismissed_source",
                    device_id=authenticated_device_id,
                    now_ms=now_ms,
                )
                removed_count += 1
            self._source_devices.get(authenticated_device_id, set()).discard(nid)
        return {"reconciled": len(still_active_nids), "removed": removed_count}

    def inbox_snapshot(
        self,
        *,
        privacy_class: str,
        scene: Optional[str],
        rule_now: Optional[str],
        destination_kind: str = "android",
        destination_device_id: Optional[str] = None,
        include_history: bool = False,
        local_hour: Optional[int] = None,
        now_ms: int,
    ) -> Dict[str, Any]:
        """Return a privacy-projected, routed notification inbox snapshot."""
        proj = self.store.timeline_projection(privacy_class=privacy_class, now_ms=now_ms, limit=50)
        items: List[Dict[str, Any]] = []
        unread_count = 0
        highest_item: Optional[Dict[str, Any]] = None
        highest_rank = -1
        for n in proj["notifications"]:
            nid = str(n.get("notification_id") or "")
            src = str(n.get("source") or "")
            pkg = src[8:] if src.startswith("android:") else ""
            prio = self._priority_of_nid.get(nid, "normal")
            cat = str(n.get("category") or "notification")
            decision = self.router.route(
                privacy="personal",
                priority=prio,
                package=pkg,
                scene=scene,
                rule_now=rule_now,
                destination_kind=destination_kind,
                destination_privacy_class=privacy_class,
                destination_device_id=destination_device_id,
                category=cat,
                local_hour=local_hour,
            )
            if not decision.deliver:
                continue
            if not n.get("acknowledged"):
                unread_count += 1
            owner_dev = self._source_device_of_nid.get(nid)
            enriched = {
                **n,
                "priority": prio,
                "routing_mode": decision.mode,
                "source_unavailable": bool(owner_dev and owner_dev in self._unavailable_sources),
                "dismiss_source_pending": nid in self._pending_source_dismiss,
                "can_dismiss_source": bool(
                    self.router.config.allow_source_dismiss
                    and nid in self._source_meta
                    and not (owner_dev and owner_dev in self._unavailable_sources)
                ),
            }
            items.append(enriched)
            rank = PRIORITY_RANK.get(prio, 1)
            if not n.get("acknowledged") and rank > highest_rank:
                highest_rank = rank
                highest_item = enriched

        out: Dict[str, Any] = {
            "type": "notifications.snapshot",
            "v": 1,
            "privacy_class": privacy_class,
            "unread_count": unread_count,
            "total_active": len(items),
            "highest_priority": highest_item,
            "loy_focus_active": scene == "focus",
            "os_focus_status": self.router.config.os_focus_status,
            "items": items,
        }
        if include_history:
            out["history"] = self.store.query_notification_history(privacy_class=privacy_class, limit=50)
        return out
