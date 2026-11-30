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


def gen_pomodoro() -> List[Image.Image]:
    """14_mode_pomodoro.gif — Red sprint ring + calm pulsing center + FLOW on #000000."""
    frames = []
    n = 16
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        t = f / n
        draw_pixel_circle(im, 32, 25, 19, PAL["track"], ring_width=2)
        sweep = int(90 + 250 * t)
        for deg in range(0, sweep, 4):
            a = math.radians(deg - 90)
            x, y = round(32 + 18 * math.cos(a)), round(25 + 18 * math.sin(a))
            if 0 <= x < SIZE - 1 and 0 <= y < SIZE - 1:
                im.putpixel((x, y), PAL["red"])
                im.putpixel((x + 1, y), PAL["red"])
        draw_pixel_circle(im, 32, 25, 8, PAL["red"])
        draw_pixel_line(im, 32, 14, 32, 18, PAL["green"], width=2)
        draw_pixel_line(im, 30, 15, 34, 15, PAL["green"], width=1)
        draw_text_5x7(im, "FLOW", 52, PAL["fg"], center=True)
        frames.append(im)
    return frames


def gen_gaming() -> List[Image.Image]:
    """15_mode_gaming_chill.gif — Clean purple gamepad + PLAY on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        body = _blend((105, 88, 155), PAL["purple"], 0.6 + 0.4 * pulse)
        d.rounded_rectangle([12, 17, 52, 37], radius=8, outline=body, width=2)
        # D-pad left
        d.rectangle([19, 25, 27, 29], fill=PAL["blue"])
        d.rectangle([21, 23, 25, 31], fill=PAL["blue"])
        # Action buttons right
        draw_pixel_circle(im, 41, 24, 2, PAL["green"] if f % 4 < 2 else PAL["fg"])
        draw_pixel_circle(im, 45, 29, 2, PAL["amber"] if f % 4 >= 2 else PAL["fg"])
        draw_text_5x7(im, "PLAY", 49, PAL["purple"], center=True)
        frames.append(im)
    return frames


def gen_music_vibe() -> List[Image.Image]:
    """16_mode_music_vibe.gif — Clean headphones + Track 01 EQ bars + VIBE on #000000."""
    frames = []
    n = 14
    bar_cols = [PAL["blue"], PAL["green"], PAL["purple"], PAL["amber"]]
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        # Headphone band
        d.arc([14, 9, 50, 41], start=180, end=360, fill=PAL["fg_secondary"], width=3)
        d.rounded_rectangle([11, 23, 17, 36], radius=2, fill=PAL["purple"])
        d.rounded_rectangle([47, 23, 53, 36], radius=2, fill=PAL["purple"])
        # 4 calm EQ bars inside
        for i in range(4):
            h = 4 + int(round((0.5 + 0.5 * math.sin(2 * math.pi * (f / n) + i * 1.4)) * 12))
            bx = 22 + i * 5
            d.rectangle([bx, 38 - h, bx + 2, 38], fill=bar_cols[i])
        draw_text_5x7(im, "VIBE", 49, PAL["fg"], center=True)
        frames.append(im)
    return frames


def gen_lunch() -> List[Image.Image]:
    """19_mode_lunch.gif — Warm amber plate + fork/knife + LUNCH on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        draw_pixel_circle(im, 32, 25, 13, PAL["amber"], ring_width=2)
        draw_pixel_circle(im, 32, 25, 8, PAL["track"])
        # Gentle steam over plate
        dy = int(round(math.sin(2 * math.pi * (f / n)) * 1.5))
        draw_pixel_line(im, 28, 25 + dy, 30, 19 + dy, PAL["fg_secondary"], width=1)
        draw_pixel_line(im, 35, 25 - dy, 37, 19 - dy, PAL["fg_secondary"], width=1)
        # Fork (left) and knife (right)
        d.rectangle([11, 14, 12, 36], fill=PAL["fg_secondary"])
        d.rectangle([9, 14, 14, 19], fill=PAL["fg_secondary"])
        d.rectangle([51, 14, 52, 36], fill=PAL["fg_secondary"])
        d.rectangle([50, 14, 52, 23], fill=PAL["fg_secondary"])
        draw_text_5x7(im, "LUNCH", 49, PAL["amber"], center=True)
        frames.append(im)
    return frames


def gen_workout() -> List[Image.Image]:
    """20_mode_workout.gif — Crisp green dumbbell + subtle lift + WORKOUT on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        dy = int(round(math.sin(2 * math.pi * (f / n)) * 3))
        y = 25 + dy
        d.rectangle([18, y - 2, 46, y + 2], fill=PAL["fg_secondary"])
        d.rounded_rectangle([12, y - 10, 18, y + 10], radius=2, fill=PAL["green"])
        d.rounded_rectangle([8, y - 6, 11, y + 6], radius=1, fill=PAL["muted"])
        d.rounded_rectangle([46, y - 10, 52, y + 10], radius=2, fill=PAL["green"])
        d.rounded_rectangle([53, y - 6, 56, y + 6], radius=1, fill=PAL["muted"])
        draw_text_5x7(im, "WORKOUT", 50, PAL["green"], center=True)
        frames.append(im)
    return frames


def gen_reading() -> List[Image.Image]:
    """21_mode_reading.gif — Minimalist open book + calm amber reading light + READING."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        lamp = _blend((120, 86, 40), PAL["amber"], 0.5 + 0.5 * pulse)
        draw_pixel_circle(im, 32, 11, 3, lamp)
        # Open book pages
        d.rounded_rectangle([10, 20, 31, 40], radius=2, outline=PAL["fg"], width=2)
        d.rounded_rectangle([33, 20, 54, 40], radius=2, outline=PAL["fg"], width=2)
        for ly in (25, 29, 33):
            d.line([(14, ly), (27, ly)], fill=PAL["muted"])
            d.line([(37, ly), (50, ly)], fill=PAL["muted"])
        draw_text_5x7(im, "READING", 50, PAL["fg"], center=True)
        frames.append(im)
    return frames


def gen_meeting_soon() -> List[Image.Image]:
    """23_mode_meeting_soon.gif — Clean amber bell pulse + SOON on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        sx = int(round(math.sin(2 * math.pi * (f / n) * 2) * 1.5))
        draw_pixel_circle(im, 32 + sx, 22, 11, PAL["amber"])
        d.rectangle([20 + sx, 24, 44 + sx, 34], fill=PAL["amber"])
        d.rectangle([17 + sx, 32, 47 + sx, 35], fill=PAL["amber"])
        draw_pixel_circle(im, 32 - sx, 37, 3, PAL["fg"])
        draw_text_5x7(im, "SOON", 49, PAL["amber"], center=True)
        frames.append(im)
    return frames


def gen_recording() -> List[Image.Image]:
    """24_mode_recording.gif — Clean viewfinder corners + pulsing red REC dot + REC."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        # Viewfinder corner brackets
        for (x0, y0, dx, dy) in ((6, 6, 1, 1), (57, 6, -1, 1), (6, 57, 1, -1), (57, 57, -1, -1)):
            d.line([(x0, y0), (x0 + dx * 9, y0)], fill=PAL["muted"], width=2)
            d.line([(x0, y0), (x0, y0 + dy * 9)], fill=PAL["muted"], width=2)
        dot_col = _blend((90, 22, 20), PAL["red"], 0.35 + 0.65 * pulse)
        draw_pixel_circle(im, 32, 24, 9, dot_col)
        draw_text_3x5(im, "REC", 42, PAL["fg"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_out_of_office() -> List[Image.Image]:
    """25_mode_out_of_office.gif — Minimalist sunset horizon + OOO on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        sun = _blend((180, 110, 50), PAL["amber"], 0.6 + 0.4 * pulse)
        draw_pixel_circle(im, 32, 27, 12, sun)
        d.rectangle([8, 29, 56, 42], fill=(0, 0, 0))
        d.line([(8, 29), (56, 29)], fill=PAL["blue"], width=2)
        d.line([(14, 34), (50, 34)], fill=PAL["track"], width=2)
        d.line([(20, 39), (44, 39)], fill=PAL["track"], width=1)
        draw_text_3x5(im, "OOO", 48, PAL["amber"], scale=2, center=True)
        frames.append(im)
    return frames


def gen_on_my_way() -> List[Image.Image]:
    """26_mode_on_my_way.gif — Minimalist blue arrow/commute chevrons + ON MY WAY."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        for k in range(3):
            cx = 16 + k * 14
            active = (f // 4) % 3 == k
            col = PAL["blue"] if active else PAL["track"]
            draw_pixel_line(im, cx, 14, cx + 8, 24, col, width=3)
            draw_pixel_line(im, cx + 8, 24, cx, 34, col, width=3)
        draw_text_3x5(im, "ON MY WAY", 49, PAL["fg"], scale=1, center=True)
        frames.append(im)
    return frames


def gen_ship_it() -> List[Image.Image]:
    """27_mode_ship_it.gif — Crisp green/white rocket launch + SHIP IT on #000000."""
    frames = []
    n = 12
    for f in range(n):
        im = Image.new("RGB", (SIZE, SIZE), (0, 0, 0))
        d = ImageDraw.Draw(im)
        dy = int(round(math.sin(2 * math.pi * (f / n)) * 2))
        # Rocket body
        d.polygon([(32, 8 + dy), (25, 22 + dy), (39, 22 + dy)], fill=PAL["fg"])
        d.rectangle([25, 22 + dy, 39, 34 + dy], fill=PAL["fg"])
        draw_pixel_circle(im, 32, 25 + dy, 3, PAL["blue"])
        # Fins
        d.polygon([(25, 27 + dy), (19, 36 + dy), (25, 34 + dy)], fill=PAL["green"])
        d.polygon([(39, 27 + dy), (45, 36 + dy), (39, 34 + dy)], fill=PAL["green"])
        # Exhaust flame
        flen = 4 + (f % 3) * 2
        d.polygon([(28, 35 + dy), (36, 35 + dy), (32, 36 + dy + flen)], fill=PAL["amber"])
        draw_text_5x7(im, "SHIP IT", 51, PAL["green"], center=True)
        frames.append(im)
    return frames


GENERATORS = [
    ("09_mode_deep_focus.gif", gen_deep_focus, 110),
    ("10_mode_coding.gif", gen_coding, 120),
    ("11_mode_on_air_meeting.gif", gen_on_air, 120),
    ("12_mode_do_not_disturb.gif", gen_dnd, 120),
    ("13_mode_coffee_break.gif", gen_coffee_break, 120),
    ("14_mode_pomodoro.gif", gen_pomodoro, 110),
    ("15_mode_gaming_chill.gif", gen_gaming, 120),
    ("16_mode_music_vibe.gif", gen_music_vibe, 110),
    ("17_mode_away_brb.gif", gen_away, 120),
    ("18_mode_done_offline.gif", gen_done_offline, 140),
    ("19_mode_lunch.gif", gen_lunch, 130),
    ("20_mode_workout.gif", gen_workout, 110),
    ("21_mode_reading.gif", gen_reading, 140),
    ("22_mode_sleep.gif", gen_sleep_red_night, 150),
    ("23_mode_meeting_soon.gif", gen_meeting_soon, 110),
    ("24_mode_recording.gif", gen_recording, 120),
    ("25_mode_out_of_office.gif", gen_out_of_office, 140),
    ("26_mode_on_my_way.gif", gen_on_my_way, 120),
    ("27_mode_ship_it.gif", gen_ship_it, 110),
    ("28_mode_build_failed.gif", gen_build_failed, 110),
]


def main() -> None:
    for fn, gen, dur in GENERATORS:
        frames = gen()
        p = save_gif(frames, fn, duration_ms=dur)
        print(f"Generated {fn}: {len(frames)}f {dur}ms {p.stat().st_size} bytes")


if __name__ == "__main__":
    main()
