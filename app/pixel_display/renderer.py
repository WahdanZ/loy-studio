"""
P7 Native 64x64 Pixel Display Renderer.

Renders all 37 redesigned 64x64 pixel experiences natively at 64x64 resolution on true #000000
negative space using Track 01 palettes and native pixel typography/iconography:
  - Clocks (8): minimal, editorial, analog, retro, binary, weather, night, focus
  - Developer Intelligence (7): running, progress, passed, failed, cancelled, waiting, attention
  - AI Agent Status (5): working, waiting_input, review_required, completed, failed
  - Privacy-Safe Notifications (5): new, priority, reminder, meeting_soon, dev_failure
  - Focus & Meeting Modes (6): focus, break, meeting, recording, available, away_night
  - Media & Weather (3): playing (explicitly ambient rhythm, not audio FFT), weather.day, weather.night
  - Ambient & Artistic (3): aurora, starfield, seasonal

Privacy & honesty guarantees:
  - Never renders private notification bodies, sender identities, or transcript text.
  - Never fabricates developer test progress percentages (uses indeterminate wave when total is unknown).
  - Never represents simulated media equalizer bars as real audio FFT analysis.
"""
from __future__ import annotations

import datetime
import io
import math
from dataclasses import asdict, dataclass
from typing import Any, Dict, List, Optional, Tuple
from PIL import Image, ImageDraw

from app.pixel_design import (
    RGB,
    draw_pixel_circle,
    draw_pixel_line,
    draw_text_3x5,
    draw_text_5x7,
    hex_to_rgb,
    led_palette,
)
from app.pixel_display.icons_and_fonts import (
    apply_brightness_preview,
    dim_rgb,
    draw_arc_ring,
    draw_bitmap_icon,
    draw_progress_bar,
    draw_text_7x11,
    lerp_rgb,
)


@dataclass(frozen=True)
class PixelModeSpec:
    mode_id: str
    label: str
    category: str  # clock | developer | ai_agent | notification | focus_meeting | media_weather | ambient
    animated: bool
    default_frame_ms: int
    privacy_safe: bool = True
    transient_sec: Optional[float] = None  # Non-None for short attention animations that auto-restore
    description: str = ""

    def to_dict(self) -> Dict[str, Any]:
        return asdict(self)


# Hardware RTC layouts (CLAUDE.md: prefer programs that tick on the panel). Each entry lists the
# live text regions the panel draws over the background rendered with `rtc=True`; colours are
# palette keys. Positions follow the pixel-font layout of the preview; the panel's own font
# differs slightly, which needs checking on hardware.
RTC_CLOCK_LAYOUTS: Dict[str, List[Dict[str, Any]]] = {
    "clock.minimal": [
        {"template": "{hh}:{mm}", "x": 0, "y": 12, "w": 64, "h": 20, "color": "fg", "font_size": 16},
        {"template": "{MM}/{DD}", "x": 0, "y": 33, "w": 64, "h": 12, "color": "fg_secondary", "font_size": 12},
    ],
    "clock.editorial": [
        {"template": "{hh}", "x": 13, "y": 8, "w": 44, "h": 17, "color": "fg", "font_size": 16, "align_h": "left"},
        {"template": "{mm}", "x": 13, "y": 25, "w": 44, "h": 17, "color": "fg_secondary", "font_size": 16, "align_h": "left"},
        {"template": "{MM}/{DD}", "x": 13, "y": 43, "w": 44, "h": 12, "color": "muted", "font_size": 12, "align_h": "left"},
    ],
    "clock.retro": [
        {"template": "{hh}:{mm}", "x": 6, "y": 17, "w": 52, "h": 20, "color": "green", "font_size": 16},
        {"template": "{MM}/{DD}", "x": 6, "y": 38, "w": 52, "h": 12, "color": "fg_secondary", "font_size": 12},
    ],
    "clock.weather": [
        {"template": "{hh}:{mm}", "x": 0, "y": 21, "w": 64, "h": 20, "color": "fg", "font_size": 16},
    ],
    "clock.night": [
        {"template": "{hh}:{mm}", "x": 0, "y": 16, "w": 64, "h": 20, "color": "fg", "font_size": 16},
        {"template": "{MM}/{DD}", "x": 0, "y": 37, "w": 64, "h": 12, "color": "fg_secondary", "font_size": 12},
    ],
}

# Modes whose picture is only right at the moment it was drawn (a hand-drawn time or a countdown)
# and that have no RTC layout: they would freeze on the panel, so they stay preview-only.
TIME_BAKED_MODES = frozenset({"clock.analog", "clock.binary", "clock.focus", "mode.focus", "mode.break"})


PIXEL_MODE_CATALOG: Dict[str, PixelModeSpec] = {
    # 1. Clocks (8)
    "clock.minimal": PixelModeSpec("clock.minimal", "Minimal Digital", "clock", True, 500, True, None, "Clean 7x11 hero time with subtle date and scene accent."),
    "clock.editorial": PixelModeSpec("clock.editorial", "Editorial Stacked", "clock", True, 500, True, None, "Asymmetric stacked hours/minutes with semantic accent rule."),
    "clock.analog": PixelModeSpec("clock.analog", "Precision Analog", "clock", True, 500, True, None, "Native 64x64 circular dial with 12 hour markers and pixel hands."),
    "clock.retro": PixelModeSpec("clock.retro", "Retro Terminal", "clock", True, 450, True, None, "Crisp pixel-framed retro digital clock with day badge."),
    "clock.binary": PixelModeSpec("clock.binary", "BCD Binary", "clock", True, 500, True, None, "6-column binary-coded decimal LED matrix with digital legend."),
    "clock.weather": PixelModeSpec("clock.weather", "Clock + Weather", "clock", True, 320, True, None, "Hero time paired with native day/night pixel weather and temperature."),
    "clock.night": PixelModeSpec("clock.night", "Red Night Clock", "clock", True, 800, True, None, "Zero-blue-light red_night palette for dark rooms."),
    "clock.focus": PixelModeSpec("clock.focus", "Focus Countdown", "clock", True, 500, True, None, "Circular countdown arc with remaining focus MM:SS."),
    # 2. Developer Intelligence (7)
    "dev.running": PixelModeSpec("dev.running", "Tests Running", "developer", True, 140, True, None, "Live test execution with indeterminate shimmer or honest progress."),
    "dev.progress": PixelModeSpec("dev.progress", "Task Progress", "developer", True, 160, True, None, "Honest N/M developer task progress bar."),
    "dev.passed": PixelModeSpec("dev.passed", "Tests Passed", "developer", True, 130, True, 7.0, "Calm green confirmation ring + check mark."),
    "dev.failed": PixelModeSpec("dev.failed", "Tests Failed", "developer", True, 130, True, 8.0, "High-contrast red failure ring + failed count."),
    "dev.cancelled": PixelModeSpec("dev.cancelled", "Task Cancelled", "developer", True, 180, True, 5.0, "Neutral slate cancelled state."),
    "dev.waiting": PixelModeSpec("dev.waiting", "Dev Waiting", "developer", True, 240, True, None, "Calm developer idle/ready pulse."),
    "dev.attention": PixelModeSpec("dev.attention", "Dev Attention", "developer", True, 150, True, 8.0, "Amber attention signal for developer workspace."),
    # 3. AI Agent Status (5)
    "agent.working": PixelModeSpec("agent.working", "AI Working", "ai_agent", True, 140, True, None, "Animated 8-ray spark for active Claude Code / agent session."),
    "agent.waiting_input": PixelModeSpec("agent.waiting_input", "AI Waiting Input", "ai_agent", True, 170, True, None, "Amber breathing diamond when agent awaits user input."),
    "agent.review_required": PixelModeSpec("agent.review_required", "AI Review Required", "ai_agent", True, 160, True, 8.0, "Explicit review indicator (never auto-approves)."),
    "agent.completed": PixelModeSpec("agent.completed", "AI Completed", "ai_agent", True, 140, True, 6.0, "Green completion spark."),
    "agent.failed": PixelModeSpec("agent.failed", "AI Failed", "ai_agent", True, 140, True, 8.0, "Red error spark."),
    # 4. Privacy-Safe Notifications (5)
    "notif.new": PixelModeSpec("notif.new", "New Notification", "notification", True, 130, True, 6.0, "Privacy-safe generic notification ripple (no sender/body)."),
    "notif.priority": PixelModeSpec("notif.priority", "Priority Attention", "notification", True, 120, True, 7.0, "Privacy-safe high-priority amber double ring."),
    "notif.reminder": PixelModeSpec("notif.reminder", "Reminder", "notification", True, 140, True, 6.0, "Warm amber reminder pulse."),
    "notif.meeting_soon": PixelModeSpec("notif.meeting_soon", "Upcoming Meeting", "notification", True, 140, True, 8.0, "Privacy-safe meeting countdown badge (no title)."),
    "notif.dev_failure": PixelModeSpec("notif.dev_failure", "Developer Failure", "notification", True, 120, True, 8.0, "Red build/test failure alert."),
    # 5. Focus & Meeting Modes (6)
    "mode.focus": PixelModeSpec("mode.focus", "Focus Session", "focus_meeting", True, 450, True, None, "Blue focus ring + remaining countdown."),
    "mode.break": PixelModeSpec("mode.break", "Break Session", "focus_meeting", True, 400, True, None, "Warm amber break cup + countdown."),
    "mode.meeting": PixelModeSpec("mode.meeting", "Meeting / On Air", "focus_meeting", True, 160, True, None, "Red pulsing broadcast dot + ON AIR."),
    "mode.recording": PixelModeSpec("mode.recording", "Recording Active", "focus_meeting", True, 180, True, None, "Crisp red REC indicator for active audio capture."),
    "mode.available": PixelModeSpec("mode.available", "Available", "focus_meeting", True, 350, True, None, "Calm green availability halo."),
    "mode.away_night": PixelModeSpec("mode.away_night", "Away / Night", "focus_meeting", True, 600, True, None, "Low-luminance crescent moon away/night state."),
    # 6. Media & Weather (3)
    "media.playing": PixelModeSpec("media.playing", "Music Ambient", "media_weather", True, 140, True, None, "Music status with decorative ambient bars (not real FFT)."),
    "weather.day": PixelModeSpec("weather.day", "Weather (Day)", "media_weather", True, 240, True, None, "Native 64x64 daytime pixel weather scene + temperature."),
    "weather.night": PixelModeSpec("weather.night", "Weather (Night)", "media_weather", True, 260, True, None, "Native 64x64 nighttime pixel weather scene + temperature."),
    # 7. Ambient & Artistic (3)
    "ambient.aurora": PixelModeSpec("ambient.aurora", "Calm Aurora", "ambient", True, 180, True, None, "Restrained multi-band pixel aurora."),
    "ambient.starfield": PixelModeSpec("ambient.starfield", "Night Starfield", "ambient", True, 220, True, None, "Minimal twinkling night sky."),
    "ambient.seasonal": PixelModeSpec("ambient.seasonal", "Seasonal Drift", "ambient", True, 200, True, None, "Gentle drifting seasonal pixel particles."),
}


def _safe_accent(pal: Dict[str, RGB], accent_hex: Optional[str], default_key: str = "blue") -> RGB:
    if accent_hex:
        try:
            return hex_to_rgb(accent_hex)
        except Exception:
            pass
    return pal[default_key]


def _parse_time_params(params: Dict[str, Any]) -> Tuple[int, int, int, str]:
    now = datetime.datetime.now()
    hh = int(params.get("hour", now.hour)) % 24
    mm = int(params.get("minute", now.minute)) % 60
    ss = int(params.get("second", now.second)) % 60
    date_label = str(params.get("date_label") or now.strftime("%a %d %b")).upper()[:12]
    return hh, mm, ss, date_label


def _draw_weather_scene(img: Image.Image, kind: str, frame: int, pal: Dict[str, RGB], *, offset_y: int = 0) -> None:
    """Draw native 64x64 pixel-art weather glyphs (day/night variations)."""
    px = img.load()
    is_night = "night" in kind
    if kind in ("clear_day", "sun"):
        draw_bitmap_icon(img, "sun", 26, 8 + offset_y, pal["amber"])
        if frame % 2 == 0:
            for dx, dy in ((24, 13), (38, 13), (31, 6), (31, 20)):
                if 0 <= dy + offset_y < 64:
                    px[dx, dy + offset_y] = dim_rgb(pal["amber"], 0.45)
    elif kind == "clear_night":
        draw_bitmap_icon(img, "moon", 26, 8 + offset_y, pal["blue"])
        stars = [(14, 10), (47, 12), (20, 22), (44, 21)]
        for idx, (sx, sy) in enumerate(stars):
            if 0 <= sy + offset_y < 64:
                bright = 0.9 if (frame + idx) % 3 == 0 else 0.35
                px[sx, sy + offset_y] = dim_rgb(pal["fg"], bright)
    elif "rain" in kind or "storm" in kind:
        draw_bitmap_icon(img, "cloud", 26, 7 + offset_y, pal["fg_secondary"])
        for i in range(4):
            rx = 26 + i * 3
            ry = 16 + offset_y + ((frame * 2 + i * 2) % 7)
            if 0 <= ry < 63:
                px[rx, ry] = pal["blue"]
                px[rx, ry + 1] = dim_rgb(pal["blue"], 0.5)
        if "storm" in kind and frame % 4 == 0:
            draw_pixel_line(img, 32, 16 + offset_y, 29, 22 + offset_y, pal["amber"], width=1)
    elif "snow" in kind:
        draw_bitmap_icon(img, "cloud", 26, 7 + offset_y, pal["fg_secondary"])
        for i in range(4):
            rx = 26 + i * 3 + ((frame + i) % 2)
            ry = 16 + offset_y + ((frame + i * 2) % 7)
            if 0 <= rx < 64 and 0 <= ry < 64:
                px[rx, ry] = pal["fg"]
    else:
        if is_night:
            draw_bitmap_icon(img, "moon", 20, 6 + offset_y, dim_rgb(pal["blue"], 0.75))
        else:
            draw_bitmap_icon(img, "sun", 20, 6 + offset_y, dim_rgb(pal["amber"], 0.85))
        draw_bitmap_icon(img, "cloud", 27, 10 + offset_y, pal["fg_secondary"])


def render_mode_frames(
    mode_id: str,
    *,
    params: Optional[Dict[str, Any]] = None,
    appearance: str = "dark",
    accent_hex: Optional[str] = None,
    brightness_pct: int = 100,
    size: int = 64,
    rtc: bool = False,
) -> Tuple[List[Image.Image], int]:
    """Render deterministic native 64x64 RGB frames and recommended frame delay (ms).

    `rtc=True` (only for modes in RTC_CLOCK_LAYOUTS) leaves the time and date out: the panel
    draws them itself from its RTC on top of this background (see `render_mode_program`).
    """
    if rtc and mode_id not in RTC_CLOCK_LAYOUTS:
        raise ValueError(f"{mode_id} has no hardware RTC layout")
    spec = PIXEL_MODE_CATALOG.get(mode_id, PIXEL_MODE_CATALOG["clock.minimal"])
    p = dict(params or {})
    pal_name = "red_night" if (mode_id == "clock.night" or appearance == "red_night") else appearance
    pal = led_palette(pal_name)
    accent = _safe_accent(pal, accent_hex, "blue")
    hh, mm, ss, date_label = _parse_time_params(p)
    time_str = f"{hh:02d}:{mm:02d}"
    frames: List[Image.Image] = []

    def _new() -> Image.Image:
        return Image.new("RGB", (size, size), (0, 0, 0))

    # ── 1. CLOCKS ─────────────────────────────────────────────────────────────
    if mode_id == "clock.minimal":
        for f in range(4):
            img = _new()
            if not rtc:
                t_disp = time_str if f % 2 == 0 else f"{hh:02d} {mm:02d}"
                draw_text_7x11(img, t_disp, 18, pal["fg"], center=True)
                draw_text_3x5(img, date_label, 36, pal["fg_secondary"], center=True)
            # Subtle semantic scene accent bar (6 px wide, calm)
            draw_pixel_line(img, 29, 48, 35, 48, accent, width=2)
            frames.append(img)

    elif mode_id == "clock.editorial":
        for f in range(4):
            img = _new()
            # Left vertical semantic editorial rule
            draw_pixel_line(img, 8, 10, 8, 52, accent, width=2)
            if not rtc:
                draw_text_7x11(img, f"{hh:02d}", 12, pal["fg"], center=False, x=15)
                draw_text_7x11(img, f"{mm:02d}", 27, pal["fg_secondary"], center=False, x=15)
                draw_text_3x5(img, date_label[:6].strip(), 46, pal["muted"], center=False, x=15)
            if f % 2 == 0:
                draw_pixel_circle(img, 54, 15, 2, accent)
            frames.append(img)

    elif mode_id == "clock.analog":
        cx, cy, r = 32, 32, 27
        for f in range(4):
            img = _new()
            draw_pixel_circle(img, cx, cy, r, pal["divider"], ring_width=1)
            for k in range(12):
                ang = k * math.pi / 6.0
                r0 = r - (4 if k % 3 == 0 else 2)
                x0, y0 = round(cx + r0 * math.sin(ang)), round(cy - r0 * math.cos(ang))
                x1, y1 = round(cx + (r - 1) * math.sin(ang)), round(cy - (r - 1) * math.cos(ang))
                draw_pixel_line(img, x0, y0, x1, y1, pal["fg_secondary"] if k % 3 == 0 else pal["muted"], width=1)
            # Hour & minute hands
            h_ang = ((hh % 12) + mm / 60.0) * math.pi / 6.0
            m_ang = (mm + (ss + f) / 60.0) * math.pi / 30.0
            s_ang = ((ss + f) % 60) * math.pi / 30.0
            draw_pixel_line(img, cx, cy, round(cx + 13 * math.sin(h_ang)), round(cy - 13 * math.cos(h_ang)), pal["fg"], width=2)
            draw_pixel_line(img, cx, cy, round(cx + 20 * math.sin(m_ang)), round(cy - 20 * math.cos(m_ang)), pal["fg"], width=1)
            draw_pixel_line(img, cx, cy, round(cx + 22 * math.sin(s_ang)), round(cy - 22 * math.cos(s_ang)), accent, width=1)
            draw_pixel_circle(img, cx, cy, 2, accent)
            frames.append(img)

    elif mode_id == "clock.retro":
        for f in range(4):
            img = _new()
            d = ImageDraw.Draw(img)
            d.rectangle([2, 4, 61, 59], outline=pal["track"])
            d.rectangle([4, 6, 59, 57], outline=dim_rgb(accent, 0.55))
            draw_text_3x5(img, "LOY OS", 10, accent, center=True)
            if not rtc:
                t_disp = time_str if f % 2 == 0 else f"{hh:02d} {mm:02d}"
                draw_text_7x11(img, t_disp, 22, pal["green"], center=True)
                draw_text_3x5(img, date_label, 42, pal["fg_secondary"], center=True)
            # Crisp bottom status ticks
            for i in range(6):
                col = accent if i == (f % 6) else pal["track"]
                d.rectangle([14 + i * 6, 51, 17 + i * 6, 52], fill=col)
            frames.append(img)

    elif mode_id == "clock.binary":
        digits = [hh // 10, hh % 10, mm // 10, mm % 10, ss // 10, ss % 10]
        for f in range(4):
            img = _new()
            d = ImageDraw.Draw(img)
            cur_s = (ss + f) % 60
            cols = [hh // 10, hh % 10, mm // 10, mm % 10, cur_s // 10, cur_s % 10]
            col_colors = [pal["fg"], pal["fg"], accent, accent, pal["fg_secondary"], pal["fg_secondary"]]
            xs = [8, 16, 26, 34, 44, 52]
            for c_idx, val in enumerate(cols):
                for bit in range(4):
                    y = 38 - bit * 9
                    lit = bool((val >> bit) & 1)
                    fill = col_colors[c_idx] if lit else pal["track"]
                    d.rectangle([xs[c_idx], y, xs[c_idx] + 4, y + 4], fill=fill)
            draw_text_3x5(img, f"{hh:02d}:{mm:02d}:{cur_s:02d}", 50, pal["muted"], center=True)
            frames.append(img)

    elif mode_id == "clock.weather":
        temp_c = int(p.get("temp_c", 18))
        w_kind = str(p.get("weather_kind") or ("clear_night" if hh >= 20 or hh < 6 else "clear_day"))
        for f in range(6):
            img = _new()
            _draw_weather_scene(img, w_kind, f, pal, offset_y=-3)
            if rtc:
                draw_text_3x5(img, f"{temp_c}°C", 46, pal["fg_secondary"], center=True)
            else:
                draw_text_7x11(img, time_str, 26, pal["fg"], center=True)
                draw_text_3x5(img, f"{temp_c}°C  {date_label[:6]}", 46, pal["fg_secondary"], center=True)
            frames.append(img)

    elif mode_id == "clock.night":
        for f in range(2):
            img = _new()
            if not rtc:
                draw_text_7x11(img, time_str if f == 0 else f"{hh:02d} {mm:02d}", 22, pal["fg"], center=True)
                draw_text_3x5(img, date_label, 40, pal["fg_secondary"], center=True)
            frames.append(img)

    elif mode_id in ("clock.focus", "mode.focus"):
        rem_sec = max(0, int(p.get("remaining_sec", 1500)))
        tot_sec = max(1, int(p.get("total_sec", 1500)))
        frac = max(0.0, min(1.0, rem_sec / float(tot_sec)))
        mm_r, ss_r = divmod(rem_sec, 60)
        for f in range(4):
            img = _new()
            draw_arc_ring(img, 32, 32, 28, frac, pal["blue"], pal["track"], thickness=2)
            draw_text_5x7(img, f"{mm_r:02d}:{ss_r:02d}", 24, pal["fg"], center=True)
            draw_text_3x5(img, "FOCUS", 36, pal["blue"], center=True)
            frames.append(img)

    # ── 2. DEVELOPER INTELLIGENCE ─────────────────────────────────────────────
    elif mode_id in ("dev.running", "dev.progress"):
        passed = int(p.get("passed", 0))
        total = int(p.get("total", 0))
        # Honesty invariant: NEVER fabricate a percentage if total <= 0!
        frac = (passed / float(total)) if total > 0 else None
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            draw_bitmap_icon(img, "code", 26, 10, lerp_rgb(pal["muted"], pal["blue"], 0.5 + 0.5 * pulse))
            label = f"{passed}/{total}" if total > 0 else "TESTING"
            draw_text_5x7(img, label, 26, pal["fg"], center=True, max_chars=9)
            draw_progress_bar(img, 8, 42, 48, 4, frac, pal["blue"], pal["track"], frame_idx=f)
            draw_text_3x5(img, "FLUTTER" if p.get("kind") == "flutter" else "DEV TASK", 52, pal["muted"], center=True)
            frames.append(img)

    elif mode_id == "dev.passed":
        passed = int(p.get("passed", 0))
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            col = lerp_rgb(dim_rgb(pal["green"], 0.45), pal["green"], pulse)
            draw_pixel_circle(img, 32, 22, 14, col, ring_width=2)
            draw_pixel_line(img, 26, 22, 30, 26, pal["green"], width=3)
            draw_pixel_line(img, 30, 26, 39, 17, pal["green"], width=3)
            draw_text_5x7(img, "PASSED", 42, pal["fg"], center=True)
            if passed > 0:
                draw_text_3x5(img, f"{passed} TESTS OK", 53, pal["green"], center=True)
            frames.append(img)

    elif mode_id in ("dev.failed", "notif.dev_failure"):
        failed = int(p.get("failed", 0))
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            col = lerp_rgb(dim_rgb(pal["red"], 0.45), pal["red"], pulse)
            draw_pixel_circle(img, 32, 22, 14, col, ring_width=2)
            draw_pixel_line(img, 26, 16, 38, 28, pal["red"], width=3)
            draw_pixel_line(img, 38, 16, 26, 28, pal["red"], width=3)
            draw_text_5x7(img, "FAILED", 42, pal["fg"], center=True)
            draw_text_3x5(img, f"{failed} FAILED" if failed > 0 else "CHECK LOGS", 53, pal["red"], center=True)
            frames.append(img)

    elif mode_id == "dev.cancelled":
        for f in range(4):
            img = _new()
            draw_pixel_circle(img, 32, 22, 13, pal["slate"], ring_width=2)
            ImageDraw.Draw(img).rectangle([27, 17, 37, 27], fill=pal["fg_secondary"])
            draw_text_3x5(img, "CANCELLED", 44, pal["fg_secondary"], center=True)
            frames.append(img)

    elif mode_id == "dev.waiting":
        for f in range(6):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 6.0)
            draw_bitmap_icon(img, "code", 26, 16, lerp_rgb(pal["muted"], pal["green"], 0.35 + 0.4 * pulse))
            draw_text_3x5(img, "DEV READY", 40, pal["fg_secondary"], center=True)
            frames.append(img)

    elif mode_id == "dev.attention":
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            col = lerp_rgb(dim_rgb(pal["amber"], 0.45), pal["amber"], pulse)
            draw_pixel_circle(img, 32, 22, 14, col, ring_width=2)
            ImageDraw.Draw(img).rectangle([31, 14, 33, 23], fill=pal["amber"])
            ImageDraw.Draw(img).rectangle([31, 26, 33, 28], fill=pal["amber"])
            draw_text_3x5(img, "CHECK DEV", 45, pal["fg"], center=True)
            frames.append(img)

    # ── 3. AI AGENT STATUS ────────────────────────────────────────────────────
    elif mode_id == "agent.working":
        for f in range(8):
            img = _new()
            for k in range(8):
                ang = k * math.pi / 4.0
                active = (k == f % 8) or (k == (f + 4) % 8)
                col = pal["purple"] if active else dim_rgb(pal["blue"], 0.45)
                x0, y0 = round(32 + 6 * math.cos(ang)), round(22 + 6 * math.sin(ang))
                x1, y1 = round(32 + (14 if active else 11) * math.cos(ang)), round(22 + (14 if active else 11) * math.sin(ang))
                draw_pixel_line(img, x0, y0, x1, y1, col, width=2)
            draw_text_5x7(img, "AI WORK", 44, pal["fg"], center=True)
            frames.append(img)

    elif mode_id in ("agent.waiting_input", "agent.review_required"):
        lbl = "AI INPUT" if mode_id == "agent.waiting_input" else "AI REVIEW"
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            col = lerp_rgb(dim_rgb(pal["amber"], 0.4), pal["amber"], pulse)
            draw_pixel_circle(img, 32, 22, 13 + int(round(pulse * 2)), col, ring_width=2)
            draw_bitmap_icon(img, "spark", 27, 17, pal["amber"])
            draw_text_5x7(img, lbl, 44, pal["fg"], center=True, max_chars=9)
            frames.append(img)

    elif mode_id == "agent.completed":
        for f in range(6):
            img = _new()
            draw_pixel_circle(img, 32, 22, 14, pal["green"], ring_width=2)
            draw_bitmap_icon(img, "spark", 27, 17, pal["green"])
            draw_text_5x7(img, "AI DONE", 44, pal["fg"], center=True)
            frames.append(img)

    elif mode_id == "agent.failed":
        for f in range(6):
            img = _new()
            draw_pixel_circle(img, 32, 22, 14, pal["red"], ring_width=2)
            draw_bitmap_icon(img, "spark", 27, 17, pal["red"])
            draw_text_5x7(img, "AI ERROR", 44, pal["red"], center=True)
            frames.append(img)

    # ── 4. PRIVACY-SAFE NOTIFICATIONS (ZERO PRIVATE CONTENT) ──────────────────
    elif mode_id in ("notif.new", "notif.priority", "notif.reminder"):
        col_key = "blue" if mode_id == "notif.new" else "amber"
        lbl = {"notif.new": "NOTICE", "notif.priority": "PRIORITY", "notif.reminder": "REMINDER"}[mode_id]
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            ring = lerp_rgb(dim_rgb(pal[col_key], 0.35), pal[col_key], pulse)
            draw_pixel_circle(img, 32, 22, 12 + int(round(pulse * 3)), ring, ring_width=2)
            if mode_id == "notif.priority":
                draw_pixel_circle(img, 32, 22, 18, dim_rgb(pal["amber"], 0.4), ring_width=1)
            draw_bitmap_icon(img, "bell", 27, 17, pal[col_key])
            draw_text_5x7(img, lbl, 45, pal["fg"], center=True)
            frames.append(img)

    elif mode_id == "notif.meeting_soon":
        mins = max(1, min(60, int(p.get("in_minutes", 5))))
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            draw_pixel_circle(img, 32, 21, 13 + int(round(pulse * 2)), pal["amber"], ring_width=2)
            draw_bitmap_icon(img, "calendar", 27, 16, pal["fg"])
            draw_text_5x7(img, "MEETING", 41, pal["fg"], center=True)
            draw_text_3x5(img, f"IN {mins} MIN", 52, pal["amber"], center=True)
            frames.append(img)

    # ── 5. FOCUS & MEETING MODES ──────────────────────────────────────────────
    elif mode_id == "mode.break":
        rem_sec = max(0, int(p.get("remaining_sec", 300)))
        mm_r, ss_r = divmod(rem_sec, 60)
        for f in range(6):
            img = _new()
            draw_bitmap_icon(img, "cup", 26, 12 + (f % 2), pal["amber"])
            draw_text_5x7(img, f"{mm_r:02d}:{ss_r:02d}", 31, pal["fg"], center=True)
            draw_text_3x5(img, "BREAK", 44, pal["amber"], center=True)
            frames.append(img)

    elif mode_id == "mode.meeting":
        for f in range(8):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 8.0)
            draw_pixel_circle(img, 32, 22, 7, pal["red"])
            draw_pixel_circle(img, 32, 22, 12 + int(round(pulse * 3)), lerp_rgb(dim_rgb(pal["red"], 0.3), pal["red"], pulse), ring_width=1)
            draw_text_5x7(img, "ON AIR", 44, pal["fg"], center=True)
            frames.append(img)

    elif mode_id == "mode.recording":
        for f in range(6):
            img = _new()
            lit = (f % 2 == 0)
            draw_pixel_circle(img, 32, 22, 8, pal["red"] if lit else dim_rgb(pal["red"], 0.45))
            draw_pixel_circle(img, 32, 22, 14, pal["red"], ring_width=2)
            draw_text_5x7(img, "REC", 44, pal["red"], center=True)
            frames.append(img)

    elif mode_id == "mode.available":
        for f in range(6):
            img = _new()
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * f / 6.0)
            draw_pixel_circle(img, 32, 24, 12, lerp_rgb(dim_rgb(pal["green"], 0.4), pal["green"], pulse), ring_width=2)
            draw_pixel_circle(img, 32, 24, 4, pal["green"])
            draw_text_3x5(img, "AVAILABLE", 46, pal["fg_secondary"], center=True)
            frames.append(img)

    elif mode_id == "mode.away_night":
        for f in range(4):
            img = _new()
            draw_bitmap_icon(img, "moon", 26, 16, pal["muted"])
            draw_text_3x5(img, str(p.get("label") or "AWAY").upper()[:10], 40, pal["muted"], center=True)
            frames.append(img)

    # ── 6. MEDIA & WEATHER ────────────────────────────────────────────────────
    elif mode_id == "media.playing":
        # Explicitly decorative ambient bars (NEVER represented as real audio FFT)
        for f in range(8):
            img = _new()
            d = ImageDraw.Draw(img)
            draw_bitmap_icon(img, "note", 26, 8, pal["purple"])
            for i in range(9):
                h_bar = 4 + int(round(10 * (0.5 + 0.5 * math.sin(f * 0.8 + i * 0.9))))
                x = 10 + i * 5
                col = lerp_rgb(pal["blue"], pal["purple"], i / 8.0)
                d.rectangle([x, 42 - h_bar, x + 2, 42], fill=col)
            draw_text_3x5(img, "PLAYING", 50, pal["fg_secondary"], center=True)
            frames.append(img)

    elif mode_id in ("weather.day", "weather.night"):
        temp_c = int(p.get("temp_c", 20 if mode_id == "weather.day" else 11))
        w_kind = str(p.get("weather_kind") or ("clear_day" if mode_id == "weather.day" else "clear_night"))
        t_str = f"{temp_c}"
        # Center temperature digits + °C unit together cleanly
        digits_w = len(t_str) * 9 - 2
        total_w = digits_w + 2 + 7  # 2px gap + 2-char 3x5 ("°C")
        start_x = max(2, (size - total_w) // 2)
        for f in range(6):
            img = _new()
            _draw_weather_scene(img, w_kind, f, pal, offset_y=2)
            end_x = draw_text_7x11(img, t_str, 30, pal["fg"], center=False, x=start_x)
            draw_text_3x5(img, "°C", 31, pal["fg_secondary"], center=False, x=end_x)
            draw_text_3x5(img, w_kind.replace("_", " ").upper()[:12], 49, pal["muted"], center=True)
            frames.append(img)

    # ── 7. AMBIENT & ARTISTIC ─────────────────────────────────────────────────
    elif mode_id == "ambient.aurora":
        for f in range(8):
            img = _new()
            px = img.load()
            for x in range(size):
                y1 = int(26 + 8 * math.sin(x * 0.12 + f * 0.78))
                y2 = int(36 + 7 * math.cos(x * 0.10 - f * 0.78))
                for dy in range(-3, 4):
                    fade = 1.0 - abs(dy) / 4.0
                    if 0 <= y1 + dy < size:
                        px[x, y1 + dy] = dim_rgb(pal["green"], fade * 0.85)
                    if 0 <= y2 + dy < size:
                        px[x, y2 + dy] = dim_rgb(pal["purple"], fade * 0.75)
            frames.append(img)

    elif mode_id == "ambient.starfield":
        stars = [
            (7, 9), (19, 15), (41, 8), (55, 19), (12, 34), (29, 28),
            (48, 36), (9, 51), (24, 48), (39, 54), (56, 49), (33, 12),
        ]
        for f in range(8):
            img = _new()
            px = img.load()
            for idx, (sx, sy) in enumerate(stars):
                phase = 0.25 + 0.75 * (0.5 + 0.5 * math.sin((f + idx) * math.pi / 4.0))
                col = dim_rgb(pal["fg"] if idx % 3 else pal["blue"], phase)
                px[sx, sy] = col
            frames.append(img)

    else:  # ambient.seasonal
        season_col = pal.get(str(p.get("season_color") or "amber"), pal["amber"])
        pts = [
            (7, 6), (23, 14), (41, 9), (55, 19), (14, 29),
            (34, 26), (49, 37), (9, 46), (27, 51), (45, 56), (19, 39), (57, 48),
        ]
        for f in range(8):
            img = _new()
            px = img.load()
            for idx, (bx, by) in enumerate(pts):
                x = (bx + ((f + idx) % 3) - 1) % size
                y = (by + f * 3) % size
                px[x, y] = dim_rgb(season_col, 0.9 if idx % 2 == 0 else 0.45)
                if y + 1 < size:
                    px[x, y + 1] = dim_rgb(season_col, 0.35)
            frames.append(img)

    if brightness_pct < 100:
        frames = [apply_brightness_preview(fr, brightness_pct) for fr in frames]
    return frames, spec.default_frame_ms


def render_mode_gif(
    mode_id: str,
    *,
    params: Optional[Dict[str, Any]] = None,
    appearance: str = "dark",
    accent_hex: Optional[str] = None,
    brightness_pct: int = 100,
    speed_multiplier: float = 1.0,
    rtc: bool = False,
) -> bytes:
    frames, delay_ms = render_mode_frames(
        mode_id, params=params, appearance=appearance, accent_hex=accent_hex, brightness_pct=brightness_pct, rtc=rtc,
    )
    eff_delay = max(60, min(1500, int(round(delay_ms / max(0.25, min(3.0, float(speed_multiplier)))))))
    buf = io.BytesIO()
    pal_frames = [fr.convert("P", palette=Image.Palette.ADAPTIVE, colors=48) for fr in frames]
    pal_frames[0].save(
        buf,
        format="GIF",
        save_all=True,
        append_images=pal_frames[1:],
        duration=eff_delay,
        loop=0,
        optimize=True,
    )
    return buf.getvalue()


def render_mode_png(
    mode_id: str,
    *,
    params: Optional[Dict[str, Any]] = None,
    appearance: str = "dark",
    accent_hex: Optional[str] = None,
    brightness_pct: int = 100,
    frame_index: int = 0,
    scale: int = 1,
) -> bytes:
    frames, _ = render_mode_frames(
        mode_id, params=params, appearance=appearance, accent_hex=accent_hex, brightness_pct=brightness_pct,
    )
    fr = frames[frame_index % len(frames)]
    if scale > 1:
        fr = fr.resize((fr.width * scale, fr.height * scale), resample=Image.Resampling.NEAREST)
    buf = io.BytesIO()
    fr.save(buf, format="PNG")
    return buf.getvalue()


@dataclass(frozen=True)
class PixelProgram:
    """What a Pixel Studio mode becomes on the panel: a GIF, or an RTC clock (background + live regions)."""

    mode_id: str
    gif: bytes
    regions: Optional[List[Dict[str, Any]]] = None  # None: plain GIF program

    @property
    def is_rtc(self) -> bool:
        return self.regions is not None


class HardwareUnsupported(ValueError):
    """The mode cannot stay correct on the panel (see TIME_BAKED_MODES)."""


def hardware_supported(mode_id: str) -> bool:
    return mode_id in PIXEL_MODE_CATALOG and mode_id not in TIME_BAKED_MODES


def render_mode_program(
    mode_id: str,
    *,
    params: Optional[Dict[str, Any]] = None,
    appearance: str = "dark",
    accent_hex: Optional[str] = None,
    brightness_pct: int = 100,
    speed_multiplier: float = 1.0,
) -> PixelProgram:
    """Render a mode for the panel. Digital clocks become hardware RTC programs that keep time on
    their own; time-baked modes raise HardwareUnsupported instead of freezing on the panel."""
    if not hardware_supported(mode_id):
        raise HardwareUnsupported(f"{PIXEL_MODE_CATALOG[mode_id].label if mode_id in PIXEL_MODE_CATALOG else mode_id} "
                                  "can't keep time on the panel; pick a digital clock")
    layout = RTC_CLOCK_LAYOUTS.get(mode_id)
    gif = render_mode_gif(
        mode_id, params=params, appearance=appearance, accent_hex=accent_hex,
        brightness_pct=brightness_pct, speed_multiplier=speed_multiplier, rtc=layout is not None,
    )
    if layout is None:
        return PixelProgram(mode_id, gif)
    pal = led_palette("red_night" if (mode_id == "clock.night" or appearance == "red_night") else appearance)
    scale = max(10, min(100, int(brightness_pct))) / 100.0
    regions = []
    for reg in layout:
        r = {k: v for k, v in reg.items() if k != "color"}
        r["color"] = tuple(int(c * scale) for c in pal[reg["color"]])
        r["bg_color"] = (0, 0, 0)
        regions.append(r)
    return PixelProgram(mode_id, gif, regions)
