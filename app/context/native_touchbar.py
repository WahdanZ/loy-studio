"""
Experimental Native macOS Touch Bar Mirror Bridge (ADR-003).

Strictly opt-in behind `LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=1` (OFF by default).
Manages the compiled `macos/loy_touchbar_bridge` subprocess, caches the latest
PNG frame, notifies listeners on frame updates, and forwards authorized normalized
touch events (0..1) into macOS DFRFoundation.
"""
from __future__ import annotations

import asyncio
import json
import logging
import math
import subprocess
import sys
from pathlib import Path
from typing import Any, Awaitable, Callable, Dict, Optional

log = logging.getLogger("loy.native_touchbar")

_REPO_ROOT = Path(__file__).resolve().parents[2]
_BRIDGE_BIN = _REPO_ROOT / "macos" / "loy_touchbar_bridge"


class NativeTouchBarBridge:
    def __init__(
        self,
        on_frame: Optional[Callable[[Dict[str, Any]], Awaitable[None]]] = None,
        on_unavailable: Optional[Callable[[str], Awaitable[None]]] = None,
    ) -> None:
        self._on_frame = on_frame
        self._on_unavailable = on_unavailable
        self._proc: Optional[asyncio.subprocess.Process] = None
        self._task: Optional[asyncio.Task] = None
        self._latest_frame: Optional[Dict[str, Any]] = None
        self._available: bool = sys.platform == "darwin" and _BRIDGE_BIN.exists()
        self._status: str = "idle" if self._available else "unavailable"
        self._last_error: Optional[str] = None if self._available else "native_bridge_binary_missing"

    @property
    def available(self) -> bool:
        return self._available

    @property
    def status(self) -> str:
        return self._status

    @property
    def last_error(self) -> Optional[str]:
        return self._last_error

    @property
    def latest_frame(self) -> Optional[Dict[str, Any]]:
        return self._latest_frame

    async def start(self) -> None:
        if not self._available:
            self._status = "unavailable"
            if self._on_unavailable is not None:
                await self._on_unavailable(self._last_error or "native_api_unavailable")
            return
        if self._proc is not None and self._proc.returncode is None:
            return
        try:
            self._proc = await asyncio.create_subprocess_exec(
                str(_BRIDGE_BIN),
                stdin=asyncio.subprocess.PIPE,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.DEVNULL,
                limit=2 * 1024 * 1024,
            )
            self._status = "running"
            self._last_error = None
            self._task = asyncio.create_task(self._read_loop())
            log.info("Experimental native macOS Touch Bar bridge started")
        except Exception as exc:
            self._status = "unavailable"
            self._last_error = f"spawn_failed:{exc}"
            self._latest_frame = None
            log.warning("Failed to start native Touch Bar bridge: %s", exc)
            self._proc = None
            if self._on_unavailable is not None:
                await self._on_unavailable(self._last_error)

    async def stop(self) -> None:
        if self._task is not None:
            self._task.cancel()
            try:
                await self._task
            except (asyncio.CancelledError, Exception):
                pass
            self._task = None
        proc = self._proc
        self._proc = None
        self._latest_frame = None
        if proc is not None:
            try:
                if proc.returncode is None:
                    proc.terminate()
                    try:
                        await asyncio.wait_for(proc.wait(), timeout=1.5)
                    except asyncio.TimeoutError:
                        proc.kill()
                        await proc.wait()
            except Exception:
                pass
        if self._available:
            self._status = "idle"

    async def _read_loop(self) -> None:
        assert self._proc is not None and self._proc.stdout is not None
        try:
            while True:
                line = await self._proc.stdout.readline()
                if not line:
                    break
                try:
                    data = json.loads(line.decode("utf-8"))
                except Exception:
                    continue
                if isinstance(data, dict) and data.get("cs_action"):
                    asyncio.create_task(self._run_cs_action(str(data["cs_action"])))
                    continue
                img_b64 = data.get("img") or data.get("png")
                if isinstance(data, dict) and img_b64:
                    frame = {
                        "type": "touchbar.frame",
                        "v": 1,
                        "w": int(data.get("w") or 2170),
                        "h": int(data.get("h") or 60),
                        "ax_trusted": bool(data.get("ax", 0)),
                        "png": str(img_b64),
                    }
                    self._latest_frame = frame
                    if self._on_frame is not None:
                        await self._on_frame(frame)
            if self._proc is not None:
                rc = await self._proc.wait()
                if rc not in (0, -15):
                    self._status = "unavailable"
                    self._last_error = f"bridge_exited_{rc}"
                    self._latest_frame = None
                    log.warning("Native Touch Bar bridge exited unexpectedly (rc=%s); falling back to semantic mode", rc)
                    if self._on_unavailable is not None:
                        await self._on_unavailable(self._last_error)
        except asyncio.CancelledError:
            pass
        except Exception as exc:
            self._status = "unavailable"
            self._last_error = str(exc)
            self._latest_frame = None
            log.debug("Native Touch Bar read loop ended", exc_info=True)
            if self._on_unavailable is not None:
                await self._on_unavailable(self._last_error)

    async def _run_cs_action(self, action: str) -> None:
        """Execute macOS hardware Control Strip actions ignored by virtual DFR HID."""
        try:
            if action == "mute":
                script = (
                    "set m to not (output muted of (get volume settings))\n"
                    "set volume output muted m"
                )
                await asyncio.to_thread(
                    subprocess.run, ["osascript", "-e", script],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3,
                )
            elif action == "vol_up":
                script = (
                    "set v to output volume of (get volume settings)\n"
                    "set v to v + 6\n"
                    "if v > 100 then set v to 100\n"
                    "set volume output muted false\n"
                    "set volume output volume v"
                )
                await asyncio.to_thread(
                    subprocess.run, ["osascript", "-e", script],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3,
                )
            elif action == "vol_down":
                script = (
                    "set v to output volume of (get volume settings)\n"
                    "set v to v - 6\n"
                    "if v < 0 then set v to 0\n"
                    "set volume output muted false\n"
                    "set volume output volume v"
                )
                await asyncio.to_thread(
                    subprocess.run, ["osascript", "-e", script],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3,
                )
            elif action in ("media_play_pause", "media_prev", "media_next"):
                from app.desk_hub import media as desk_media
                mapped = {
                    "media_play_pause": "play_pause",
                    "media_prev": "prev",
                    "media_next": "next",
                }[action]
                await asyncio.to_thread(desk_media, mapped)
            elif action == "bright_up":
                await asyncio.to_thread(
                    subprocess.run,
                    ["osascript", "-e", 'tell application "System Events" to key code 144'],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3,
                )
            elif action == "bright_down":
                await asyncio.to_thread(
                    subprocess.run,
                    ["osascript", "-e", 'tell application "System Events" to key code 145'],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=3,
                )
        except Exception:
            log.debug("Control Strip fallback action %s failed", action, exc_info=True)

    async def post_touch(self, phase: str, x: float, y: float) -> bool:
        if self._proc is None or self._proc.stdin is None or self._proc.returncode is not None:
            return False
        if phase not in ("down", "move", "up"):
            return False
        try:
            fx = float(x)
            fy = float(y)
        except (TypeError, ValueError):
            return False
        if not (math.isfinite(fx) and math.isfinite(fy)):
            return False
        if fx < 0.0 or fx > 1.0 or fy < 0.0 or fy > 1.0:
            return False
        try:
            payload = json.dumps({"phase": phase, "x": fx, "y": fy}) + "\n"
            self._proc.stdin.write(payload.encode("utf-8"))
            await self._proc.stdin.drain()
            return True
        except Exception:
            return False
