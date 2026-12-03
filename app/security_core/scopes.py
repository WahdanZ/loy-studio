"""
Per-device capability scopes, server-side privacy projection, and desk_os.json v1 -> v2 migration.
"""
from __future__ import annotations

import os
import shutil
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Set

# Canonical capability scopes (least-privilege)
SCOPE_READ_ROOM_SAFE = "read.room_safe"
SCOPE_READ_PERSONAL = "read.personal"
SCOPE_CONTROL_SCENE = "control.scene"
SCOPE_CONTROL_DECK = "control.deck"
SCOPE_DEV_TASK_RUN = "developer.task.run"
SCOPE_ADMIN_REMOTE = "admin.remote"
SCOPE_NOTIF_PUBLISH = "notifications.publish"
SCOPE_NOTIF_ACK = "notifications.ack"
SCOPE_NOTIF_DISMISS_SOURCE = "notifications.dismiss_source"
SCOPE_TOUCHBAR_VIEW = "touchbar.native.view"
SCOPE_TOUCHBAR_INTERACT = "touchbar.native.interact"
SCOPE_AUDIO_CAPTIONS_VIEW = "audio.captions.view"
SCOPE_MEETING_SUMMARY_VIEW = "meeting.summary.view"

ALL_SCOPES: Set[str] = {
    SCOPE_READ_ROOM_SAFE,
    SCOPE_READ_PERSONAL,
    SCOPE_CONTROL_SCENE,
    SCOPE_CONTROL_DECK,
    SCOPE_DEV_TASK_RUN,
    SCOPE_ADMIN_REMOTE,
    SCOPE_NOTIF_PUBLISH,
    SCOPE_NOTIF_ACK,
    SCOPE_NOTIF_DISMISS_SOURCE,
    SCOPE_TOUCHBAR_VIEW,
    SCOPE_TOUCHBAR_INTERACT,
    SCOPE_AUDIO_CAPTIONS_VIEW,
    SCOPE_MEETING_SUMMARY_VIEW,
}

PRIVACY_ROOM_SAFE = "room_safe"
PRIVACY_PERSONAL = "personal"


def default_scopes_for_kind(kind: str, role: str = "display") -> List[str]:
    """Conservative default scopes when a device joins or is migrated from v4.6."""
    if kind == "browser":
        # Shared/TV/browser displays default strictly to room-safe read-only.
        return [SCOPE_READ_ROOM_SAFE]
    scopes = [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE]
    if role == "remote":
        scopes.append(SCOPE_ADMIN_REMOTE)
    return scopes


def clean_scopes(raw: Any, *, kind: str = "browser", role: str = "display") -> List[str]:
    """Validate and deduplicate a scope list. Unknown scopes are rejected."""
    if not isinstance(raw, list):
        raise ValueError("scopes must be a list of scope identifiers")
    out: List[str] = []
    seen: Set[str] = set()
    for item in raw:
        s = str(item or "").strip()
        if s not in ALL_SCOPES:
            raise ValueError(f"Unknown scope: {s}")
        if s not in seen:
            seen.add(s)
            out.append(s)
    if not out:
        return default_scopes_for_kind(kind, role)
    return out


def device_scopes(display: Optional[Dict[str, Any]]) -> Set[str]:
    """Return the effective server-side scope set for a paired display record."""
    if display is None:
        return set(ALL_SCOPES)
    raw = display.get("scopes")
    if isinstance(raw, list) and raw:
        return {str(s) for s in raw if str(s) in ALL_SCOPES}
    return set(default_scopes_for_kind(str(display.get("kind", "browser")), str(display.get("role", "display"))))


def device_has_scope(display: Optional[Dict[str, Any]], scope: str) -> bool:
    return scope in device_scopes(display)


def device_privacy_class(display: Optional[Dict[str, Any]]) -> str:
    """Unknown privacy class defaults to room_safe for browsers, personal only if explicitly scoped."""
    if display is None:
        return PRIVACY_PERSONAL
    explicit = display.get("privacyClass")
    if explicit in (PRIVACY_ROOM_SAFE, PRIVACY_PERSONAL):
        if explicit == PRIVACY_PERSONAL and not device_has_scope(display, SCOPE_READ_PERSONAL):
            return PRIVACY_ROOM_SAFE
        return explicit
    return PRIVACY_PERSONAL if device_has_scope(display, SCOPE_READ_PERSONAL) else PRIVACY_ROOM_SAFE


def project_state_for_device(state_msg: Dict[str, Any], display: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    """
    Server-side privacy projection executed BEFORE JSON serialization.
    For `room_safe` surfaces (TV, browser, LED), strips private calendar titles,
    alert details, and personal metadata.
    """
    privacy = device_privacy_class(display)
    if privacy == PRIVACY_PERSONAL:
        return state_msg

    out = dict(state_msg)
    out["privacyClass"] = PRIVACY_ROOM_SAFE

    meeting = out.get("meeting")
    if isinstance(meeting, dict):
        out["meeting"] = {
            "title": "Scheduled event",
            "endsAt": meeting.get("endsAt"),
            "source": "redacted",
        }

    agenda = out.get("agenda")
    if isinstance(agenda, list):
        out["agenda"] = [
            {
                "title": "Scheduled event",
                "startsAt": item.get("startsAt"),
                "endsAt": item.get("endsAt"),
            }
            for item in agenda
            if isinstance(item, dict)
        ]

    # Redact alert text on shared displays; preserve generic attention count only
    alerts = out.get("alerts")
    if isinstance(alerts, list):
        out["alerts"] = []
        out["attentionCount"] = len(alerts)

    # Strip rule explanation reason if it may contain a meeting title
    auto = out.get("auto")
    if isinstance(auto, dict):
        out["auto"] = {"rule": auto.get("rule"), "reason": None}

    return out


def migrate_desk_os_file(store_path: Path, data: Dict[str, Any]) -> Dict[str, Any]:
    """
    Idempotently migrate `desk_os.json` from v4.6 (unversioned / schemaVersion=1) to schemaVersion=2:
    - Creates `desk_os.json.v4.bak` (0o600) before first migration if the file exists.
    - Preserves all displays, tokens, scenes, customScenes, sceneLedMap, rules, layouts, and deck.
    - Assigns conservative default scopes & privacyClass to displays missing them.
    """
    if int(data.get("schemaVersion") or 1) >= 2:
        return data

    if store_path.exists():
        bak_path = store_path.with_name(store_path.name + ".v4.bak")
        if not bak_path.exists():
            shutil.copy2(store_path, bak_path)
            os.chmod(bak_path, 0o600)

    migrated = dict(data)
    migrated["schemaVersion"] = 2
    displays = []
    for d in data.get("displays", []):
        if not isinstance(d, dict) or not d.get("tokenHash"):
            continue
        entry = dict(d)
        kind = str(entry.get("kind", "browser"))
        role = str(entry.get("role", "display"))
        if not isinstance(entry.get("scopes"), list) or not entry["scopes"]:
            entry["scopes"] = default_scopes_for_kind(kind, role)
        if entry.get("privacyClass") not in (PRIVACY_ROOM_SAFE, PRIVACY_PERSONAL):
            entry["privacyClass"] = PRIVACY_PERSONAL if SCOPE_READ_PERSONAL in entry["scopes"] else PRIVACY_ROOM_SAFE
        displays.append(entry)
    migrated["displays"] = displays
    return migrated
