"""
The one LED policy: who may put what on the 64x64 panel, and in which order.

Everything that drives the panel automatically asks this module. Uploads themselves still
go through `present_program()` (live Flash Slots 1/2) or `_flash_temporary_gif()` (RAM
alert Slot 3) in `app/server.py`.

Layers, highest first:

  1. ALERT     Short attention events: desk alerts, developer test results, meeting-soon,
               hydration, webhooks, the recording indicator. Always RAM Slot 3 with a restore,
               so whatever the lower layers showed comes back by itself (including the screen
               being off). This is the ONLY transient path. Desk alerts stay quiet in Night.
  2. MANUAL    Something the user put on the panel (GIF, canvas, text, clock, Pixel Studio
               push). Holds until the desk scene changes or the user resumes automatic.
  3. SCENE     The Desk OS scene: Night turns the screen off; otherwise a custom per-scene
               GIF wins, then (with the Pixel Display enabled) the scene's Pixel Studio mode
               (SCENE_PIXEL_MODES; Coding shows the chosen base clock as a ticking RTC
               program), then the scene's legacy mode GIF.
  4. RULE      Mac time-of-day schedule rules, One-Tap Auto-Cycle and legacy context
               switching (ON AIR, BRB, coding app). They step aside while a desk rule is active.
  5. REFRESH   Automatic weather / calendar / transit clocks. They run on the panel's own
               RTC, so the time stays right without uploads; refreshes only redraw their
               background when the data changes (`present_program(content_key=...)`).
               While layers 2-3 own the panel they only refresh a clock that is already
               on screen; they never replace other content.

A desk scene upload that fails while the panel is connected is retried (`ScenePending`),
the same way a scene missed while disconnected is replayed on reconnect. Every scene change and
every manual upload bumps the LED ownership generation; a retry only uploads while its
generation is still current (checked again under `state.lock`), so a stale scene never
overwrites a newer scene or a manual selection.
"""
from __future__ import annotations

import time
from dataclasses import dataclass
from typing import Any, Dict, Mapping, Optional, Tuple

from app.pixel_display.renderer import PIXEL_MODE_CATALOG, TIME_BAKED_MODES

# Desk scene -> legacy mode GIF id (Desk OS "mode" or the scene id itself).
DESK_MODE_GIFS: Dict[str, str] = {
    "away": "17_mode_away_brb.gif",
    "coding": "10_mode_coding.gif",
    "on_air": "11_mode_on_air_meeting.gif",
    "focus": "09_mode_deep_focus.gif",
    "break": "13_mode_coffee_break.gif",
}

SCREEN_OFF = "off"

# Desk scene -> Pixel Studio mode (only modes that stay correct on the panel). BASE_CLOCK means
# the user's chosen base clock. Focus and Break keep their GIFs: their Pixel modes show a
# countdown that would freeze on the panel.
BASE_CLOCK = "@base_clock"
SCENE_PIXEL_MODES: Dict[str, str] = {
    "coding": BASE_CLOCK,
    "meeting": "mode.meeting",
    "away": "mode.away_night",
}

# Automatic clock -> the Now Playing pin it shows while on screen.
AUTO_CLOCK_PINS: Dict[str, str] = {
    "weather": "pinWxClock",
    "calendar": "pinCalClock",
    "transit": "pinTransit",
}


# Desk alert kind -> Pixel Studio mode, used when the Pixel Display is on (otherwise a text alert).
ALERT_KIND_PIXEL_MODES: Dict[str, str] = {
    "meeting_soon": "notif.meeting_soon",
    "claude": "agent.review_required",
}

# How every Pixel Studio mode reaches the panel. "automatic": an event or scene puts it there
# (`trigger`); "manual": only a Pixel Studio push (or the Coding scene's base clock); "preview":
# it would freeze a time or countdown on the panel, so it is never uploaded.
_AUTOMATIC_MODES: Dict[str, str] = {
    "dev.running": "Developer task started (alert)",
    "dev.passed": "Developer tests passed (alert)",
    "dev.failed": "Developer tests failed (alert)",
    "dev.cancelled": "Developer task cancelled (alert)",
    "agent.review_required": "Claude Code needs you (alert)",
    "notif.meeting_soon": "Meeting in 5 min or less (alert)",
    "notif.new": "Notification routed to the LED (alert)",
    "mode.recording": "Audio recording active (held alert)",
    "mode.meeting": "Meeting scene",
    "mode.away_night": "Away scene",
}


def _mode_role(mode_id: str) -> Dict[str, Optional[str]]:
    if mode_id in TIME_BAKED_MODES:
        return {"role": "preview", "trigger": None}
    if mode_id in _AUTOMATIC_MODES:
        return {"role": "automatic", "trigger": _AUTOMATIC_MODES[mode_id]}
    trigger = "Coding scene, when chosen as base clock" if mode_id.startswith("clock.") else None
    return {"role": "manual", "trigger": trigger}


PIXEL_MODE_ROLES: Dict[str, Dict[str, Optional[str]]] = {m: _mode_role(m) for m in PIXEL_MODE_CATALOG}


def alert_pixel_mode(alert: Mapping[str, Any]) -> Optional[Tuple[str, Dict[str, Any]]]:
    """The Pixel Studio mode (and its params) for a desk alert, or None for a plain text alert."""
    mode = alert.get("pixel") or ALERT_KIND_PIXEL_MODES.get(str(alert.get("kind") or ""))
    if not mode or mode not in PIXEL_MODE_CATALOG or mode in TIME_BAKED_MODES:
        return None
    params = dict(alert.get("params") or {})
    if mode == "notif.meeting_soon" and "in_minutes" not in params and isinstance(alert.get("minutes"), int):
        params["in_minutes"] = max(1, alert["minutes"])
    return mode, params


def alert_led_text(alert: Mapping[str, Any]) -> Tuple[str, str]:
    """Two short lines for a text alert: the `led` pair (desk rules) or `title`/`detail` (desk events)."""
    led = alert.get("led")
    if isinstance(led, (list, tuple)) and led:
        title, sub = (list(led) + [""])[:2]
    elif alert.get("title"):
        title, sub = alert.get("title"), alert.get("detail") or ""
    else:
        title, sub = "ALERT", ""
    return str(title)[:10], str(sub)[:10]


@dataclass(frozen=True)
class SceneTarget:
    """What a desk scene puts on the panel: a GIF file name, SCREEN_OFF, a Pixel Studio mode, or nothing."""

    content: Optional[str]
    pixel_mode: Optional[str] = None

    @property
    def screen_off(self) -> bool:
        return self.content == SCREEN_OFF


def scene_target(
    scene: Optional[str],
    scene_mode: Optional[str],
    custom_map: Mapping[str, str],
    *,
    pixel_base_clock: Optional[str] = None,
) -> SceneTarget:
    """Layer 3: the LED outcome of a desk scene. `scene_mode` is the scene's Desk OS mode (may be None);
    `pixel_base_clock` is the Pixel Studio base clock, or None while the Pixel Display is off."""
    if scene == "night":
        return SceneTarget(SCREEN_OFF)
    if not scene:
        return SceneTarget(None)
    custom = custom_map.get(scene)
    if custom:
        return SceneTarget(custom)
    if pixel_base_clock and scene in SCENE_PIXEL_MODES:
        mode = SCENE_PIXEL_MODES[scene]
        return SceneTarget(None, pixel_mode=pixel_base_clock if mode == BASE_CLOCK else mode)
    return SceneTarget(DESK_MODE_GIFS.get(scene_mode or scene))


def auto_clock_may_show(clock: str, *, active_pin: str, desk_owns_panel: bool, manual_pin: bool) -> bool:
    """Layer 5: may the automatic `clock` refresh run now?

    With nothing above it holding the panel, automatic clocks may take the panel (their
    original behaviour). While a desk scene or a manual pin owns it, they only keep their
    own clock accurate when it is the one on screen.
    """
    pin = AUTO_CLOCK_PINS[clock]
    if active_pin == pin:
        return True
    return not (desk_owns_panel or manual_pin)


class SceneSuperseded(Exception):
    """A desk scene upload was abandoned because a newer scene or a manual upload took over."""


class ScenePending:
    """A desk scene the panel still has to show: missed while disconnected, or a failed upload.

    `prev` is what the panel last showed (kept from the first miss), `scene` the latest wish.
    Retries back off from 15 s to 5 min so a broken panel is not hammered.

    `generation` is the LED ownership generation: `bump()` on every new scene wish and every
    manual upload. A pending entry remembers the generation it belongs to and is stale once
    the generation moves on.
    """

    MIN_BACKOFF_S = 15.0
    MAX_BACKOFF_S = 300.0

    def __init__(self, clock=time.monotonic) -> None:
        self._clock = clock
        self.scene: Optional[str] = None
        self.prev: Optional[str] = None
        self.active = False
        self.generation = 0
        self.pending_generation = 0
        self._failures = 0
        self._next_try = 0.0

    def bump(self) -> int:
        """A new owner (scene change or manual upload): every older pending scene is now stale."""
        self.generation += 1
        return self.generation

    def is_current(self, generation: int) -> bool:
        return generation == self.generation

    def remember(self, scene: Optional[str], prev: Optional[str], generation: Optional[int] = None) -> None:
        if not self.active:
            self.prev = prev
            self.active = True
        self.scene = scene
        self.pending_generation = self.generation if generation is None else generation

    def failed(self) -> None:
        self._failures += 1
        delay = min(self.MAX_BACKOFF_S, self.MIN_BACKOFF_S * (2 ** (self._failures - 1)))
        self._next_try = self._clock() + delay

    def due(self) -> bool:
        return self.active and self._clock() >= self._next_try

    def take(self) -> Optional[Dict[str, Optional[str]]]:
        """Hand out the pending scene to try now (it stays pending until `clear()`)."""
        if not self.active:
            return None
        return {"scene": self.scene, "prev": self.prev, "generation": self.pending_generation}

    def clear(self) -> None:
        self.scene = self.prev = None
        self.active = False
        self.pending_generation = 0
        self._failures = 0
        self._next_try = 0.0
