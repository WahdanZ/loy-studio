#!/usr/bin/env python3
"""
LOY Studio 2.0 — Smart Desk Features, Mac Context Awareness, Webhook Alerts & Weather Clock.

100% local by default:
  - Mac Context Detection: active call/camera/mic, frontmost app (Coding/Meeting), HID idle time,
    and optional Apple Calendar upcoming meeting check.
  - Temporary Pixel Alert GIFs for `POST /api/notify` (success, error, warning, info, meeting, water).
  - Hydration water-drop reminder GIF generator.
  - Opt-in keyless Open-Meteo Weather fetcher + animated 64x64 pixel weather background for
    autonomous Hardware RTC Clocks (`type_bg = 4`).
"""

from __future__ import annotations

import datetime
import io
import json
import math
import re
import ssl
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from typing import Any, Dict, List, Optional, Tuple

from PIL import Image, ImageDraw

from app.pixel_design import (
    FONT_5X7,
    draw_pixel_circle,
    draw_pixel_line,
    draw_text_3x5,
    draw_text_5x7,
    led_palette,
)

RGB = Tuple[int, int, int]

CODING_APPS = {
    "code", "visual studio code", "cursor", "antigravity", "xcode", "terminal",
    "iterm2", "warp", "ghostty", "alacritty", "kitty", "pycharm", "intellij idea",
    "webstorm", "goland", "clion", "zed", "sublime text", "neovide",
}

MEETING_APPS = {
    "zoom.us", "facetime", "microsoft teams", "MSTeams", "webex", "around", "tuple",
}

def draw_bitmap_str(img: Image.Image, text: str, y: int, color: RGB, *, center: bool = True, x: int = 2) -> None:
    draw_text_5x7(img, text, y, color, center=center, x=x, max_chars=10)


def _frames_to_gif(frames: List[Image.Image], duration_ms: int = 100) -> bytes:
    pal = [f.convert("P", palette=Image.Palette.ADAPTIVE, colors=48, dither=Image.Dither.NONE) for f in frames]
    buf = io.BytesIO()
    pal[0].save(
        buf, format="GIF", save_all=True, append_images=pal[1:],
        duration=duration_ms, loop=0, disposal=2, optimize=True,
    )
    return buf.getvalue()


# ---------------------------------------------------------------------------
# 1. Local macOS Context Detection (Zero Cloud)
# ---------------------------------------------------------------------------

def get_macos_idle_seconds() -> int:
    """Return user HID idle time in seconds via ioreg (no permissions needed)."""
    try:
        out = subprocess.check_output(["ioreg", "-c", "IOHIDSystem", "-d", "4"], text=True, stderr=subprocess.DEVNULL, timeout=1.5)
        m = re.search(r'"HIDIdleTime"\s*=\s*(\d+)', out)
        if m:
            return int(int(m.group(1)) / 1_000_000_000)
    except Exception:
        pass
    return 0


def get_macos_camera_or_call_active() -> bool:
    """Detect whether macOS camera hardware or active call host process (CptHost/FaceTime) is active."""
    # 1. Check Apple Silicon / Intel camera active state in ioreg
    try:
        out = subprocess.check_output(
            ["ioreg", "-r", "-n", "AppleH13CamIn", "-d", "1"], text=True, stderr=subprocess.DEVNULL, timeout=1.2
        )
        if '"FrontCameraStreaming" = Yes' in out or '"PowerState" = 4' in out:
            return True
    except Exception:
        pass
    # 2. Check Zoom active meeting host process `CptHost` or active FaceTime call
    try:
        ps = subprocess.check_output(["ps", "-ax", "-o", "comm="], text=True, stderr=subprocess.DEVNULL, timeout=1.2)
        if "CptHost" in ps:  # Zoom only spawns CptHost while inside a live meeting!
            return True
    except Exception:
        pass
    return False


def get_macos_frontmost_app() -> str:
    """Return the name of the frontmost macOS application."""
    script = 'tell application "System Events" to get name of first application process whose frontmost is true'
    try:
        return subprocess.check_output(["osascript", "-e", script], text=True, stderr=subprocess.DEVNULL, timeout=1.5).strip()
    except Exception:
        return ""


_cal_cache: Dict[str, Any] = {"ts": 0.0, "key": "", "event": None}

_ICS_WEEKDAYS = {"MO": 0, "TU": 1, "WE": 2, "TH": 3, "FR": 4, "SA": 5, "SU": 6}


def _parse_ics_dt(raw: str) -> Optional[datetime.datetime]:
    """Parse an ICS DTSTART value (YYYYMMDDTHHMMSS[Z]) into local naive datetime."""
    val = raw.strip()
    if len(val) < 15 or "T" not in val:
        return None
    try:
        if val.endswith("Z"):
            utc_dt = datetime.datetime.strptime(val[:15], "%Y%m%dT%H%M%S").replace(tzinfo=datetime.timezone.utc)
            return utc_dt.astimezone().replace(tzinfo=None)
        return datetime.datetime.strptime(val[:15], "%Y%m%dT%H%M%S")
    except Exception:
        return None


def _pick_meetings(
    items: List[Tuple[datetime.datetime, Optional[datetime.datetime], str]],
    now: datetime.datetime,
    horizon: datetime.datetime,
    source: str,
) -> Optional[Dict[str, Any]]:
    """Pick the next meeting (earliest start >= now-1min) plus the meeting in progress, if any.

    The returned dict keeps the old shape for the NEXT meeting ({title, minutes_left, source}) so the
    5-minute meeting alert is unchanged, and adds ``current`` = {title, ends_in} for a meeting that
    has started but not ended. Without this, a meeting dropped off the clock a minute after it began
    and the later meeting took its place.
    """
    grace = datetime.timedelta(minutes=1)
    upcoming = sorted((st, t) for st, _en, t in items if now - grace <= st <= horizon)
    ongoing = sorted(
        ((st, en, t) for st, en, t in items if en is not None and st < now - grace and en > now),
        key=lambda x: x[0], reverse=True,  # most recently started first
    )
    # Today's whole schedule for the 24h day bar: (start_min, end_min, title) from midnight, clipped.
    midnight = now.replace(hour=0, minute=0, second=0, microsecond=0)
    day: List[Tuple[int, int, str]] = []
    for st, en, t in items:
        en2 = en if en and en > st else st + datetime.timedelta(minutes=30)
        a = max(0, int((st - midnight).total_seconds() // 60))
        b = min(1440, int((en2 - midnight).total_seconds() // 60))
        if b > a:
            day.append((a, b, t[:24]))
    day.sort()
    if not upcoming and not ongoing:
        if not day:
            return None
        # Meetings today, but all done: keep the day bar, nothing to announce.
        return {"source": source, "title": "", "minutes_left": -1, "day": day}
    event: Dict[str, Any] = {"source": source, "day": day}
    if upcoming:
        st, title = upcoming[0]
        event["title"] = title[:24]
        event["minutes_left"] = max(0, int(round((st - now).total_seconds() / 60.0)))
    if ongoing:
        _st, en, title = ongoing[0]
        event["current"] = {"title": title[:24], "ends_in": max(1, int(round((en - now).total_seconds() / 60.0)))}
        if not upcoming:
            # Only a meeting in progress: show it, but never trigger the "starts in 5 min" alert.
            event["title"] = title[:24]
            event["minutes_left"] = -1
    return event


def _fetch_upcoming_ics_event(ics_url: str, within_minutes: int = 120) -> Optional[Dict[str, Any]]:
    """Fetch a standard .ics calendar feed (Google / Outlook / Apple) and find the next meeting."""
    ctx = _build_ssl_context()
    url = ics_url.strip()
    if url.lower().startswith("webcal://"):
        url = "https://" + url[len("webcal://"):]
    # Only web feeds: urllib would otherwise also open file:// and other local schemes
    if not url.lower().startswith(("https://", "http://")):
        raise ValueError("Calendar URL must be an https:// (or webcal://) feed")
    req = urllib.request.Request(url, headers={"User-Agent": "LOY-Studio/3.0"})
    with urllib.request.urlopen(req, timeout=8, context=ctx) as r:
        raw_text = r.read(5 * 1024 * 1024).decode("utf-8", errors="replace")

    # Unfold folded ICS lines (RFC 5545)
    unfolded = re.sub(r"\r?\n[ \t]", "", raw_text)
    now = datetime.datetime.now()
    horizon = now + datetime.timedelta(minutes=max(15, int(within_minutes)))
    items: List[Tuple[datetime.datetime, Optional[datetime.datetime], str]] = []

    for block in unfolded.split("BEGIN:VEVENT")[1:]:
        body = block.split("END:VEVENT", 1)[0]
        summary = ""
        dtstart: Optional[datetime.datetime] = None
        dtend: Optional[datetime.datetime] = None
        duration: Optional[datetime.timedelta] = None
        rrule = ""
        for line in body.splitlines():
            if line.startswith("SUMMARY:"):
                summary = line[8:].strip().replace("\\,", ",").replace("\\n", " ")
            elif line.startswith("DTSTART"):
                parts = line.split(":", 1)
                if len(parts) == 2:
                    dtstart = _parse_ics_dt(parts[1])
            elif line.startswith("DTEND"):
                parts = line.split(":", 1)
                if len(parts) == 2:
                    dtend = _parse_ics_dt(parts[1])
            elif line.startswith("DURATION:"):
                m_d = re.match(r"P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?)?", line[9:].strip())
                if m_d and any(m_d.groups()):
                    d_, h_, mi_ = (int(g or 0) for g in m_d.groups())
                    duration = datetime.timedelta(days=d_, hours=h_, minutes=mi_)
            elif line.startswith("RRULE:"):
                rrule = line[6:].strip().upper()
        if not dtstart or not summary:
            continue
        length = (dtend - dtstart) if dtend and dtend > dtstart else duration

        occ = dtstart
        if occ < now and rrule:
            # Handle common recurring meetings (DAILY / WEEKLY): today's occurrence, even if it is in progress
            if "FREQ=DAILY" in rrule:
                occ = datetime.datetime.combine(now.date(), dtstart.time())
                if occ + (length or datetime.timedelta(minutes=1)) < now:
                    occ += datetime.timedelta(days=1)
            elif "FREQ=WEEKLY" in rrule:
                m_by = re.search(r"BYDAY=([A-Z,]+)", rrule)
                days = [_ICS_WEEKDAYS[d] for d in m_by.group(1).split(",") if d in _ICS_WEEKDAYS] if m_by else [dtstart.weekday()]
                if now.weekday() in days:
                    occ = datetime.datetime.combine(now.date(), dtstart.time())
        items.append((occ, occ + length if length else None, summary))

    return _pick_meetings(items, now, horizon, "ics")


_ek_store_singleton = None


def _get_ek_store(request_access: bool = False):
    """Return a native macOS EventKit EKEventStore (triggers permission prompt if request_access=True)."""
    global _ek_store_singleton
    if sys.platform != "darwin":
        return None
    try:
        import threading
        import EventKit  # type: ignore

        if _ek_store_singleton is None:
            _ek_store_singleton = EventKit.EKEventStore.alloc().init()
        store = _ek_store_singleton
        status = int(EventKit.EKEventStore.authorizationStatusForEntityType_(0))
        # macOS 14+: 0=NotDetermined, 1=Restricted, 2=Denied, 3=FullAccess, 4=WriteOnly
        if status in (0, 4) and request_access:
            done = threading.Event()
            if hasattr(store, "requestFullAccessToEventsWithCompletion_"):
                store.requestFullAccessToEventsWithCompletion_(lambda granted, err: done.set())
            else:
                store.requestAccessToEntityType_completion_(0, lambda granted, err: done.set())
            done.wait(timeout=15.0)
            # Re-init store after permission grant so macOS refreshes calendars immediately
            _ek_store_singleton = EventKit.EKEventStore.alloc().init()
            store = _ek_store_singleton
        return store
    except Exception:
        return None


def get_macos_calendar_auth_status() -> str:
    if sys.platform != "darwin":
        return "unsupported"
    try:
        import EventKit  # type: ignore

        st = int(EventKit.EKEventStore.authorizationStatusForEntityType_(0))
        return {0: "not_determined", 1: "restricted", 2: "denied", 3: "authorized", 4: "write_only"}.get(st, str(st))
    except Exception:
        return "unavailable"


def list_macos_calendars(*, request_access: bool = False) -> List[Dict[str, str]]:
    """List all macOS EventKit calendars with their account/source (e.g. Exchange, iCloud, On My Mac)."""
    if sys.platform != "darwin":
        return []
    store = _get_ek_store(request_access=request_access)
    if store is None:
        return []
    try:
        cals = store.calendarsForEntityType_(0) or []
        out: List[Dict[str, str]] = []
        for c in cals:
            cid = str(c.calendarIdentifier() or "")
            title = str(c.title() or "Calendar")
            src_obj = c.source()
            src = str(src_obj.title() or "") if src_obj else ""
            out.append({"id": cid, "title": title, "source": src})
        out.sort(key=lambda x: (x["source"].lower(), x["title"].lower()))
        return out
    except Exception:
        return []


def _get_macos_eventkit_event(within_minutes: int = 120, calendar_name: str = "") -> Optional[Dict[str, Any]]:
    """Fast native macOS EventKit query via PyObjC (handles recurring meetings & calendar filter)."""
    store = _get_ek_store(request_access=False)
    if store is None:
        return None
    try:
        from Foundation import NSDate  # type: ignore

        # A long-lived EKEventStore in this run-loop-less thread never processes change notifications,
        # so meetings added or accepted after LOY started were invisible. Pull fresh data every query.
        try:
            store.refreshSourcesIfNecessary()
            store.reset()
        except Exception:
            pass
        cal_list = None
        fv = calendar_name.strip()
        if fv:
            all_cals = store.calendarsForEntityType_(0) or []
            matched = []
            for c in all_cals:
                cid = str(c.calendarIdentifier() or "")
                ctitle = str(c.title() or "")
                csrc = str(c.source().title() or "") if c.source() else ""
                label = f"{csrc} · {ctitle}" if csrc else ctitle
                if fv in (cid, ctitle, label):
                    matched.append(c)
            if not matched:
                return None
            cal_list = matched

        now_ns = NSDate.date()
        now_dt0 = datetime.datetime.now()
        since_midnight = (now_dt0 - now_dt0.replace(hour=0, minute=0, second=0, microsecond=0)).total_seconds()
        # From midnight (for the day bar) to the later of end-of-day and the look-ahead window.
        start_ns = now_ns.dateByAddingTimeInterval_(-since_midnight)
        end_ns = now_ns.dateByAddingTimeInterval_(max(float(within_minutes) * 60.0, 86400.0 - since_midnight))
        pred = store.predicateForEventsWithStartDate_endDate_calendars_(start_ns, end_ns, cal_list)
        evs = store.eventsMatchingPredicate_(pred) or []
        now_dt = datetime.datetime.now()
        items: List[Tuple[datetime.datetime, Optional[datetime.datetime], str]] = []
        for ev in evs:  # the predicate also returns meetings that started earlier and are still running
            if ev.isAllDay():
                continue
            st = now_dt + datetime.timedelta(seconds=float(ev.startDate().timeIntervalSinceDate_(now_ns)))
            en = now_dt + datetime.timedelta(seconds=float(ev.endDate().timeIntervalSinceDate_(now_ns))) if ev.endDate() else None
            items.append((st, en, str(ev.title() or "Meeting").strip()))
        return _pick_meetings(items, now_dt, now_dt + datetime.timedelta(minutes=within_minutes), "eventkit")
    except Exception:
        pass
    return None


def get_upcoming_calendar_event(within_minutes: int = 120, ics_url: str = "", calendar_name: str = "") -> Optional[Dict[str, Any]]:
    """Query ICS feed (if configured) or native macOS EventKit/Calendar for upcoming meetings (cached 45s)."""
    now = time.time()
    cache_key = f"{ics_url.strip()}|{calendar_name.strip()}|{within_minutes}"
    if _cal_cache["key"] == cache_key and (now - _cal_cache["ts"] < 45):
        return _cal_cache["event"]

    event = None
    if ics_url and ics_url.strip().startswith(("http://", "https://")):
        try:
            event = _fetch_upcoming_ics_event(ics_url.strip(), within_minutes=within_minutes)
        except Exception:
            event = None
    elif sys.platform == "darwin":
        event = _get_macos_eventkit_event(within_minutes=within_minutes, calendar_name=calendar_name)
        if event is None and not calendar_name.strip():
            # Fallback to AppleScript Calendar.app
            script = f'''
            set nowDate to current date
            set endDate to nowDate + ({int(within_minutes)} * minutes)
            set bestTitle to ""
            set bestStart to missing value
            tell application "Calendar"
                repeat with cal in calendars
                    set evs to (every event of cal whose start date ≥ nowDate and start date ≤ endDate)
                    repeat with ev in evs
                        if bestStart is missing value or (start date of ev) < bestStart then
                            set bestStart to start date of ev
                            set bestTitle to summary of ev
                        end if
                    end repeat
                end repeat
            end tell
            if bestStart is not missing value then
                return bestTitle & "||" & ((round ((bestStart - nowDate) / 60)) as string)
            end if
            return ""
            '''
            try:
                out = subprocess.check_output(["osascript", "-e", script], text=True, stderr=subprocess.DEVNULL, timeout=4.0).strip()
                if "||" in out:
                    title, mins = out.split("||", 1)
                    event = {"title": title.strip()[:24], "minutes_left": max(0, int(float(mins.strip()))), "source": "applescript"}
            except Exception:
                pass

    _cal_cache["ts"] = now
    _cal_cache["key"] = cache_key
    _cal_cache["event"] = event
    return event


def _get_windows_context() -> Tuple[str, int]:
    """Return (foreground_window_title, idle_seconds) on Windows via Win32 ctypes."""
    try:
        import ctypes

        class LASTINPUTINFO(ctypes.Structure):
            _fields_ = [("cbSize", ctypes.c_uint), ("dwTime", ctypes.c_uint)]

        lii = LASTINPUTINFO()
        lii.cbSize = ctypes.sizeof(LASTINPUTINFO)
        idle_s = 0
        if ctypes.windll.user32.GetLastInputInfo(ctypes.byref(lii)):
            ms = ctypes.windll.kernel32.GetTickCount() - lii.dwTime
            idle_s = max(0, int(ms / 1000))

        hwnd = ctypes.windll.user32.GetForegroundWindow()
        buf = ctypes.create_unicode_buffer(256)
        ctypes.windll.user32.GetWindowTextW(hwnd, buf, 256)
        return buf.value.strip(), idle_s
    except Exception:
        return "", 0


def detect_mac_context(*, check_calendar: bool = False, ics_url: str = "", calendar_name: str = "") -> Dict[str, Any]:
    next_event = get_upcoming_calendar_event(120, ics_url=ics_url, calendar_name=calendar_name) if check_calendar else None
    if sys.platform == "win32":
        front_app, idle_s = _get_windows_context()
        front_lower = front_app.lower()
        in_call = any(k in front_lower for k in ("zoom", "teams", "meet", "webex", "slack huddle"))
        is_coding = any(k in front_lower for k in CODING_APPS)
        return {
            "front_app": front_app,
            "in_call": in_call,
            "is_coding": is_coding,
            "idle_seconds": idle_s,
            "next_event": next_event,
        }
    front_app = get_macos_frontmost_app()
    front_lower = front_app.lower()
    in_call = get_macos_camera_or_call_active() or (front_lower in MEETING_APPS)
    is_coding = any(k in front_lower for k in CODING_APPS)
    idle_s = get_macos_idle_seconds()
    return {
        "front_app": front_app,
        "in_call": in_call,
        "is_coding": is_coding,
        "idle_seconds": idle_s,
        "next_event": next_event,
    }


# ---------------------------------------------------------------------------
# 2. Animated Notification / Webhook Alert GIFs & Hydration GIF
# ---------------------------------------------------------------------------

_PAL = led_palette("dark")

STYLE_THEMES: Dict[str, Tuple[RGB, RGB]] = {
    "success": (_PAL["green"], (22, 68, 50)),
    "error":   (_PAL["red"], (82, 24, 22)),
    "warning": (_PAL["amber"], (82, 58, 24)),
    "meeting": (_PAL["red"], (82, 24, 22)),
    "water":   (_PAL["blue"], (22, 52, 76)),
    "info":    (_PAL["blue"], (22, 52, 76)),
}


def render_notification_gif(
    title: str = "ALERT",
    subtitle: str = "",
    style: str = "info",
    size: int = 64,
) -> bytes:
    """Generate a calm, crisp 10-frame animated 64x64 alert GIF for `POST /api/notify`."""
    return _frames_to_gif(render_notification_frames(title, subtitle, style, size), duration_ms=110)


def render_notification_frames(
    title: str = "ALERT",
    subtitle: str = "",
    style: str = "info",
    size: int = 64,
) -> List[Image.Image]:
    """The RGB frames of render_notification_gif() using Track 01 borderless calm LED grammar."""
    fg, dim = STYLE_THEMES.get(style, STYLE_THEMES["info"])
    primary_txt = _PAL["fg"]
    muted_txt = _PAL["muted"]
    frames: List[Image.Image] = []
    n = 10
    for f in range(n):
        img = Image.new("RGB", (size, size), (0, 0, 0))
        d = ImageDraw.Draw(img)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        ring_col = tuple(min(255, int(dim[i] + (fg[i] - dim[i]) * (0.45 + 0.55 * pulse))) for i in range(3))
        cx, cy = size // 2, 21

        if style == "success":
            draw_pixel_circle(img, cx, cy, 15, ring_col, ring_width=2)
            draw_pixel_line(img, cx - 7, cy, cx - 2, cy + 5, fg, width=3)
            draw_pixel_line(img, cx - 2, cy + 5, cx + 8, cy - 5, fg, width=3)
        elif style == "error":
            draw_pixel_circle(img, cx, cy, 15, ring_col, ring_width=2)
            draw_pixel_line(img, cx - 6, cy - 6, cx + 6, cy + 6, fg, width=3)
            draw_pixel_line(img, cx + 6, cy - 6, cx - 6, cy + 6, fg, width=3)
        elif style == "warning":
            # 8-ray calm attention spark (matches Track 01 Agent Attention)
            r_in = 6
            r_out = 13 + int(round(pulse * 2))
            for k in range(8):
                ang = k * math.pi / 4.0
                x0, y0 = round(cx + r_in * math.cos(ang)), round(cy + r_in * math.sin(ang))
                x1, y1 = round(cx + r_out * math.cos(ang)), round(cy + r_out * math.sin(ang))
                draw_pixel_line(img, x0, y0, x1, y1, fg if k % 2 == 0 else ring_col, width=2)
        elif style == "meeting":
            # Live broadcast dot + subtle pulsing ring
            draw_pixel_circle(img, cx, cy, 7, fg)
            draw_pixel_circle(img, cx, cy, 12 + int(round(pulse * 2)), ring_col, ring_width=1)
        elif style == "water":
            dy = (f % 4)
            d.polygon([(cx, cy - 11 + dy), (cx - 7, cy + 1 + dy), (cx + 7, cy + 1 + dy)], fill=fg)
            d.ellipse([cx - 7, cy - 3 + dy, cx + 7, cy + 8 + dy], fill=fg)
        else:
            r = 10 + int(round(pulse * 2))
            draw_pixel_circle(img, cx, cy, r, ring_col, ring_width=2)
            draw_pixel_circle(img, cx, cy, 3, primary_txt)

        t_clean = str(title or "").strip().upper()
        s_clean = str(subtitle or "").strip().upper()
        if s_clean:
            if len(t_clean) <= 9:
                draw_text_5x7(img, t_clean, 41, primary_txt if style != "success" else muted_txt, center=True, max_chars=9)
            else:
                draw_text_3x5(img, t_clean[:14], 42, primary_txt, center=True)
            if len(s_clean) <= 9:
                draw_text_5x7(img, s_clean, 52, fg, center=True, max_chars=9)
            else:
                draw_text_3x5(img, s_clean[:14], 53, fg, center=True)
        else:
            if len(t_clean) <= 9:
                draw_text_5x7(img, t_clean, 46, primary_txt, center=True, max_chars=9)
            else:
                draw_text_3x5(img, t_clean[:14], 47, primary_txt, center=True)
        frames.append(img)
    return frames


def render_hydration_gif(size: int = 64) -> bytes:
    """Generate a smooth 12-frame animated water-drop hydration reminder GIF."""
    frames: List[Image.Image] = []
    n = 12
    for f in range(n):
        img = Image.new("RGB", (size, size), (0, 0, 0))
        d = ImageDraw.Draw(img)

        # Pixel glass cup
        d.line([(20, 18), (22, 43), (42, 43), (44, 18)], fill=(140, 225, 255), width=2)
        # Water level inside cup with gentle wave
        for x in range(23, 42):
            wy = 30 + int(round(math.sin((x * 0.45) + (f / n) * 2 * math.pi) * 1.4))
            d.line([(x, wy), (x, 41)], fill=(5, 185, 245))
            img.putpixel((x, wy), (190, 250, 255))

        # Falling water droplet from top into glass
        drop_y = 6 + int((f / n) * 20)
        if drop_y < 26:
            d.polygon([(32, drop_y - 4), (29, drop_y + 1), (35, drop_y + 1)], fill=(60, 230, 255))
            d.ellipse([29, drop_y, 35, drop_y + 5], fill=(60, 230, 255))
        else:
            # Splash ripples
            rad = (f - 6) * 2
            d.arc([32 - rad, 27, 32 + rad, 31], start=180, end=360, fill=(210, 255, 255))

        draw_bitmap_str(img, "DRINK H2O", 51, (60, 230, 255))
        frames.append(img)
    return _frames_to_gif(frames, duration_ms=100)


# ---------------------------------------------------------------------------
# 3. Opt-In Keyless Open-Meteo Weather + Animated Pixel Weather Clock BG
# ---------------------------------------------------------------------------

def _build_ssl_context() -> ssl.SSLContext:
    """Use OS native trust store (macOS Keychain / Windows Cert Store, including corporate CAs) or bundled certifi."""
    try:
        import truststore  # type: ignore

        return truststore.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    except Exception:
        pass
    try:
        import certifi  # type: ignore

        return ssl.create_default_context(cafile=certifi.where())
    except Exception:
        return ssl.create_default_context()


def fetch_open_meteo_weather(city: str) -> Dict[str, Any]:
    """Fetch current temperature & WMO weather code from keyless Open-Meteo API."""
    ctx = _build_ssl_context()
    q = urllib.parse.quote(city.strip() or "Berlin")
    geo_url = f"https://geocoding-api.open-meteo.com/v1/search?name={q}&count=1&language=en&format=json"
    with urllib.request.urlopen(geo_url, timeout=6, context=ctx) as r:
        geo = json.loads(r.read().decode("utf-8"))
    results = geo.get("results") or []
    if not results:
        raise ValueError(f"City not found: {city}")
    loc = results[0]
    lat, lon = loc["latitude"], loc["longitude"]
    name = loc.get("name", city)

    wx_url = f"https://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}&current=temperature_2m,weather_code,is_day"
    with urllib.request.urlopen(wx_url, timeout=6, context=ctx) as r:
        wx = json.loads(r.read().decode("utf-8"))
    cur = wx.get("current") or {}
    code = int(cur.get("weather_code", 0))
    temp_c = round(float(cur.get("temperature_2m", 20.0)))
    is_day = bool(cur.get("is_day", 1))
    kind = _wmo_to_kind(code, is_day)
    return {"city": name, "temp_c": temp_c, "weather_code": code, "kind": kind, "is_day": is_day}


def _wmo_to_kind(code: int, is_day: bool) -> str:
    if code == 0:
        return "clear_day" if is_day else "clear_night"
    if code in (1, 2, 3, 45, 48):
        return "cloudy"
    if code in (71, 73, 75, 77, 85, 86):
        return "snow"
    if code in (95, 96, 99):
        return "storm"
    return "rain"


def render_weather_clock_bg_gif(temp_c: int, kind: str = "clear_day", city: str = "", size: int = 64) -> bytes:
    """
    Render a calm, bold 12-frame 64x64 animated pixel weather scene in the lower half (y=29..63)
    matching the Track 01/02 Design Lab, leaving y=2..26 clean for autonomous RTC `{hh}:{mm}`.
    """
    frames: List[Image.Image] = []
    n = 12
    temp_str = f"{temp_c:+d}°" if temp_c < 0 else f"{temp_c}°"
    city_short = (city or "").strip()[:12].upper()

    for f in range(n):
        img = Image.new("RGB", (size, size), (0, 0, 0))
        d = ImageDraw.Draw(img)
        t = f / n

        # Subtle Track 01 horizon hairline between top RTC clock and lower weather zone
        d.line([(6, 26), (size - 7, 26)], fill=_PAL["track"])

        # Left side (x=6..28, y=30..50): crisp Track 01 weather icon
        icx, icy = 17, 40
        if kind == "clear_day":
            draw_pixel_circle(img, icx, icy, 6, _PAL["amber"])
            for k in range(8):
                ang = 2 * math.pi * (k / 8.0 + t * 0.25)
                x0, y0 = round(icx + 8 * math.cos(ang)), round(icy + 8 * math.sin(ang))
                x1, y1 = round(icx + 10 * math.cos(ang)), round(icy + 10 * math.sin(ang))
                draw_pixel_line(img, x0, y0, x1, y1, _PAL["amber"], width=1)
        elif kind == "clear_night":
            draw_pixel_circle(img, icx, icy, 7, _PAL["amber"])
            draw_pixel_circle(img, icx + 4, icy - 2, 6, (0, 0, 0))
            if f % 2 == 0:
                img.putpixel((icx - 9, icy - 6), _PAL["fg_secondary"])
                img.putpixel((icx + 8, icy + 6), _PAL["fg"])
        elif kind == "cloudy":
            dx = int(round(math.sin(2 * math.pi * t) * 1.5))
            draw_pixel_circle(img, icx - 2 + dx, icy - 4, 6, _PAL["amber"])
            draw_pixel_circle(img, icx + 2 + dx, icy + 1, 6, _PAL["fg"])
            draw_pixel_circle(img, icx - 6 + dx, icy + 3, 5, _PAL["fg"])
            d.rectangle([icx - 10 + dx, icy + 3, icx + 8 + dx, icy + 7], fill=_PAL["fg"])
        elif kind == "snow":
            draw_pixel_circle(img, icx, icy - 4, 6, _PAL["fg_secondary"])
            d.rectangle([icx - 8, icy - 3, icx + 8, icy + 1], fill=_PAL["fg_secondary"])
            for k, sx in enumerate((icx - 6, icx, icx + 6)):
                sy = icy + 3 + ((f * 2 + k * 3) % 8)
                if sy < 52:
                    d.rectangle([sx, sy, sx + 1, sy + 1], fill=_PAL["fg"])
        elif kind == "storm":
            draw_pixel_circle(img, icx, icy - 4, 6, _PAL["muted"])
            d.rectangle([icx - 8, icy - 3, icx + 8, icy + 1], fill=_PAL["muted"])
            if f % 3 == 0:
                draw_pixel_line(img, icx + 1, icy + 1, icx - 2, icy + 6, _PAL["amber"], width=2)
                draw_pixel_line(img, icx - 2, icy + 6, icx + 2, icy + 10, _PAL["amber"], width=2)
        else:  # rain
            draw_pixel_circle(img, icx, icy - 4, 6, _PAL["fg_secondary"])
            d.rectangle([icx - 8, icy - 3, icx + 8, icy + 1], fill=_PAL["fg_secondary"])
            for k, rx in enumerate((icx - 5, icx, icx + 5)):
                ry = icy + 3 + ((f * 2 + k * 3) % 8)
                if ry < 50:
                    draw_pixel_line(img, rx, ry, rx - 1, min(51, ry + 2), _PAL["blue"], width=1)

        # Right side (x=31..61): bold 3x5 scale=3 (9x15px) or scale=2 temperature
        scale = 3 if len(temp_str) <= 3 else 2
        ty = 32 if scale == 3 else 35
        draw_text_3x5(img, temp_str, ty, _PAL["fg"], scale=scale, center=False, x=32)

        # Bottom centered city caption in calm Track 01 muted/blue
        if city_short:
            draw_text_3x5(img, city_short, 55, _PAL["muted"], scale=1, center=True)

        frames.append(img)
    return _frames_to_gif(frames, duration_ms=120)


def render_calendar_clock_bg_gif(
    event: Optional[Dict[str, Any]], size: int = 64, now: Optional[datetime.datetime] = None
) -> bytes:
    """
    Workday Calendar Clock (Track 01/02): day label + 24-hour timeline under the hardware RTC clock.

      y=2..27   left clean for the autonomous hardware `{hh}:{mm}` clock
      y=29..34  day header: e.g. `MON 30` (left) and meeting count / `FREE` (right) in 3x5
      y=36..41  00:00-12:00 timeline bar (5 px/hr, Track 01 #202B31 track, red now needle)
      y=44..49  12:00-24:00 timeline bar
      y=54..60  active or next meeting (scrolls smoothly when >10 chars)
    """
    now = now or datetime.datetime.now()
    now_min = now.hour * 60 + now.minute
    day = list((event or {}).get("day") or [])
    day_hdr = now.strftime("%a %d").upper()
    count_hdr = f"{len(day)} MTG" if len(day) == 1 else (f"{len(day)} MTGS" if day else "FREE")

    pages: List[Tuple[str, RGB]] = []  # (text, colour)
    if event:
        cur = event.get("current")
        if cur:
            pages.append((f"NOW {cur.get('title') or 'MEETING'}", _PAL["amber"]))
        mins = int(event.get("minutes_left", -1))
        if mins >= 0 and event.get("title"):
            if mins <= 1:
                when = "NOW"
            elif mins < 60:
                when = f"{mins}M"
            else:
                when = (now + datetime.timedelta(minutes=mins)).strftime("%H:%M")
            pages.append((f"{when} {event['title']}", _PAL["red"] if mins <= 10 else _PAL["blue"]))
    if not pages:
        pages.append(("NO MTGS" if not day else "DAY DONE", _PAL["green"]))

    palette = [_PAL["blue"], _PAL["purple"], _PAL["green"], _PAL["amber"]]
    bar_x0, px_per_h = 2, 5
    rows = [(0, 36), (720, 44)]  # (start minute, top y)

    frames: List[Image.Image] = []
    n = 10
    clean = [re.sub(r"[^A-Za-z0-9 :\-+!?]", "", t).strip().upper() for t, _c in pages]
    page_frames = [n if len(t) <= 10 else max(n, len(t) + 3) for t in clean]
    plan = [(p, k) for p, cnt in enumerate(page_frames) for k in range(cnt)]
    for f, (page, k) in enumerate(plan):
        img = Image.new("RGB", (size, size), (0, 0, 0))
        d = ImageDraw.Draw(img)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * ((f % n) / n))

        # Day header (e.g. MON 30 ... 3 MTGS)
        draw_text_3x5(img, day_hdr, 29, _PAL["fg_secondary"], center=False, x=2)
        cnt_w = len(count_hdr) * 4 - 1
        draw_text_3x5(img, count_hdr, 29, _PAL["muted"], center=False, x=max(28, size - 2 - cnt_w))

        for row_start, y in rows:
            d.rectangle([bar_x0, y, bar_x0 + 12 * px_per_h - 1, y + 5], fill=_PAL["track"])
            for h in range(0, 13, 3):  # tick every 3 hours
                d.point((min(bar_x0 + h * px_per_h, bar_x0 + 12 * px_per_h - 1), y + 6), fill=_PAL["muted"])
            for i, (a_min, b_min, _t) in enumerate(day):
                s2, e2 = max(a_min, row_start), min(b_min, row_start + 720)
                if s2 >= e2:
                    continue
                col = palette[i % len(palette)]
                if a_min <= now_min < b_min:
                    col = _PAL["amber"]  # in progress
                elif b_min <= now_min:
                    col = tuple(c // 3 for c in col)  # already over
                x1 = bar_x0 + (s2 - row_start) * px_per_h // 60
                x2 = max(x1, bar_x0 + (e2 - row_start) * px_per_h // 60 - 1)
                d.rectangle([x1, y, x2, y + 5], fill=col)
            if row_start <= now_min < row_start + 720:
                x = bar_x0 + (now_min - row_start) * px_per_h // 60
                glow = tuple(int(v * (0.65 + 0.35 * pulse)) for v in _PAL["red"])
                d.line([(x, y - 1), (x, y + 6)], fill=glow)

        text, colour = clean[page], pages[page][1]
        if len(text) <= 10:
            draw_bitmap_str(img, text, 54, colour, center=True)
        else:
            padded = text + "   "
            shift = k % len(padded)
            draw_bitmap_str(img, (padded + padded)[shift : shift + 10], 54, colour, center=False, x=2)
        frames.append(img)
    return _frames_to_gif(frames, duration_ms=260)
