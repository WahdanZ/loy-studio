#!/usr/bin/env python3
"""
Track 02 — Deterministic 64x64 native LED work-mode & status GIF generator.

Generates calm, true-black (#000000) looping GIFs using the approved Track 01
shared LOY Design Language palette and unified bitmap fonts (`app/pixel_design.py`).
Preserves all existing catalog filenames in `gifs/` so saved favorites, schedules,
and `sceneLedMap` entries stay 100% compatible.
"""
from __future__ import annotations

import math
import sys
from pathlib import Path
from typing import List, Tuple

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from app.pixel_design import (
    RGB,
    draw_pixel_circle,
    draw_pixel_line,
    draw_text_3x5,
    draw_text_5x7,
    led_palette,
)

OUT_DIR = ROOT / "gifs"
SIZE = 64
PAL = led_palette("dark")
PAL_NIGHT = led_palette("red_night")


def _blend(a: RGB, b: RGB, t: float) -> RGB:
    return tuple(max(0, min(255, int(round(a[i] + (b[i] - a[i]) * t)))) for i in range(3))


def save_gif(frames: List[Image.Image], filename: str, duration_ms: int = 120) -> Path:
    path = OUT_DIR / filename
    pal_frames = [
        f.convert("P", palette=Image.Palette.ADAPTIVE, colors=32, dither=Image.Dither.NONE)
        for f in frames
    ]
    pal_frames[0].save(
        path,
        format="GIF",
        save_all=True,
        append_images=pal_frames[1:],
        duration=duration_ms,
        loop=0,
        disposal=2,
        optimize=True,
    )
    return path


def gen_deep_focus() -> List[Image.Image]:
    """09_mode_deep_focus.gif — Calm blue concentric target ring on #000000."""
    frames = []
    n = 16
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        t = f / n
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * t)
        draw_pixel_circle(im, 32, 26, 20, PAL["track"], ring_width=2)
        # Calm orbiting progress arc
        start_deg = int(t * 360)
        for deg in range(0, 220, 4):
            a = math.radians(start_deg + deg - 90)
            col = PAL["blue"] if deg > 120 else _blend(PAL["track"], PAL["blue"], deg / 120.0)
            x, y = round(32 + 19 * math.cos(a)), round(26 + 19 * math.sin(a))
            if 0 <= x < SIZE - 1 and 0 <= y < SIZE - 1:
                im.putpixel((x, y), col)
                im.putpixel((x + 1, y), col)
        draw_pixel_circle(im, 32, 26, 9, _blend(PAL["track"], PAL["blue"], 0.4 + 0.4 * pulse), ring_width=2)
        draw_pixel_circle(im, 32, 26, 3, PAL["fg"])
        draw_text_5x7(im, "FOCUS", 52, PAL["blue"], center=True)
        frames.append(im)
    return frames


def gen_coding() -> List[Image.Image]:
    """10_mode_coding.gif — Crisp green </> code brackets + CODING on #000000."""
    frames = []
    n = 16
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        g_main = _blend((38, 128, 92), PAL["green"], 0.55 + 0.45 * pulse)
        g_slash = PAL["green"] if (f % 8) < 5 else _blend((38, 128, 92), PAL["green"], 0.5)
        # Left bracket <
        draw_pixel_line(im, 21, 13, 9, 25, g_main, width=3)
        draw_pixel_line(im, 9, 25, 21, 37, g_main, width=3)
        # Right bracket >
        draw_pixel_line(im, 43, 13, 55, 25, g_main, width=3)
        draw_pixel_line(im, 55, 25, 43, 37, g_main, width=3)
        # Center slash /
        draw_pixel_line(im, 36, 10, 28, 40, g_slash, width=3)
        draw_text_3x5(im, "CODING", 49, PAL["fg"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_on_air() -> List[Image.Image]:
    """11_mode_on_air_meeting.gif — Clean red broadcast dot + ON AIR on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        ring_col = _blend((52, 16, 15), PAL["red"], 0.25 + 0.75 * pulse)
        draw_pixel_circle(im, 32, 17, 13, ring_col, ring_width=1)
        draw_pixel_circle(im, 32, 17, 8, PAL["red"])
        draw_text_3x5(im, "ON", 33, PAL["fg"], scale=2, center=True)
        draw_text_3x5(im, "AIR", 47, PAL["red"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_dnd() -> List[Image.Image]:
    """12_mode_do_not_disturb.gif — Bold red no-entry circle + DND on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        col = _blend((120, 32, 28), PAL["red"], 0.5 + 0.5 * pulse)
        draw_pixel_circle(im, 32, 24, 16, col, ring_width=4)
        d.rectangle([22, 22, 42, 26], fill=PAL["fg"])
        draw_text_3x5(im, "DND", 48, PAL["fg"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_coffee_break() -> List[Image.Image]:
    """13_mode_coffee_break.gif — Warm amber steaming cup + BREAK on #000000."""
    frames = []
    n = 16
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        # Cup body + rounded base
        d.rectangle([17, 22, 42, 37], fill=PAL["amber"])
        d.rectangle([21, 38, 38, 43], fill=PAL["amber"])
        # Handle
        draw_pixel_line(im, 43, 25, 49, 25, PAL["amber"], width=3)
        draw_pixel_line(im, 49, 25, 49, 34, PAL["amber"], width=3)
        draw_pixel_line(im, 49, 34, 43, 34, PAL["amber"], width=3)
        # Saucer
        d.rectangle([13, 46, 47, 47], fill=PAL["muted"])
        # Gentle rising steam wisps
        shift = int(round(math.sin(2 * math.pi * (f / n)) * 2))
        draw_pixel_line(im, 23, 18, 25 + shift, 9, PAL["muted"], width=2)
        draw_pixel_line(im, 33, 18, 35 - shift, 9, PAL["muted"], width=2)
        draw_text_5x7(im, "BREAK", 53, PAL["fg"], center=True)
        frames.append(im)
    return frames


def gen_away() -> List[Image.Image]:
    """17_mode_away_brb.gif — Calm slate exit door + arrow + AWAY on #000000."""
    frames = []
    n = 14
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        dx = int(round(math.sin(2 * math.pi * (f / n)) * 2))
        d.rectangle([16, 10, 35, 39], outline=PAL["slate"], width=2)
        d.rectangle([34, 18, 36, 31], fill=(0, 0, 0))
        ax = 45 + dx
        draw_pixel_line(im, 25, 25, ax, 25, PAL["fg"], width=2)
        draw_pixel_line(im, ax - 5, 20, ax, 25, PAL["fg"], width=2)
        draw_pixel_line(im, ax - 5, 30, ax, 25, PAL["fg"], width=2)
        draw_text_3x5(im, "AWAY", 49, PAL["slate"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_done_offline() -> List[Image.Image]:
    """18_mode_done_offline.gif — Calm slate crescent + DONE on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        col = _blend(PAL["muted"], PAL["fg"], 0.35 + 0.35 * pulse)
        draw_pixel_circle(im, 30, 23, 13, col)
        draw_pixel_circle(im, 36, 19, 12, (0, 0, 0))
        draw_text_5x7(im, "DONE", 48, PAL["slate"], center=True)
        frames.append(im)
    return frames


def gen_sleep_red_night() -> List[Image.Image]:
    """22_mode_sleep.gif — Strict zero-blue/zero-white Red Night crescent on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        mc = _blend(PAL_NIGHT["muted"], PAL_NIGHT["fg"], 0.55 + 0.45 * pulse)
        draw_pixel_circle(im, 30, 22, 13, mc)
        draw_pixel_circle(im, 36, 18, 12, (0, 0, 0))
        draw_text_3x5(im, "NIGHT", 47, PAL_NIGHT["fg"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_build_failed() -> List[Image.Image]:
    """28_mode_build_failed.gif — Borderless red X circle + FAILED on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        ring = _blend((88, 24, 22), PAL["red"], 0.45 + 0.55 * pulse)
        draw_pixel_circle(im, 32, 23, 16, ring, ring_width=2)
        draw_pixel_line(im, 24, 15, 40, 31, PAL["red"], width=3)
        draw_pixel_line(im, 40, 15, 24, 31, PAL["red"], width=3)
        draw_text_3x5(im, "BUILD", 45, PAL["muted"], scale=1, center=True)
        draw_text_5x7(im, "FAILED", 53, PAL["red"], center=True)
        frames.append(im)
    return frames


GENERATORS = [
    ("09_mode_deep_focus.gif", gen_deep_focus, 110),
    ("10_mode_coding.gif", gen_coding, 120),
    ("11_mode_on_air_meeting.gif", gen_on_air, 120),
    ("12_mode_do_not_disturb.gif", gen_dnd, 120),
    ("13_mode_coffee_break.gif", gen_coffee_break, 120),
    ("17_mode_away_brb.gif", gen_away, 120),
    ("18_mode_done_offline.gif", gen_done_offline, 140),
    ("22_mode_sleep.gif", gen_sleep_red_night, 150),
    ("28_mode_build_failed.gif", gen_build_failed, 110),
]


def main() -> None:
    for fn, gen, dur in GENERATORS:
        frames = gen()
        p = save_gif(frames, fn, duration_ms=dur)
        print(f"Generated {fn}: {len(frames)}f {dur}ms {p.stat().st_size} bytes")


if __name__ == "__main__":
    main()
