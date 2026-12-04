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
     "label": "Claude Code needs you", "detail": "Alert when a session waits on a tool for 2 minutes."},
    {"id": "meeting_soon", "default": True,
     "label": "Meeting soon", "detail": "Alert 5 minutes before a meeting (Mac calendar, or a phone's calendar)."},
]
RULE_IDS = [r["id"] for r in RULES] + [r["id"] for r in ALERT_RULES]
DEFAULT_SETTINGS: Dict[str, Any] = {
    "enabled": False,  # turned on when the first display joins
    "rules": {r["id"]: r["default"] for r in RULES + ALERT_RULES},
    "nightFrom": "22:00",
    "nightTo": "07:00",
    "idleMinutes": 10,
    "alertLed": True,   # the LED panel flashes new alerts
    "alertBuzz": True,  # phones vibrate on new alerts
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
    for k in ("alertLed", "alertBuzz"):
        if isinstance(raw.get(k), bool):
            out[k] = raw[k]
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


def meeting_soon_alerts(signals: Dict[str, Any], settings: Dict[str, Any], now_ms: int) -> List[Dict[str, str]]:
    """'Standup in 4 min' from the Mac calendar; 'A meeting in 4 min' from a phone (no title)."""
    if not settings.get("enabled") or not settings.get("rules", {}).get("meeting_soon"):
        return []
    soon = []
    nxt = signals.get("macNext")
    if nxt and 0 <= int(nxt.get("minutesLeft", -1)) <= 5 and not signals.get("macMeeting"):
        soon.append((nxt.get("title") or "A meeting", int(nxt["minutesLeft"]), "mac"))
    for starts in signals.get("phoneNext") or []:
        mins = (int(starts) - now_ms + 59_999) // 60_000
        if 0 <= mins <= 5 and not soon:
            soon.append(("A meeting", int(mins), "phone"))
    return [{"id": f"meeting_soon:{src}:{title}", "kind": "meeting_soon", "level": "info",
             "priority": ALERT_PRIORITY["urgent"] if m == 0 else ALERT_PRIORITY["attention"],
             "text": f"{title} in {m} min" if m else f"{title} starts now",
             "led": ["MEETING", f"IN {m} MIN" if m else "NOW"], "style": "meeting", "minutes": int(m)} for title, m, src in soon[:1]]


ALERT_PRIORITY: Dict[str, int] = {
    "urgent": 5,
    "error": 4,
    "attention": 3,
    "warning": 3,
    "success": 2,
    "info": 1,
}


def prioritize_alerts(
    alerts: List[Dict[str, Any]],
    dismissed: Optional[set] = None,
) -> List[Dict[str, Any]]:
    """Track 04: deduplicate by stable id, drop dismissed, and order highest priority first."""
    seen: Dict[str, Dict[str, Any]] = {}
    skip = dismissed or set()
    for al in alerts or []:
        aid = str(al.get("id") or "")
        if not aid or aid in skip:
            continue
        prio = int(al.get("priority") or ALERT_PRIORITY.get(str(al.get("level", "info")), 1))
        entry = {**al, "priority": prio}
        prev = seen.get(aid)
        if prev is None or prio > prev["priority"]:
            seen[aid] = entry
    return sorted(seen.values(), key=lambda a: (-a["priority"], str(a.get("id", ""))))


def claude_alerts(sessions: List[Dict[str, Any]], settings: Dict[str, Any]) -> List[Dict[str, str]]:
    """One alert per Claude Code session that waits on a tool (likely a permission prompt)."""
    if not settings.get("enabled") or not settings.get("rules", {}).get("claude"):
        return []
    out = []
    for x in sessions or []:
        if x.get("status") == "needs_you":
            tool = f" ({x['detail']})" if x.get("detail") else ""
            out.append({"id": f"claude:{x.get('project')}", "kind": "claude", "level": "attention",
                        "priority": ALERT_PRIORITY["attention"],
                        "text": f"Claude Code needs you: {x.get('project')}{tool}",
                        "led": ["CLAUDE", "NEEDS YOU"], "style": "warning"})
    return out


def fold_mac_context(smart_cfg: Dict[str, Any], settings: Dict[str, Any]) -> Optional[Tuple[Dict[str, Any], Dict[str, Any]]]:
    """Move the legacy LED-only Mac Context auto-mode (smart_config.json) into the desk rules.

    It is the same idea twice ("in a call", "away", "coding app in front"), so the Automations page shows
    one ordered rule list. Returns ``(smart_cfg, rules_settings)`` to save, or None when there is nothing
    to move. Idempotent: the result has ``context_enabled`` off, so a second run returns None.

    - Rules already on: Mac Context never ran (the desk rules own the LED), so it is only switched off.
    - Rules off: rules turn on with exactly what Mac Context did (call, away after its idle minutes, coding)
      and nothing it did not (meeting, night and the Claude Code / meeting-soon alerts stay off).
    """
    if not isinstance(smart_cfg, dict) or not smart_cfg.get("context_enabled"):
        return None
    cfg = {**smart_cfg, "context_enabled": False}
    current = clean_settings(settings)
    if current.get("enabled"):
        return cfg, current
    try:
        idle = int(smart_cfg.get("idle_minutes", 5))
    except (TypeError, ValueError):
        idle = 5
    rules = {rid: False for rid in current["rules"]}
    rules.update({
        "call": bool(smart_cfg.get("auto_on_air", True)),
        "away": bool(smart_cfg.get("auto_idle_brb", True)),
        "coding": bool(smart_cfg.get("auto_coding_app", True)),
    })
    return cfg, clean_settings({**current, "enabled": True, "rules": rules, "idleMinutes": idle})
