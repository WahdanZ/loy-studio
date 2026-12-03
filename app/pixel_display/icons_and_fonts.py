"""
P7 Native 64x64 Pixel Typography, Iconography & Drawing Primitives.

Extends Track 01 (app/pixel_design.py) with:
- FONT_7X11: crisp editorial numerals (0-9, :) designed natively for 64x64 LED matrices
- PIXEL_ICONS: hand-crafted integer-grid icons (weather, media, dev, AI agent, focus, alerts)
- Crisp non-anti-aliased progress bars, rings, and brightness simulation helpers
"""
from __future__ import annotations

import math
from typing import Dict, List, Optional, Tuple
from PIL import Image

from app.pixel_design import RGB

# Crisp 7x11 editorial clock numerals (8 px advance, hollow 0, clean 1-2 px strokes)
FONT_7X11: Dict[str, Tuple[str, ...]] = {
    "0": (
        ".#####.",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        ".#####.",
    ),
    "1": (
        "...##..",
        "..###..",
        ".####..",
        "...##..",
        "...##..",
        "...##..",
        "...##..",
        "...##..",
        "...##..",
        "...##..",
        ".######",
    ),
    "2": (
        ".#####.",
        "##...##",
        ".....##",
        ".....##",
        "....##.",
        "..###..",
        ".##....",
        "##.....",
        "##.....",
        "##.....",
        "#######",
    ),
    "3": (
        ".#####.",
        "##...##",
        ".....##",
        ".....##",
        "..####.",
        ".....##",
        ".....##",
        ".....##",
        ".....##",
        "##...##",
        ".#####.",
    ),
    "4": (
        "....##.",
        "...###.",
        "..####.",
        ".##.##.",
        "##..##.",
        "#######",
        "....##.",
        "....##.",
        "....##.",
        "....##.",
        "....##.",
    ),
    "5": (
        "#######",
        "##.....",
        "##.....",
        "##.....",
        "######.",
        ".....##",
        ".....##",
        ".....##",
        ".....##",
        "##...##",
        ".#####.",
    ),
    "6": (
        ".#####.",
        "##...##",
        "##.....",
        "##.....",
        "######.",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        ".#####.",
    ),
    "7": (
        "#######",
        ".....##",
        ".....##",
        "....##.",
        "...##..",
        "...##..",
        "..##...",
        "..##...",
        "..##...",
        "..##...",
        "..##...",
    ),
    "8": (
        ".#####.",
        "##...##",
        "##...##",
        "##...##",
        ".#####.",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        "##...##",
        ".#####.",
    ),
    "9": (
        ".#####.",
        "##...##",
        "##...##",
        "##...##",
        ".######",
        ".....##",
        ".....##",
        ".....##",
        ".....##",
        "##...##",
        ".#####.",
    ),
    ":": (
        "...",
        "...",
        ".#.",
        ".#.",
        "...",
        "...",
        "...",
        ".#.",
        ".#.",
        "...",
        "...",
    ),
    " ": (
        "....",
        "....",
        "....",
        "....",
        "....",
        "....",
        "....",
        "....",
        "....",
        "....",
        "....",
    ),
}

# Hand-crafted native pixel-art icons (11x11 to 13x11) for 64x64 displays
PIXEL_ICONS: Dict[str, Tuple[str, ...]] = {
    "sun": (
        ".....#.....",
        ".#...#...#.",
        "..#..#..#..",
        "....###....",
        "...#####...",
        "###.###.###",
        "...#####...",
        "....###....",
        "..#..#..#..",
        ".#...#...#.",
        ".....#.....",
    ),
    "moon": (
        "....####...",
        "..###......",
        ".###.......",
        "###........",
        "###........",
        "###........",
        "###........",
        ".###.......",
        "..####.....",
        "....#####..",
        "...........",
    ),
    "cloud": (
        "...........",
        "....####...",
        "...######..",
        ".#########.",
        "###########",
        "###########",
        ".#########.",
        "...........",
    ),
    "bell": (
        "....###....",
        "...#####...",
        "..#######..",
        "..#######..",
        "..#######..",
        ".#########.",
        "###########",
        "....###....",
        ".....#.....",
    ),
    "note": (
        "....#######",
        "....#######",
        "....#.....#",
        "....#.....#",
        "....#.....#",
        "....#...###",
        "..###..####",
        ".####..####",
        ".####...##.",
        "..##.......",
    ),
    "cup": (
        "..#..#..#..",
        "...........",
        ".########..",
        ".########.#",
        ".########.#",
        ".########.#",
        ".#########.",
        ".########..",
        "..######...",
        "###########",
    ),
    "calendar": (
        "..#.....#..",
        "###########",
        "###########",
        "#.........#",
        "#.##.##.#.#",
        "#.##.##.#.#",
        "#.........#",
        "#.##.##...#",
        "###########",
    ),
    "code": (
        ".....#.....",
        "..#..#..#..",
        ".#...#...#.",
        "#...#.....#",
        ".#..#....#.",
        "..#.#...#..",
        "....#......",
    ),
    "spark": (
        ".....#.....",
        ".....#.....",
        "..#..#..#..",
        "...#####...",
        "###########",
        "...#####...",
        "..#..#..#..",
        ".....#.....",
        ".....#.....",
    ),
}


def dim_rgb(col: RGB, factor: float) -> RGB:
    f = max(0.0, min(1.0, float(factor)))
    return (int(round(col[0] * f)), int(round(col[1] * f)), int(round(col[2] * f)))


def lerp_rgb(a: RGB, b: RGB, t: float) -> RGB:
    k = max(0.0, min(1.0, float(t)))
    return (
        int(round(a[0] + (b[0] - a[0]) * k)),
        int(round(a[1] + (b[1] - a[1]) * k)),
        int(round(a[2] + (b[2] - a[2]) * k)),
    )


def draw_text_7x11(
    img: Image.Image,
    text: str,
    y: int,
    color: RGB,
    *,
    center: bool = True,
    x: int = 2,
    spacing: int = 2,
) -> int:
    """Draw crisp native 7x11 editorial clock numerals on an RGB Pillow image."""
    s = str(text or "")
    if not s:
        return x
    widths = [len(FONT_7X11.get(ch, FONT_7X11[" "])[0]) for ch in s]
    total_w = sum(widths) + spacing * max(0, len(s) - 1)
    sx = max(0, (img.width - total_w) // 2) if center else x
    px = img.load()
    w, h = img.size
    cur_x = sx
    for ch, gw in zip(s, widths):
        glyph = FONT_7X11.get(ch, FONT_7X11[" "])
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit == "#":
                    tx, ty = cur_x + rx, y + ry
                    if 0 <= tx < w and 0 <= ty < h:
                        px[tx, ty] = color
        cur_x += gw + spacing
    return cur_x


def draw_bitmap_icon(
    img: Image.Image,
    icon_name: str,
    x: int,
    y: int,
    color: RGB,
    *,
    scale: int = 1,
) -> None:
    glyph = PIXEL_ICONS.get(icon_name)
    if not glyph:
        return
    px = img.load()
    w, h = img.size
    for ry, row in enumerate(glyph):
        for rx, bit in enumerate(row):
            if bit == "#":
                for sy in range(scale):
                    for sx in range(scale):
                        tx, ty = x + rx * scale + sx, y + ry * scale + sy
                        if 0 <= tx < w and 0 <= ty < h:
                            px[tx, ty] = color


def draw_arc_ring(
    img: Image.Image,
    cx: int,
    cy: int,
    radius: int,
    fraction: float,
    fg: RGB,
    track: RGB,
    *,
    thickness: int = 2,
) -> None:
    """Draw a crisp integer-grid progress ring starting at 12 o'clock clockwise."""
    frac = max(0.0, min(1.0, float(fraction)))
    px = img.load()
    w, h = img.size
    r_outer = radius + 0.4
    r_inner = max(0.0, radius - thickness + 0.4)
    for ty in range(max(0, cy - radius - 1), min(h, cy + radius + 2)):
        for tx in range(max(0, cx - radius - 1), min(w, cx + radius + 2)):
            dx = tx - cx
            dy = ty - cy
            dist = math.hypot(dx, dy)
            if r_inner <= dist <= r_outer:
                # Angle from 12 o'clock clockwise in [0, 1)
                ang = (math.atan2(dx, -dy) % (2 * math.pi)) / (2 * math.pi)
                px[tx, ty] = fg if ang <= frac else track


def draw_progress_bar(
    img: Image.Image,
    x: int,
    y: int,
    width: int,
    height: int,
    fraction: Optional[float],
    fg: RGB,
    track: RGB,
    *,
    frame_idx: int = 0,
) -> None:
    """Draw an honest progress bar. If fraction is None, draws a restrained indeterminate pulse."""
    px = img.load()
    iw, ih = img.size
    for ty in range(max(0, y), min(ih, y + height)):
        for tx in range(max(0, x), min(iw, x + width)):
            px[tx, ty] = track
    if fraction is not None:
        fill_w = int(round(max(0.0, min(1.0, float(fraction))) * width))
        for ty in range(max(0, y), min(ih, y + height)):
            for tx in range(max(0, x), min(iw, x + fill_w)):
                px[tx, ty] = fg
    else:
        seg_w = max(6, width // 4)
        span = max(1, width - seg_w)
        pos = int((frame_idx * 4) % (span * 2))
        if pos > span:
            pos = span * 2 - pos
        for ty in range(max(0, y), min(ih, y + height)):
            for tx in range(max(0, x + pos), min(iw, x + pos + seg_w)):
                px[tx, ty] = fg


def apply_brightness_preview(img: Image.Image, brightness_pct: int) -> Image.Image:
    """Simulate LED panel brightness (10..100%) on a preview frame without mutating source."""
    pct = max(10, min(100, int(brightness_pct)))
    if pct >= 100:
        return img.copy()
    scale = pct / 100.0
    out = img.copy()
    px = out.load()
    for y in range(out.height):
        for x in range(out.width):
            r, g, b = px[x, y]
            px[x, y] = (int(r * scale), int(g * scale), int(b * scale))
    return out
