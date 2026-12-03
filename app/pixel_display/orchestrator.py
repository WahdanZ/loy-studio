"""
P7 Display Orchestrator — coordinates the 64x64 LED panel using existing DeskOS state,
EventStore, NotificationEngine, Developer Workspace, Claude Code sessions, and P6A recording state.

Does NOT create a second scene or priority engine: reads live DeskOS state and applies a
deterministic priority stack with anti-flicker debouncing, SHA-256 frame deduplication,
automatic restoration after transient animations, and real BLE transfer telemetry.
"""
from __future__ import annotations

import hashlib
import time
from dataclasses import dataclass, field
from typing import Any, Callable, Coroutine, Dict, List, Optional

from app.pixel_display.renderer import PIXEL_MODE_CATALOG, render_mode_gif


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
    """Deterministic priority resolver & anti-flicker BLE coordinator for the 64x64 LED panel."""

    def __init__(
        self,
        *,
        min_push_interval_s: float = 1.5,
        clock_fn: Callable[[], float] = time.time,
    ) -> None:
        self.config = PixelDisplayConfig()
        self.min_push_interval_s = max(0.2, float(min_push_interval_s))
        self.clock = clock_fn

        # Active transient attention event (auto-expires & restores previous mode)
        self._transient_mode_id: Optional[str] = None
        self._transient_params: Dict[str, Any] = {}
        self._transient_until: float = 0.0

        # Anti-flicker & BLE upload deduplication + telemetry
        self._last_pushed_hash: str = ""
        self._last_push_ts: float = 0.0
        self.active_mode_id: str = self.config.base_clock_mode
        self.active_reason: str = "base_clock"
        self.telemetry: Dict[str, Any] = {
            "total_uploads": 0,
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
        agent_state: Optional[str] = None,  # working | waiting_input | review_required | completed | failed | None
        quiet_hours: bool = False,
    ) -> Dict[str, Any]:
        """
        Resolve the single desired 64x64 mode using the deterministic priority stack:
          1. Active recording indicator (when configured visible)
          2. Manual Pixel Studio / Library override
          3. Short transient attention event (suppressed for non-critical items during Meeting/Focus/Quiet Hours)
          4. Active Developer Workspace task or AI Agent status
          5. Scene / Focus / Meeting / Night mode
          6. Base configured clock / ambient mode
        """
        now = self.clock()
        if self._transient_mode_id and now >= self._transient_until:
            self._transient_mode_id = None
            self._transient_params = {}

        # 1. Recording indicator remains visible when required
        if recording_active and self.config.show_recording_indicator:
            return {"mode_id": "mode.recording", "params": {}, "reason": "recording_active", "priority": 100}

        # 2. Manual selection takes precedence according to configured rules
        if self.config.manual_mode_id:
            return {
                "mode_id": self.config.manual_mode_id,
                "params": dict(self.config.manual_params),
                "reason": "manual_override",
                "priority": 90,
            }

        # 3. Short attention animation (Meeting/Focus/Quiet Hours suppress low-priority interruptions)
        suppress_low_priority = quiet_hours or scene in ("meeting", "night") or focus_phase == "focus"
        if self._transient_mode_id:
            critical = self._transient_mode_id in ("dev.failed", "notif.dev_failure", "notif.priority", "notif.meeting_soon", "agent.review_required")
            if not suppress_low_priority or critical:
                return {
                    "mode_id": self._transient_mode_id,
                    "params": dict(self._transient_params),
                    "reason": "transient_event",
                    "priority": 80,
                }

        # 4. Active Developer task or AI Agent status (suppressed only during Meeting/Night)
        if scene not in ("meeting", "night"):
            if isinstance(dev_task, dict) and dev_task.get("status") == "running":
                return {
                    "mode_id": "dev.running",
                    "params": {
                        "passed": int(dev_task.get("passed", 0)),
                        "total": int(dev_task.get("total_tests", 0)),
                        "kind": "flutter",
                    },
                    "reason": "dev_task_running",
                    "priority": 70,
                }
            if agent_state in ("working", "waiting_input", "review_required"):
                return {"mode_id": f"agent.{agent_state}", "params": {}, "reason": f"agent_{agent_state}", "priority": 65}

        # 5. Scene / Focus / Meeting / Night presentation
        if scene == "meeting":
            return {"mode_id": "mode.meeting", "params": {}, "reason": "scene_meeting", "priority": 60}
        if scene == "night" or quiet_hours:
            return {"mode_id": "clock.night", "params": {}, "reason": "scene_night", "priority": 55}
        if focus_phase == "focus":
            return {"mode_id": "mode.focus", "params": {"remaining_sec": focus_remaining_sec}, "reason": "focus_active", "priority": 50}
        if focus_phase == "break":
            return {"mode_id": "mode.break", "params": {"remaining_sec": focus_remaining_sec}, "reason": "break_active", "priority": 50}
        if scene == "away":
            return {"mode_id": "mode.away_night", "params": {"label": "AWAY"}, "reason": "scene_away", "priority": 45}

        # 6. Ambient base clock / artwork
        return {"mode_id": self.config.base_clock_mode, "params": {}, "reason": "base_clock", "priority": 10}

    async def sync_to_hardware(
        self,
        desired: Dict[str, Any],
        upload_fn: Optional[Callable[[bytes, str], Coroutine[Any, Any, bool]]],
        *,
        force: bool = False,
    ) -> Dict[str, Any]:
        """Render & push GIF to BLE hardware with anti-flicker debouncing & SHA-256 deduplication."""
        mode_id = desired["mode_id"]
        params = desired.get("params") or {}
        gif_bytes = render_mode_gif(
            mode_id,
            params=params,
            appearance="red_night" if desired.get("reason") == "scene_night" else self.config.appearance,
            accent_hex=self.config.accent_hex,
            brightness_pct=self.config.brightness_pct,
            speed_multiplier=self.config.animation_speed,
        )
        digest = hashlib.sha256(gif_bytes).hexdigest()
        now = self.clock()

        if not force and digest == self._last_pushed_hash:
            self.telemetry["deduplicated_skips"] += 1
            return {"uploaded": False, "skipped": "deduplicated", "mode_id": mode_id, "bytes": len(gif_bytes)}

        if not force and (now - self._last_push_ts) < self.min_push_interval_s:
            self.telemetry["debounced_skips"] += 1
            return {"uploaded": False, "skipped": "debounced", "mode_id": mode_id, "bytes": len(gif_bytes)}

        self.active_mode_id = mode_id
        self.active_reason = str(desired.get("reason") or "")

        if upload_fn is None:
            self.telemetry["hardware_connected"] = False
            return {"uploaded": False, "skipped": "no_hardware", "mode_id": mode_id, "bytes": len(gif_bytes)}

        t0 = time.perf_counter()
        try:
            ok = await upload_fn(gif_bytes, mode_id)
            dt_ms = max(1, int((time.perf_counter() - t0) * 1000))
            if ok:
                self._last_pushed_hash = digest
                self._last_push_ts = now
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
        """Reset dedup/debounce cache on BLE reconnect so the current desired state is immediately restored."""
        self._last_pushed_hash = ""
        self._last_push_ts = 0.0
        self.telemetry["hardware_connected"] = True

    def on_hardware_disconnected(self) -> None:
        self.telemetry["hardware_connected"] = False

    def snapshot(self) -> Dict[str, Any]:
        return {
            "config": self.config.to_dict(),
            "active_mode_id": self.active_mode_id,
            "active_reason": self.active_reason,
            "transient_active": bool(self._transient_mode_id and self.clock() < self._transient_until),
            "transient_mode_id": self._transient_mode_id if (self._transient_mode_id and self.clock() < self._transient_until) else None,
            "telemetry": dict(self.telemetry),
        }
