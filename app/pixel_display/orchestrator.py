"""
P7 Pixel Display executor: renders Pixel Studio modes and puts them on the 64x64 panel.

What goes on the panel and when is decided in ONE place, `app/led_policy.py`. This class only
executes: it is called by the desk scene policy (automatic) and by the Pixel Studio push
(manual), and hands the result to the server's `present_program()` path.

Guarantees:
- Digital clocks are hardware RTC programs (they tick on the panel); modes that would freeze a
  time or countdown are refused (`renderer.HardwareUnsupported`).
- Uploads are serialized; a change that arrives within `min_push_interval_s` of the last upload
  WAITS for the interval instead of being dropped, so the newest wish always reaches the panel.
- Identical content is skipped by `present_program(content_key=...)`, which also knows when
  something else replaced it; a failed upload never updates `confirmed_hardware_state`.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import time
from dataclasses import dataclass, field
from typing import Any, Awaitable, Callable, Dict, Optional

from app.pixel_display import renderer as _renderer
from app.pixel_display.renderer import PIXEL_MODE_CATALOG, PixelProgram

# (program, label, content_key) -> present_program() result ({"ok", "slot", "skipped"?, ...})
UploadFn = Callable[[PixelProgram, str, Optional[str]], Awaitable[Dict[str, Any]]]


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
    """Serialized renderer + uploader for Pixel Studio modes."""

    def __init__(
        self,
        *,
        min_push_interval_s: float = 1.5,
        clock_fn: Callable[[], float] = time.time,
        sleep_fn: Callable[[float], Awaitable[Any]] = asyncio.sleep,
    ) -> None:
        self.config = PixelDisplayConfig()
        self.min_push_interval_s = max(0.2, float(min_push_interval_s))
        self.clock = clock_fn
        self._sleep = sleep_fn
        self._upload_lock = asyncio.Lock()
        self._upload_fn: Optional[UploadFn] = None

        self.desired_state: Optional[Dict[str, Any]] = None
        self.rendered_state: Optional[Dict[str, Any]] = None
        self.confirmed_hardware_state: Optional[Dict[str, Any]] = None

        self._rendered_key = ""
        self._rendered_program: Optional[PixelProgram] = None
        self._last_push_ts = 0.0

        self.telemetry: Dict[str, Any] = {
            "total_uploads": 0,
            "gif_renders": 0,
            "deduplicated_skips": 0,
            "debounce_waits": 0,
            "failed_uploads": 0,
            "last_upload_ms": 0,
            "last_payload_bytes": 0,
            "last_error": None,
            "hardware_connected": False,
        }

    # --- config ----------------------------------------------------------------------------
    def update_config(self, patch: Dict[str, Any]) -> Dict[str, Any]:
        base = patch.get("base_clock_mode")
        if base and str(base).startswith("clock.") and _renderer.hardware_supported(str(base)):
            # The base clock is what the Coding scene shows on the panel, so it must keep time there.
            self.config.base_clock_mode = str(base)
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
        return self.config.to_dict()

    # --- hardware ----------------------------------------------------------------------------
    def attach_hardware(self, upload_fn: Optional[UploadFn]) -> None:
        """The server registers its present_program() bridge here (None detaches)."""
        self._upload_fn = upload_fn

    def _render_key(self, mode_id: str, params: Dict[str, Any], appearance: str) -> str:
        payload = {
            "mode_id": mode_id,
            "params": params,
            "appearance": appearance,
            "accent_hex": self.config.accent_hex,
            "brightness_pct": self.config.brightness_pct,
            "animation_speed": self.config.animation_speed,
        }
        return hashlib.sha256(json.dumps(payload, sort_keys=True, separators=(",", ":")).encode("utf-8")).hexdigest()

    def _render(self, mode_id: str, params: Dict[str, Any], appearance: str, key: str) -> PixelProgram:
        if key == self._rendered_key and self._rendered_program is not None:
            return self._rendered_program
        program = _renderer.render_mode_program(
            mode_id,
            params=params,
            appearance=appearance,
            accent_hex=self.config.accent_hex,
            brightness_pct=self.config.brightness_pct,
            speed_multiplier=self.config.animation_speed,
        )
        self._rendered_key, self._rendered_program = key, program
        self.telemetry["gif_renders"] += 1
        self.rendered_state = {
            "mode_id": mode_id,
            "rtc": program.is_rtc,
            "bytes": len(program.gif),
            "sha256": key[:16],
            "rendered_at": self.clock(),
        }
        return program

    async def show_mode(
        self,
        mode_id: str,
        params: Optional[Dict[str, Any]] = None,
        *,
        reason: str,
        label: Optional[str] = None,
        force: bool = False,
    ) -> Dict[str, Any]:
        """Render `mode_id` and put it on the panel. Raises HardwareUnsupported / RuntimeError (not connected)
        before touching the panel; upload errors propagate after telemetry is recorded."""
        if mode_id not in PIXEL_MODE_CATALOG:
            raise KeyError(mode_id)
        params = dict(params or {})
        appearance = "red_night" if mode_id == "clock.night" else self.config.appearance
        async with self._upload_lock:
            self.desired_state = {"mode_id": mode_id, "params": params, "reason": reason}
            key = self._render_key(mode_id, params, appearance)
            program = self._render(mode_id, params, appearance, key)
            upload = self._upload_fn
            if upload is None:
                self.telemetry["hardware_connected"] = False
                raise RuntimeError("64x64 LED panel not connected")

            # Anti-flicker: wait out the interval instead of dropping the newest wish.
            wait = self.min_push_interval_s - (self.clock() - self._last_push_ts) if self._last_push_ts else 0.0
            if wait > 0 and not force:
                self.telemetry["debounce_waits"] += 1
                await self._sleep(wait)

            t0 = time.perf_counter()
            try:
                res = await upload(program, label or f"Pixel {mode_id}", None if force else key)
            except Exception as exc:
                self.telemetry["failed_uploads"] += 1
                self.telemetry["last_error"] = str(exc)
                raise
            self.telemetry["hardware_connected"] = True
            self.telemetry["last_error"] = None
            if res.get("skipped"):
                self.telemetry["deduplicated_skips"] += 1
            else:
                self._last_push_ts = self.clock()
                self.telemetry["total_uploads"] += 1
                self.telemetry["last_upload_ms"] = max(1, int((time.perf_counter() - t0) * 1000))
                self.telemetry["last_payload_bytes"] = len(program.gif)
            self.confirmed_hardware_state = {
                "mode_id": mode_id,
                "reason": reason,
                "rtc": program.is_rtc,
                "bytes": len(program.gif),
                "confirmed_at": self.clock(),
            }
            return {"uploaded": not res.get("skipped"), "skipped": "deduplicated" if res.get("skipped") else None,
                    "mode_id": mode_id, "rtc": program.is_rtc, "bytes": len(program.gif), "slot": res.get("slot")}

    def snapshot(self) -> Dict[str, Any]:
        return {
            "config": self.config.to_dict(),
            "desired_state": dict(self.desired_state) if self.desired_state else None,
            "rendered_state": dict(self.rendered_state) if self.rendered_state else None,
            "confirmed_hardware_state": dict(self.confirmed_hardware_state) if self.confirmed_hardware_state else None,
            "hardware_modes": sorted(m for m in PIXEL_MODE_CATALOG if _renderer.hardware_supported(m)),
            "rtc_modes": sorted(_renderer.RTC_CLOCK_LAYOUTS),
            "telemetry": dict(self.telemetry),
        }
