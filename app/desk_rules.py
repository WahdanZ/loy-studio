"""
Desk OS rules (docs/desk-os.md, phase 2): signals in, the scene the desk should be in out.

Pure functions, no I/O: the hub (app/desk_os.py) collects the signals and applies the result.
Higher priority wins. A rule changes the scene when it *starts* (or another rule takes over); a
scene picked by hand stays until the next start. When the last rule ends, the desk goes back to
the scene from before.
"""
from __future__ import annotations

from typing import Any, Dict, List, Optional, Tuple

RULES: List[Dict[str, Any]] = [
    {"id": "meeting", "scene": "meeting", "priority": 10, "default": True,
     "label": "Meeting in a calendar", "detail": "From the Mac calendar or a phone's calendar. Ends with the meeting."},
    {"id": "call", "scene": "meeting", "priority": 9, "default": True,
     "label": "In a call", "detail": "Camera on, a Zoom call, or Teams, Meet, Webex or FaceTime in front."},
    {"id": "away", "scene": "away", "priority": 5, "default": True,
     "label": "Away from the Mac", "detail": "No mouse or keyboard for 10 minutes."},
    {"id": "night", "scene": "night", "priority": 4, "default": True,
     "label": "Night", "detail": "During the night hours. The LED panel turns off."},
    {"id": "coding", "scene": "coding", "priority": 2, "default": False,
     "label": "Coding app in front", "detail": "VS Code, Xcode, Android Studio, IntelliJ, Cursor and others."},
]
ALERT_RULES: List[Dict[str, Any]] = [
    {"id": "claude", "default": True,
     "label": "Claude Code needs you", "detail": "Alert on phones and browsers when a session waits on a tool for 2 minutes."},
]
RULE_IDS = [r["id"] for r in RULES] + [r["id"] for r in ALERT_RULES]
DEFAULT_SETTINGS: Dict[str, Any] = {
    "enabled": False,  # turned on when the first display joins
    "rules": {r["id"]: r["default"] for r in RULES + ALERT_RULES},
    "nightFrom": "22:00",
    "nightTo": "07:00",
    "idleMinutes": 10,
}


def minutes_of(hhmm: Any) -> Optional[int]:
    try:
        h, m = str(hhmm).strip().split(":")
        h_i, m_i = int(h), int(m)
    except (ValueError, AttributeError):
        return None
    return h_i * 60 + m_i if 0 <= h_i <= 23 and 0 <= m_i <= 59 else None


def in_window(start: Any, end: Any, minute_of_day: int) -> bool:
    """True inside start..end; a window past midnight (22:00-07:00) works too."""
    f, t = minutes_of(start), minutes_of(end)
    if f is None or t is None or f == t:
        return False
    return f <= minute_of_day < t if f < t else (minute_of_day >= f or minute_of_day < t)


def clean_settings(raw: Any) -> Dict[str, Any]:
    """Merge user settings over the defaults, dropping anything unknown."""
    out = {**DEFAULT_SETTINGS, "rules": dict(DEFAULT_SETTINGS["rules"])}
    if not isinstance(raw, dict):
        return out
    if isinstance(raw.get("enabled"), bool):
        out["enabled"] = raw["enabled"]
    for rid, on in (raw.get("rules") or {}).items():
        if rid in out["rules"] and isinstance(on, bool):
            out["rules"][rid] = on
    for k in ("nightFrom", "nightTo"):
        if minutes_of(raw.get(k)) is not None:
            out[k] = str(raw[k]).strip()
    try:
        out["idleMinutes"] = max(2, min(120, int(raw.get("idleMinutes", out["idleMinutes"]))))
    except (TypeError, ValueError):
        pass
    return out


def active_rule(signals: Dict[str, Any], settings: Dict[str, Any]) -> Optional[Tuple[Dict[str, Any], str]]:
    """The highest-priority rule that is on and whose signal is active, with a short reason."""
    if not settings.get("enabled"):
        return None
    on = settings.get("rules", {})
    found: List[Tuple[Dict[str, Any], str]] = []
    for rule in RULES:
        if not on.get(rule["id"]):
            continue
        reason = _reason(rule["id"], signals, settings)
        if reason:
            found.append((rule, reason))
    return max(found, key=lambda x: x[0]["priority"]) if found else None


def _reason(rid: str, s: Dict[str, Any], settings: Dict[str, Any]) -> Optional[str]:
    if rid == "meeting":
        mac = s.get("macMeeting")
        if mac:
            return f"{mac.get('title') or 'A meeting'} in the Mac calendar"
        phones = s.get("phoneMeetings") or []
        if phones:
            return f"A meeting in {phones[0]}'s calendar"
    elif rid == "call":
        if s.get("inCall"):
            return "In a call"
    elif rid == "away":
        idle = int(s.get("idleSeconds") or 0)
        if idle >= int(settings.get("idleMinutes", 10)) * 60:
            return f"No one at the Mac for {idle // 60} min"
    elif rid == "night":
        if in_window(settings.get("nightFrom"), settings.get("nightTo"), int(s.get("minuteOfDay", -1))):
            return f"Night hours ({settings.get('nightFrom')}–{settings.get('nightTo')})"
    elif rid == "coding":
        if s.get("isCoding"):
            return f"{s.get('frontApp') or 'A coding app'} in front"
    return None


def claude_alerts(sessions: List[Dict[str, Any]], settings: Dict[str, Any]) -> List[Dict[str, str]]:
    """One alert per Claude Code session that waits on a tool (likely a permission prompt)."""
    if not settings.get("enabled") or not settings.get("rules", {}).get("claude"):
        return []
    out = []
    for x in sessions or []:
        if x.get("status") == "needs_you":
            tool = f" ({x['detail']})" if x.get("detail") else ""
            out.append({"id": f"claude:{x.get('project')}", "level": "attention",
                        "text": f"Claude Code needs you: {x.get('project')}{tool}"})
    return out
