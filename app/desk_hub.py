"""
Desk OS helpers on the Mac: the data the hub sends to displays (Mac stats, music, Claude Code
sessions), the cards a display can show, and the Control deck (app/desk_os.py is the hub).

Safety: a display only sends a deck button *id*. What a button does is set here on the Mac, from
a short list of action kinds, and runs without a shell.
"""
from __future__ import annotations

import json
import logging
import os
import platform
import re
import shutil
import subprocess
import time
from pathlib import Path
from typing import Any, Dict, List, Optional
from urllib.parse import urlparse

log = logging.getLogger("loy.desk")


CARD_IDS = (
    "clock", "mode", "meeting", "weather", "displays", "led", "controls",
    "pomodoro", "notes", "meeting_notes", "music",
    "mac_stats", "mac_music", "mac_sessions", "deck",
)
CARD_LABELS = {
    "clock": "Clock", "mode": "Mode banner", "meeting": "Next meeting", "weather": "Weather",
    "displays": "Displays", "led": "LED panel", "controls": "Mode buttons", "pomodoro": "Focus timer", "notes": "Notes",
    "meeting_notes": "Meeting notes", "music": "Phone music", "mac_stats": "Mac stats", "mac_music": "Mac music",
    "mac_sessions": "Claude Code sessions", "deck": "Control deck",
}

# What a deck button may do. `value` meaning per kind is in the comments.
DECK_KINDS = {
    "media": "Music: play/pause, next or previous",  # value: playpause | next | previous
    "app": "Open an app",                            # value: app name, e.g. "Slack"
    "url": "Open a web page",                        # value: http(s) URL
    "shortcut": "Run a Shortcut",                    # value: Shortcuts name
    "mute_mic": "Mute or unmute the microphone",
    "mute": "Mute or unmute the sound",
    "display_sleep": "Turn the Mac screen off",
}
MEDIA_ACTIONS = {"playpause": "playpause", "next": "next track", "previous": "previous track"}

DEFAULT_DECK: List[Dict[str, str]] = [
    {"id": "playpause", "label": "Play/Pause", "emoji": "⏯", "kind": "media", "value": "playpause"},
    {"id": "next", "label": "Next", "emoji": "⏭", "kind": "media", "value": "next"},
    {"id": "mute_mic", "label": "Mic", "emoji": "🎙", "kind": "mute_mic", "value": ""},
    {"id": "mute", "label": "Sound", "emoji": "🔇", "kind": "mute", "value": ""},
    {"id": "screen_off", "label": "Screen off", "emoji": "🌙", "kind": "display_sleep", "value": ""},
]

IS_MAC = platform.system() == "Darwin"


# --- validation ---------------------------------------------------------------------------------

def clean_cards(cards: Any) -> List[str]:
    if not isinstance(cards, list):
        raise ValueError("cards must be a list")
    return [c for c in CARD_IDS if c in {str(x) for x in cards}]


def clean_deck(deck: Any) -> List[Dict[str, str]]:
    """Validate deck buttons. Raises ValueError with a plain message."""
    if not isinstance(deck, list) or len(deck) > 24:
        raise ValueError("The deck is a list of up to 24 buttons.")
    out: List[Dict[str, str]] = []
    seen = set()
    for i, b in enumerate(deck):
        if not isinstance(b, dict):
            raise ValueError(f"Button {i + 1} is not valid.")
        kind = str(b.get("kind", ""))
        if kind not in DECK_KINDS:
            raise ValueError(f"Button {i + 1}: unknown action '{kind}'.")
        value = str(b.get("value", "")).strip()[:200]
        if kind == "media" and value not in MEDIA_ACTIONS:
            raise ValueError(f"Button {i + 1}: music action must be playpause, next or previous.")
        if kind == "url" and urlparse(value).scheme not in ("http", "https"):
            raise ValueError(f"Button {i + 1}: the web page must start with http:// or https://")
        if kind in ("app", "shortcut") and (not value or value.startswith("-")):
            raise ValueError(f"Button {i + 1}: type the {'app' if kind == 'app' else 'Shortcut'} name.")
        bid = re.sub(r"[^a-z0-9_-]", "", str(b.get("id") or "").lower())[:40] or f"b{i + 1}"
        while bid in seen:
            bid += "x"
        seen.add(bid)
        out.append({
            "id": bid,
            "label": str(b.get("label") or DECK_KINDS[kind]).strip()[:24],
            "emoji": str(b.get("emoji") or "").strip()[:4],
            "kind": kind,
            "value": value,
        })
    return out


# --- Mac data ------------------------------------------------------------------------------------

def _run(args: List[str], timeout: float = 2.0) -> str:
    try:
        return subprocess.check_output(args, text=True, stderr=subprocess.DEVNULL, timeout=timeout).strip()
    except Exception:
        return ""


def mac_stats() -> Dict[str, Any]:
    from app.creative import get_local_system_stats

    out: Dict[str, Any] = {"cpu": 0, "ram": 0, "battery": None, "charging": None, "diskFreeGb": None}
    try:
        s = get_local_system_stats()
        out["cpu"], out["ram"] = int(s.get("cpu_pct", 0)), int(s.get("ram_pct", 0))
    except Exception:
        pass
    if IS_MAC:
        m = re.search(r"(\d+)%;\s*([a-zA-Z ]+);", _run(["pmset", "-g", "batt"]))
        if m:
            out["battery"] = int(m.group(1))
            out["charging"] = m.group(2).strip() in ("charging", "charged", "AC attached", "finishing charge")
    try:
        out["diskFreeGb"] = int(shutil.disk_usage(str(Path.home())).free // 1_000_000_000)
    except Exception:
        pass
    return out


def mac_music() -> Optional[Dict[str, Any]]:
    """What Spotify or Music plays (a playing app wins over a paused one). Never starts an app."""
    if not IS_MAC:
        return None
    found = []
    for app_name in ("Spotify", "Music"):
        script = (
            f'if application "{app_name}" is running then tell application "{app_name}" to '
            f'return (name of current track) & "\\n" & (artist of current track) & "\\n" & (player state as string)'
        )
        parts = _run(["osascript", "-e", script], timeout=1.5).split("\n")
        if len(parts) >= 3 and parts[0]:
            found.append({"app": app_name, "title": parts[0], "artist": parts[1], "playing": parts[2].strip() == "playing"})
    found.sort(key=lambda m: not m["playing"])
    return found[0] if found else None


def claude_sessions(home: Optional[Path] = None, now: Optional[float] = None, limit: int = 6) -> List[Dict[str, Any]]:
    """
    Claude Code sessions active in the last 2 hours, from ~/.claude/projects/*/*.jsonl.
    Shares only the folder name, git branch, a state and the last tool name: never messages.
    States: working, needs_you (a tool call waits, likely a permission prompt), waiting (the turn
    ended, your move), idle.
    """
    root = (home or Path.home()) / ".claude" / "projects"
    now = now or time.time()
    if not root.is_dir():
        return []
    files = []
    for f in root.glob("*/*.jsonl"):
        try:
            mtime = f.stat().st_mtime
        except OSError:
            continue
        if now - mtime < 2 * 3600:
            files.append((mtime, f))
    files.sort(reverse=True)

    out: Dict[str, Dict[str, Any]] = {}
    for mtime, f in files[:40]:
        last = _last_turn_record(f)
        if not last or not last.get("cwd"):
            continue
        cwd = str(last["cwd"])
        if cwd in out:
            continue  # a newer file for the same folder already counted
        age = now - mtime
        status, detail = _session_state(last, age)
        branch = last.get("gitBranch")
        out[cwd] = {
            "project": Path(cwd).name or cwd,
            "branch": branch if branch and branch != "HEAD" else None,
            "status": status,
            "detail": detail,
            "minutesAgo": int(age // 60),
        }
        if len(out) >= limit:
            break
    return list(out.values())


def _last_turn_record(f: Path) -> Optional[Dict[str, Any]]:
    try:
        with f.open("rb") as fh:
            fh.seek(0, os.SEEK_END)
            size = fh.tell()
            fh.seek(max(0, size - 256_000))
            tail = fh.read().decode("utf-8", "replace").splitlines()
    except OSError:
        return None
    for line in reversed(tail):
        try:
            d = json.loads(line)
        except Exception:
            continue
        if isinstance(d, dict) and d.get("type") in ("user", "assistant"):
            return d
    return None


def _session_state(rec: Dict[str, Any], age: float) -> tuple:
    msg = rec.get("message") or {}
    content = msg.get("content") if isinstance(msg, dict) else None
    tools = [c.get("name") for c in content if isinstance(c, dict) and c.get("type") == "tool_use"] if isinstance(content, list) else []
    if rec.get("type") == "assistant" and tools:
        if age < 120:
            return "working", str(tools[-1])[:40]
        # A tool call with no result for 2 minutes: most likely a permission prompt.
        return ("needs_you", str(tools[-1])[:40]) if age < 1800 else ("idle", None)
    if rec.get("type") == "assistant":
        return ("waiting", None) if age < 1800 else ("idle", None)
    return ("working", None) if age < 300 else ("idle", None)


# --- deck actions --------------------------------------------------------------------------------

def run_deck(button: Dict[str, str]) -> str:
    """Run one deck button on this Mac. Returns a short result line. Never uses a shell."""
    if not IS_MAC:
        return "Control deck works on a Mac only"
    kind, value = button.get("kind"), button.get("value", "")
    if kind == "media":
        return media(value)
    if kind == "app":
        return "Opened" if subprocess.call(["open", "-a", value], timeout=10) == 0 else f"Can't open {value}"
    if kind == "url":
        return "Opened" if subprocess.call(["open", value], timeout=10) == 0 else "Can't open the page"
    if kind == "shortcut":
        subprocess.Popen(["shortcuts", "run", value], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        return f"Running {value}"
    if kind == "mute_mic":
        level = _run(["osascript", "-e", "input volume of (get volume settings)"])
        muted = level == "0"
        _run(["osascript", "-e", f"set volume input volume {75 if muted else 0}"])
        return "Mic on" if muted else "Mic muted"
    if kind == "mute":
        out = _run(["osascript", "-e", "set m to not (output muted of (get volume settings))",
                    "-e", "set volume output muted m", "-e", "return m"])
        return "Sound off" if out == "true" else "Sound on"
    if kind == "display_sleep":
        subprocess.call(["pmset", "displaysleepnow"], timeout=5)
        return "Screen off"
    return "Unknown button"


def media(action: str) -> str:
    verb = MEDIA_ACTIONS.get(action)
    if not verb or not IS_MAC:
        return "Not available"
    playing = mac_music()
    app_name = playing["app"] if playing else "Music"
    _run(["osascript", "-e", f'tell application "{app_name}" to {verb}'])
    return f"{app_name}: {action}"
