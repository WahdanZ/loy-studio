"""
P7 Display Orchestrator — coordinates the 64x64 LED panel using existing DeskOS state,
EventStore, NotificationEngine, Developer Workspace, Claude Code sessions, and P6A recording state.

State machine guarantees:
- Explicitly separates `desired_state`, `rendered_state`, and `confirmed_hardware_state`.
- Serializes concurrent uploads with an `asyncio.Lock` so BLE transfers never interleave or race.
- Computes canonical render keys BEFORE invoking GIF rendering to avoid redundant CPU/encoding work.
- Failed uploads NEVER update `confirmed_hardware_state` or report false success.
- Reconnect resets confirmed hardware tracking so the panel is immediately restored to the current desired state.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import time
from dataclasses import dataclass, field
from typing import Any, Callable, Coroutine, Dict, Optional

from app.pixel_display import renderer as _renderer
from app.pixel_display.renderer import PIXEL_MODE_CATALOG


@dataclass
class PixelDisplayConfig:
    base_clock_mode: str = "clock.minimal"
    appearance: str = "dark"  # dark | day | red_night
    accent_hex: str = "#66B9F1"
    animation_speed: float = 1.0
    brightness_pct: int = 80
    show_recording_indicator: bool = True
    manual_mode_id: Optional[str] = None
    manual_params: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> Dict[str, Any]:
        return {
            "base_clock_mode": self.base_clock_mode,
            "appearance": self.appearance,
            "accent_hex": self.accent_hex,
            "animation_speed": self.animation_speed,
            "brightness_pct": self.brightness_pct,
            "show_recording_indicator": self.show_recording_indicator,
            "manual_mode_id": self.manual_mode_id,
            "manual_params": dict(self.manual_params),
        }


class PixelDisplayOrchestrator:
    """Deterministic priority resolver & serialized anti-flicker BLE coordinator for the 64x64 LED panel."""

    def __init__(
        self,
        *,
        min_push_interval_s: float = 1.5,
        clock_fn: Callable[[], float] = time.time,
    ) -> None:
        self.config = PixelDisplayConfig()
        self.min_push_interval_s = max(0.2, float(min_push_interval_s))
        self.clock = clock_fn
        self._upload_lock = asyncio.Lock()

        # Active transient attention event (auto-expires & restores previous mode)
        self._transient_mode_id: Optional[str] = None
        self._transient_params: Dict[str, Any] = {}
        self._transient_until: float = 0.0

        # Separated state machine layers
        self.desired_state: Dict[str, Any] = {"mode_id": self.config.base_clock_mode, "params": {}, "reason": "base_clock"}
        self.rendered_state: Optional[Dict[str, Any]] = None
        self.confirmed_hardware_state: Optional[Dict[str, Any]] = None

        # Pre-render canonical key cache + confirmed payload digest
        self._rendered_key: str = ""
        self._rendered_gif: Optional[bytes] = None
        self._rendered_digest: str = ""
        self._confirmed_render_key: str = ""
        self._last_pushed_hash: str = ""
        self._last_push_ts: float = 0.0

        # Back-compat summary fields
        self.active_mode_id: str = self.config.base_clock_mode
        self.active_reason: str = "base_clock"

        self.telemetry: Dict[str, Any] = {
            "total_uploads": 0,
            "gif_renders": 0,
            "deduplicated_skips": 0,
            "debounced_skips": 0,
            "failed_uploads": 0,
            "last_upload_ms": 0,
            "last_payload_bytes": 0,
            "last_throughput_bps": 0,
            "last_error": None,
            "hardware_connected": False,
        }

    def update_config(self, patch: Dict[str, Any]) -> Dict[str, Any]:
        if "base_clock_mode" in patch and patch["base_clock_mode"] in PIXEL_MODE_CATALOG:
            self.config.base_clock_mode = str(patch["base_clock_mode"])
        if "appearance" in patch and patch["appearance"] in ("dark", "day", "red_night"):
            self.config.appearance = str(patch["appearance"])
        if "accent_hex" in patch and isinstance(patch["accent_hex"], str) and patch["accent_hex"].startswith("#") and len(patch["accent_hex"]) == 7:
            self.config.accent_hex = patch["accent_hex"]
        if "animation_speed" in patch:
            self.config.animation_speed = max(0.5, min(2.0, float(patch["animation_speed"])))
        if "brightness_pct" in patch:
            self.config.brightness_pct = max(10, min(100, int(patch["brightness_pct"])))
        if "show_recording_indicator" in patch:
            self.config.show_recording_indicator = bool(patch["show_recording_indicator"])
        if "manual_mode_id" in patch:
            mid = patch["manual_mode_id"]
            self.config.manual_mode_id = str(mid) if (mid and mid in PIXEL_MODE_CATALOG) else None
            self.config.manual_params = dict(patch.get("manual_params") or {}) if self.config.manual_mode_id else {}
        return self.config.to_dict()

    def restore_defaults(self) -> Dict[str, Any]:
        self.config = PixelDisplayConfig()
        self._transient_mode_id = None
        self._transient_until = 0.0
        return self.config.to_dict()

    def trigger_transient(
        self,
        mode_id: str,
        *,
        params: Optional[Dict[str, Any]] = None,
        duration_sec: Optional[float] = None,
    ) -> bool:
        """Schedule a privacy-safe short attention animation that automatically restores the base state."""
        spec = PIXEL_MODE_CATALOG.get(mode_id)
        if spec is None:
            return False
        dur = float(duration_sec if duration_sec is not None else (spec.transient_sec or 6.0))
        self._transient_mode_id = mode_id
        self._transient_params = dict(params or {})
        self._transient_until = self.clock() + max(1.0, min(30.0, dur))
        return True

    def resolve_desired_state(
        self,
        *,
        scene: str = "coding",
        recording_active: bool = False,
        focus_phase: str = "idle",
        focus_remaining_sec: int = 0,
        dev_task: Optional[Dict[str, Any]] = None,
        agent_state: Optional[str] = None,
        quiet_hours: bool = False,
    ) -> Dict[str, Any]:
        """Resolve the single desired 64x64 mode using the deterministic 6-tier priority stack."""
        now = self.clock()
        if self._transient_mode_id and now >= self._transient_until:
            self._transient_mode_id = None
            self._transient_params = {}

        if recording_active and self.config.show_recording_indicator:
            desired = {"mode_id": "mode.recording", "params": {}, "reason": "recording_active", "priority": 100}
        elif self.config.manual_mode_id:
            desired = {
                "mode_id": self.config.manual_mode_id,
                "params": dict(self.config.manual_params),
                "reason": "manual_override",
                "priority": 90,
            }
        else:
            suppress_low_priority = quiet_hours or scene in ("meeting", "night") or focus_phase == "focus"
            if self._transient_mode_id and (
                not suppress_low_priority
                or self._transient_mode_id in ("dev.failed", "notif.dev_failure", "notif.priority", "notif.meeting_soon", "agent.review_required")
            ):
                desired = {
                    "mode_id": self._transient_mode_id,
                    "params": dict(self._transient_params),
                    "reason": "transient_event",
                    "priority": 80,
                }
            elif scene not in ("meeting", "night") and isinstance(dev_task, dict) and dev_task.get("status") == "running":
                desired = {
                    "mode_id": "dev.running",
                    "params": {
                        "passed": int(dev_task.get("passed", 0)),
                        "total": int(dev_task.get("total_tests", 0)),
                        "kind": "flutter",
                    },
                    "reason": "dev_task_running",
                    "priority": 70,
                }
            elif scene not in ("meeting", "night") and agent_state in ("working", "waiting_input", "review_required"):
                desired = {"mode_id": f"agent.{agent_state}", "params": {}, "reason": f"agent_{agent_state}", "priority": 65}
            elif scene == "meeting":
                desired = {"mode_id": "mode.meeting", "params": {}, "reason": "scene_meeting", "priority": 60}
            elif scene == "night" or quiet_hours:
                desired = {"mode_id": "clock.night", "params": {}, "reason": "scene_night", "priority": 55}
            elif focus_phase == "focus":
                desired = {"mode_id": "mode.focus", "params": {"remaining_sec": focus_remaining_sec}, "reason": "focus_active", "priority": 50}
            elif focus_phase == "break":
                desired = {"mode_id": "mode.break", "params": {"remaining_sec": focus_remaining_sec}, "reason": "break_active", "priority": 50}
            elif scene == "away":
                desired = {"mode_id": "mode.away_night", "params": {"label": "AWAY"}, "reason": "scene_away", "priority": 45}
            else:
                desired = {"mode_id": self.config.base_clock_mode, "params": {}, "reason": "base_clock", "priority": 10}

        self.desired_state = dict(desired)
        return desired

    def _compute_render_key(self, desired: Dict[str, Any], appearance: str) -> str:
        payload = {
            "mode_id": desired["mode_id"],
            "params": desired.get("params") or {},
            "appearance": appearance,
            "accent_hex": self.config.accent_hex,
            "brightness_pct": self.config.brightness_pct,
            "animation_speed": self.config.animation_speed,
        }
        return hashlib.sha256(json.dumps(payload, sort_keys=True, separators=(",", ":")).encode("utf-8")).hexdigest()

    async def sync_to_hardware(
        self,
        desired: Dict[str, Any],
        upload_fn: Optional[Callable[[bytes, str], Coroutine[Any, Any, bool]]],
        *,
        force: bool = False,
    ) -> Dict[str, Any]:
        """Serialize uploads, skip redundant GIF renders, and only advance confirmed_hardware_state on real success."""
        async with self._upload_lock:
            mode_id = desired["mode_id"]
            params = desired.get("params") or {}
            appearance = "red_night" if desired.get("reason") == "scene_night" else self.config.appearance
            self.desired_state = dict(desired)
            render_key = self._compute_render_key(desired, appearance)
            now = self.clock()

            # 1. Fast pre-render deduplication: avoid unnecessary GIF rendering if confirmed hardware already matches!
            if not force and render_key == self._confirmed_render_key and self.confirmed_hardware_state is not None:
                self.telemetry["deduplicated_skips"] += 1
                return {
                    "uploaded": False,
                    "skipped": "deduplicated",
                    "mode_id": mode_id,
                    "bytes": len(self._rendered_gif or b""),
                }

            # 2. Anti-flicker debounce BEFORE rendering when another upload just completed
            if not force and self._last_push_ts > 0.0 and (now - self._last_push_ts) < self.min_push_interval_s:
                self.telemetry["debounced_skips"] += 1
                return {"uploaded": False, "skipped": "debounced", "mode_id": mode_id, "bytes": 0}

            # 3. Render GIF only if render_key changed from cached rendered state
            if render_key == self._rendered_key and self._rendered_gif is not None:
                gif_bytes = self._rendered_gif
                digest = self._rendered_digest
            else:
                gif_bytes = _renderer.render_mode_gif(
                    mode_id,
                    params=params,
                    appearance=appearance,
                    accent_hex=self.config.accent_hex,
                    brightness_pct=self.config.brightness_pct,
                    speed_multiplier=self.config.animation_speed,
                )
                digest = hashlib.sha256(gif_bytes).hexdigest()
                self._rendered_key = render_key
                self._rendered_gif = gif_bytes
                self._rendered_digest = digest
                self.telemetry["gif_renders"] += 1
                self.rendered_state = {
                    "mode_id": mode_id,
                    "reason": str(desired.get("reason") or ""),
                    "bytes": len(gif_bytes),
                    "sha256": digest[:16],
                    "rendered_at": now,
                }

            # 4. Payload-level deduplication (handles different params producing identical frames)
            if not force and digest == self._last_pushed_hash and self.confirmed_hardware_state is not None:
                self._confirmed_render_key = render_key
                self.telemetry["deduplicated_skips"] += 1
                return {"uploaded": False, "skipped": "deduplicated", "mode_id": mode_id, "bytes": len(gif_bytes)}

            if upload_fn is None:
                self.telemetry["hardware_connected"] = False
                return {"uploaded": False, "skipped": "no_hardware", "mode_id": mode_id, "bytes": len(gif_bytes)}

            t0 = time.perf_counter()
            try:
                ok = await upload_fn(gif_bytes, mode_id)
                dt_ms = max(1, int((time.perf_counter() - t0) * 1000))
                if ok is True:
                    self._last_pushed_hash = digest
                    self._confirmed_render_key = render_key
                    self._last_push_ts = now
                    self.active_mode_id = mode_id
                    self.active_reason = str(desired.get("reason") or "")
                    self.confirmed_hardware_state = {
                        "mode_id": mode_id,
                        "reason": self.active_reason,
                        "bytes": len(gif_bytes),
                        "sha256": digest[:16],
                        "confirmed_at": now,
                    }
                    self.telemetry["total_uploads"] += 1
                    self.telemetry["last_upload_ms"] = dt_ms
                    self.telemetry["last_payload_bytes"] = len(gif_bytes)
                    self.telemetry["last_throughput_bps"] = int(len(gif_bytes) * 1000 / dt_ms)
                    self.telemetry["last_error"] = None
                    self.telemetry["hardware_connected"] = True
                    return {"uploaded": True, "mode_id": mode_id, "bytes": len(gif_bytes), "upload_ms": dt_ms}
                self.telemetry["failed_uploads"] += 1
                self.telemetry["last_error"] = "upload_returned_false"
                return {"uploaded": False, "error": "upload_returned_false", "mode_id": mode_id}
            except Exception as exc:
                self.telemetry["failed_uploads"] += 1
                self.telemetry["last_error"] = str(exc)
                return {"uploaded": False, "error": str(exc), "mode_id": mode_id}

    def on_hardware_reconnected(self) -> None:
        """Reset confirmed hardware state on BLE reconnect so the current desired state is immediately restored."""
        self._last_pushed_hash = ""
        self._confirmed_render_key = ""
        self._last_push_ts = 0.0
        self.confirmed_hardware_state = None
        self.telemetry["hardware_connected"] = True

    def on_hardware_disconnected(self) -> None:
        self.confirmed_hardware_state = None
        self._confirmed_render_key = ""
        self._last_pushed_hash = ""
        self.telemetry["hardware_connected"] = False

    def snapshot(self) -> Dict[str, Any]:
        return {
            "config": self.config.to_dict(),
            "active_mode_id": self.active_mode_id,
            "active_reason": self.active_reason,
            "desired_state": dict(self.desired_state),
            "rendered_state": dict(self.rendered_state) if self.rendered_state else None,
            "confirmed_hardware_state": dict(self.confirmed_hardware_state) if self.confirmed_hardware_state else None,
            "transient_active": bool(self._transient_mode_id and self.clock() < self._transient_until),
            "transient_mode_id": self._transient_mode_id if (self._transient_mode_id and self.clock() < self._transient_until) else None,
            "telemetry": dict(self.telemetry),
        }
