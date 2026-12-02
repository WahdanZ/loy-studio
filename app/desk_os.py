"""
Desk OS hub (docs/desk-os.md): one desk state on the Mac, many displays.

Every display (a Desk Panel phone, a browser at /display, later more) joins once with approval
on the Mac, then keeps one WebSocket open. The hub sends it the desk state, its layout for the
current scene and the Mac feed; the display sends back taps. A scene sets every display at once,
including the LED panel (through the `led` callback).

Phase 1: scenes, live sync, join flow, focus timer, deck and media taps.
Phase 2: rules (app/desk_rules.py) switch scenes from signals: calendars, calls, idle, night hours,
the app in front; Claude Code sessions that need you raise an alert.
"""
from __future__ import annotations

import asyncio
import datetime as dt
import hashlib
import hmac
import json
import logging
import os
import re
import secrets
import time
import uuid
from collections import deque
from pathlib import Path
from typing import Any, Awaitable, Callable, Dict, List, Optional

from app.desk_layout import SLIDESHOW_CHOICES, catalog, clean_items, default_items
from app.desk_rules import ALERT_RULES, RULES, active_rule, claude_alerts, clean_settings, meeting_soon_alerts
from app.desk_hub import (
    CARD_IDS,
    DECK_KINDS,
    DEFAULT_DECK,
    MEDIA_ACTIONS,
    claude_sessions,
    clean_deck,
    mac_music,
    mac_stats,
    media,
    run_deck,
)

log = logging.getLogger("loy.desk")

# Scenes: what the whole desk is doing. `mode` is the LED/phone mode it shows.
# Canonical Track 01 semantic hues (aligned with physical 64x64 LED assets).
SCENES: List[Dict[str, Any]] = [
    {"id": "coding", "label": "Coding", "mode": "coding", "color": "#57D7A1"},
    {"id": "meeting", "label": "Meeting", "mode": "on_air", "color": "#FA574F"},
    {"id": "focus", "label": "Focus", "mode": "focus", "color": "#66B9F1"},
    {"id": "break", "label": "Break", "mode": "break", "color": "#EFB066"},
    {"id": "away", "label": "Away", "mode": None, "color": "#60717E"},
    {"id": "night", "label": "Night", "mode": None, "color": "#A52B20"},
]
SCENE_IDS = [s["id"] for s in SCENES]
_HEX_COLOR_RE = re.compile(r"^#[0-9a-fA-F]{6}$")


def _clean_color(color: Any) -> str:
    col = str(color or "").strip()
    return col if _HEX_COLOR_RE.match(col) else "#3B82F6"
HOLD_MODES = ("keep", "hour", "tomorrow", "ts")  # manual "until" choices that hold the lower rules off
BREAKTHROUGH_RULES = ("meeting", "call")  # rules that still win over a held scene or the focus timer
MODE_TO_SCENE = {"coding": "coding", "on_air": "meeting", "focus": "focus", "break": "break"}

# The page an offline phone jumps to when a scene starts (with the hub, the layout decides).
SCENE_PAGE = {"focus": "focus"}

JOIN_TTL_S = 120
MAX_PENDING_JOINS = 5
FEED_EVERY_S = 3.0
RULES_EVERY_S = 15.0
KINDS = ("android", "browser")
ROLES = ("display", "remote")

LedFn = Callable[[Optional[str], Optional[str]], Awaitable[None]]  # (scene, previous scene)


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()



AGENDA_MAX = 20


def mac_agenda(items: Any, now_ms: int) -> List[Dict[str, Any]]:
    """Today's Mac meetings that have not ended, sorted, for the phones' merged agenda."""
    out: List[Dict[str, Any]] = []
    for it in items if isinstance(items, list) else []:
        if not isinstance(it, dict):
            continue
        try:
            start, end = int(it.get("startsAt")), int(it.get("endsAt"))
        except (TypeError, ValueError):
            continue
        title = str(it.get("title") or "").strip()[:80]
        if title and end > now_ms and end > start:
            out.append({"title": title, "startsAt": start, "endsAt": end})
    out.sort(key=lambda x: (x["startsAt"], x["title"]))
    return out[:AGENDA_MAX]

class DeskOS:
    def __init__(
        self,
        store_path: Path,
        hub_name: str,
        led: Optional[LedFn] = None,
        *,
        feed_fn: Optional[Callable[[], Dict[str, Any]]] = None,
        deck_runner: Callable[[Dict[str, str]], str] = run_deck,
        media_runner: Callable[[str], str] = media,
        clock: Callable[[], float] = time.time,
        signals_fn: Optional[Callable[[], Dict[str, Any]]] = None,
        led_alert: Optional[Callable[[Dict[str, Any]], Awaitable[None]]] = None,
        led_status_fn: Optional[Callable[[], Dict[str, Any]]] = None,
        led_ctrl_fn: Optional[Callable[[str, Dict[str, Any]], Awaitable[None]]] = None,
        weather_fn: Optional[Callable[[], Optional[Dict[str, Any]]]] = None,
    ) -> None:
        self.store_path = store_path
        self.hub_name = hub_name
        self.led = led
        self.feed_fn = feed_fn or (lambda: {"hub": hub_name, "stats": mac_stats(), "music": mac_music(),
                                            "sessions": claude_sessions()})
        self.deck_runner = deck_runner
        self.media_runner = media_runner
        self.clock = clock
        self.signals_fn = signals_fn
        self.led_alert = led_alert
        self.led_status_fn = led_status_fn
        self.led_ctrl_fn = led_ctrl_fn
        self.weather_fn = weather_fn

        # Rules (phase 2)
        self.rules_settings: Dict[str, Any] = clean_settings(None)
        self._rules_saved = False
        self.rule_now: Optional[str] = None
        self.reason: Optional[str] = None
        self.before_rule: Optional[str] = None
        self.meeting: Optional[Dict[str, Any]] = None
        # Today's meetings from the Mac calendar; phones merge them with their own calendar.
        self.agenda: List[Dict[str, Any]] = []
        self.alerts: List[Dict[str, str]] = []
        self.phone_meetings: Dict[str, int] = {}  # display id -> meeting ends at (ms); no titles
        self.phone_next: Dict[str, int] = {}  # display id -> next meeting starts at (ms); no titles
        self.dismissed: set = set()  # alert ids someone closed; forgotten when the alert ends
        self._alerted: set = set()  # alert ids already flashed on the LED / buzzed
        self._signals: Dict[str, Any] = {}
        self._rules_task: Optional[asyncio.Task] = None

        self.displays: List[Dict[str, Any]] = []
        self.deck: List[Dict[str, str]] = [dict(b) for b in DEFAULT_DECK]
        self.custom_scenes: List[Dict[str, Any]] = []
        self.scene_led_map: Dict[str, str] = {}
        self.scene: Optional[str] = None
        self.scene_since: float = clock()
        self.manual = True
        self.manual_until: Optional[int] = None
        self.manual_until_mode: str = "next"
        self._held_before: Optional[tuple] = None
        self.led_override: Optional[Dict[str, Any]] = None
        self.activity: deque = deque(maxlen=200)
        self.timer: Dict[str, Any] = {"phase": "idle", "endsAt": 0, "focusMin": 25, "breakMin": 5}
        self._before_timer: Optional[str] = None
        self.last_action = ""

        self.joins: Dict[str, Dict[str, Any]] = {}
        self.conns: Dict[str, Any] = {}  # display id -> websocket-like (send_json, close)
        # LOY Intelligence live captions (in-memory only; never persisted or written to debug logs).
        self._caption_seq: Dict[str, int] = {}  # sessionId -> highest sequence seen
        self._caption_latest: Optional[Dict[str, Any]] = None
        self._timer_task: Optional[asyncio.Task] = None
        self._feed_task: Optional[asyncio.Task] = None
        self._running = False
        self.load()

    # --- storage -----------------------------------------------------------------------------
    def load(self) -> None:
        try:
            data = json.loads(self.store_path.read_text("utf-8"))
        except Exception:
            return
        self.displays = [d for d in data.get("displays", []) if isinstance(d, dict) and d.get("tokenHash")]
        for d in self.displays:
            if d.get("role") not in ROLES:
                d["role"] = "display"
        try:
            self.deck = clean_deck(data.get("deck", DEFAULT_DECK))
        except ValueError:
            pass
        if isinstance(data.get("customScenes"), list):
            self.custom_scenes = [
                {"id": str(s["id"]), "label": str(s["label"])[:24], "mode": None,
                 "color": _clean_color(s.get("color")), "ledGif": s.get("ledGif") or None, "builtin": False}
                for s in data["customScenes"]
                if isinstance(s, dict) and s.get("id") and s.get("id") not in SCENE_IDS and s.get("label")
            ][:12]
        if isinstance(data.get("sceneLedMap"), dict):
            self.scene_led_map = {str(k): str(v) for k, v in data["sceneLedMap"].items() if k and v}
        if data.get("scene") in self.all_scene_ids():
            self.scene = data["scene"]
        if "rules" in data:
            self.rules_settings = clean_settings(data["rules"])
            self._rules_saved = True
        elif self.displays:
            # Displays joined before rules existed: the desk is in use, so rules start on.
            self.rules_settings["enabled"] = True
            self._rules_saved = True

    def save(self) -> None:
        self.store_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.store_path.with_suffix(".tmp")
        tmp.write_text(json.dumps({"displays": self.displays, "deck": self.deck, "scene": self.scene,
                                   **({"customScenes": self.custom_scenes} if self.custom_scenes else {}),
                                   **({"sceneLedMap": self.scene_led_map} if self.scene_led_map else {}),
                                   **({"rules": self.rules_settings} if self._rules_saved else {})}, indent=1), "utf-8")
        os.chmod(tmp, 0o600)
        tmp.replace(self.store_path)

    # --- lifecycle -----------------------------------------------------------------------------
    async def start(self) -> None:
        if self._running:
            return
        self._running = True
        self._feed_task = asyncio.create_task(self._feed_loop())
        if self.signals_fn:
            self._rules_task = asyncio.create_task(self._rules_loop())

    async def stop(self) -> None:
        self._running = False
        for t in (self._feed_task, self._timer_task, self._rules_task):
            if t:
                t.cancel()
        for t in (self._feed_task, self._timer_task, self._rules_task):
            if t:
                try:
                    await t
                except (asyncio.CancelledError, Exception):
                    pass
        self._feed_task = self._timer_task = self._rules_task = None
        for ws in list(self.conns.values()):
            try:
                await ws.close()
            except Exception:
                pass
        self.conns.clear()

    # --- joining -------------------------------------------------------------------------------
    def _expire_joins(self) -> None:
        now = self.clock()
        for jid in [j for j, v in self.joins.items() if now - v["created"] > JOIN_TTL_S]:
            del self.joins[jid]

    def request_join(self, name: str, kind: str, ip: str = "") -> Dict[str, str]:
        """A display asks to join. The Mac shows the request with a code; the user allows or denies it."""
        self._expire_joins()
        if sum(1 for j in self.joins.values() if j["status"] == "pending") >= MAX_PENDING_JOINS:
            raise ValueError("Too many join requests. Try again in a minute.")
        jid = uuid.uuid4().hex
        code = f"{secrets.randbelow(900_000) + 100_000}"
        self.joins[jid] = {
            "id": jid, "name": (str(name).strip() or "Display")[:40], "kind": kind if kind in KINDS else "browser",
            "ip": ip, "code": code, "created": self.clock(), "status": "pending", "token": None,
        }
        try:
            asyncio.get_running_loop().create_task(self.broadcast_admin())
        except RuntimeError:
            pass
        return {"id": jid, "code": code}

    def answer_join(self, jid: str, allow: bool) -> Optional[Dict[str, Any]]:
        self._expire_joins()
        j = self.joins.get(jid)
        if not j or j["status"] != "pending":
            raise KeyError(jid)
        if not allow:
            j["status"] = "denied"
            self.log_activity(f"Denied {j['name']}", "Join request denied", by="you")
            return None
        token = secrets.token_hex(32)
        d = {"id": uuid.uuid4().hex[:12], "name": j["name"], "kind": j["kind"], "role": "display",
             "tokenHash": _hash(token), "joinedAt": int(self.clock())}
        self.displays.append(d)
        if not self._rules_saved:
            # The first display joined: the desk is in use, so the rules start working.
            self.rules_settings["enabled"] = True
            self._rules_saved = True
        self.save()
        j["status"] = "allowed"
        j["token"] = token
        j["displayId"] = d["id"]
        self.log_activity(f"{d['name']} joined", f"Allowed as {d['kind']}", by="you")
        return d

    def join_status(self, jid: str) -> Dict[str, Any]:
        """Polled by the waiting display. Hands out the token once."""
        self._expire_joins()
        j = self.joins.get(jid)
        if not j:
            return {"status": "expired"}
        if j["status"] == "allowed":
            del self.joins[jid]
            return {"status": "allowed", "token": j["token"], "hub": self.hub_name}
        if j["status"] == "denied":
            del self.joins[jid]
            return {"status": "denied"}
        return {"status": "pending", "code": j["code"]}

    def display_for_token(self, token: str) -> Optional[Dict[str, Any]]:
        h = _hash(str(token or ""))
        for d in self.displays:
            if hmac.compare_digest(d["tokenHash"], h):
                return d
        return None

    async def remove_display(self, display_id: str) -> None:
        self.displays = [d for d in self.displays if d["id"] != display_id]
        self.save()
        ws = self.conns.pop(display_id, None)
        if ws:
            try:
                await ws.close()
            except Exception:
                pass
        await self.broadcast_state()

    # --- connections ---------------------------------------------------------------------------
    async def connect(self, display: Dict[str, Any], ws: Any) -> None:
        old = self.conns.get(display["id"])
        self.conns[display["id"]] = ws
        if old is not None and old is not ws:
            try:
                await old.close()
            except Exception:
                pass
        now_s = self.clock()
        display["seen"] = int(now_s)
        display["lastSeen"] = int(now_s * 1000)
        await self._send(display["id"], self.state_msg(display))
        await self._send(display["id"], self.layout_msg(display))
        try:
            feed = await asyncio.to_thread(self.feed_fn)
            await self._send(display["id"], {"type": "feed", **feed})
        except Exception:
            pass
        await self.broadcast_state()

    async def disconnect(self, display_id: str, ws: Any) -> None:
        if self.conns.get(display_id) is ws:
            del self.conns[display_id]
            d = next((x for x in self.displays if x["id"] == display_id), None)
            if d is not None:
                now_s = self.clock()
                d["seen"] = int(now_s)
                d["lastSeen"] = int(now_s * 1000)
            await self.broadcast_state()

    async def _send(self, display_id: str, msg: Dict[str, Any]) -> None:
        ws = self.conns.get(display_id)
        if ws is None:
            return
        try:
            await ws.send_json(msg)
        except Exception:
            self.conns.pop(display_id, None)

    async def broadcast_state(self) -> None:
        """Each display gets the desk state; alerts only where they are turned on and not dismissed."""
        byid = {d["id"]: d for d in self.displays}
        await asyncio.gather(*(self._send(i, self.state_msg(byid.get(i))) for i in list(self.conns)), return_exceptions=True)
        await self.broadcast_admin()

    async def broadcast_admin(self) -> None:
        """Send the live admin view to connected remotes (without deck commands)."""
        byid = {d["id"]: d for d in self.displays}
        remotes = [i for i in list(self.conns) if i in byid and self.role_of(byid[i]) == "remote"]
        if remotes:
            msg = self.admin_state_msg()
            await asyncio.gather(*(self._send(i, msg) for i in remotes), return_exceptions=True)

    async def broadcast_layouts(self) -> None:
        byid = {d["id"]: d for d in self.displays}
        await asyncio.gather(*(self._send(i, self.layout_msg(byid[i])) for i in list(self.conns) if i in byid),
                             return_exceptions=True)

    # --- messages ------------------------------------------------------------------------------
    def all_scenes(self) -> List[Dict[str, Any]]:
        out: List[Dict[str, Any]] = []
        for s in SCENES:
            entry = {**s, "builtin": True}
            if s["id"] in self.scene_led_map:
                entry["ledGif"] = self.scene_led_map[s["id"]]
            out.append(entry)
        for s in self.custom_scenes:
            entry = {**s, "builtin": False}
            if s["id"] in self.scene_led_map:
                entry["ledGif"] = self.scene_led_map[s["id"]]
            out.append(entry)
        return out

    def all_scene_ids(self) -> List[str]:
        return [s["id"] for s in self.all_scenes()]

    def scene_info(self, sid: Optional[str]) -> Optional[Dict[str, Any]]:
        return next((dict(s) for s in self.all_scenes() if s["id"] == sid), None)

    async def add_custom_scene(self, label: str, color: str = "#3B82F6", led_gif: Optional[str] = None) -> Dict[str, Any]:
        clean_label = str(label or "").strip()[:24]
        if not clean_label:
            raise ValueError("Scene name is required")
        if len(self.custom_scenes) >= 12:
            raise ValueError("Maximum 12 custom scenes reached")
        slug = "".join(ch if ch.isalnum() else "_" for ch in clean_label.lower()).strip("_")[:20] or "scene"
        sid = slug
        n = 2
        existing = set(self.all_scene_ids())
        while sid in existing:
            sid = f"{slug}_{n}"
            n += 1
        col = _clean_color(color)
        entry = {"id": sid, "label": clean_label, "mode": None, "color": col, "ledGif": str(led_gif) if led_gif else None, "builtin": False}
        self.custom_scenes.append(entry)
        if led_gif:
            self.scene_led_map[sid] = str(led_gif)
        self.log_activity(f"Scene created: {clean_label}", "Custom scene added", by="you", scene=sid)
        self.save()
        await self.broadcast_state()
        return entry

    async def delete_custom_scene(self, scene_id: str) -> None:
        if scene_id in SCENE_IDS:
            raise ValueError("Built-in scenes cannot be deleted")
        before = len(self.custom_scenes)
        self.custom_scenes = [s for s in self.custom_scenes if s["id"] != scene_id]
        if len(self.custom_scenes) == before:
            raise KeyError(scene_id)
        self.scene_led_map.pop(scene_id, None)
        for d in self.displays:
            if isinstance(d.get("layouts"), dict):
                d["layouts"].pop(scene_id, None)
        if self.scene == scene_id:
            self.scene = None
        self.log_activity(f"Scene deleted: {scene_id}", "Custom scene removed", by="you")
        self.save()
        await self.broadcast_state()

    async def set_scene_led(self, scene_id: str, led_gif: Optional[str]) -> None:
        if scene_id not in self.all_scene_ids():
            raise ValueError("Unknown scene")
        if led_gif:
            self.scene_led_map[scene_id] = str(led_gif)
            self.log_activity(f"Scene LED updated", f"{scene_id} → {led_gif}", by="you", scene=scene_id)
        else:
            self.scene_led_map.pop(scene_id, None)
        self.save()
        await self.broadcast_state()

    def role_of(self, display: Optional[Dict[str, Any]]) -> str:
        if display is None:
            return "display"
        r = display.get("role")
        return r if r in ROLES else "display"

    def gets_alerts(self, display: Optional[Dict[str, Any]]) -> bool:
        if display is None:
            return True
        return bool(display.get("alerts", display.get("kind") == "android"))

    def gets_captions(self, display: Optional[Dict[str, Any]]) -> bool:
        """Explicit opt-in authorization for receiving live transcription events (default False)."""
        if display is None:
            return False
        return bool(display.get("captions", False))

    def state_msg(self, display: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        alerts = [{k: a[k] for k in ("id", "text", "level")} for a in self.alerts if a["id"] not in self.dismissed] \
            if self.gets_alerts(display) else []
        msg: Dict[str, Any] = {
            "type": "state",
            "hub": self.hub_name,
            "scene": self.scene,
            "mode": (self.scene_info(self.scene) or {}).get("mode"),
            "manual": self.manual,
            "manualUntil": self.manual_until,
            "manualUntilMode": self.manual_until_mode,
            "since": int(self.scene_since * 1000),
            "scenes": [{k: s.get(k) for k in ("id", "label", "mode", "color", "builtin", "ledGif")} for s in self.all_scenes()],
            "timer": {k: self.timer[k] for k in ("phase", "endsAt", "focusMin", "breakMin")},
            "auto": {"rule": self.rule_now, "reason": self.reason} if (self.rule_now and not self.manual) else None,
            "meeting": self.meeting,
            "agenda": self.agenda,
            "alerts": alerts,
            "buzz": bool(self.rules_settings.get("alertBuzz")),
            "displays": [{"name": "LED panel", "kind": "led", "online": None}] + [
                {"name": d["name"], "kind": d["kind"], "online": d["id"] in self.conns} for d in self.displays
            ],
        }
        if display is not None:
            msg["you"] = {"id": display["id"], "name": display["name"], "role": self.role_of(display)}
        led_obj: Dict[str, Any] = {}
        if self.led_status_fn is not None:
            try:
                led_res = self.led_status_fn()
                if isinstance(led_res, dict):
                    led_obj = dict(led_res)
            except Exception:
                pass
        led_obj["override"] = dict(self.led_override) if self.led_override else None
        msg["led"] = led_obj
        if self.weather_fn is not None:
            try:
                wx = self.weather_fn()
                if wx:
                    msg["weather"] = wx
            except Exception:
                pass
        return msg

    def items_for(self, display: Dict[str, Any], scene: Optional[str]) -> List[Dict[str, Any]]:
        """This display's layout for a scene: the one made in the editor, else the built-in one."""
        custom = (display.get("layouts") or {}).get(scene or "coding")
        return [dict(x) for x in custom] if custom is not None else default_items(scene, display.get("kind", "browser"))

    def layout_msg(self, display: Dict[str, Any]) -> Dict[str, Any]:
        items = self.items_for(display, self.scene)
        msg: Dict[str, Any] = {
            "type": "layout", "scene": self.scene, "page": SCENE_PAGE.get(self.scene or "", "home"),
            "items": items, "cards": [x["card"] for x in items if x["card"] in CARD_IDS],
            "slideshow": int(display.get("slideshow") or 0),
            "deck": [{"id": b["id"], "label": b["label"], "emoji": b["emoji"]} for b in self.deck],
        }
        if isinstance(display.get("standby"), dict):
            msg["standby"] = dict(display["standby"])
        return msg

    async def set_standby(self, display_id: str, cfg: Optional[Dict[str, Any]]) -> None:
        """Track 04/05: optional Mac-managed per-display StandBy config (additive, ignored by old clients)."""
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        if cfg is None:
            d.pop("standby", None)
        else:
            valid_pages = {"clock", "today", "focus", "music", "pixel", "deck", "developer"}
            valid_faces = {"digital", "pixel", "analog", "dual"}
            pages = [p for p in (cfg.get("pages") or []) if p in valid_pages]
            face = cfg.get("clockFace") if cfg.get("clockFace") in valid_faces else "digital"
            d["standby"] = {"pages": pages or ["clock", "today", "deck"], "clockFace": face}
        self.save()
        await self._send(display_id, self.layout_msg(d))
        await self.broadcast_admin()

    async def set_layout(self, display_id: str, scene: str, items: Any) -> None:
        """Save a layout from the editor (items=None goes back to the built-in one) and show it now."""
        if scene not in self.all_scene_ids():
            raise ValueError("Unknown scene")
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        layouts = d.setdefault("layouts", {})
        if items is None:
            layouts.pop(scene, None)
        else:
            layouts[scene] = clean_items(items, d.get("kind", "browser"))
        self.save()
        if scene == (self.scene or "coding"):
            await self._send(display_id, self.layout_msg(d))
        await self.broadcast_admin()

    def public(self) -> Dict[str, Any]:
        """For the LOY Studio Desk card (Mac only)."""
        self._expire_joins()
        return {
            **{k: v for k, v in self.state_msg().items() if k != "type"},
            "displayList": [
                {"id": d["id"], "name": d["name"], "kind": d["kind"], "role": self.role_of(d),
                 "online": d["id"] in self.conns, "seen": d.get("seen"),
                 "lastSeen": d.get("lastSeen") or (d.get("seen") * 1000 if d.get("seen") else None),
                 "alerts": self.gets_alerts(d),
                 "captions": self.gets_captions(d),
                 "slideshow": int(d.get("slideshow") or 0),
                 "layouts": {sid: self.items_for(d, sid) for sid in self.all_scene_ids()},
                 "custom": sorted((d.get("layouts") or {}).keys())}
                for d in self.displays
            ],
            "catalog": catalog(),
            "joins": [{"id": j["id"], "name": j["name"], "kind": j["kind"], "code": j["code"], "ip": j["ip"]}
                      for j in self.joins.values() if j["status"] == "pending"],
            "deck": self.deck,
            "deckKinds": DECK_KINDS,
            "rules": self.rules_settings,
            "ruleList": [{k: r[k] for k in ("id", "label", "detail")} for r in RULES + ALERT_RULES],
            "ruleNow": self.rule_now,
            "reason": self.reason,
            "lastAction": self.last_action,
            "activity": list(self.activity),
        }

    def admin_state_msg(self) -> Dict[str, Any]:
        """Live admin view for connected remotes (no deck commands, deckKinds, or lastAction)."""
        pub = self.public()
        pub.pop("deckKinds", None)
        pub.pop("lastAction", None)
        pub["deck"] = [{"id": b["id"], "label": b["label"], "emoji": b["emoji"]} for b in self.deck]
        return {"type": "admin_state", **pub}

    # --- activity & LED overrides (SM-1..SM-3) -------------------------------------------------
    def log_activity(self, what: str, why: str = "", *, by: str = "system", scene: Optional[str] = None) -> None:
        now_s = self.clock()
        self.activity.appendleft({
            "t": time.strftime("%H:%M", time.localtime(now_s)),
            "ts": int(now_s * 1000),
            "what": str(what),
            "why": str(why),
            "by": str(by),
            "scene": scene,
        })

    async def set_led_override(self, content: str, label: str, *, by: str = "you", until: str = "scene") -> None:
        self.led_override = {
            "content": str(content),
            "label": str(label),
            "until": str(until),
            "by": str(by),
            "ts": int(self.clock() * 1000),
        }
        self.log_activity(f"LED: {label}", f"By {by} · Desk Panel only · until scene changes", by=by)
        await self.broadcast_state()

    async def clear_led_override(self, *, restore_scene: bool = False, by: str = "you") -> None:
        had = self.led_override is not None
        self.led_override = None
        if had:
            self.log_activity("LED override cleared", f"By {by} · back to scene", by=by, scene=self.scene)
        if restore_scene and self.scene is not None and self.led:
            try:
                await self.led(self.scene, None)
            except Exception:
                log.exception("LED restore after override clear failed")
        await self.broadcast_state()

    def _resolve_until(self, until: Any) -> tuple[Optional[int], str]:
        if until == "keep":
            return None, "keep"
        if until is None or until == "" or until == "next":
            return None, "next"
        now_s = self.clock()
        if until == "hour":
            return int((now_s + 3600) * 1000), "hour"
        if until == "tomorrow":
            t = dt.datetime.fromtimestamp(now_s)
            nxt = (t + dt.timedelta(days=1)).replace(hour=8, minute=0, second=0, microsecond=0)
            return int(nxt.timestamp() * 1000), "tomorrow"
        if isinstance(until, (int, float)) and not isinstance(until, bool) and until > 0:
            return int(until), "ts"
        return None, "next"

    async def resume_auto(self, *, by: str = "you") -> None:
        had_override = self.led_override is not None
        scene_before = self.scene
        self.manual = False
        self.manual_until = None
        self.manual_until_mode = "next"
        self.led_override = None
        self.rule_now = None
        self.log_activity("Automatic resumed", f"By {by} · rules back in control", by=by)
        await self.evaluate()
        if had_override and self.scene == scene_before:
            # No rule changed the scene, so nothing repainted the panel: put the scene back on it.
            await self._show_scene_on_led(self.scene)
        await self.broadcast_state()

    async def _show_scene_on_led(self, scene: Optional[str]) -> None:
        if scene is None or not self.led:
            return
        try:
            await self.led(scene, None)
        except Exception:
            log.exception("LED restore failed")
            self.log_activity("LED update failed", "Could not restore the scene on the LED panel", by="system", scene=scene)

    # --- desk state ----------------------------------------------------------------------------
    async def set_scene(
        self,
        scene: Optional[str],
        *,
        manual: bool = True,
        from_timer: bool = False,
        until: Any = "next",
        by: str = "you",
    ) -> None:
        if scene is not None and scene not in self.all_scene_ids():
            raise ValueError("Unknown scene")
        if manual and not from_timer and self.timer["phase"] != "idle":
            self._cancel_timer()  # a scene picked by hand ends the focus timer
        prev = self.scene
        self.scene = scene
        self.manual = manual
        if manual and not from_timer:
            self.manual_until, self.manual_until_mode = self._resolve_until(until)
        else:
            self.manual_until, self.manual_until_mode = None, "next"
        had_override = self.led_override is not None
        self.led_override = None
        self.scene_since = self.clock()
        sc_label = (self.scene_info(scene) or {}).get("label") if scene else "No scene"
        if from_timer:
            why = f"Focus timer · {self.timer['focusMin']}m" if scene == "focus" else "Focus timer"
            self.log_activity(sc_label or "Scene cleared", why, by="timer", scene=scene)
        elif not manual:
            self.log_activity(sc_label or "Scene cleared", self.reason or "Automatic rule", by="rule", scene=scene)
        else:
            until_desc = {
                "next": "until next automatic change",
                "hour": "for 1 hour",
                "tomorrow": "until tomorrow morning",
                "ts": "until scheduled time",
                "keep": "until changed",
            }.get(self.manual_until_mode, "until changed")
            self.log_activity(sc_label or "Scene cleared", f"By {by} · all screens · {until_desc}", by=by, scene=scene)
        self.save()
        await self.broadcast_state()
        if prev != scene:
            await self.broadcast_layouts()
            if self.led:
                try:
                    await self.led(scene, prev)
                except Exception:
                    log.exception("LED scene change failed")
                    self.log_activity("LED update failed", f"Could not show {sc_label} on LED panel", by="system", scene=scene)
        elif had_override:
            # Same scene again, but the panel was showing LED-only content: repaint the scene on it.
            await self._show_scene_on_led(scene)

    async def start_timer(self, focus_min: Optional[int] = None, break_min: Optional[int] = None) -> None:
        self._cancel_timer()
        self.timer["focusMin"] = int(focus_min or self.timer["focusMin"])
        self.timer["breakMin"] = int(break_min or self.timer["breakMin"])
        self._before_timer = self.scene if self.scene not in ("focus", "break") else self._before_timer
        await self._enter_phase("focus")

    async def stop_timer(self) -> None:
        if self.timer["phase"] == "idle":
            return
        self._cancel_timer()
        await self.set_scene(self._before_timer, manual=True, from_timer=True)

    def _cancel_timer(self) -> None:
        if self._timer_task and self._timer_task is not asyncio.current_task():
            self._timer_task.cancel()
        self._timer_task = None
        self.timer.update(phase="idle", endsAt=0)

    async def _enter_phase(self, phase: str) -> None:
        minutes = self.timer["focusMin"] if phase == "focus" else self.timer["breakMin"]
        self.timer.update(phase=phase, endsAt=int((self.clock() + minutes * 60) * 1000))
        await self.set_scene(phase, manual=False, from_timer=True)
        self._timer_task = asyncio.create_task(self._timer_wait(phase, minutes * 60))

    async def _timer_wait(self, phase: str, seconds: float) -> None:
        await asyncio.sleep(seconds)
        if phase == "focus":
            await self._enter_phase("break")
        else:
            self.timer.update(phase="idle", endsAt=0)
            self._timer_task = None
            await self.set_scene(self._before_timer, manual=True, from_timer=True)

    # --- rules (phase 2) -----------------------------------------------------------------------
    async def update_rules(self, patch: Any) -> None:
        if not isinstance(patch, dict):
            raise ValueError("Send the rule settings as an object")
        merged = {**self.rules_settings, **patch, "rules": {**self.rules_settings["rules"], **(patch.get("rules") or {})}}
        self.rules_settings = clean_settings(merged)
        self._rules_saved = True
        self.save()
        await self.evaluate()
        await self.broadcast_state()

    async def handle_signal(self, display: Dict[str, Any], msg: Dict[str, Any]) -> None:
        """A display reports something it knows. Phones send only "a meeting runs until X", no titles."""
        if msg.get("kind") == "meeting":
            now_ms = int(self.clock() * 1000)
            ends = msg.get("endsAt")
            if msg.get("active") and isinstance(ends, (int, float)) and ends > now_ms:
                self.phone_meetings[display["id"]] = int(min(ends, now_ms + 8 * 3600 * 1000))
            else:
                self.phone_meetings.pop(display["id"], None)
            await self.evaluate()
        elif msg.get("kind") == "meeting_next":
            now_ms = int(self.clock() * 1000)
            starts = msg.get("startsAt")
            if isinstance(starts, (int, float)) and now_ms - 60_000 < starts < now_ms + 24 * 3600 * 1000:
                self.phone_next[display["id"]] = int(starts)
            else:
                self.phone_next.pop(display["id"], None)
            await self.evaluate()

    async def set_display_alerts(self, display_id: str, on: bool) -> None:
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        d["alerts"] = bool(on)
        self.save()
        await self.broadcast_state()

    async def set_display_captions(self, display_id: str, on: bool) -> None:
        """Authorize or revoke live transcription delivery for a display (Mac admin only)."""
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        d["captions"] = bool(on)
        self.save()
        await self.broadcast_state()

    async def handle_transcription(self, sender: Dict[str, Any], msg: Dict[str, Any]) -> bool:
        """Validate, deduplicate, and fan out `ai.transcription` events to authorized displays only.
        Never writes transcript content to logs or disk."""
        session_id = str(msg.get("sessionId") or "").strip()[:64]
        if not session_id:
            return False
        try:
            seq = int(msg.get("sequence", 0))
        except (TypeError, ValueError):
            return False
        if seq < 0:
            return False
        prev = self._caption_seq.get(session_id, -1)
        if seq <= prev:
            return False
        self._caption_seq[session_id] = seq
        if len(self._caption_seq) > 16:
            oldest = next(iter(self._caption_seq))
            if oldest != session_id:
                self._caption_seq.pop(oldest, None)

        state_str = str(msg.get("state") or "listening").strip()[:16]
        if state_str not in ("listening", "paused", "stopped", "loading", "error"):
            state_str = "listening"
        out: Dict[str, Any] = {
            "type": "ai.transcription",
            "sessionId": session_id,
            "sequence": seq,
            "text": str(msg.get("text") or "")[:2000],
            "language": str(msg.get("language") or "")[:16],
            "isFinal": bool(msg.get("isFinal", False)),
            "timestamp": int(msg.get("timestamp") or int(self.clock() * 1000)),
            "state": state_str,
            "source": str(msg.get("source") or sender.get("name") or "")[:40],
        }
        if msg.get("modelId"):
            out["modelId"] = str(msg["modelId"])[:40]
        if msg.get("backend"):
            out["backend"] = str(msg["backend"])[:24]
        self._caption_latest = None if state_str == "stopped" else out

        byid = {d["id"]: d for d in self.displays}
        targets = [
            did for did in list(self.conns)
            if did != sender.get("id") and did in byid and self.gets_captions(byid[did])
        ]
        if targets:
            await asyncio.gather(*(self._send(did, out) for did in targets), return_exceptions=True)
        return True

    async def set_display_slideshow(self, display_id: str, seconds: Any) -> None:
        """Flip through this display's pages every `seconds` (0 = only by swiping)."""
        try:
            secs = int(seconds)
        except (TypeError, ValueError):
            raise ValueError("Pick how often the pages change.") from None
        if secs not in SLIDESHOW_CHOICES:
            raise ValueError("Pick how often the pages change.")
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        if secs:
            d["slideshow"] = secs
        else:
            d.pop("slideshow", None)
        self.save()
        await self._send(display_id, self.layout_msg(d))
        await self.broadcast_admin()

    async def set_display_role(self, display_id: str, role: str) -> None:
        """Grant or revoke remote rights (Mac only)."""
        if role not in ROLES:
            raise ValueError("Unknown role")
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        d["role"] = role
        self.save()
        await self.broadcast_state()

    async def handle_admin(self, display: Dict[str, Any], msg: Dict[str, Any]) -> None:
        """Admin action from a remote display. Refused unless the Mac granted remote rights."""
        did = display["id"]
        if self.role_of(display) != "remote":
            await self._send(did, {"type": "admin_error", "error": "Remote rights needed"})
            return
        action = msg.get("action")
        try:
            if action == "join":
                self.answer_join(str(msg.get("id", "")), bool(msg.get("allow")))
                await self.broadcast_state()
            elif action == "layout":
                await self.set_layout(str(msg.get("display", "")), str(msg.get("scene", "")), msg.get("items"))
            elif action == "alerts":
                await self.set_display_alerts(str(msg.get("display", "")), bool(msg.get("on")))
            elif action == "rules":
                await self.update_rules(msg.get("patch"))
            elif action == "remove":
                target_id = str(msg.get("display", ""))
                target = next((x for x in self.displays if x["id"] == target_id), None)
                if target is None:
                    raise KeyError(target_id)
                if self.role_of(target) == "remote":
                    raise ValueError("Only the Mac can remove a remote")
                await self.remove_display(target_id)
            else:
                raise ValueError("Unknown admin action")
        except KeyError:
            err = "This request expired. Ask the display to try again." if action == "join" else "No such display"
            await self._send(did, {"type": "admin_error", "error": err})
        except ValueError as exc:
            await self._send(did, {"type": "admin_error", "error": str(exc)})

    async def _rules_loop(self) -> None:
        while self._running:
            try:
                self._signals = await asyncio.to_thread(self.signals_fn)
                await self.evaluate()
            except asyncio.CancelledError:
                raise
            except Exception:
                log.exception("Desk rules failed")
            await asyncio.sleep(RULES_EVERY_S)

    def scene_of_rule(self, rid: Optional[str]) -> Optional[str]:
        return next((r["scene"] for r in RULES if r["id"] == rid), None)

    async def evaluate(self, signals: Optional[Dict[str, Any]] = None) -> None:
        """Apply the rules to the latest signals. A rule acts when it starts or ends, not every pass."""
        if signals is not None:
            self._signals = signals
        sig = dict(self._signals)
        now_ms = int(self.clock() * 1000)
        self.phone_meetings = {k: v for k, v in self.phone_meetings.items() if v > now_ms}
        names = {d["id"]: d["name"] for d in self.displays}
        sig["phoneMeetings"] = [names.get(k, "a phone") for k in self.phone_meetings]

        top = active_rule(sig, self.rules_settings)
        rid = top[0]["id"] if top else None
        before = (self.reason, self.meeting, self.alerts, self.agenda)
        self.agenda = mac_agenda(sig.get("macAgenda"), now_ms)

        # What a meeting looks like on the displays (Mac calendar titles only; phones send none).
        mac = sig.get("macMeeting")
        if mac:
            self.meeting = {"title": mac.get("title") or "", "endsAt": now_ms + int(mac.get("endsIn") or 0) * 60_000, "source": "mac"}
        elif self.phone_meetings:
            self.meeting = {"title": "", "endsAt": max(self.phone_meetings.values()), "source": "phone"}
        else:
            self.meeting = None
        self.phone_next = {k: v for k, v in self.phone_next.items() if v > now_ms - 60_000}
        sig["phoneNext"] = list(self.phone_next.values())
        self.alerts = claude_alerts(sig.get("sessions") or [], self.rules_settings) + \
            meeting_soon_alerts(sig, self.rules_settings, now_ms)
        active_ids = {a["id"] for a in self.alerts}
        self.dismissed &= active_ids
        new = [a for a in self.alerts if a["id"] not in self._alerted]
        self._alerted = active_ids
        if new and self.led_alert and self.rules_settings.get("alertLed"):
            for a in new:
                asyncio.create_task(self._flash(a))

        timer_on = self.timer["phase"] != "idle"
        # A manual scene with a hold ("for 1 hour", "until tomorrow", "until I change it") keeps the lower
        # rules out until it ends. Meeting and call still break through, as they do for the focus timer,
        # and the held scene comes back after them if the hold has not run out.
        held = self.manual and self.manual_until_mode in HOLD_MODES
        if held and self.manual_until is not None and now_ms >= self.manual_until:
            self.manual = False
            self.manual_until = None
            self.manual_until_mode = "next"
            self.log_activity("Manual scene expired", "Reverting to automatic rules", by="system")
            if top and not timer_on:
                self.rule_now = rid
                self.reason = top[1]
                await self.set_scene(top[0]["scene"], manual=False)
                await self.broadcast_state()
                return
            self.rule_now = None
            await self.broadcast_state()
            return
        if held and rid not in BREAKTHROUGH_RULES:
            if top:
                self.reason = top[1]
            if (self.reason, self.meeting, self.alerts, self.agenda) != before:
                await self.broadcast_state()
            return
        if held and rid != self.rule_now:
            self._held_before = (self.scene, self.manual_until_mode, self.manual_until)
        if self._held_before is not None and rid not in BREAKTHROUGH_RULES and rid != self.rule_now:
            scene, mode, until = self._held_before
            self._held_before = None
            if until is None or now_ms < until:
                self.rule_now = rid
                self.reason = top[1] if top else None
                self.before_rule = None
                await self.set_scene(scene, manual=True, until=until if until is not None else mode, by="hold")
                await self.broadcast_state()
                return
        if timer_on and rid not in ("meeting", "call"):
            pass  # the focus timer outranks the lower rules; their start is seen after the timer
        elif rid != self.rule_now:
            prev = self.rule_now
            self.rule_now = rid
            self.reason = top[1] if top else None
            if rid:
                if prev is None:
                    self.before_rule = self._before_timer if timer_on else self.scene
                if timer_on:
                    self._cancel_timer()
                await self.set_scene(top[0]["scene"], manual=False)
            else:
                if not self.manual and self.scene == self.scene_of_rule(prev):
                    await self.set_scene(self.before_rule, manual=True)
                self.before_rule = None
            await self.broadcast_state()
            return
        if top:
            self.reason = top[1]
        if (self.reason, self.meeting, self.alerts, self.agenda) != before:
            await self.broadcast_state()

    async def _flash(self, alert: Dict[str, Any]) -> None:
        try:
            await self.led_alert(alert)
        except Exception:
            log.exception("LED alert failed")

    async def set_deck(self, deck: Any) -> None:
        self.deck = clean_deck(deck)
        self.save()
        await self.broadcast_layouts()

    # --- taps from displays --------------------------------------------------------------------
    async def handle_tap(self, display: Dict[str, Any], msg: Dict[str, Any]) -> None:
        kind = msg.get("kind")
        who = display.get("name", "Display")
        if kind == "scene":
            sid = msg.get("scene")
            if sid is None or sid in self.all_scene_ids():
                await self.set_scene(sid)
        elif kind == "mode":  # mode buttons on a phone map to scenes
            mode = msg.get("mode")
            if mode is None or mode in MODE_TO_SCENE:
                await self.set_scene(MODE_TO_SCENE.get(mode) if mode else None)
        elif kind == "timer":
            if msg.get("action") == "start":
                await self.start_timer(_minutes(msg.get("focusMin")), _minutes(msg.get("breakMin")))
            elif msg.get("action") == "stop":
                await self.stop_timer()
        elif kind == "deck":
            button = next((b for b in self.deck if b["id"] == msg.get("id")), None)
            if button:
                self.last_action = f"{who}: {button['label']} → " + await asyncio.to_thread(self.deck_runner, button)
        elif kind == "alert":
            if msg.get("action") == "dismiss" and any(a["id"] == msg.get("id") for a in self.alerts):
                self.dismissed.add(msg["id"])
                await self.broadcast_state()
        elif kind == "media":
            action = str(msg.get("action"))
            if action in MEDIA_ACTIONS:
                self.last_action = f"{who}: " + await asyncio.to_thread(self.media_runner, action)
        elif kind == "led":
            action = str(msg.get("action") or "")
            if action in ("toggle_power", "power", "brightness") and self.led_ctrl_fn is not None:
                try:
                    await self.led_ctrl_fn(action, msg)
                except Exception:
                    log.exception("LED tap failed")
                await self.broadcast_state()

    async def _feed_loop(self) -> None:
        while self._running:
            if self.conns:
                try:
                    feed = await asyncio.to_thread(self.feed_fn)
                    msg = {"type": "feed", **feed}
                    await asyncio.gather(*(self._send(i, msg) for i in list(self.conns)), return_exceptions=True)
                except Exception:
                    log.exception("Desk feed failed")
            await asyncio.sleep(FEED_EVERY_S)


def _minutes(v: Any) -> Optional[int]:
    try:
        n = int(v)
    except (TypeError, ValueError):
        return None
    return n if 1 <= n <= 180 else None
