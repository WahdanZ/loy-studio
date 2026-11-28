"""
Desk displays hub: LOY Studio on the Mac drives Desk Panel phones over Wi-Fi.

LOY Studio is the hub for every display on the desk. The LED panel is one (over Bluetooth);
Desk Panel phones are others (over Wi-Fi, desk-panel/docs/display-api.md). From the Mac you add a
phone, choose which cards it shows, and set a mode on all displays at once. The hub also pushes
Mac data to the phones (stats, music, Claude Code sessions) and runs the Control deck buttons
tapped on a phone.

Safety: a phone only sends a button *id*. What a button does is set here on the Mac, from a short
list of action kinds, and runs without a shell. Pairing tokens stay in LOY Studio's data folder.
"""
from __future__ import annotations

import asyncio
import json
import logging
import os
import platform
import re
import shutil
import subprocess
import time
import uuid
from pathlib import Path
from typing import Any, Awaitable, Callable, Dict, List, Optional
from urllib.parse import urlparse

import aiohttp

log = logging.getLogger("loy.desk")

API_PORT = 8787
PUSH_EVERY_S = 3.0
EVENTS_WAIT_S = 25
MODE_IDS = ("coding", "on_air", "focus", "break")

CARD_IDS = (
    "clock", "mode", "meeting", "weather", "displays", "controls",
    "pomodoro", "notes", "music",
    "mac_stats", "mac_music", "mac_sessions", "deck",
)
CARD_LABELS = {
    "clock": "Clock", "mode": "Mode banner", "meeting": "Next meeting", "weather": "Weather",
    "displays": "Displays", "controls": "Mode buttons", "pomodoro": "Focus timer", "notes": "Notes",
    "music": "Phone music", "mac_stats": "Mac stats", "mac_music": "Mac music",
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

def normalize_address(address: str) -> str:
    """'192.168.1.20', '192.168.1.20:8787' or 'http://192.168.1.20:8787/' -> 'http://192.168.1.20:8787'."""
    a = (address or "").strip().rstrip("/")
    if not a:
        raise ValueError("Type the address shown on the phone.")
    if "://" not in a:
        a = "http://" + a
    u = urlparse(a)
    if u.scheme != "http" or not u.hostname or u.path not in ("", "/") or u.query or u.username:
        raise ValueError("Use the address shown on the phone, like 192.168.1.20")
    port = u.port or API_PORT
    host = f"[{u.hostname}]" if ":" in u.hostname else u.hostname
    return f"http://{host}:{port}"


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
        return ("waiting", None) if age < 1800 else ("idle", None)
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


# --- the hub -------------------------------------------------------------------------------------

PlayMode = Callable[[Optional[str], bool], Awaitable[None]]


class DeskHub:
    def __init__(
        self,
        store_path: Path,
        hub_name: str,
        play_mode: Optional[PlayMode] = None,
        *,
        feed_fn: Optional[Callable[[], Dict[str, Any]]] = None,
        deck_runner: Callable[[Dict[str, str]], str] = run_deck,
        media_runner: Callable[[str], str] = media,
    ) -> None:
        self.store_path = store_path
        self.hub_name = hub_name
        self.play_mode = play_mode
        self.feed_fn = feed_fn or self.build_feed
        self.deck_runner = deck_runner
        self.media_runner = media_runner
        self.displays: List[Dict[str, Any]] = []
        self.deck: List[Dict[str, str]] = [dict(b) for b in DEFAULT_DECK]
        self.mode: Optional[str] = None
        self.last_action: str = ""
        self._live: Dict[str, Dict[str, Any]] = {}  # id -> {online, error, seen, mode}
        self._session: Optional[aiohttp.ClientSession] = None
        self._tasks: Dict[str, asyncio.Task] = {}
        self._running = False
        self.load()

    # --- storage ---------------------------------------------------------------------------------
    def load(self) -> None:
        try:
            data = json.loads(self.store_path.read_text("utf-8"))
        except Exception:
            return
        self.displays = [d for d in data.get("displays", []) if isinstance(d, dict) and d.get("url") and d.get("token")]
        try:
            self.deck = clean_deck(data.get("deck", DEFAULT_DECK))
        except ValueError:
            pass

    def save(self) -> None:
        self.store_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.store_path.with_suffix(".tmp")
        tmp.write_text(json.dumps({"displays": self.displays, "deck": self.deck}, indent=1), "utf-8")
        os.chmod(tmp, 0o600)  # holds pairing tokens
        tmp.replace(self.store_path)

    def public(self) -> Dict[str, Any]:
        """For the LOY Studio UI: no tokens."""
        return {
            "displays": [
                {
                    "id": d["id"], "name": d.get("name", "Display"), "url": d["url"], "cards": d.get("cards", list(CARD_IDS)),
                    **{k: self._live.get(d["id"], {}).get(k) for k in ("online", "error", "seen", "mode")},
                }
                for d in self.displays
            ],
            "deck": self.deck,
            "mode": self.mode,
            "cards": [{"id": c, "label": CARD_LABELS[c]} for c in CARD_IDS],
            "deckKinds": DECK_KINDS,
            "lastAction": self.last_action,
        }

    # --- lifecycle -------------------------------------------------------------------------------
    async def start(self) -> None:
        if self._running:
            return
        self._running = True
        self._session = aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=10))
        self._tasks["push"] = asyncio.create_task(self._push_loop())
        for d in self.displays:
            self._start_events(d)

    async def stop(self) -> None:
        self._running = False
        tasks = list(self._tasks.values())
        self._tasks.clear()
        for t in tasks:
            t.cancel()
        for t in tasks:
            try:
                await t
            except (asyncio.CancelledError, Exception):
                pass
        if self._session:
            await self._session.close()
            self._session = None

    def _start_events(self, d: Dict[str, Any]) -> None:
        if self._running and d["id"] not in self._tasks:
            self._tasks[d["id"]] = asyncio.create_task(self._events_loop(d["id"]))

    # --- HTTP to a phone -------------------------------------------------------------------------
    async def _call(self, method: str, url: str, token: Optional[str] = None, body: Any = None, timeout: float = 8) -> Dict[str, Any]:
        session = self._session or aiohttp.ClientSession()
        own = self._session is None
        try:
            headers = {"Authorization": f"Bearer {token}"} if token else {}
            async with session.request(method, url, json=body, headers=headers, timeout=aiohttp.ClientTimeout(total=timeout)) as r:
                data = await r.json(content_type=None)
                if r.status >= 400:
                    raise PhoneError((data or {}).get("error") or f"HTTP {r.status}", r.status)
                return data or {}
        finally:
            if own:
                await session.close()

    def _find(self, display_id: str) -> Dict[str, Any]:
        for d in self.displays:
            if d["id"] == display_id:
                return d
        raise KeyError(display_id)

    # --- actions from the LOY Studio UI ----------------------------------------------------------
    async def add(self, address: str, code: str) -> Dict[str, Any]:
        url = normalize_address(address)
        code = "".join(c for c in str(code) if c.isdigit())
        if len(code) != 6:
            raise ValueError("The pairing code has 6 digits.")
        try:
            info = await self._call("GET", f"{url}/api/v1/info", timeout=5)
        except Exception as exc:
            raise ValueError(f"Can't reach {url}. Is the phone on the same Wi-Fi, with Wi-Fi display on?") from exc
        if "layout" not in (info.get("features") or []):
            raise ValueError("Update Desk Panel on the phone first.")
        try:
            res = await self._call("POST", f"{url}/api/v1/pair", body={"code": code, "client": f"LOY Studio · {self.hub_name}"[:40]})
        except PhoneError as exc:
            raise ValueError(str(exc)) from exc
        self.displays = [d for d in self.displays if d["url"] != url]
        d = {"id": uuid.uuid4().hex[:12], "name": str(res.get("name") or info.get("name") or url)[:40], "url": url,
             "token": res["token"], "cards": list(CARD_IDS)}
        self.displays.append(d)
        self.save()
        await self._push_layout(d)
        self._start_events(d)
        return d

    def remove(self, display_id: str) -> None:
        self.displays = [d for d in self.displays if d["id"] != display_id]
        self._live.pop(display_id, None)
        t = self._tasks.pop(display_id, None)
        if t:
            t.cancel()
        self.save()

    async def set_cards(self, display_id: str, cards: Any) -> None:
        d = self._find(display_id)
        d["cards"] = clean_cards(cards)
        self.save()
        await self._push_layout(d)

    async def set_deck(self, deck: Any) -> None:
        self.deck = clean_deck(deck)
        self.save()
        await asyncio.gather(*(self._push_layout(d) for d in self.displays), return_exceptions=True)

    async def set_mode(self, mode: Optional[str], *, auto: bool = False, skip_id: Optional[str] = None, led: bool = True) -> None:
        """A mode on every display: the phones and (through play_mode) the LED panel."""
        if mode is not None and mode not in MODE_IDS:
            raise ValueError("Unknown mode")
        self.mode = mode
        jobs = [self._send_mode(d, mode) for d in self.displays if d["id"] != skip_id]
        if led and self.play_mode:
            jobs.append(self.play_mode(mode, auto))
        await asyncio.gather(*jobs, return_exceptions=True)

    async def _send_mode(self, d: Dict[str, Any], mode: Optional[str]) -> None:
        try:
            res = await self._call("POST", f"{d['url']}/api/v1/mode", d["token"], {"mode": mode}, timeout=5)
            self._mark(d, True, mode=res.get("mode"))
        except Exception as exc:
            self._mark(d, False, error=str(exc))

    async def _push_layout(self, d: Dict[str, Any]) -> None:
        body = {"cards": d.get("cards", list(CARD_IDS)),
                "deck": [{"id": b["id"], "label": b["label"], "emoji": b["emoji"]} for b in self.deck]}
        try:
            await self._call("POST", f"{d['url']}/api/v1/layout", d["token"], body, timeout=5)
            self._mark(d, True)
        except Exception as exc:
            self._mark(d, False, error=str(exc))

    def _mark(self, d: Dict[str, Any], online: bool, error: str = "", mode: Any = "keep") -> None:
        live = self._live.setdefault(d["id"], {})
        was_online = live.get("online")
        live["online"] = online
        live["error"] = None if online else _short(error)
        if online:
            live["seen"] = int(time.time())
        if mode != "keep":
            live["mode"] = mode
        if online and was_online is False:
            log.info("Desk display %s is back", d.get("name"))

    # --- loops ---------------------------------------------------------------------------------
    def build_feed(self) -> Dict[str, Any]:
        return {"hub": self.hub_name, "stats": mac_stats(), "music": mac_music(), "sessions": claude_sessions()}

    async def _push_loop(self) -> None:
        while self._running:
            if self.displays:
                try:
                    feed = await asyncio.to_thread(self.feed_fn)
                except Exception:
                    log.exception("Desk feed failed")
                    feed = {"hub": self.hub_name}
                await asyncio.gather(*(self._push_feed(d, feed) for d in list(self.displays)), return_exceptions=True)
            await asyncio.sleep(PUSH_EVERY_S)

    async def _push_feed(self, d: Dict[str, Any], feed: Dict[str, Any]) -> None:
        was_online = self._live.get(d["id"], {}).get("online")
        try:
            await self._call("POST", f"{d['url']}/api/v1/feed", d["token"], feed, timeout=4)
            self._mark(d, True)
            if not was_online:
                await self._push_layout(d)  # the phone may have restarted
        except Exception as exc:
            self._mark(d, False, error=str(exc))

    async def _events_loop(self, display_id: str) -> None:
        while self._running:
            try:
                d = self._find(display_id)
            except KeyError:
                return
            try:
                res = await self._call("GET", f"{d['url']}/api/v1/events?wait={EVENTS_WAIT_S}", d["token"], timeout=EVENTS_WAIT_S + 10)
                for e in res.get("events") or []:
                    await self.handle_event(d, e)
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                self._mark(d, False, error=str(exc))
                await asyncio.sleep(5)

    async def handle_event(self, d: Dict[str, Any], e: Any) -> None:
        if not isinstance(e, dict):
            return
        kind = e.get("type")
        if kind == "deck":
            button = next((b for b in self.deck if b["id"] == e.get("id")), None)
            if button:
                self.last_action = f"{d.get('name')}: {button['label']} → " + await asyncio.to_thread(self.deck_runner, button)
        elif kind == "media":
            action = str(e.get("action"))
            if action in MEDIA_ACTIONS:
                self.last_action = f"{d.get('name')}: " + await asyncio.to_thread(self.media_runner, action)
        elif kind == "mode":
            mode = e.get("mode")
            if mode is None or mode in MODE_IDS:
                # The phone already shows it; follow on the LED and the other phones.
                self._live.setdefault(d["id"], {})["mode"] = mode
                await self.set_mode(mode, auto=bool(e.get("auto")), skip_id=d["id"])


class PhoneError(Exception):
    def __init__(self, message: str, status: int = 0) -> None:
        super().__init__(message)
        self.status = status


def _short(msg: str) -> str:
    msg = (msg or "").strip() or "Not reachable"
    if "Cannot connect" in msg or "Connect call failed" in msg or "TimeoutError" in msg or msg == "":
        return "Not reachable"
    return msg[:80]
