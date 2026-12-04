"""
Pixel clock rendering: custom clock frames, hardware clock shapes and previews, RTC clock regions.
"""
import datetime
import io
import math
from typing import Any, Dict, List, Optional

from PIL import Image, ImageDraw

from app.pixel_design import FONT_3X5 as _FONT_3X5
from protocol import encode_ystp01

def _draw_pixel_text(
    img: Image.Image, text: str, x: int, y: int, color: tuple[int, int, int], scale: int = 1
) -> None:
    px = img.load()
    w, h = img.size
    cx = x
    for ch in text.upper():
        glyph = _FONT_3X5.get(ch, _FONT_3X5[" "])
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit == "1":
                    for sy in range(scale):
                        for sx in range(scale):
                            tx, ty = cx + rx * scale + sx, y + ry * scale + sy
                            if 0 <= tx < w and 0 <= ty < h:
                                px[tx, ty] = color
        cx += 4 * scale


def _draw_centered_text(
    img: Image.Image, text: str, y: int, color: tuple[int, int, int], scale: int = 1
) -> None:
    w = img.size[0]
    tw = (len(text) * 4 - 1) * scale
    _draw_pixel_text(img, text, max(0, (w - tw) // 2), y, color, scale=scale)


def _render_custom_clock_frames(
    width: int,
    height: int,
    *,
    design: str = "digital",
    fg: tuple[int, int, int] = (5, 217, 232),
    accent: tuple[int, int, int] = (255, 42, 109),
    bg: tuple[int, int, int] = (0, 0, 0),
    use_12h: bool = False,
    blink_colon: bool = True,
) -> List[bytes]:
    now = datetime.datetime.now()
    hour = now.hour % 12 or 12 if use_12h else now.hour
    ampm = "PM" if now.hour >= 12 else "AM"
    minute = now.minute
    second = now.second
    weekday = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"][now.weekday()]
    dim_fg = (max(15, fg[0] // 4), max(15, fg[1] // 4), max(15, fg[2] // 4))

    no_blink = design in ("analog", "analog_round", "analog_square", "binary_bcd")
    frame_states = [True, False] if (blink_colon and not no_blink) else [True]
    frames_out: List[bytes] = []

    for colon_on in frame_states:
        img = Image.new("RGB", (width, height), bg)
        draw = ImageDraw.Draw(img)
        sep = ":" if colon_on else " "

        if design in ("analog", "analog_round"):
            cx, cy = width // 2, height // 2
            radius = max(4, min(width, height) // 2 - 2)
            draw.ellipse([cx - radius, cy - radius, cx + radius, cy + radius], outline=fg)
            for i in range(12):
                ang = math.radians(i * 30 - 90)
                r_in = radius - (3 if i % 3 == 0 else 2)
                x0, y0 = int(round(cx + r_in * math.cos(ang))), int(round(cy + r_in * math.sin(ang)))
                x1, y1 = int(round(cx + (radius - 1) * math.cos(ang))), int(round(cy + (radius - 1) * math.sin(ang)))
                draw.line([(x0, y0), (x1, y1)], fill=accent if i % 3 == 0 else fg)
            h_ang = math.radians(((hour % 12) + minute / 60.0) * 30 - 90)
            m_ang = math.radians(minute * 6 - 90)
            s_ang = math.radians(second * 6 - 90)
            draw.line([(cx, cy), (int(cx + radius * 0.48 * math.cos(h_ang)), int(cy + radius * 0.48 * math.sin(h_ang)))], fill=fg, width=2 if width >= 48 else 1)
            draw.line([(cx, cy), (int(cx + radius * 0.72 * math.cos(m_ang)), int(cy + radius * 0.72 * math.sin(m_ang)))], fill=(255, 255, 255))
            draw.line([(cx, cy), (int(cx + radius * 0.80 * math.cos(s_ang)), int(cy + radius * 0.80 * math.sin(s_ang)))], fill=accent)
            draw.rectangle([cx - 1, cy - 1, cx + 1, cy + 1], fill=(255, 255, 255))

        elif design == "analog_square":
            pad = 2
            draw.rounded_rectangle([pad, pad, width - 1 - pad, height - 1 - pad], radius=max(3, width // 8), outline=fg, width=1)
            cx, cy = width // 2, height // 2
            r = min(width, height) // 2 - 4
            for i in range(12):
                ang = math.radians(i * 30 - 90)
                tx = int(round(cx + r * math.cos(ang)))
                ty = int(round(cy + r * math.sin(ang)))
                if 0 <= tx < width and 0 <= ty < height:
                    img.putpixel((tx, ty), accent if i % 3 == 0 else fg)
            if width >= 48:
                _draw_pixel_text(img, f"{now.day:02d}", cx + r // 2 - 4, cy - 2, accent, scale=1)
            h_ang = math.radians(((hour % 12) + minute / 60.0) * 30 - 90)
            m_ang = math.radians(minute * 6 - 90)
            s_ang = math.radians(second * 6 - 90)
            draw.line([(cx, cy), (int(cx + r * 0.50 * math.cos(h_ang)), int(cy + r * 0.50 * math.sin(h_ang)))], fill=fg, width=2 if width >= 48 else 1)
            draw.line([(cx, cy), (int(cx + r * 0.75 * math.cos(m_ang)), int(cy + r * 0.75 * math.sin(m_ang)))], fill=(255, 255, 255))
            draw.line([(cx, cy), (int(cx + r * 0.82 * math.cos(s_ang)), int(cy + r * 0.82 * math.sin(s_ang)))], fill=accent)
            draw.rectangle([cx - 1, cy - 1, cx + 1, cy + 1], fill=(255, 255, 255))

        elif design == "stacked_big":
            # Giant 2-row HH over MM filling 64x64
            sc = 4 if (width >= 64 and height >= 64) else (2 if width >= 32 else 1)
            row_h = 5 * sc
            gap = max(2, (height - 2 * row_h) // 3)
            _draw_centered_text(img, f"{hour:02d}", gap, fg, scale=sc)
            _draw_centered_text(img, f"{minute:02d}", gap * 2 + row_h, accent, scale=sc)
            if colon_on and width >= 32:
                draw.rectangle([width - 4, height // 2 - 1, width - 2, height // 2 + 1], fill=(255, 255, 255))

        elif design == "neon_ring":
            # Circular glowing seconds ring with digital time inside
            cx, cy = width // 2, height // 2
            r = min(width, height) // 2 - 2
            draw.ellipse([cx - r, cy - r, cx + r, cy + r], outline=dim_fg, width=2 if width >= 48 else 1)
            end_deg = -90 + int((second / 60.0) * 360)
            draw.arc([cx - r, cy - r, cx + r, cy + r], start=-90, end=max(-85, end_deg), fill=accent, width=2 if width >= 48 else 1)
            sc = 2 if width >= 56 else 1
            _draw_centered_text(img, f"{hour:02d}{sep}{minute:02d}", cy - (5 * sc) // 2 - (3 if width >= 48 else 0), fg, scale=sc)
            if width >= 48:
                _draw_centered_text(img, f"{now.month:02d}/{now.day:02d}", cy + (5 * sc) // 2 + 2, accent, scale=1)

        elif design == "flip_card":
            # Retro split-flap flip clock cards for HH and MM
            pad = 2
            mid = width // 2
            card_top = max(4, height // 5)
            card_bot = height - card_top - (6 if height >= 48 else 2)
            for x0, x1 in [(pad, mid - 2), (mid + 2, width - 1 - pad)]:
                draw.rounded_rectangle([x0, card_top, x1, card_bot], radius=4, fill=(24, 30, 48), outline=dim_fg)
            sc = 3 if width >= 64 else (2 if width >= 32 else 1)
            th = 5 * sc
            ty = card_top + (card_bot - card_top - th) // 2
            tw = (2 * 4 - 1) * sc
            _draw_pixel_text(img, f"{hour:02d}", pad + ((mid - 2 - pad) - tw) // 2, ty, fg, scale=sc)
            _draw_pixel_text(img, f"{minute:02d}", mid + 2 + ((width - 1 - pad - (mid + 2)) - tw) // 2, ty, accent, scale=sc)
            # Split hinge line across both cards
            hy = (card_top + card_bot) // 2
            draw.line([(pad, hy), (width - 1 - pad, hy)], fill=bg, width=1)
            if height >= 48:
                _draw_centered_text(img, f"{weekday} {now.month:02d}/{now.day:02d}", card_bot + 3, dim_fg if not colon_on else fg, scale=1)

        elif design == "binary_bcd":
            # 6-column Binary Coded Decimal (H H M M S S)
            digits = [hour // 10, hour % 10, minute // 10, minute % 10, second // 10, second % 10]
            col_colors = [fg, fg, (255, 255, 255), (255, 255, 255), accent, accent]
            margin_x = max(3, width // 10)
            step_x = (width - 2 * margin_x) // 6
            dot_r = max(1, min(step_x, height // 7) // 2 - 1)
            top_y = max(4, height // 6)
            step_y = max(4, (height - top_y - 12) // 4)
            for c_idx, val in enumerate(digits):
                cx = margin_x + c_idx * step_x + step_x // 2
                for bit in range(4):
                    cy = top_y + (3 - bit) * step_y + dot_r
                    is_on = bool((val >> bit) & 1)
                    fill = col_colors[c_idx] if is_on else (22, 28, 44)
                    draw.ellipse([cx - dot_r, cy - dot_r, cx + dot_r, cy + dot_r], fill=fill)
            if height >= 32:
                _draw_centered_text(img, f"{hour:02d}:{minute:02d}:{second:02d}", height - 8, dim_fg, scale=1)

        elif design == "digital_sec":
            sc = 2 if width >= 64 else 1
            _draw_centered_text(img, f"{hour:02d}{sep}{minute:02d}", height // 2 - 5 * sc, fg, scale=sc)
            _draw_centered_text(img, f"{second:02d}S" if not use_12h else f"{second:02d} {ampm}", height // 2 + 4, accent, scale=max(1, sc - 1))

        elif design == "digital_date":
            sc = 2 if (width >= 48 and height >= 24) else 1
            th = 5 * sc
            _draw_centered_text(img, weekday, max(2, height // 2 - th - 9), accent, scale=1)
            _draw_centered_text(img, f"{hour:02d}{sep}{minute:02d}", max(1, height // 2 - th // 2), fg, scale=sc)
            _draw_centered_text(img, f"{now.month:02d}/{now.day:02d}", min(height - 7, height // 2 + th // 2 + 5), accent, scale=1)

        elif design == "neon_bar":
            # Corner cyber brackets + time + seconds progress bar
            b = max(4, width // 8)
            for pts in [
                [(1, b), (1, 1), (b, 1)],
                [(width - 1 - b, 1), (width - 2, 1), (width - 2, b)],
                [(1, height - 1 - b), (1, height - 2), (b, height - 2)],
                [(width - 1 - b, height - 2), (width - 2, height - 2), (width - 2, height - 1 - b)],
            ]:
                draw.line(pts, fill=accent)
            sc = 2 if width >= 48 else 1
            _draw_centered_text(img, f"{hour:02d}{sep}{minute:02d}", (height - 5 * sc) // 2 - 3, fg, scale=sc)
            bar_w = max(1, int((second / 59.0) * (width - 10)))
            draw.rectangle([5, height - 9, width - 6, height - 5], outline=dim_fg)
            draw.rectangle([6, height - 8, 5 + bar_w, height - 6], fill=accent)

        else:
            # Classic digital HH:MM
            sc = 3 if width >= 64 else (2 if width >= 48 else 1)
            _draw_centered_text(img, f"{hour:02d}{sep}{minute:02d}", (height - 5 * sc) // 2, fg, scale=sc)
            if use_12h and height >= 32:
                _draw_centered_text(img, ampm, height - 8, accent, scale=1)

        frames_out.append(img.tobytes())
    return frames_out


def _frames_rgb_to_gif_bytes(
    frames_rgb: List[bytes], width: int, height: int, delay_ms: int = 200
) -> bytes:
    pil_frames = [
        Image.frombytes("RGB", (width, height), raw).convert("P", palette=Image.Palette.ADAPTIVE)
        for raw in frames_rgb
    ]
    buf = io.BytesIO()
    pil_frames[0].save(
        buf,
        format="GIF",
        save_all=True,
        append_images=pil_frames[1:],
        duration=max(20, int(delay_ms)),
        loop=0,
        disposal=2,
    )
    return buf.getvalue()


def _render_hw_clock_shape_pil(
    width: int, height: int, shape: str, fg: tuple[int, int, int], accent: tuple[int, int, int], bg: tuple[int, int, int]
) -> Optional[Image.Image]:
    """Generate a PIL RGB image for the shape/bezel background of multi-region hardware RTC clocks."""
    if shape in ("custom", "hw_minimal", "hw_seconds", "hw_date_time", "hw_stacked"):
        return None
    img = Image.new("RGB", (width, height), bg)
    draw = ImageDraw.Draw(img)
    dim_fg = (max(20, fg[0] // 3), max(20, fg[1] // 3), max(20, fg[2] // 3))
    dim_acc = (max(20, accent[0] // 3), max(20, accent[1] // 3), max(20, accent[2] // 3))

    if shape == "hw_neon_ring":
        cx, cy = width // 2, height // 2
        r = min(width, height) // 2 - 2
        draw.ellipse([cx - r, cy - r, cx + r, cy + r], outline=accent, width=2)
        draw.ellipse([cx - r + 3, cy - r + 3, cx + r - 3, cy + r - 3], outline=dim_fg, width=1)
    elif shape == "hw_flip_cards":
        pad = 2
        mid = width // 2
        top, bot = 8, height - 10
        draw.rounded_rectangle([pad, top, mid - 2, bot], radius=4, fill=(18, 24, 40), outline=dim_fg)
        draw.rounded_rectangle([mid + 2, top, width - 1 - pad, bot], radius=4, fill=(18, 24, 40), outline=dim_fg)
        hy = (top + bot) // 2
        draw.line([(pad, hy), (width - 1 - pad, hy)], fill=bg, width=1)
    elif shape == "hw_cyber_frame":
        b = max(6, width // 6)
        for pts in [
            [(1, b), (1, 1), (b, 1)],
            [(width - 1 - b, 1), (width - 2, 1), (width - 2, b)],
            [(1, height - 1 - b), (1, height - 2), (b, height - 2)],
            [(width - 1 - b, height - 2), (width - 2, height - 2), (width - 2, height - 1 - b)],
        ]:
            draw.line(pts, fill=accent, width=2)
        draw.rectangle([4, 4, width - 5, height - 5], outline=dim_fg, width=1)
    elif shape == "hw_synthwave_sun":
        cx, cy = width // 2, height // 2 - 4
        r = min(width, height) // 2 - 6
        px = img.load()
        for y in range(max(0, cy - r), min(height, cy + r + 1)):
            frac = (y - (cy - r)) / max(1, 2 * r)
            if frac > 0.52 and (y % 4 == 0):
                continue
            r_col = 255
            g_col = int(205 * (1.0 - frac) + 30 * frac)
            b_col = int(40 * (1.0 - frac) + 170 * frac)
            for x in range(max(0, cx - r), min(width, cx + r + 1)):
                if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                    px[x, y] = (r_col // 2, g_col // 2, b_col // 2)
        horizon = int(height * 0.68)
        draw.line([(0, horizon), (width - 1, horizon)], fill=(255, 42, 180))
        for gy in (horizon + 5, horizon + 11, height - 2):
            if gy < height:
                draw.line([(0, gy), (width - 1, gy)], fill=(120, 18, 95))
        for gx in range(-2, 5):
            bx = int(width // 2 + gx * 16)
            tx = int(width // 2 + gx * 6)
            draw.line([(tx, horizon), (bx, height - 1)], fill=(120, 18, 95))
    elif shape == "hw_pipboy_hud":
        hud_col = (20, 220, 110)
        hud_dim = (8, 70, 35)
        draw.rectangle([2, 6, width - 3, height - 3], outline=hud_dim)
        draw.line([(4, 4), (width - 5, 4)], fill=hud_col)
        for tx in range(6, width - 5, 6):
            draw.line([(tx, 2), (tx, 5)], fill=hud_col if tx % 12 == 0 else hud_dim)
        for x0, y0, x1, y1 in [(1, 7, 9, 7), (width - 10, 7, width - 2, 7), (1, height - 2, 9, height - 2), (width - 10, height - 2, width - 2, height - 2)]:
            draw.line([(x0, y0), (x1, y1)], fill=hud_col, width=2)
        draw.line([(6, height // 2 + 5), (width - 7, height // 2 + 5)], fill=hud_dim)
    elif shape == "hw_gameboy_retro":
        draw.rounded_rectangle([1, 1, width - 2, height - 2], radius=5, fill=(32, 36, 44), outline=(85, 92, 108), width=2)
        draw.rectangle([9, 8, width - 6, height - 9], fill=(12, 30, 14), outline=(45, 90, 45))
        draw.ellipse([3, 22, 6, 25], fill=(255, 40, 40))
        draw.line([(12, 4), (width - 10, 4)], fill=(140, 45, 95))
        draw.line([(12, 5), (width - 10, 5)], fill=(50, 75, 165))
    elif shape == "hw_matrix_terminal":
        draw.rounded_rectangle([2, 2, width - 3, height - 3], radius=4, fill=(4, 10, 8), outline=(25, 120, 65))
        draw.line([(3, 11), (width - 4, 11)], fill=(25, 120, 65))
        draw.rectangle([6, 5, 8, 7], fill=(255, 75, 85))
        draw.rectangle([11, 5, 13, 7], fill=(255, 200, 50))
        draw.rectangle([16, 5, 18, 7], fill=(40, 220, 110))
        draw.line([(23, 6), (width - 8, 6)], fill=(18, 65, 38))
    elif shape == "hw_galaxy_stars":
        px = img.load()
        for y in range(height):
            for x in range(width):
                px[x, y] = (2, 4, 14)
        stars = [(6, 7), (16, 5), (29, 9), (42, 6), (8, 22), (56, 20), (5, 44), (14, 55), (34, 58), (52, 54), (58, 38), (22, 49)]
        for i, (sx, sy) in enumerate(stars):
            if 0 <= sx < width and 0 <= sy < height:
                c = (255, 250, 200) if i % 3 == 0 else (130, 175, 255)
                px[sx, sy] = c
        draw.ellipse([width - 16, 4, width - 5, 15], fill=(255, 225, 110))
        draw.ellipse([width - 13, 3, width - 3, 13], fill=(2, 4, 14))
    elif shape == "hw_arcade_cabinet":
        draw.rectangle([1, 1, width - 2, height - 2], outline=(255, 200, 30), width=2)
        draw.rectangle([4, 4, width - 5, height - 5], outline=(5, 217, 232), width=1)
        for cx0, cy0 in [(2, 2), (width - 8, 2), (2, height - 8), (width - 8, height - 8)]:
            for dy in range(0, 6, 2):
                for dx in range(0, 6, 2):
                    if ((dx + dy) // 2) % 2 == 0:
                        draw.rectangle([cx0 + dx, cy0 + dy, cx0 + dx + 1, cy0 + dy + 1], fill=(255, 42, 109))
        draw.line([(6, height - 20), (width - 7, height - 20)], fill=(255, 42, 109))
    elif shape == "hw_heart_bezel":
        heart_col = accent
        for hx, hy in [(4, 4), (width - 10, 4), (4, height - 9), (width - 10, height - 9)]:
            for dx, dy in [(1, 0), (3, 0), (0, 1), (1, 1), (2, 1), (3, 1), (4, 1), (1, 2), (2, 2), (3, 2), (2, 3)]:
                if 0 <= hx + dx < width and 0 <= hy + dy < height:
                    img.putpixel((hx + dx, hy + dy), heart_col)
        mid_y = height // 2 + 4
        ekg = [(4, mid_y), (18, mid_y), (22, mid_y - 5), (26, mid_y + 6), (30, mid_y - 8), (34, mid_y + 4), (38, mid_y), (width - 5, mid_y)]
        draw.line(ekg, fill=dim_acc, width=1)
    elif shape == "hw_gradient_pill":
        px = img.load()
        for y in range(2, height - 2):
            for x in range(2, width - 2):
                on_outer = (x in (2, 3, width - 3, width - 4) or y in (2, 3, height - 3, height - 4))
                dx = min(x - 2, width - 3 - x)
                dy = min(y - 2, height - 3 - y)
                if on_outer and (dx + dy >= 5):
                    frac = (x + y) / float(width + height)
                    r_c = int(5 + 245 * frac)
                    g_c = int(225 * (1.0 - frac) + 45 * frac)
                    b_c = int(245)
                    px[x, y] = (r_c, g_c, b_c)
        draw.rounded_rectangle([6, 6, width - 7, height - 7], radius=6, outline=dim_fg)
    else:
        return None
    return img


def _render_hw_clock_shape_bg(
    width: int, height: int, shape: str, fg: tuple[int, int, int], accent: tuple[int, int, int], bg: tuple[int, int, int]
) -> Optional[bytes]:
    """Generate a YSTP01 shape/bezel background for multi-region hardware RTC clocks."""
    img = _render_hw_clock_shape_pil(width, height, shape, fg, accent, bg)
    return encode_ystp01([img.tobytes()], width, height) if img is not None else None


_PREVIEW_FONT_3X5: Dict[str, List[str]] = {
    "0": ["###", "#.#", "#.#", "#.#", "###"],
    "1": [".#.", "##.", ".#.", ".#.", "###"],
    "2": ["###", "..#", "###", "#..", "###"],
    "3": ["###", "..#", "###", "..#", "###"],
    "4": ["#.#", "#.#", "###", "..#", "..#"],
    "5": ["###", "#..", "###", "..#", "###"],
    "6": ["###", "#..", "###", "#.#", "###"],
    "7": ["###", "..#", "..#", "..#", "..#"],
    "8": ["###", "#.#", "###", "#.#", "###"],
    "9": ["###", "#.#", "###", "..#", "###"],
    ":": ["...", ".#.", "...", ".#.", "..."],
    "/": ["..#", "..#", ".#.", "#..", "#.."],
    "-": ["...", "...", "###", "...", "..."],
    "s": ["...", ".##", "#..", ".#.", "##."],
    " ": ["...", "...", "...", "...", "..."],
}


def _draw_preview_text(img: Image.Image, text: str, rx: int, ry: int, rw: int, rh: int, color: tuple[int, int, int], font_size: int) -> None:
    scale = 2 if (font_size >= 16 and len(text) * 8 <= rw + 2) else 1
    ch_w = 3 * scale
    ch_h = 5 * scale
    gap = scale
    total_w = len(text) * (ch_w + gap) - gap
    sx = rx + max(0, (rw - total_w) // 2)
    sy = ry + max(0, (rh - ch_h) // 2)
    px = img.load()
    for i, ch in enumerate(text):
        glyph = _PREVIEW_FONT_3X5.get(ch, _PREVIEW_FONT_3X5[" "])
        gx = sx + i * (ch_w + gap)
        for r_i, row in enumerate(glyph):
            for c_i, bit in enumerate(row):
                if bit == "#":
                    for dy in range(scale):
                        for dx in range(scale):
                            tx, ty = gx + c_i * scale + dx, sy + r_i * scale + dy
                            if 0 <= tx < img.width and 0 <= ty < img.height:
                                px[tx, ty] = color


def _build_hw_clock_regions(
    shape: str, w: int, h: int, fg: tuple[int, int, int], accent: tuple[int, int, int], bg: tuple[int, int, int]
) -> Optional[List[Dict[str, Any]]]:
    """Return multi-region hardware RTC text_clock layout for all 15 built-in creative clock shapes."""
    if shape == "hw_minimal":
        return [{"template": "{hh}:{mm}", "x": 0, "y": 0, "w": w, "h": h, "color": fg, "bg_color": bg, "font_size": 24 if w >= 64 else 16}]
    if shape == "hw_seconds":
        return [
            {"template": "{hh}:{mm}", "x": 0, "y": 4, "w": w, "h": h // 2, "color": fg, "bg_color": bg, "font_size": 20 if w >= 64 else 12},
            {"template": "{ss}", "x": 0, "y": h // 2, "w": w, "h": h // 2 - 4, "color": accent, "bg_color": bg, "font_size": 16 if w >= 64 else 12},
        ]
    if shape == "hw_date_time":
        return [
            {"template": "{MM}/{DD}", "x": 0, "y": 4, "w": w, "h": h // 3, "color": accent, "bg_color": bg, "font_size": 12},
            {"template": "{hh}:{mm}:{ss}", "x": 0, "y": h // 3, "w": w, "h": (h * 2) // 3 - 4, "color": fg, "bg_color": bg, "font_size": 16},
        ]
    if shape == "hw_stacked":
        return [
            {"template": "{hh}", "x": 0, "y": 0, "w": w, "h": h // 2, "color": fg, "bg_color": bg, "font_size": 24 if w >= 64 else 16},
            {"template": "{mm}", "x": 0, "y": h // 2, "w": w, "h": h // 2, "color": accent, "bg_color": bg, "font_size": 24 if w >= 64 else 16},
        ]
    if shape == "hw_neon_ring":
        return [
            {"template": "{hh}:{mm}", "x": 6, "y": h // 4, "w": w - 12, "h": h // 3, "color": fg, "bg_color": bg, "font_size": 16},
            {"template": "{MM}/{DD}", "x": 10, "y": (h * 7) // 12, "w": w - 20, "h": h // 4, "color": accent, "bg_color": bg, "font_size": 12},
        ]
    if shape == "hw_flip_cards":
        mid = w // 2
        return [
            {"template": "{hh}", "x": 3, "y": 10, "w": mid - 6, "h": h - 22, "color": fg, "bg_color": (18, 24, 40), "font_size": 20 if w >= 64 else 12},
            {"template": "{mm}", "x": mid + 3, "y": 10, "w": mid - 6, "h": h - 22, "color": accent, "bg_color": (18, 24, 40), "font_size": 20 if w >= 64 else 12},
        ]
    if shape == "hw_cyber_frame":
        return [
            {"template": "{hh}:{mm}:{ss}", "x": 6, "y": 12, "w": w - 12, "h": h // 2 - 4, "color": fg, "bg_color": bg, "font_size": 16},
            {"template": "{YYYY}-{MM}-{DD}", "x": 6, "y": h // 2 + 6, "w": w - 12, "h": h // 3, "color": accent, "bg_color": bg, "font_size": 12},
        ]
    if shape == "hw_synthwave_sun":
        return [
            {"template": "{hh}:{mm}", "x": 4, "y": 14, "w": w - 8, "h": 22, "color": (255, 245, 160), "bg_color": bg, "font_size": 16},
            {"template": "{MM}/{DD}", "x": 8, "y": 44, "w": w - 16, "h": 16, "color": (5, 240, 255), "bg_color": bg, "font_size": 12},
        ]
    if shape == "hw_pipboy_hud":
        return [
            {"template": "{hh}:{mm}:{ss}", "x": 4, "y": 13, "w": w - 8, "h": 22, "color": (50, 255, 130), "bg_color": bg, "font_size": 16},
            {"template": "{YYYY}-{MM}-{DD}", "x": 4, "y": 40, "w": w - 8, "h": 18, "color": (20, 200, 100), "bg_color": bg, "font_size": 12},
        ]
    if shape == "hw_gameboy_retro":
        return [
            {"template": "{hh}:{mm}", "x": 11, "y": 14, "w": w - 18, "h": 22, "color": (155, 240, 95), "bg_color": (12, 30, 14), "font_size": 16},
            {"template": "{MM}/{DD}", "x": 11, "y": 37, "w": w - 18, "h": 14, "color": (105, 195, 75), "bg_color": (12, 30, 14), "font_size": 12},
        ]
    if shape == "hw_matrix_terminal":
        return [
            {"template": "{hh}:{mm}:{ss}", "x": 5, "y": 17, "w": w - 10, "h": 22, "color": (60, 255, 140), "bg_color": (4, 10, 8), "font_size": 16},
            {"template": "{MM}/{DD}", "x": 5, "y": 41, "w": w - 10, "h": 16, "color": (5, 217, 232), "bg_color": (4, 10, 8), "font_size": 12},
        ]
    if shape == "hw_galaxy_stars":
        return [
            {"template": "{hh}:{mm}", "x": 4, "y": 17, "w": w - 8, "h": 22, "color": (255, 235, 150), "bg_color": (2, 4, 14), "font_size": 16},
            {"template": "{MM}/{DD}", "x": 8, "y": 41, "w": w - 16, "h": 14, "color": (155, 190, 255), "bg_color": (2, 4, 14), "font_size": 12},
        ]
    if shape == "hw_arcade_cabinet":
        return [
            {"template": "{hh}:{mm}", "x": 6, "y": 14, "w": w - 12, "h": 24, "color": (255, 215, 45), "bg_color": bg, "font_size": 16},
            {"template": "{ss}s", "x": 8, "y": 45, "w": w - 16, "h": 13, "color": (5, 230, 255), "bg_color": bg, "font_size": 12},
        ]
    if shape == "hw_heart_bezel":
        return [
            {"template": "{hh}:{mm}", "x": 6, "y": 11, "w": w - 12, "h": 20, "color": fg, "bg_color": bg, "font_size": 16},
            {"template": "{MM}/{DD}", "x": 10, "y": 42, "w": w - 20, "h": 15, "color": accent, "bg_color": bg, "font_size": 12},
        ]
    if shape == "hw_gradient_pill":
        return [
            {"template": "{hh}:{mm}", "x": 8, "y": 15, "w": w - 16, "h": 22, "color": (255, 255, 255), "bg_color": bg, "font_size": 16},
            {"template": ":{ss}", "x": 12, "y": 39, "w": w - 24, "h": 15, "color": (5, 230, 255), "bg_color": bg, "font_size": 12},
        ]
    return None
