"""
Weekly work schedule: rule validation, storage, time matching and on-device program windows.
"""
import datetime
import json
import logging
import re
import secrets
from typing import Any, Dict, List, Optional

from app.paths import SCHEDULE_FILE, _resolve_gif
from app.storage import atomic_write_json, read_json

log = logging.getLogger("loy.server")

DAY_KEYS = ("mon", "tue", "wed", "thu", "fri", "sat", "sun")

DEFAULT_WORK_SCHEDULE: Dict[str, Any] = {
    # Off until the user turns it on: a fresh install must not override what they just picked.
    "enabled": False,
    "rules": [
        {"id": "wk_coffee", "enabled": True, "name": "Morning Coffee", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "08:00", "end": "09:00", "kind": "gif", "target": "13_mode_coffee_break.gif", "brightness": 10},
        {"id": "wk_focus", "enabled": True, "name": "Deep Focus", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "09:00", "end": "12:00", "kind": "gif", "target": "09_mode_deep_focus.gif", "brightness": 12},
        {"id": "wk_lunch", "enabled": True, "name": "Lunch Break", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "12:00", "end": "13:00", "kind": "gif", "target": "13_mode_coffee_break.gif", "brightness": 11},
        {"id": "wk_code", "enabled": True, "name": "Coding Sprint", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "13:00", "end": "17:00", "kind": "gif", "target": "10_mode_coding.gif", "brightness": 12},
        {"id": "wk_vibe", "enabled": True, "name": "Afternoon Lo-Fi", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "17:00", "end": "19:00", "kind": "gif", "target": "16_mode_music_vibe.gif", "brightness": 9},
        {"id": "wk_clock", "enabled": True, "name": "Evening Clock", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "19:00", "end": "22:30", "kind": "hw_clock", "target": "hw_neon_ring", "brightness": 7},
        {"id": "we_coffee", "enabled": True, "name": "Weekend Coffee", "days": ["sat", "sun"], "start": "09:00", "end": "13:00", "kind": "gif", "target": "13_mode_coffee_break.gif", "brightness": 10},
        {"id": "we_play", "enabled": True, "name": "Weekend Gaming", "days": ["sat", "sun"], "start": "13:00", "end": "22:30", "kind": "gif", "target": "15_mode_gaming_chill.gif", "brightness": 11},
        {"id": "night_done", "enabled": True, "name": "Night / Done", "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], "start": "22:30", "end": "08:00", "kind": "gif", "target": "18_mode_done_offline.gif", "brightness": 2},
    ],
}


_HHMM_RE = re.compile(r"^([01]?\d|2[0-3]):[0-5]\d$")
RULE_KINDS = ("gif", "hw_clock", "power_off")
MAX_RULES = 50


def _normalize_rule(rule: Any, idx: int, *, strict: bool) -> Dict[str, Any]:
    """Validate one schedule rule. strict=True also checks the target exists (on save)."""
    if not isinstance(rule, dict):
        raise ValueError(f"Rule {idx + 1} is not an object")
    name = str(rule.get("name") or f"Rule {idx + 1}").strip()[:60]
    kind = str(rule.get("kind", "gif"))
    if kind not in RULE_KINDS:
        raise ValueError(f"Rule '{name}': kind must be one of {', '.join(RULE_KINDS)}")
    start, end = str(rule.get("start", "")).strip(), str(rule.get("end", "")).strip()
    if not _HHMM_RE.match(start) or not _HHMM_RE.match(end):
        raise ValueError(f"Rule '{name}': start/end must be HH:MM")
    days = [d for d in (str(x).lower() for x in (rule.get("days") or [])) if d in DAY_KEYS]
    if not days:
        raise ValueError(f"Rule '{name}': pick at least one day")
    target = str(rule.get("target", "")).strip()[:120]
    if strict and kind == "gif" and _resolve_gif(target) is None:
        raise ValueError(f"Rule '{name}': GIF not found: {target}")
    bri = rule.get("brightness")
    out: Dict[str, Any] = {
        "id": str(rule.get("id") or f"r_{secrets.token_hex(4)}")[:40],
        "enabled": bool(rule.get("enabled", True)),
        "name": name,
        "days": [d for d in DAY_KEYS if d in days],
        "start": start,
        "end": end,
        "kind": kind,
        "target": target,
        "brightness": None if bri in (None, "") else max(1, min(15, int(bri))),
    }
    for key in ("color", "accent"):
        val = rule.get(key)
        if isinstance(val, str) and re.fullmatch(r"#?[0-9a-fA-F]{6}", val.strip()):
            out[key] = "#" + val.strip().lstrip("#")
    return out


_schedule_cache: Dict[str, Any] = {"mtime": None, "data": None}


def _load_work_schedule() -> Dict[str, Any]:
    """Load + validate the schedule (cached by file mtime; status_dict calls this on every broadcast)."""
    try:
        mtime = SCHEDULE_FILE.stat().st_mtime_ns
    except OSError:
        mtime = None
    if mtime is not None and _schedule_cache["mtime"] == mtime and _schedule_cache["data"] is not None:
        return json.loads(json.dumps(_schedule_cache["data"]))
    data = _load_work_schedule_uncached()
    try:
        _schedule_cache.update(mtime=SCHEDULE_FILE.stat().st_mtime_ns, data=json.loads(json.dumps(data)))
    except OSError:
        pass
    return data


def _load_work_schedule_uncached() -> Dict[str, Any]:
    def _default() -> Dict[str, Any]:
        data = json.loads(json.dumps(DEFAULT_WORK_SCHEDULE))
        _save_work_schedule(data)
        return data

    data = read_json(SCHEDULE_FILE, _default, validate=lambda d: isinstance(d, dict) and isinstance(d.get("rules"), list))
    rules: List[Dict[str, Any]] = []
    for idx, raw in enumerate(data.get("rules", [])[:MAX_RULES]):
        try:
            rules.append(_normalize_rule(raw, idx, strict=False))
        except (ValueError, TypeError) as exc:
            log.warning("Ignoring invalid schedule rule: %s", exc)
    data["rules"] = rules
    return data


def _save_work_schedule(data: Dict[str, Any]) -> None:
    atomic_write_json(SCHEDULE_FILE, data)


def _hhmm_to_min(hhmm: str) -> int:
    try:
        h, m = str(hhmm).strip().split(":")
        return max(0, min(1439, int(h) * 60 + int(m)))
    except Exception:
        return 0


def _match_schedule_rule(rules: List[Dict[str, Any]], now: Optional[datetime.datetime] = None) -> Optional[Dict[str, Any]]:
    now = now or datetime.datetime.now()
    day_key = DAY_KEYS[now.weekday()]
    prev_day_key = DAY_KEYS[(now.weekday() - 1) % 7]
    cur_min = now.hour * 60 + now.minute
    for rule in rules:
        if not isinstance(rule, dict) or not rule.get("enabled", True):
            continue
        days = [str(d).lower() for d in rule.get("days", [])]
        s_min = _hhmm_to_min(rule.get("start", "00:00"))
        e_min = _hhmm_to_min(rule.get("end", "00:00"))
        if s_min <= e_min:
            if day_key in days and s_min <= cur_min < e_min:
                return rule
        else:
            # Overnight window (e.g., 22:30 -> 08:00): the part after midnight belongs to the previous day's rule
            if (day_key in days and cur_min >= s_min) or (prev_day_key in days and cur_min < e_min):
                return rule
    return None


def _rule_brief(rule: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    if not rule:
        return None
    return {"name": rule.get("name", "Rule"), "start": rule.get("start", ""), "end": rule.get("end", "")}


def _shift_days(days: List[str], offset: int) -> List[str]:
    idx = {d: i for i, d in enumerate(DAY_KEYS)}
    return [DAY_KEYS[(idx[d] + offset) % 7] for d in days if d in idx]


def _rule_device_programs(rule: Dict[str, Any]) -> List[Dict[str, Any]]:
    """
    Turn one schedule rule into 1-2 on-device programs (PERIOD_PRO has a single weekday mask
    per program). An overnight rule on specific days needs a second program for the part
    after midnight, which belongs to the FOLLOWING days.
    """
    days = rule.get("days") or list(DAY_KEYS)
    s_t, e_t = str(rule.get("start", "08:00")), str(rule.get("end", "18:00"))
    if _hhmm_to_min(s_t) <= _hhmm_to_min(e_t):
        return [{"days": days, "windows": [f"{s_t}-{e_t}"]}]
    if set(days) == set(DAY_KEYS):
        return [{"days": days, "windows": [f"{s_t}-23:59", f"00:00-{e_t}"]}]
    return [
        {"days": days, "windows": [f"{s_t}-23:59"]},
        {"days": _shift_days(days, 1), "windows": [f"00:00-{e_t}"]},
    ]
