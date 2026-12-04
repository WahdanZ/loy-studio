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
from app.security_core.scopes import (
    PRIVACY_PERSONAL,
    PRIVACY_ROOM_SAFE,
    SCOPE_ADMIN_REMOTE,
    SCOPE_AUDIO_CAPTIONS_VIEW,
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_MEETING_SUMMARY_VIEW,
    SCOPE_NOTIF_ACK,
    SCOPE_NOTIF_DISMISS_SOURCE,
    SCOPE_NOTIF_PUBLISH,
    SCOPE_READ_PERSONAL,
    SCOPE_READ_ROOM_SAFE,
    SCOPE_TOUCHBAR_INTERACT,
    SCOPE_TOUCHBAR_VIEW,
    clean_scopes,
    default_scopes_for_kind,
    device_has_scope,
    device_privacy_class,
    device_scopes,
    migrate_desk_os_file,
    project_state_for_device,
)
from app.security_core.tls import build_pairing_qr_uri, compute_spki_sas
from app.audio_intelligence.phone_import import meeting_import_record, store_imported_meeting
from app.events.adapters import DeskEventBridge
from app.events.models import EventInput, EventRecord, project_event_for_privacy
from app.context.models import AppContextSnapshot
from app.release_config import Features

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
# Rules that may replace a scene picked by hand. App rules (a coding app in front) and Away do not:
# a hand-picked Meeting stays Meeting when Terminal comes to the front.
MANUAL_BREAKERS = ("meeting", "call", "night")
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
        features: Optional[Features] = None,
        command_router: Optional[Any] = None,
        tls_spki: Optional[str] = None,
        event_store: Optional[Any] = None,
        context_engine: Optional[Any] = None,
        workspace_registry: Optional[Any] = None,
        dev_runner: Optional[Any] = None,
        notification_engine: Optional[Any] = None,
    ) -> None:
        """`features` decides which next-generation parts run (default: `Features.from_env()`); the
        engines passed in are only used when their feature is on."""
        feats = (Features.from_env() if features is None else features).normalized()
        self.features = feats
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
        self.security_enabled = feats.security
        self.actions_enabled = feats.actions
        self.command_router = command_router
        self.tls_spki = tls_spki
        self.events_enabled = feats.events
        self.event_store = event_store if self.events_enabled else None
        self.event_bridge: Optional[DeskEventBridge] = (
            DeskEventBridge(
                self.event_store,
                on_event=self._on_event_recorded,
                clock_ms=lambda: int(self.clock() * 1000),
            )
            if (self.events_enabled and self.event_store is not None)
            else None
        )
        self._event_subs: Dict[str, Dict[str, Any]] = {}  # display_id -> {privacy_class, queue, overflow, task}
        self._ws_versions: Dict[str, int] = {}  # display_id -> negotiated protocol version (0 or 1)
        self.context_enabled = feats.context
        self.context_engine = context_engine if self.context_enabled else None
        self._last_recorded_profile: Optional[str] = None
        if self.context_engine is not None:
            self.context_engine._on_change = self._on_context_changed
        self.dev_tasks_enabled = feats.dev_tasks
        self.workspace_registry = workspace_registry if self.dev_tasks_enabled else None
        self.dev_runner = dev_runner if self.dev_tasks_enabled else None
        if self.dev_runner is not None:
            self.dev_runner._on_update = self._on_dev_task_update
        self._last_dev_event_key: Optional[str] = None
        self.notifications_enabled = feats.notifications
        self.notification_engine = notification_engine if self.notifications_enabled else None
        self.deck_studio_enabled = feats.deck_studio
        if self.deck_studio_enabled:
            from app.desk_deck_studio import DeckStudioStore
            self.deck_studio: Optional[Any] = DeckStudioStore(self.store_path.parent / "deck_studio.json", clock=self.clock)
        else:
            self.deck_studio = None
        self.native_touchbar_enabled = feats.native_touchbar and bool(self.tls_spki)
        self.native_touchbar: Optional[Any] = None
        self._conn_is_tls: Dict[str, bool] = {}
        self._touchbar_rate: Dict[str, deque] = {}
        if self.native_touchbar_enabled:
            from app.context.native_touchbar import NativeTouchBarBridge
            self.native_touchbar = NativeTouchBarBridge(
                on_frame=self._broadcast_touchbar_frame,
                on_unavailable=self._broadcast_touchbar_unavailable,
            )
        self.audio_intelligence_enabled = feats.audio_intelligence
        self.audio_engine: Optional[Any] = None
        self._meeting_store: Optional[Any] = None
        self.meeting_intelligence_enabled = feats.meeting_intelligence
        self.meeting_pipeline: Optional[Any] = None
        if self.audio_intelligence_enabled:
            from app.audio_intelligence import LocalAudioIntelligenceEngine, LocalMeetingIntelligencePipeline
            self.audio_engine = LocalAudioIntelligenceEngine(
                self.store_path.parent,
                on_caption=self.broadcast_local_caption,
            )
            if self.meeting_intelligence_enabled:
                self.meeting_pipeline = LocalMeetingIntelligencePipeline(
                    self.audio_engine.store,
                    on_summary_ready=self.broadcast_meeting_summary,
                )
        self.assistant_enabled = feats.assistant
        self.assistant: Optional[Any] = None
        self.suggestions: Optional[Any] = None
        if self.assistant_enabled:
            from app.assistant import ContextualAssistantEngine, ContextualSuggestionEngine
            self.assistant = ContextualAssistantEngine(self)
            self.suggestions = ContextualSuggestionEngine()
        self.pixel_display_enabled = feats.pixel_display
        self.pixel_orchestrator: Optional[Any] = None
        if self.pixel_display_enabled:
            from app.pixel_display import PixelDisplayOrchestrator
            self.pixel_orchestrator = PixelDisplayOrchestrator()
        self.context_revision: int = 1
        self._schema_version: int = 2 if self.security_enabled else 1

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
        self.picked = False  # the scene was picked by a person (not restored after a rule or the timer)
        self.manual_until: Optional[int] = None
        self.manual_until_mode: str = "next"
        self._held_before: Optional[tuple] = None
        self.led_override: Optional[Dict[str, Any]] = None
        self.activity: deque = deque(maxlen=200)
        self.timer: Dict[str, Any] = {"phase": "idle", "endsAt": 0, "focusMin": 25, "breakMin": 5}
        self._before_timer: Optional[str] = None
        self.last_action = ""

        self.joins: Dict[str, Dict[str, Any]] = {}
        self._qr_nonces: Dict[str, float] = {}  # single-use QR pairing nonces -> expires_at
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
        migrated = False
        if self.security_enabled and isinstance(data, dict) and int(data.get("schemaVersion") or 1) < 2:
            data = migrate_desk_os_file(self.store_path, data)
            self._schema_version = 2
            migrated = True
        elif isinstance(data, dict) and int(data.get("schemaVersion") or 1) >= 2:
            self._schema_version = int(data["schemaVersion"])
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
        if migrated:
            self.save()
        if self.event_store is not None and not self.activity:
            try:
                recent = self.event_store.query_events(privacy_class="personal", kind="observed", limit=200)
                for ev in reversed(recent):
                    occ_s = float(ev.get("occurred_at") or 0) / 1000.0
                    pl = ev.get("payload") or {}
                    self.activity.appendleft({
                        "t": time.strftime("%H:%M", time.localtime(occ_s)) if occ_s else "",
                        "ts": int(ev.get("occurred_at") or 0),
                        "what": str(ev.get("title") or ""),
                        "why": str(ev.get("subtitle") or ""),
                        "by": str(pl.get("by") or ev.get("source") or "system"),
                        "scene": pl.get("scene"),
                    })
            except Exception:
                log.exception("Failed seeding activity cache from EventStore")

    def save(self) -> None:
        self.store_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.store_path.with_suffix(".tmp")
        payload: Dict[str, Any] = {
            "displays": self.displays, "deck": self.deck, "scene": self.scene,
            **({"schemaVersion": self._schema_version} if self._schema_version >= 2 else {}),
            **({"customScenes": self.custom_scenes} if self.custom_scenes else {}),
            **({"sceneLedMap": self.scene_led_map} if self.scene_led_map else {}),
            **({"rules": self.rules_settings} if self._rules_saved else {}),
        }
        tmp.write_text(json.dumps(payload, indent=1), "utf-8")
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
        if self.context_engine is not None:
            self.context_engine.update_scene(self.scene)
            self.context_engine.start_macos_observer()

    async def stop(self) -> None:
        self._running = False
        if self.dev_runner is not None:
            await self.dev_runner.shutdown()
        if self.context_engine is not None:
            self.context_engine.stop()
        await self.stop_native_touchbar()
        if self.audio_engine is not None:
            await self.audio_engine.shutdown()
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
        if self.command_router is not None and hasattr(self.command_router, "ledger"):
            try:
                self.command_router.ledger.close()
            except Exception:
                pass

    # --- joining -------------------------------------------------------------------------------
    def _expire_joins(self) -> None:
        now = self.clock()
        for jid in [j for j, v in self.joins.items() if now - v["created"] > JOIN_TTL_S]:
            del self.joins[jid]
        for nonce in [n for n, exp in self._qr_nonces.items() if exp < now]:
            del self._qr_nonces[nonce]

    def request_join(
        self,
        name: str,
        kind: str,
        ip: str = "",
        *,
        client_nonce: str = "",
        pair_nonce: str = "",
    ) -> Dict[str, str]:
        """A display asks to join. The Mac shows the request with a code; the user allows or denies it."""
        self._expire_joins()
        if sum(1 for j in self.joins.values() if j["status"] == "pending") >= MAX_PENDING_JOINS:
            raise ValueError("Too many join requests. Try again in a minute.")
        jid = uuid.uuid4().hex
        server_nonce = ""
        clean_client_nonce = str(client_nonce or "").strip()[:64]
        clean_pair_nonce = str(pair_nonce or "").strip()[:64]
        verified_qr = False
        if clean_pair_nonce:
            exp = self._qr_nonces.pop(clean_pair_nonce, None)
            if exp is None or exp < self.clock():
                raise ValueError("Invalid, expired, or already-used QR pairing nonce.")
            verified_qr = True

        if self.security_enabled and self.tls_spki:
            # Fail closed: require either a validated single-use QR nonce or a >=16-char clientNonce for SPKI-bound SAS.
            if not verified_qr and len(clean_client_nonce) < 16:
                raise ValueError("Authenticated pairing requires a valid QR pairNonce or clientNonce (>=16 chars).")
            if clean_client_nonce:
                server_nonce = secrets.token_urlsafe(16)
                code = compute_spki_sas(jid, self.tls_spki, clean_client_nonce, server_nonce)
            else:
                code = f"{secrets.randbelow(900_000) + 100_000}"
        elif self.tls_spki and len(clean_client_nonce) >= 16:
            server_nonce = secrets.token_urlsafe(16)
            code = compute_spki_sas(jid, self.tls_spki, clean_client_nonce, server_nonce)
        else:
            code = f"{secrets.randbelow(900_000) + 100_000}"
        self.joins[jid] = {
            "id": jid, "name": (str(name).strip() or "Display")[:40], "kind": kind if kind in KINDS else "browser",
            "ip": ip, "code": code, "created": self.clock(), "status": "pending", "token": None,
            "verifiedQr": verified_qr,
            **({"serverNonce": server_nonce} if server_nonce else {}),
        }
        try:
            asyncio.get_running_loop().create_task(self.broadcast_admin())
        except RuntimeError:
            pass
        res: Dict[str, str] = {"id": jid, "code": code}
        if server_nonce:
            res["serverNonce"] = server_nonce
        return res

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
        d: Dict[str, Any] = {
            "id": uuid.uuid4().hex[:12], "name": j["name"], "kind": j["kind"], "role": "display",
            "tokenHash": _hash(token), "joinedAt": int(self.clock()),
        }
        if self.security_enabled:
            scopes = default_scopes_for_kind(j["kind"], "display")
            d["scopes"] = scopes
            d["privacyClass"] = PRIVACY_PERSONAL if SCOPE_READ_PERSONAL in scopes else PRIVACY_ROOM_SAFE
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

    def join_status(self, jid: str, *, requester_ip: str = "") -> Dict[str, Any]:
        """Polled by the waiting display. Hands out the token once (IP-bound in security mode)."""
        self._expire_joins()
        j = self.joins.get(jid)
        if not j:
            return {"status": "expired"}
        if self.security_enabled and j.get("ip") and requester_ip and j["ip"] != requester_ip:
            return {"status": "denied"}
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
    async def connect(self, display: Dict[str, Any], ws: Any, *, is_tls: bool = True) -> None:
        old = self.conns.get(display["id"])
        self.conns[display["id"]] = ws
        self._conn_is_tls[display["id"]] = bool(is_tls)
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
        if self.event_bridge is not None:
            self.event_bridge.record_device_connection(display, connected=True)
        if self.deck_studio_enabled:
            await self.push_deck_layout_to_device(display["id"])
        if self._can_view_native_touchbar(display, display["id"]):
            await self.native_touchbar.start()
            if self.native_touchbar.latest_frame is not None:
                frame = dict(self.native_touchbar.latest_frame)
                frame["context_revision"] = self.current_context_revision()
                await self._send(display["id"], frame)
        await self.broadcast_state()

    async def disconnect(self, display_id: str, ws: Any) -> None:
        if self.conns.get(display_id) is ws:
            del self.conns[display_id]
            self._conn_is_tls.pop(display_id, None)
            self._touchbar_rate.pop(display_id, None)
            self._ws_versions.pop(display_id, None)
            sub = self._event_subs.pop(display_id, None)
            if sub and sub.get("task") is not None:
                sub["task"].cancel()
            d = next((x for x in self.displays if x["id"] == display_id), None)
            if d is not None:
                now_s = self.clock()
                d["seen"] = int(now_s)
                d["lastSeen"] = int(now_s * 1000)
                if self.event_bridge is not None:
                    self.event_bridge.record_device_connection(d, connected=False)
                if self.notification_engine is not None:
                    if self.notification_engine.mark_source_unavailable(display_id):
                        await self.broadcast_notifications()
            await self._maybe_stop_native_touchbar()
            await self.broadcast_state()

    # --- Unified Event Engine WS subscription & bounded delta fan-out (PR 2A) -----------------
    MAX_EVENT_QUEUE = 64

    async def subscribe_events(
        self,
        display: Dict[str, Any],
        ws: Any,
        *,
        cursor: Optional[int] = None,
        requested_privacy: Optional[str] = None,
        expected_epoch: Optional[str] = None,
    ) -> bool:
        """
        Subscribe a v1 WebSocket client to snapshot + monotonic delta event sync.
        Registers the subscription buffer BEFORE snapshot/delta generation so events
        arriving mid-snapshot are never silently lost or duplicated.
        """
        did = display["id"]
        if not self.events_enabled or self.event_store is None:
            await self._send(did, {"type": "events.error", "v": 1, "error": "events_disabled"})
            return False
        if self.security_enabled and not (
            device_has_scope(display, SCOPE_READ_PERSONAL) or device_has_scope(display, SCOPE_READ_ROOM_SAFE)
        ):
            await self._send(did, {"type": "events.error", "v": 1, "error": "scope_denied"})
            return False

        privacy_class = device_privacy_class(display)
        if requested_privacy == PRIVACY_PERSONAL and privacy_class != PRIVACY_PERSONAL:
            await self._send(did, {"type": "events.error", "v": 1, "error": "scope_denied"})
            return False

        old = self._event_subs.pop(did, None)
        if old and old.get("task") is not None:
            old["task"].cancel()
        sub: Dict[str, Any] = {
            "privacy_class": privacy_class,
            "queue": deque(),
            "overflow": False,
            "initializing": True,
            "task": None,
        }
        self._event_subs[did] = sub

        cur_int: Optional[int] = None
        if cursor is not None:
            try:
                cur_int = int(cursor)
            except (TypeError, ValueError):
                cur_int = None

        delivered_seq = 0
        if cur_int is None or cur_int <= 0:
            snap = self.event_store.snapshot(privacy_class=privacy_class, now_ms=int(self.clock() * 1000))
            delivered_seq = int(snap["seq"])
            await self._send(did, snap)
        else:
            delta = self.event_store.deltas_since(
                cur_int,
                privacy_class=privacy_class,
                expected_epoch=expected_epoch,
            )
            if delta["resync_required"]:
                await self._send(
                    did,
                    {
                        "type": "events.resync_required",
                        "v": 1,
                        "reason": delta["reason"],
                        "min_seq": delta["min_seq"],
                        "seq": delta["seq"],
                        "epoch": delta.get("epoch", ""),
                    },
                )
                snap = self.event_store.snapshot(privacy_class=privacy_class, now_ms=int(self.clock() * 1000))
                delivered_seq = int(snap["seq"])
                await self._send(did, snap)
            else:
                delivered_seq = int(delta["seq"])
                await self._send(
                    did,
                    {
                        "type": "events.delta",
                        "v": 1,
                        "seq": delta["seq"],
                        "epoch": delta.get("epoch", ""),
                        "events": delta["events"],
                    },
                )

        if self._event_subs.get(did) is not sub or did not in self.conns:
            return False

        if not sub["overflow"]:
            sub["queue"] = deque(ev for ev in sub["queue"] if int(ev.get("seq", 0)) > delivered_seq)
        sub["initializing"] = False
        if sub["overflow"] or sub["queue"]:
            try:
                loop = asyncio.get_running_loop()
                sub["task"] = loop.create_task(self._flush_event_sub(did))
            except RuntimeError:
                pass
        return True

    def _on_event_recorded(self, rec: EventRecord) -> None:
        """Enqueue a live delta for every subscribed WS client (strict privacy + bounded queue)."""
        if not self._event_subs:
            return
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:
            return
        for did, sub in list(self._event_subs.items()):
            if did not in self.conns:
                self._event_subs.pop(did, None)
                continue
            proj = project_event_for_privacy(rec, sub["privacy_class"])
            if proj is None:
                # Strict room_safe isolation: never emit or mention hidden personal/sensitive events.
                continue
            q: deque = sub["queue"]
            if len(q) >= self.MAX_EVENT_QUEUE:
                q.clear()
                sub["overflow"] = True
            else:
                q.append(proj)
            if not sub.get("initializing") and (sub["task"] is None or sub["task"].done()):
                sub["task"] = loop.create_task(self._flush_event_sub(did))

    async def _flush_event_sub(self, display_id: str) -> None:
        sub = self._event_subs.get(display_id)
        if not sub or self.event_store is None:
            return
        while display_id in self._event_subs and display_id in self.conns:
            if sub["overflow"]:
                sub["overflow"] = False
                sub["queue"].clear()
                await self._send(
                    display_id,
                    {
                        "type": "events.resync_required",
                        "v": 1,
                        "reason": "backpressure_overflow",
                        "min_seq": self.event_store.min_retained_seq(),
                        "seq": self.event_store.latest_seq(),
                    },
                )
                await self._send(
                    display_id,
                    self.event_store.snapshot(
                        privacy_class=sub["privacy_class"],
                        now_ms=int(self.clock() * 1000),
                    ),
                )
                continue
            if not sub["queue"]:
                break
            batch: List[Dict[str, Any]] = []
            while sub["queue"] and len(batch) < 32:
                batch.append(sub["queue"].popleft())
            if batch:
                await self._send(
                    display_id,
                    {
                        "type": "events.delta",
                        "v": 1,
                        "seq": batch[-1]["seq"],
                        "events": batch,
                    },
                )

    # --- Intelligent Context Engine & Adaptive Touch Bar sync (PR 2B) -------------------------
    def current_context_revision(self) -> int:
        if self.context_engine is not None:
            return int(self.context_engine.context_revision)
        return int(self.context_revision)

    def register_semantic_actions(self, registry: Any) -> None:
        """Register real, non-destructive semantic actions into the P1 ActionRegistry."""
        from app.actions import ActionSpec

        async def _scene_action(scene_id: str, dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            await self.set_scene(scene_id, manual=True, by=str(dev.get("name") or "Display"))
            return {"status": "succeeded", "exit_code": 0, "summary": f"Scene switched to {scene_id}"}

        async def _timer_focus_25(_dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            await self.start_timer(25, 5)
            return {"status": "succeeded", "exit_code": 0, "summary": "Focus timer started (25m)"}

        async def _media_action(cmd: str, _dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            out = await asyncio.to_thread(self.media_runner, cmd)
            return {"status": "succeeded", "exit_code": 0, "summary": str(out or f"Media {cmd}")}

        async def _led_toggle(_dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            if self.led_ctrl_fn is None:
                return {"status": "failed", "exit_code": 1, "summary": "LED display unavailable"}
            await self.led_ctrl_fn("toggle_power", {})
            return {"status": "succeeded", "exit_code": 0, "summary": "Toggled LED power"}

        async def _timer_focus_stop(_dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            await self.stop_timer()
            return {"status": "succeeded", "exit_code": 0, "summary": "Stopped focus timer"}

        async def _volume_step(delta: int, _dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            import subprocess, sys
            if sys.platform != "darwin":
                return {"status": "failed", "exit_code": 1, "summary": "Volume control requires macOS"}
            sign = "+" if delta > 0 else "-"
            step = abs(delta)
            script = (
                f"set v to (output volume of (get volume settings)) {sign} {step}\n"
                "if v > 100 then set v to 100\n"
                "if v < 0 then set v to 0\n"
                "set volume output muted false\n"
                "set volume output volume v"
            )
            await asyncio.to_thread(subprocess.run, ["osascript", "-e", script], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3)
            return {"status": "succeeded", "exit_code": 0, "summary": f"Volume {'up' if delta > 0 else 'down'}"}

        async def _profile_set(_dev: Dict[str, Any], args: Dict[str, Any]) -> Dict[str, Any]:
            if not self.context_enabled or self.context_engine is None:
                return {"status": "rejected", "error": "context_disabled", "summary": "Context engine disabled"}
            pid = str((args or {}).get("profile") or "").strip() or None
            self.context_engine.set_manual_override(pid)
            await self.broadcast_context()
            return {"status": "succeeded", "exit_code": 0, "summary": f"Profile set to {pid or 'Auto'}"}

        specs = [
            ActionSpec("scene.coding", "Coding Scene", SCOPE_CONTROL_SCENE, "low", lambda d, a: _scene_action("coding", d, a)),
            ActionSpec("scene.focus", "Focus Scene", SCOPE_CONTROL_SCENE, "low", lambda d, a: _scene_action("focus", d, a)),
            ActionSpec("scene.meeting", "On Air / Meeting", SCOPE_CONTROL_SCENE, "low", lambda d, a: _scene_action("meeting", d, a)),
            ActionSpec("scene.break", "Break Scene", SCOPE_CONTROL_SCENE, "low", lambda d, a: _scene_action("break", d, a)),
            ActionSpec("timer.focus_25", "Focus 25m", SCOPE_CONTROL_SCENE, "low", _timer_focus_25),
            ActionSpec("timer.focus_stop", "Stop Focus", SCOPE_CONTROL_SCENE, "low", _timer_focus_stop),
            ActionSpec("media.play_pause", "Play / Pause", SCOPE_CONTROL_DECK, "low", lambda d, a: _media_action("playpause", d, a)),
            ActionSpec("media.next", "Next Track", SCOPE_CONTROL_DECK, "low", lambda d, a: _media_action("next", d, a)),
            ActionSpec("media.prev", "Previous Track", SCOPE_CONTROL_DECK, "low", lambda d, a: _media_action("previous", d, a)),
            ActionSpec("media.mute_audio", "Mute Output", SCOPE_CONTROL_DECK, "low", lambda d, a: _media_action("mute", d, a)),
            ActionSpec("media.volume_up", "Volume Up", SCOPE_CONTROL_DECK, "low", lambda d, a: _volume_step(6, d, a)),
            ActionSpec("media.volume_down", "Volume Down", SCOPE_CONTROL_DECK, "low", lambda d, a: _volume_step(-6, d, a)),
            ActionSpec("context.profile_set", "Select App Profile", SCOPE_CONTROL_SCENE, "low", _profile_set),
            ActionSpec("context.profile_auto", "Restore Auto Profile", SCOPE_CONTROL_SCENE, "low", lambda d, a: _profile_set(d, {"profile": None})),
            ActionSpec("led.toggle_power", "Toggle LED Power", SCOPE_CONTROL_DECK, "low", _led_toggle),
        ]
        for sp in specs:
            registry.register(sp)

        if self.dev_tasks_enabled and self.dev_runner is not None:
            from app.security_core.scopes import SCOPE_DEV_TASK_RUN

            async def _run_tests(dev: Dict[str, Any], args: Dict[str, Any]) -> Dict[str, Any]:
                ws_id = args.get("workspace_id") if isinstance(args, dict) else None
                req_id = str(args.get("_request_id") or f"dev-{int(self.clock() * 1000)}") if isinstance(args, dict) else f"dev-{int(self.clock() * 1000)}"
                clean_args = {k: v for k, v in (args or {}).items() if not str(k).startswith("_")}
                try:
                    snap = await self.dev_runner.start_tests(
                        workspace_id=str(ws_id) if ws_id else None,
                        correlation_id=req_id,
                        triggered_by=str(dev.get("name") or "Display"),
                        triggered_by_device_id=str(dev.get("id") or ""),
                        extra_args=clean_args,
                    )
                    return {
                        "status": "succeeded",
                        "exit_code": 0,
                        "summary": snap.summary,
                        "task_id": snap.task_id,
                    }
                except PermissionError as exc:
                    return {"status": "rejected", "error": str(exc), "summary": "Workspace is not trusted"}
                except RuntimeError as exc:
                    return {"status": "rejected", "error": str(exc), "summary": "Test task is already running"}
                except ValueError as exc:
                    return {"status": "rejected", "error": str(exc), "summary": str(exc)}

            async def _cancel_tests(_dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
                snap = await self.dev_runner.cancel_active()
                if snap is None:
                    return {"status": "rejected", "error": "no_active_task", "summary": "No running test task"}
                return {"status": "succeeded", "exit_code": 0, "summary": snap.summary, "task_id": snap.task_id}

            registry.register(ActionSpec("dev.tests.run", "Run Flutter Tests", SCOPE_DEV_TASK_RUN, "medium", _run_tests))
            registry.register(ActionSpec("dev.tests.cancel", "Cancel Flutter Tests", SCOPE_DEV_TASK_RUN, "low", _cancel_tests))

    async def send_context_snapshot(self, display: Dict[str, Any], *, msg_type: str = "context.snapshot") -> None:
        if not self.context_enabled or self.context_engine is None:
            return
        allowed = set(device_scopes(display)) if self.security_enabled else None
        bundle = self.context_engine.resolve_bundle(allowed_scopes=allowed)
        await self._send(display["id"], bundle.to_ws_payload(msg_type=msg_type))

    def _on_context_changed(self, snap: AppContextSnapshot) -> None:
        self.context_revision = snap.context_revision
        # Record only significant context transitions (profile change or manual override)
        # into EventStore so rapid foreground app switches do not spam SQLite indefinitely.
        if self.event_store is not None and (
            snap.profile_id != self._last_recorded_profile or snap.manual_override_profile is not None
        ):
            self._last_recorded_profile = snap.profile_id
            now = int(self.clock() * 1000)
            rec, ins = self.event_store.append(
                EventInput(
                    event_type="context.changed",
                    source="context_engine",
                    source_event_id=f"ctx:{snap.context_revision}:{snap.profile_id}",
                    kind="observed",
                    category="automation",
                    status="completed",
                    privacy="room_safe",
                    title=f"Profile: {snap.profile_id}",
                    subtitle=f"{snap.app_name} ({'manual' if snap.manual_override_profile else 'auto'})",
                    occurred_at=now,
                    observed_at=now,
                    payload={
                        "bundle_id": snap.bundle_id,
                        "app_name": snap.app_name,
                        "profile_id": snap.profile_id,
                        "context_revision": snap.context_revision,
                        "manual_override": snap.manual_override_profile is not None,
                    },
                ),
                now_ms=now,
            )
            if ins:
                self._on_event_recorded(rec)
        try:
            loop = asyncio.get_running_loop()
            loop.create_task(self.broadcast_context_update())
        except RuntimeError:
            pass

    async def broadcast_context_update(self) -> None:
        if not self.context_enabled or self.context_engine is None:
            return
        byid = {d["id"]: d for d in self.displays}
        tasks = [
            self.send_context_snapshot(byid[did], msg_type="context.update")
            for did in list(self.conns)
            if did in byid and self._ws_versions.get(did, 0) >= 1
        ]
        if tasks:
            await asyncio.gather(*tasks, return_exceptions=True)

    async def handle_context_override(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        did = display["id"]
        if not self.context_enabled or self.context_engine is None:
            await self._send(did, {"type": "context.error", "v": 1, "error": "context_disabled"})
            return
        if self.security_enabled:
            if self.tls_spki and not is_tls:
                await self._send(did, {"type": "context.error", "v": 1, "error": "tls_required"})
                return
            if not (device_has_scope(display, SCOPE_CONTROL_DECK) or device_has_scope(display, SCOPE_CONTROL_SCENE)):
                await self._send(did, {"type": "context.error", "v": 1, "error": "scope_denied"})
                return
        prof = msg.get("profile")
        try:
            self.context_engine.set_manual_override(str(prof) if prof else None)
        except ValueError as exc:
            await self._send(did, {"type": "context.error", "v": 1, "error": str(exc)})

    # --- PR 2C Developer Workspace & Task Lifecycle Sync --------------------------------------
    def workspace_integration_state(self) -> Dict[str, Any]:
        if not self.dev_tasks_enabled or self.workspace_registry is None:
            return {"enabled": False, "workspace": None, "ambiguous": False, "running": False}
        ws, ambiguous = self.workspace_registry.resolve_active()
        running = bool(self.dev_runner is not None and self.dev_runner.is_running)
        return {"enabled": True, "workspace": ws, "ambiguous": ambiguous, "running": running}

    def dev_state_for_display(self, display: Dict[str, Any], *, msg_type: str = "dev.task.snapshot") -> Dict[str, Any]:
        """Project developer workspace & task state respecting room_safe vs personal privacy."""
        privacy = device_privacy_class(display)
        ws, ambiguous = self.workspace_registry.resolve_active() if self.workspace_registry else (None, False)
        active = self.dev_runner.current_snapshot() if self.dev_runner else None
        if privacy == PRIVACY_ROOM_SAFE:
            redacted_task = None
            if active is not None:
                redacted_task = {
                    "task_id": active.task_id,
                    "status": active.status,
                    "progress_pct": active.progress_pct,
                    "duration_ms": active.duration_ms,
                }
            return {
                "type": msg_type,
                "v": 1,
                "privacy_class": PRIVACY_ROOM_SAFE,
                "task": redacted_task,
                "workspaces": [],
                "active_workspace_id": None,
                "ambiguous": False,
            }
        return {
            "type": msg_type,
            "v": 1,
            "privacy_class": PRIVACY_PERSONAL,
            "task": active.to_dict() if active else None,
            "workspaces": self.workspace_registry.list_remote() if self.workspace_registry else [],
            "active_workspace_id": ws.workspace_id if ws else None,
            "ambiguous": ambiguous,
        }

    async def send_dev_snapshot(self, display: Dict[str, Any], *, msg_type: str = "dev.task.snapshot") -> None:
        if not self.dev_tasks_enabled:
            return
        await self._send(display["id"], self.dev_state_for_display(display, msg_type=msg_type))

    async def handle_dev_workspace_select(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        did = display["id"]
        if not self.dev_tasks_enabled or self.workspace_registry is None:
            await self._send(did, {"type": "context.error", "v": 1, "error": "dev_tasks_disabled"})
            return
        if self.security_enabled:
            from app.security_core.scopes import SCOPE_DEV_TASK_RUN

            if self.tls_spki and not is_tls:
                await self._send(did, {"type": "context.error", "v": 1, "error": "tls_required"})
                return
            if not device_has_scope(display, SCOPE_DEV_TASK_RUN):
                await self._send(did, {"type": "context.error", "v": 1, "error": "scope_denied"})
                return
        wid = msg.get("workspace_id")
        try:
            self.workspace_registry.select_active(str(wid) if wid else None)
            await self.broadcast_dev_update()
            await self.broadcast_context_update()
        except KeyError:
            await self._send(did, {"type": "context.error", "v": 1, "error": "workspace_not_found"})

    async def broadcast_dev_update(self) -> None:
        if not self.dev_tasks_enabled:
            return
        byid = {d["id"]: d for d in self.displays}
        tasks = [
            self.send_dev_snapshot(byid[did], msg_type="dev.task.update")
            for did in list(self.conns)
            if did in byid and self._ws_versions.get(did, 0) >= 1
        ]
        if tasks:
            await asyncio.gather(*tasks, return_exceptions=True)

    async def _on_dev_task_update(self, snap: Any) -> None:
        """Fan out task updates to WS clients, EventStore (coherent lifecycle), Notifications & LED."""
        await self.broadcast_dev_update()

        # Refresh adaptive context availability on running/terminal transitions
        if snap.status in ("running", "succeeded", "failed", "error", "cancelled", "timed_out"):
            await self.broadcast_context_update()

        # Coherent EventStore lifecycle (never persisting individual test lines or raw stdout)
        ev_key = f"{snap.task_id}:{snap.status}"
        if self.event_store is not None and snap.status in ("running", "succeeded", "failed", "error", "cancelled", "timed_out") and ev_key != self._last_dev_event_key:
            self._last_dev_event_key = ev_key
            ev_type = {
                "running": "developer.task.started",
                "succeeded": "developer.task.completed",
                "failed": "developer.task.failed",
                "error": "developer.task.failed",
                "cancelled": "developer.task.cancelled",
                "timed_out": "developer.task.failed",
            }[snap.status]
            now = int(self.clock() * 1000)
            rec, ins = self.event_store.append(
                EventInput(
                    event_type=ev_type,
                    source="dev_runner",
                    source_event_id=f"devtask:{snap.task_id}:{snap.status}",
                    kind="observed",
                    category="developer",
                    status=snap.status,
                    privacy="personal",
                    title=f"Flutter tests · {snap.workspace_name}",
                    subtitle=snap.summary,
                    occurred_at=now,
                    observed_at=now,
                    correlation_id=snap.correlation_id,
                    workspace_id=snap.workspace_id,
                    payload={
                        "task_id": snap.task_id,
                        "action_id": snap.action_id,
                        "workspace_id": snap.workspace_id,
                        "workspace_name": snap.workspace_name,
                        "status": snap.status,
                        "passed": snap.passed,
                        "failed": snap.failed,
                        "skipped": snap.skipped,
                        "duration_ms": snap.duration_ms,
                        "exit_code": snap.exit_code,
                    },
                ),
                now_ms=now,
            )
            if ins:
                self._on_event_recorded(rec)

            # Real LOY Notification on terminal outcome (low priority on pass, attention on fail/error)
            if snap.status in ("succeeded", "failed", "error", "timed_out"):
                priority = "low" if snap.status == "succeeded" else "attention"
                nrec, _ = self.event_store.transition_notification(
                    notification_id=f"devtask:{snap.task_id}",
                    state="received",
                    source="dev_runner",
                    category="developer",
                    title=f"{'Tests passed' if snap.status == 'succeeded' else 'Tests failed'} · {snap.workspace_name}",
                    subtitle=snap.summary,
                    privacy="personal",
                    payload={"app": "Flutter", "category": "developer", "priority": priority},
                    now_ms=now,
                )
                self._on_event_recorded(nrec)

        # Ambient LED feedback: the one transient path (app/led_policy.py layer 1). Respects meeting/call
        # holds and uses the RAM alert slot, so whatever the panel showed comes back by itself.
        if self.led_alert is not None and self.scene != "meeting" and self.rule_now not in ("meeting", "call"):
            if snap.status == "running" and snap.passed == 0 and snap.failed == 0:
                try:
                    await self.led_alert({"id": f"dev:{snap.task_id}:run", "title": "TESTS", "detail": "RUNNING", "style": "info", "pixel": "dev.running", "params": {"passed": snap.passed, "total": 0}})
                except Exception:
                    log.exception("LED dev running alert failed")
            elif snap.status == "succeeded":
                try:
                    await self.led_alert({"id": f"dev:{snap.task_id}:ok", "title": "PASS", "detail": f"{snap.passed} OK", "style": "success", "pixel": "dev.passed", "params": {"passed": snap.passed}})
                except Exception:
                    log.exception("LED dev pass alert failed")
            elif snap.status in ("failed", "error", "timed_out"):
                try:
                    await self.led_alert({"id": f"dev:{snap.task_id}:fail", "title": "FAIL", "detail": f"{snap.failed} ERR", "style": "error", "pixel": "dev.failed", "params": {"failed": snap.failed}})
                except Exception:
                    log.exception("LED dev fail alert failed")
            elif snap.status == "cancelled":
                try:
                    await self.led_alert({"id": f"dev:{snap.task_id}:cancel", "title": "STOP", "detail": "CANCELLED", "style": "info", "pixel": "dev.cancelled"})
                except Exception:
                    log.exception("LED dev cancel alert failed")

    # --- P3A Unified Notification Ingestion, Routing & Sync -----------------------------------
    async def send_notifications_snapshot(self, display: Dict[str, Any]) -> None:
        if not self.notifications_enabled or self.notification_engine is None:
            return
        snap = self.notification_engine.inbox_snapshot(
            privacy_class=device_privacy_class(display),
            scene=self.scene,
            rule_now=self.rule_now,
            destination_kind=str(display.get("kind") or "android"),
            destination_device_id=display["id"],
            include_history=True,
            local_hour=dt.datetime.fromtimestamp(self.clock()).hour,
            now_ms=int(self.clock() * 1000),
        )
        await self._send(display["id"], snap)

    async def broadcast_notifications(self) -> None:
        if not self.notifications_enabled or self.notification_engine is None:
            return
        byid = {d["id"]: d for d in self.displays}
        tasks = [
            self.send_notifications_snapshot(byid[did])
            for did in list(self.conns)
            if did in byid and self._ws_versions.get(did, 0) >= 1
        ]
        if tasks:
            await asyncio.gather(*tasks, return_exceptions=True)

    async def handle_notification_ingest(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        did = display["id"]
        if not self.notifications_enabled or self.notification_engine is None:
            await self._send(did, {"type": "notifications.error", "v": 1, "error": "notifications_disabled"})
            return
        if self.security_enabled:
            if self.tls_spki and not is_tls:
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "tls_required"})
                return
            if not device_has_scope(display, SCOPE_NOTIF_PUBLISH):
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "scope_denied"})
                return
        res, err = self.notification_engine.ingest_android_notification(
            authenticated_device_id=did,
            msg=msg,
            now_ms=int(self.clock() * 1000),
        )
        if err is not None:
            await self._send(did, {"type": "notifications.error", "v": 1, "error": err})
            return
        if res is not None:
            self._on_event_recorded(res["record"])
            await self.broadcast_notifications()
            # Optional ambient LED indicator respecting meeting/focus routing policy
            if res["event"] in ("received", "updated") and self.led_alert is not None:
                pkg = str(msg.get("package") or "")
                prio = str(msg.get("priority") or "normal").lower()
                dec = self.notification_engine.router.route(
                    privacy="personal",
                    priority=prio,
                    package=pkg,
                    scene=self.scene,
                    rule_now=self.rule_now,
                    destination_kind="led",
                    destination_privacy_class=PRIVACY_PERSONAL,
                )
                if dec.deliver:
                    try:
                        await self.led_alert({"id": f"notif:{res['notification']['notification_id']}", "title": "ALERT", "detail": "NEW", "style": "info", "pixel": "notif.new"})
                    except Exception:
                        log.exception("LED notification ambient alert failed")

    async def handle_notification_reconcile(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        did = display["id"]
        if not self.notifications_enabled or self.notification_engine is None:
            await self._send(did, {"type": "notifications.error", "v": 1, "error": "notifications_disabled"})
            return
        if self.security_enabled:
            if self.tls_spki and not is_tls:
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "tls_required"})
                return
            if not device_has_scope(display, SCOPE_NOTIF_PUBLISH):
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "scope_denied"})
                return
        active = msg.get("active") if isinstance(msg.get("active"), list) else []
        self.notification_engine.reconcile_source_snapshot(
            authenticated_device_id=did,
            active_items=active,
            now_ms=int(self.clock() * 1000),
        )
        await self.broadcast_notifications()

    async def handle_notification_action(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        did = display["id"]
        if not self.notifications_enabled or self.event_store is None:
            await self._send(did, {"type": "notifications.error", "v": 1, "error": "notifications_disabled"})
            return
        if self.security_enabled:
            if self.tls_spki and not is_tls:
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "tls_required"})
                return
            if not device_has_scope(display, SCOPE_NOTIF_ACK):
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "scope_denied"})
                return
        nid = str(msg.get("notification_id") or "").strip()
        action = str(msg.get("action") or "").strip()
        if not nid or action not in ("acknowledged", "dismissed_loy", "dismiss_source"):
            await self._send(did, {"type": "notifications.error", "v": 1, "error": "invalid_action"})
            return
        if action == "dismiss_source":
            if self.security_enabled and not device_has_scope(display, SCOPE_NOTIF_DISMISS_SOURCE):
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "scope_denied"})
                return
            if self.notification_engine is None:
                await self._send(did, {"type": "notifications.error", "v": 1, "error": "notifications_disabled"})
                return
            req_info, err = self.notification_engine.request_source_dismiss(nid, now_ms=int(self.clock() * 1000))
            if err is not None or req_info is None:
                await self._send(did, {"type": "notifications.error", "v": 1, "error": err or "source_dismiss_failed"})
                return
            # Forward dismissal request ONLY to the owning source device and wait for confirmation.
            await self._send(
                req_info["target_device_id"],
                {
                    "type": "notification.source_dismiss_request",
                    "v": 1,
                    "notification_id": req_info["notification_id"],
                    "package": req_info["package"],
                    "source_key": req_info["source_key"],
                },
            )
            await self.broadcast_notifications()
            return
        try:
            rec, _ = self.event_store.transition_notification(
                notification_id=nid,
                state=action,
                device_id=did,
                now_ms=int(self.clock() * 1000),
            )
            self._on_event_recorded(rec)
            await self.broadcast_notifications()
        except ValueError as exc:
            await self._send(did, {"type": "notifications.error", "v": 1, "error": str(exc)})

    async def handle_notification_source_dismiss_result(
        self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True
    ) -> None:
        did = display["id"]
        if not self.notifications_enabled or self.notification_engine is None:
            return
        if self.security_enabled and self.tls_spki and not is_tls:
            return
        nid = str(msg.get("notification_id") or "").strip()
        ok = bool(msg.get("ok", False))
        confirmed, err = self.notification_engine.complete_source_dismiss_result(
            authenticated_device_id=did,
            notification_id=nid,
            ok=ok,
            now_ms=int(self.clock() * 1000),
        )
        if not confirmed and err:
            await self._send(did, {"type": "notifications.error", "v": 1, "error": err})
        await self.broadcast_notifications()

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
            you: Dict[str, Any] = {"id": display["id"], "name": display["name"], "role": self.role_of(display)}
            if self.security_enabled:
                you["scopes"] = sorted(device_scopes(display))
                you["privacyClass"] = device_privacy_class(display)
            msg["you"] = you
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
        if self.security_enabled and display is not None:
            return project_state_for_device(msg, display)
        return msg

    def items_for(self, display: Dict[str, Any], scene: Optional[str]) -> List[Dict[str, Any]]:
        """This display's layout for a scene: the one made in the editor, else the built-in one."""
        custom = (display.get("layouts") or {}).get(scene or "coding")
        return [dict(x) for x in custom] if custom is not None else default_items(scene, display.get("kind", "browser"))

    def layout_msg(self, display: Dict[str, Any]) -> Dict[str, Any]:
        items = self.items_for(display, self.scene)
        deck_out = (
            [{"id": b["id"], "label": b["label"], "emoji": b["emoji"]} for b in self.deck]
            if (not self.security_enabled or device_has_scope(display, SCOPE_CONTROL_DECK))
            else []
        )
        msg: Dict[str, Any] = {
            "type": "layout", "scene": self.scene, "page": SCENE_PAGE.get(self.scene or "", "home"),
            "items": items, "cards": [x["card"] for x in items if x["card"] in CARD_IDS],
            "slideshow": int(display.get("slideshow") or 0),
            "deck": deck_out,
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
    def log_activity(
        self,
        what: str,
        why: str = "",
        *,
        by: str = "system",
        scene: Optional[str] = None,
        _skip_event: bool = False,
    ) -> None:
        now_s = self.clock()
        self.activity.appendleft({
            "t": time.strftime("%H:%M", time.localtime(now_s)),
            "ts": int(now_s * 1000),
            "what": str(what),
            "why": str(why),
            "by": str(by),
            "scene": scene,
        })
        if not _skip_event and self.event_bridge is not None:
            self.event_bridge.record_activity(what=str(what), why=str(why), by=str(by), scene=scene)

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
        self.picked = False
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
        picked: Optional[bool] = None,
    ) -> None:
        if scene is not None and scene not in self.all_scene_ids():
            raise ValueError("Unknown scene")
        if manual and not from_timer and self.timer["phase"] != "idle":
            self._cancel_timer()  # a scene picked by hand ends the focus timer
        prev = self.scene
        self.scene = scene
        self.manual = manual
        self.picked = (manual and not from_timer) if picked is None else picked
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
            self.log_activity(sc_label or "Scene cleared", why, by="timer", scene=scene, _skip_event=True)
            ev_by, ev_why = "timer", why
        elif not manual:
            ev_why = self.reason or "Automatic rule"
            self.log_activity(sc_label or "Scene cleared", ev_why, by="rule", scene=scene, _skip_event=True)
            ev_by = "rule"
        else:
            until_desc = {
                "next": "until a meeting, call or night",
                "hour": "for 1 hour",
                "tomorrow": "until tomorrow morning",
                "ts": "until scheduled time",
                "keep": "until changed",
            }.get(self.manual_until_mode, "until changed")
            ev_why = f"By {by} · all screens · {until_desc}"
            self.log_activity(sc_label or "Scene cleared", ev_why, by=by, scene=scene, _skip_event=True)
            ev_by = by
        if self.event_bridge is not None:
            self.event_bridge.record_scene_change(
                scene=scene,
                label=sc_label or "Scene cleared",
                previous_scene=prev,
                reason=ev_why,
                by=ev_by,
                manual=manual,
            )
        if self.context_engine is not None:
            self.context_engine.update_scene(scene)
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
        if self.security_enabled and not device_has_scope(display, SCOPE_CONTROL_SCENE):
            await self._send(display["id"], {"type": "signal_error", "error": "scope_denied"})
            return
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

    def _can_receive_meeting_summary(self, display: Dict[str, Any], did: str) -> bool:
        """Private meeting summaries may ONLY go to personal displays over TLS with explicit scope + opt-in."""
        if not self.security_enabled:
            return False
        if self.tls_spki and not self._conn_is_tls.get(did, False):
            return False
        if device_privacy_class(display) != PRIVACY_PERSONAL:
            return False
        return device_has_scope(display, SCOPE_MEETING_SUMMARY_VIEW)

    async def broadcast_meeting_summary(self, payload: Dict[str, Any]) -> int:
        """Send reviewed/generated meeting summary ONLY to authorized personal displays when explicitly opted in."""
        if self.audio_engine is None:
            return 0
        if not self.audio_engine.store.get_privacy_prefs().share_meeting_summaries_to_personal_displays:
            return 0
        byid = {d["id"]: d for d in self.displays}
        targets = [
            did for did in list(self.conns)
            if did in byid and self._can_receive_meeting_summary(byid[did], did)
        ]
        if targets:
            await asyncio.gather(*(self._send(did, payload) for did in targets), return_exceptions=True)
        return len(targets)

    def _can_receive_private_captions(self, display: Dict[str, Any], did: str) -> bool:
        """Private transcripts may ONLY go to authorized personal displays over TLS when security is enabled."""
        if not self.security_enabled:
            return self.gets_captions(display)
        if self.tls_spki and not self._conn_is_tls.get(did, False):
            return False
        if device_privacy_class(display) != PRIVACY_PERSONAL:
            return False
        return device_has_scope(display, SCOPE_AUDIO_CAPTIONS_VIEW)

    async def broadcast_local_caption(self, payload: Dict[str, Any]) -> int:
        """Broadcast a Mac-originated live caption strictly to authorized personal displays (never EventStore/TV/LED)."""
        state_str = str(payload.get("state") or "listening")
        self._caption_latest = None if state_str == "stopped" else payload
        byid = {d["id"]: d for d in self.displays}
        targets = [
            did for did in list(self.conns)
            if did in byid and self._can_receive_private_captions(byid[did], did)
        ]
        if targets:
            await asyncio.gather(*(self._send(did, payload) for did in targets), return_exceptions=True)
        return len(targets)

    def meeting_store(self) -> Any:
        """The Mac's meeting store. It is there even with live recording (audio intelligence) off,
        so meetings sent from a phone can always be saved and listed."""
        if self.audio_engine is not None:
            return self.audio_engine.store
        if self._meeting_store is None:
            from app.audio_intelligence.store import AudioSessionStore
            self._meeting_store = AudioSessionStore(self.store_path.parent / "audio_sessions.db")
        return self._meeting_store

    async def handle_meeting_import(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        """Save a meeting recorded on a phone into the Mac's meeting store (`meeting.import`).

        Only a paired personal device over TLS may send one. Saving again under the same
        meeting id replaces the earlier copy, so a retry never makes a duplicate."""
        did = display["id"]
        meeting = msg.get("meeting") if isinstance(msg.get("meeting"), dict) else {}
        mid = str(meeting.get("id") or "").strip()

        async def reply(error: Optional[str] = None, session_id: str = "") -> None:
            out: Dict[str, Any] = {"type": "meeting.import.result", "v": 1, "id": mid[:80], "ok": error is None}
            if error:
                out["error"] = error
            else:
                out["sessionId"] = session_id
            await self._send(did, out)

        if self.security_enabled:
            if self.tls_spki and not is_tls:
                await reply("tls_required")
                return
            if not device_has_scope(display, SCOPE_READ_PERSONAL):
                await reply("scope_denied")
                return
        try:
            imported = meeting_import_record(meeting)
        except ValueError as e:
            await reply(str(e))
            return
        try:
            await asyncio.to_thread(store_imported_meeting, self.meeting_store(), imported)
        except Exception:
            log.exception("Saving a phone meeting failed")
            await reply("save_failed")
            return
        await reply(session_id=imported["session_id"])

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
            if did != sender.get("id") and did in byid and self._can_receive_private_captions(byid[did], did)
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
        if self.security_enabled:
            cur = list(device_scopes(d))
            if role == "remote" and SCOPE_ADMIN_REMOTE not in cur:
                cur.append(SCOPE_ADMIN_REMOTE)
            elif role != "remote" and SCOPE_ADMIN_REMOTE in cur:
                cur.remove(SCOPE_ADMIN_REMOTE)
            d["scopes"] = cur or default_scopes_for_kind(str(d.get("kind", "browser")), role)
        self.save()
        await self.broadcast_state()

    async def set_display_scopes(self, display_id: str, scopes: Any) -> Dict[str, Any]:
        """Set explicit per-device capability scopes (Mac loopback admin only)."""
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        cleaned = clean_scopes(scopes, kind=str(d.get("kind", "browser")), role=self.role_of(d))
        d["scopes"] = cleaned
        d["role"] = "remote" if SCOPE_ADMIN_REMOTE in cleaned else "display"
        d["privacyClass"] = PRIVACY_PERSONAL if SCOPE_READ_PERSONAL in cleaned else PRIVACY_ROOM_SAFE
        self.save()
        # If this device lost developer.task.run while its task is running, cancel immediately.
        if self.dev_runner is not None and self.dev_runner.is_running:
            from app.security_core.scopes import SCOPE_DEV_TASK_RUN

            cur_task = self.dev_runner.current_snapshot()
            if cur_task is not None and cur_task.triggered_by_device_id == display_id and SCOPE_DEV_TASK_RUN not in cleaned:
                await self.dev_runner.cancel_active()
        # Immediately enforce scope/privacy changes on any active event subscription.
        sub = self._event_subs.get(display_id)
        if sub is not None and self.event_store is not None:
            new_privacy = device_privacy_class(d)
            if sub["privacy_class"] != new_privacy:
                sub["privacy_class"] = new_privacy
                sub["queue"].clear()
                sub["overflow"] = False
                await self._send(
                    display_id,
                    {
                        "type": "events.resync_required",
                        "v": 1,
                        "reason": "scope_changed",
                        "min_seq": self.event_store.min_retained_seq(),
                        "seq": self.event_store.latest_seq(),
                        "epoch": self.event_store.store_epoch(),
                    },
                )
                await self._send(
                    display_id,
                    self.event_store.snapshot(privacy_class=new_privacy, now_ms=int(self.clock() * 1000)),
                )
        await self.broadcast_state()
        await self._send(display_id, self.layout_msg(d))
        if self.notifications_enabled:
            await self.send_notifications_snapshot(d)
        # Immediately enforce native Touch Bar view/interact scope grant or revocation.
        if self.native_touchbar is not None and display_id in self.conns:
            if self._can_view_native_touchbar(d, display_id):
                await self.native_touchbar.start()
                if self.native_touchbar.latest_frame is not None:
                    frame = dict(self.native_touchbar.latest_frame)
                    frame["context_revision"] = self.current_context_revision()
                    await self._send(display_id, frame)
            else:
                await self._send(display_id, {"type": "touchbar.revoked", "v": 1, "reason": "scope_revoked"})
                await self._maybe_stop_native_touchbar()
        # Immediately revoke cached private captions if audio.captions.view or personal privacy was removed.
        if display_id in self.conns and not self._can_receive_private_captions(d, display_id):
            await self._send(display_id, {"type": "ai.transcription.revoked", "v": 1, "reason": "scope_revoked"})
        if display_id in self.conns and not self._can_receive_meeting_summary(d, display_id):
            await self._send(display_id, {"type": "meeting.summary.revoked", "v": 1, "reason": "scope_revoked"})
        return d

    async def rotate_display_token(self, display_id: str) -> str:
        """Rotate a paired display's token (atomically invalidating old token & closing active WS)."""
        d = next((x for x in self.displays if x["id"] == display_id), None)
        if d is None:
            raise KeyError(display_id)
        new_token = secrets.token_hex(32)
        d["tokenHash"] = _hash(new_token)
        self.save()
        ws = self.conns.pop(display_id, None)
        if ws is not None:
            try:
                await ws.close()
            except Exception:
                pass
        self.log_activity(f"Rotated token for {d['name']}", "Previous token invalidated", by="you")
        return new_token

    def pairing_qr_payload(self, host: str, port: int) -> Dict[str, Any]:
        """Generate an authenticated single-use out-of-band pairing QR payload committing to hub SPKI."""
        if not self.tls_spki:
            raise RuntimeError("Local TLS identity is not enabled; enable LOY_NEXTGEN_TLS=1")
        self._expire_joins()
        payload = build_pairing_qr_uri(host, port, self.tls_spki, now_ts=self.clock())
        if len(self._qr_nonces) >= MAX_PENDING_JOINS:
            oldest = next(iter(self._qr_nonces))
            del self._qr_nonces[oldest]
        self._qr_nonces[str(payload["nonce"])] = float(payload["expiresAt"])
        return payload

    async def handle_command_request(
        self,
        display: Dict[str, Any],
        msg: Dict[str, Any],
        *,
        is_tls: bool,
        protocol_version: int = 1,
    ) -> Dict[str, Any]:
        """Route a v1 `command.request` through the P1 CommandRouter (fail-closed)."""
        req_id = str(msg.get("request_id") or "")
        if not self.actions_enabled or self.command_router is None:
            res = {
                "type": "command.result",
                "v": 1,
                "request_id": req_id,
                "status": "rejected",
                "error": "actions_disabled",
                "summary": "Next-generation typed actions are disabled on this hub",
                "revision": 1,
            }
        else:
            res = await self.command_router.dispatch(
                display,
                msg,
                is_tls=is_tls,
                protocol_version=protocol_version,
            )
        await self._send(display["id"], res)
        if self.event_bridge is not None:
            self.event_bridge.record_command_lifecycle(
                display=display,
                request_id=req_id or f"cmd-{int(self.clock() * 1000)}",
                action_id=str(msg.get("action_id") or "unknown"),
                status=str(res.get("status") or "rejected"),
                error=res.get("error"),
                summary=str(res.get("summary") or ""),
            )
        return res

    def _can_view_native_touchbar(self, display: Dict[str, Any], did: str) -> bool:
        if self.native_touchbar is None:
            return False
        if self.security_enabled and self.tls_spki and not self._conn_is_tls.get(did, False):
            return False
        if device_privacy_class(display) != PRIVACY_PERSONAL:
            return False
        return device_has_scope(display, SCOPE_TOUCHBAR_VIEW)

    def _can_interact_native_touchbar(self, display: Dict[str, Any], is_tls: bool) -> bool:
        if self.native_touchbar is None:
            return False
        if self.security_enabled and self.tls_spki and not is_tls:
            return False
        if device_privacy_class(display) != PRIVACY_PERSONAL:
            return False
        return (
            device_has_scope(display, SCOPE_TOUCHBAR_VIEW)
            and device_has_scope(display, SCOPE_TOUCHBAR_INTERACT)
        )

    async def _maybe_stop_native_touchbar(self) -> None:
        if self.native_touchbar is None:
            return
        byid = {d["id"]: d for d in self.displays}
        any_viewer = any(
            byid.get(did) is not None and self._can_view_native_touchbar(byid[did], did)
            for did in self.conns.keys()
        )
        if not any_viewer:
            await self.native_touchbar.stop()

    async def stop_native_touchbar(self) -> None:
        if self.native_touchbar is not None:
            await self.native_touchbar.stop()

    async def _broadcast_touchbar_frame(self, frame: Dict[str, Any]) -> None:
        byid = {d["id"]: d for d in self.displays}
        out = dict(frame)
        out["context_revision"] = self.current_context_revision()
        for did in list(self.conns.keys()):
            d = byid.get(did)
            if d is not None and self._can_view_native_touchbar(d, did):
                await self._send(did, out)

    async def _broadcast_touchbar_unavailable(self, reason: str) -> None:
        byid = {d["id"]: d for d in self.displays}
        msg = {"type": "touchbar.unavailable", "v": 1, "reason": reason}
        for did in list(self.conns.keys()):
            d = byid.get(did)
            if d is not None and self._can_view_native_touchbar(d, did):
                await self._send(did, msg)

    def get_contextual_suggestions(self, display: Optional[Dict[str, Any]] = None) -> List[Dict[str, Any]]:
        if not self.assistant_enabled or self.suggestions is None:
            return []
        is_personal = True if display is None else (device_privacy_class(display) == PRIVACY_PERSONAL)
        dev_task = self.dev_runner.current_snapshot().to_dict() if (self.dev_runner and self.dev_runner.current_snapshot()) else None
        next_m = self.meeting or (self.agenda[0] if self.agenda else None)
        manual_prof = self.context_engine.snapshot().manual_override_profile if (self.context_engine and self.context_engine.snapshot()) else None
        unsumm = None
        if self.audio_engine is not None:
            for s in self.audio_engine.store.list_sessions(limit=5):
                if self.audio_engine.store.get_meeting_artifact(s["session_id"]) is None:
                    unsumm = s
                    break
        sugs = self.suggestions.compute(
            dev_task=dev_task,
            next_meeting=next_m,
            focus_running=bool(self.timer.get("phase") != "idle"),
            scene=self.scene,
            manual_override_profile=manual_prof,
            unsummarized_session=unsumm,
            quiet_hours=self.scene == "night",
            is_personal=is_personal,
        )
        return [s.to_dict() for s in sugs]

    async def handle_assistant_query(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        if not self.assistant_enabled or self.assistant is None:
            await self._send(display["id"], {"type": "assistant.intent", "v": 1, "supported": False, "error": "assistant_disabled"})
            return
        if self.security_enabled and self.tls_spki and not is_tls:
            await self._send(display["id"], {"type": "assistant.intent", "v": 1, "supported": False, "error": "tls_required"})
            return
        if device_privacy_class(display) != PRIVACY_PERSONAL:
            await self._send(display["id"], {"type": "assistant.intent", "v": 1, "supported": False, "error": "personal_privacy_required"})
            return
        utterance = str(msg.get("utterance") or "")
        sel_mid = msg.get("selected_meeting_id")
        resolved = await self.assistant.resolve(
            utterance,
            selected_meeting_id=str(sel_mid) if sel_mid else None,
            use_llm_fallback=bool(msg.get("use_llm", True)),
            actor_id=str(display.get("id") or ""),
        )
        await self._send(display["id"], {"type": "assistant.intent", "v": 1, **resolved.to_dict()})

    async def handle_assistant_execute(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        if not self.assistant_enabled or self.assistant is None:
            await self._send(display["id"], {"type": "assistant.result", "v": 1, "ok": False, "error": "assistant_disabled"})
            return
        res = await self.assistant.execute(
            intent_id=str(msg.get("intent_id") or ""),
            params=msg.get("params") if isinstance(msg.get("params"), dict) else {},
            display=display,
            request_id=str(msg.get("request_id") or ""),
            context_revision=int(msg.get("context_revision") or 0),
            confirmed=bool(msg.get("confirmed", False)),
            confirmation_token=msg.get("confirmation_token"),
            is_tls=is_tls,
        )
        await self._send(display["id"], {"type": "assistant.result", "v": 1, **res})

    async def handle_touchbar_touch(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> Dict[str, Any]:
        did = display["id"]
        if self.native_touchbar is None:
            return {"ok": False, "reason": "disabled"}
        if not self._can_interact_native_touchbar(display, is_tls):
            await self._send(did, {"type": "touchbar.rejected", "v": 1, "reason": "forbidden"})
            return {"ok": False, "reason": "forbidden"}
        phase = str(msg.get("phase") or "")
        if phase not in ("down", "move", "up"):
            await self._send(did, {"type": "touchbar.rejected", "v": 1, "reason": "invalid_input"})
            return {"ok": False, "reason": "invalid_input"}
        try:
            x = float(msg.get("x"))
            y = float(msg.get("y"))
        except (TypeError, ValueError):
            await self._send(did, {"type": "touchbar.rejected", "v": 1, "reason": "invalid_input"})
            return {"ok": False, "reason": "invalid_input"}
        import math
        if not (math.isfinite(x) and math.isfinite(y) and 0.0 <= x <= 1.0 and 0.0 <= y <= 1.0):
            await self._send(did, {"type": "touchbar.rejected", "v": 1, "reason": "invalid_input"})
            return {"ok": False, "reason": "invalid_input"}
        # Reject stale touch events if the active Mac context changed after the frame was rendered.
        if "context_revision" in msg and msg.get("context_revision") is not None:
            try:
                req_rev = int(msg["context_revision"])
            except (TypeError, ValueError):
                await self._send(did, {"type": "touchbar.rejected", "v": 1, "reason": "invalid_input"})
                return {"ok": False, "reason": "invalid_input"}
            cur_rev = self.current_context_revision()
            if req_rev != cur_rev:
                await self._send(did, {
                    "type": "touchbar.rejected",
                    "v": 1,
                    "reason": "stale_context",
                    "current_context_revision": cur_rev,
                })
                return {"ok": False, "reason": "stale_context"}
        # Sliding-window per-device rate limit (60 events/sec) to prevent touch floods.
        now = self.clock()
        bucket = self._touchbar_rate.setdefault(did, deque())
        while bucket and now - bucket[0] > 1.0:
            bucket.popleft()
        if len(bucket) >= 60:
            await self._send(did, {"type": "touchbar.rejected", "v": 1, "reason": "rate_limited"})
            return {"ok": False, "reason": "rate_limited"}
        bucket.append(now)
        ok = await self.native_touchbar.post_touch(phase, x, y)
        return {"ok": ok, "reason": "ok" if ok else "unavailable"}

    async def handle_deck_layout_ack(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> Dict[str, Any]:
        """Record an authenticated device acknowledgment strictly bound to `display['id']` and target revision."""
        if not self.deck_studio_enabled or self.deck_studio is None:
            return {"ok": False, "error": "deck_studio_disabled"}
        if self.security_enabled and self.tls_spki and not is_tls:
            return {"ok": False, "error": "tls_required"}
        rev = int(msg.get("revision") or 0)
        status = str(msg.get("status") or "applied")
        err = msg.get("error")
        ok, res = self.deck_studio.record_ack(display["id"], rev, status=status, error=str(err) if err else None)
        if not ok:
            await self._send(display["id"], {"type": "deck.layout.ack_rejected", "v": 1, **res})
        return res

    async def push_deck_layout_to_device(self, display_id: str) -> bool:
        """Push pending published Deck Studio layout to an online display (never marks synced until ack)."""
        if not self.deck_studio_enabled or self.deck_studio is None:
            return False
        if display_id not in self.conns:
            return False
        payload = self.deck_studio.pending_sync_payload(display_id)
        if payload is None:
            return False
        await self._send(display_id, payload)
        return True

    async def handle_admin(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        """Admin action from a remote display. Refused unless the Mac granted remote rights."""
        did = display["id"]
        if self.security_enabled and self.tls_spki and not is_tls:
            await self._send(did, {"type": "admin_error", "error": "tls_required"})
            return
        if self.role_of(display) != "remote" or (self.security_enabled and not device_has_scope(display, SCOPE_ADMIN_REMOTE)):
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
        if self.picked and top and top[0]["id"] not in MANUAL_BREAKERS:
            # Only meeting, call and night may replace a hand-picked scene: look past a higher app or
            # away rule for one of them (night while away from the Mac).
            only = {**self.rules_settings, "rules": {k: v and k in MANUAL_BREAKERS for k, v in self.rules_settings["rules"].items()}}
            top = active_rule(sig, only) or top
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
        if self.event_bridge is not None:
            self.event_bridge.sync_calendar_agenda(self.agenda, now_ms=now_ms)
            self.event_bridge.sync_claude_sessions(sig.get("sessions") or [])
            self.event_bridge.sync_alerts(self.alerts)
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
            self.picked = False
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
            if rid and self.picked and not timer_on and rid not in MANUAL_BREAKERS:
                pass  # a scene picked by hand outranks app rules; the rule is noted, the scene stays
            elif rid:
                if prev is None:
                    self.before_rule = self._before_timer if timer_on else self.scene
                if timer_on:
                    self._cancel_timer()
                await self.set_scene(top[0]["scene"], manual=False)
            else:
                if not self.manual and self.scene == self.scene_of_rule(prev):
                    await self.set_scene(self.before_rule, manual=True, picked=False)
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
    async def handle_tap(self, display: Dict[str, Any], msg: Dict[str, Any], *, is_tls: bool = True) -> None:
        kind = msg.get("kind")
        who = display.get("name", "Display")
        if self.security_enabled:
            if self.tls_spki and not is_tls and kind in ("scene", "mode", "timer", "deck", "media", "led", "alert"):
                await self._send(display["id"], {"type": "tap_error", "error": "tls_required", "kind": kind})
                return
            if kind in ("scene", "mode", "timer") and not device_has_scope(display, SCOPE_CONTROL_SCENE):
                await self._send(display["id"], {"type": "tap_error", "error": "scope_denied", "kind": kind})
                return
            if kind in ("deck", "media", "led") and not device_has_scope(display, SCOPE_CONTROL_DECK):
                await self._send(display["id"], {"type": "tap_error", "error": "scope_denied", "kind": kind})
                return
            if kind == "alert" and not device_has_scope(display, SCOPE_READ_PERSONAL):
                await self._send(display["id"], {"type": "tap_error", "error": "scope_denied", "kind": kind})
                return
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
                if self.event_bridge is not None:
                    self.event_bridge.record_alert_dismissed(str(msg["id"]), device_id=display["id"])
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
