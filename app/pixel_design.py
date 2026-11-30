"""
LOY Studio — Shared Physical 64x64 LED Design Language Primitives (Track 01).

Single source of truth for:
  - Approved semantic palettes (Dark, Day, Red Night) on true #000000 negative space
  - Unified integer-grid bitmap fonts: FONT_3X5 (full A-Z) and FONT_5X7 (hollow 0)
  - Crisp non-anti-aliased pixel drawing helpers for 64x64 host-rendered assets
"""
from __future__ import annotations

from typing import Dict, List, Optional, Tuple
from PIL import Image

RGB = Tuple[int, int, int]


def hex_to_rgb(value: str) -> RGB:
    h = value.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


# Canonical Track 01 semantic scene hex colors
SCENE_HEX: Dict[str, str] = {
    "coding": "#57D7A1",
    "meeting": "#FA574F",
    "focus": "#66B9F1",
    "break": "#EFB066",
    "away": "#60717E",
    "night": "#A52B20",
}

# Physical 64x64 LED palettes — negative space is ALWAYS #000000
LED_PALETTES: Dict[str, Dict[str, RGB]] = {
    "dark": {
        "bg": (0, 0, 0),
        "fg": hex_to_rgb("#E2E9ED"),
        "fg_secondary": hex_to_rgb("#8D9AA1"),
        "muted": hex_to_rgb("#60717E"),
        "track": hex_to_rgb("#202B31"),
        "divider": hex_to_rgb("#1B252B"),
        "blue": hex_to_rgb("#66B9F1"),
        "green": hex_to_rgb("#57D7A1"),
        "red": hex_to_rgb("#FA574F"),
        "amber": hex_to_rgb("#EFB066"),
        "purple": hex_to_rgb("#AB96E5"),
        "slate": hex_to_rgb("#60717E"),
        "night": hex_to_rgb("#A52B20"),
    },
    "day": {
        "bg": (0, 0, 0),
        "fg": hex_to_rgb("#FFF4DC"),
        "fg_secondary": hex_to_rgb("#B2BEC5"),
        "muted": hex_to_rgb("#8D9AA1"),
        "track": hex_to_rgb("#26333A"),
        "divider": hex_to_rgb("#222E35"),
        "blue": hex_to_rgb("#66B9F1"),
        "green": hex_to_rgb("#57D7A1"),
        "red": hex_to_rgb("#FA574F"),
        "amber": hex_to_rgb("#EFB066"),
        "purple": hex_to_rgb("#AB96E5"),
        "slate": hex_to_rgb("#8D9AA1"),
        "night": hex_to_rgb("#A52B20"),
    },
    "red_night": {
        "bg": (0, 0, 0),
        "fg": hex_to_rgb("#A52B20"),
        "fg_secondary": hex_to_rgb("#7A231A"),
        "muted": hex_to_rgb("#542018"),
        "track": hex_to_rgb("#2E100D"),
        "divider": hex_to_rgb("#240C09"),
        "blue": hex_to_rgb("#9E281F"),
        "green": hex_to_rgb("#A92A1F"),
        "red": hex_to_rgb("#C7372C"),
        "amber": hex_to_rgb("#9D291E"),
        "purple": hex_to_rgb("#6B2019"),
        "slate": hex_to_rgb("#542018"),
        "night": hex_to_rgb("#A52B20"),
    },
}


def led_palette(appearance: str = "dark") -> Dict[str, RGB]:
    return LED_PALETTES.get(appearance, LED_PALETTES["dark"])


# Full 3x5 bitmap font (4 px advance; 15 chars fit safely within 2 px margins on 64 px)
FONT_3X5: Dict[str, Tuple[str, ...]] = {
    "A": ("010", "101", "111", "101", "101"),
    "B": ("110", "101", "110", "101", "110"),
    "C": ("011", "100", "100", "100", "011"),
    "D": ("110", "101", "101", "101", "110"),
    "E": ("111", "100", "110", "100", "111"),
    "F": ("111", "100", "110", "100", "100"),
    "G": ("011", "100", "101", "101", "011"),
    "H": ("101", "101", "111", "101", "101"),
    "I": ("111", "010", "010", "010", "111"),
    "J": ("001", "001", "001", "101", "010"),
    "K": ("101", "101", "110", "101", "101"),
    "L": ("100", "100", "100", "100", "111"),
    "M": ("101", "111", "111", "101", "101"),
    "N": ("110", "101", "101", "101", "101"),
    "O": ("010", "101", "101", "101", "010"),
    "P": ("110", "101", "110", "100", "100"),
    "Q": ("010", "101", "101", "110", "011"),
    "R": ("110", "101", "110", "101", "101"),
    "S": ("011", "100", "010", "001", "110"),
    "T": ("111", "010", "010", "010", "010"),
    "U": ("101", "101", "101", "101", "111"),
    "V": ("101", "101", "101", "101", "010"),
    "W": ("101", "101", "111", "111", "101"),
    "X": ("101", "101", "010", "101", "101"),
    "Y": ("101", "101", "010", "010", "010"),
    "Z": ("111", "001", "010", "100", "111"),
    "0": ("111", "101", "101", "101", "111"),
    "1": ("010", "110", "010", "010", "111"),
    "2": ("111", "001", "111", "100", "111"),
    "3": ("111", "001", "111", "001", "111"),
    "4": ("101", "101", "111", "001", "001"),
    "5": ("111", "100", "111", "001", "111"),
    "6": ("111", "100", "111", "101", "111"),
    "7": ("111", "001", "001", "010", "010"),
    "8": ("111", "101", "111", "101", "111"),
    "9": ("111", "101", "111", "001", "111"),
    ":": ("000", "010", "000", "010", "000"),
    "-": ("000", "000", "111", "000", "000"),
    ".": ("000", "000", "000", "000", "010"),
    "/": ("001", "001", "010", "100", "100"),
    "+": ("000", "010", "111", "010", "000"),
    "!": ("010", "010", "010", "000", "010"),
    "?": ("110", "001", "010", "000", "010"),
    "°": ("010", "101", "010", "000", "000"),
    "%": ("101", "001", "010", "100", "101"),
    "(": ("010", "100", "100", "100", "010"),
    ")": ("010", "001", "001", "001", "010"),
    "<": ("001", "010", "100", "010", "001"),
    ">": ("100", "010", "001", "010", "100"),
    " ": ("000", "000", "000", "000", "000"),
}

# Unified 5x7 bitmap font (6 px advance; hollow 0 matching Track 01 / Pixel Clock Prototype)
FONT_5X7: Dict[str, List[str]] = {
    "A": [".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "B": ["####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."],
    "C": [".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."],
    "D": ["####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."],
    "E": ["#####", "#....", "#....", "####.", "#....", "#....", "#####"],
    "F": ["#####", "#....", "#....", "####.", "#....", "#....", "#...."],
    "G": [".###.", "#...#", "#....", "#..##", "#...#", "#...#", ".###."],
    "H": ["#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "I": [".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."],
    "J": ["..###", "...#.", "...#.", "...#.", "#..#.", "#..#.", ".##.."],
    "K": ["#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"],
    "L": ["#....", "#....", "#....", "#....", "#....", "#....", "#####"],
    "M": ["#...#", "##.##", "#.#.#", "#...#", "#...#", "#...#", "#...#"],
    "N": ["#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#"],
    "O": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "P": ["####.", "#...#", "#...#", "####.", "#....", "#....", "#...."],
    "Q": [".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"],
    "R": ["####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"],
    "S": [".####", "#....", "#....", ".###.", "....#", "....#", "####."],
    "T": ["#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."],
    "U": ["#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "V": ["#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."],
    "W": ["#...#", "#...#", "#...#", "#...#", "#.#.#", "##.##", "#...#"],
    "X": ["#...#", ".#.#.", "..#..", "..#..", "..#..", ".#.#.", "#...#"],
    "Y": ["#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."],
    "Z": ["#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"],
    "0": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "1": ["..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."],
    "2": [".###.", "#...#", "....#", "..##.", ".#...", "#....", "#####"],
    "3": [".###.", "#...#", "....#", "..##.", "....#", "#...#", ".###."],
    "4": ["...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."],
    "5": ["#####", "#....", "####.", "....#", "....#", "#...#", ".###."],
    "6": [".###.", "#....", "####.", "#...#", "#...#", "#...#", ".###."],
    "7": ["#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."],
    "8": [".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."],
    "9": [".###.", "#...#", "#...#", ".####", "....#", "#...#", ".###."],
    ":": [".....", "..#..", "..#..", ".....", "..#..", "..#..", "....."],
    "-": [".....", ".....", ".....", ".###.", ".....", ".....", "....."],
    "+": [".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."],
    "!": ["..#..", "..#..", "..#..", "..#..", "..#..", ".....", "..#.."],
    "?": [".###.", "#...#", "....#", "..##.", "..#..", ".....", "..#.."],
    ".": [".....", ".....", ".....", ".....", ".....", ".....", "..#.."],
    "%": ["##..#", "##.#.", "..#..", "..#..", ".#.##", "#..##", "....."],
    "°": [".##..", "#..#.", "#..#.", ".##..", ".....", ".....", "....."],
    "<": ["...#.", "..#..", ".#...", "#....", ".#...", "..#..", "...#."],
    ">": [".#...", "..#..", "...#.", "....#", "...#.", "..#..", ".#..."],
    "/": ["....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...."],
    " ": [".....", ".....", ".....", ".....", ".....", ".....", "....."],
}


def draw_text_3x5(
    img: Image.Image,
    text: str,
    y: int,
    color: RGB,
    *,
    scale: int = 1,
    center: bool = True,
    x: int = 2,
) -> int:
    """Draw integer-scaled 3x5 text on an RGB Pillow image. Returns ending x."""
    s = str(text or "").upper()
    if not s:
        return x
    adv = 4 * scale
    total_w = len(s) * adv - scale
    sx = max(0, (img.width - total_w) // 2) if center else x
    px = img.load()
    w, h = img.size
    for idx, ch in enumerate(s):
        glyph = FONT_3X5.get(ch, FONT_3X5[" "])
        gx = sx + idx * adv
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit == "1":
                    for sy in range(scale):
                        for sx2 in range(scale):
                            tx, ty = gx + rx * scale + sx2, y + ry * scale + sy
                            if 0 <= tx < w and 0 <= ty < h:
                                px[tx, ty] = color
    return sx + total_w


def draw_text_5x7(
    img: Image.Image,
    text: str,
    y: int,
    color: RGB,
    *,
    scale: int = 1,
    center: bool = True,
    x: int = 2,
    max_chars: Optional[int] = None,
) -> int:
    """Draw integer-scaled 5x7 text on an RGB Pillow image. Returns ending x."""
    s = str(text or "").upper()
    if max_chars is not None:
        s = s[:max_chars]
    if not s:
        return x
    adv = 6 * scale
    total_w = len(s) * adv - scale
    sx = max(1, (img.width - total_w) // 2) if center else x
    px = img.load()
    w, h = img.size
    for idx, ch in enumerate(s):
        glyph = FONT_5X7.get(ch, FONT_5X7[" "])
        gx = sx + idx * adv
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit == "#":
                    for sy in range(scale):
                        for sx2 in range(scale):
                            tx, ty = gx + rx * scale + sx2, y + ry * scale + sy
                            if 0 <= tx < w and 0 <= ty < h:
                                px[tx, ty] = color
    return sx + total_w


def draw_pixel_line(img: Image.Image, x0: int, y0: int, x1: int, y1: int, color: RGB, width: int = 1) -> None:
    """Bresenham integer pixel line with square brush (zero anti-aliasing)."""
    px = img.load()
    w, h = img.size
    dx, dy = abs(x1 - x0), -abs(y1 - y0)
    sx = 1 if x0 < x1 else -1
    sy = 1 if y0 < y1 else -1
    err = dx + dy
    half = width // 2
    while True:
        for oy in range(width):
            for ox in range(width):
                tx, ty = x0 - half + ox, y0 - half + oy
                if 0 <= tx < w and 0 <= ty < h:
                    px[tx, ty] = color
        if x0 == x1 and y0 == y1:
            break
        e2 = 2 * err
        if e2 >= dy:
            err += dy
            x0 += sx
        if e2 <= dx:
            err += dx
            y0 += sy


def draw_pixel_circle(img: Image.Image, cx: int, cy: int, r: int, color: RGB, ring_width: int = 0) -> None:
    """Draw a filled disc (ring_width=0) or integer-grid ring on an RGB image."""
    px = img.load()
    w, h = img.size
    r2 = r * r
    inner2 = (r - ring_width) ** 2 if ring_width > 0 else -1
    for y in range(max(0, cy - r), min(h, cy + r + 1)):
        for x in range(max(0, cx - r), min(w, cx + r + 1)):
            d2 = (x - cx) ** 2 + (y - cy) ** 2
            if d2 <= r2 and (ring_width <= 0 or d2 >= inner2):
                px[x, y] = color
