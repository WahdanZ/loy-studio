"""Regression tests for Track 01 (shared tokens/fonts), Track 02 (64x64 LED), and Track 04 (alert priority)."""
from __future__ import annotations

import io
from pathlib import Path
from PIL import Image

from app.desk_os import SCENES
from app.desk_rules import prioritize_alerts
from app.pixel_design import FONT_3X5, FONT_5X7, LED_PALETTES, SCENE_HEX
from app.smart_features import render_notification_frames, render_weather_clock_bg_gif


def test_led_palettes_enforce_true_black_and_red_night_zero_blue_white():
    for mode, pal in LED_PALETTES.items():
        assert pal["bg"] == (0, 0, 0), f"{mode} LED background must be #000000"
    rn = LED_PALETTES["red_night"]
    for name, (r, g, b) in rn.items():
        if name == "bg":
            continue
        assert r > g and r > b, f"Red Night token {name} must be red-dominant, got {(r, g, b)}"
        assert b <= 45, f"Red Night token {name} blue channel too high: {b}"


def test_unified_bitmap_fonts_complete_and_hollow_zero():
    for ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:-/ ":
        assert ch in FONT_3X5, f"FONT_3X5 missing {ch}"
        assert len(FONT_3X5[ch]) == 5
        assert all(len(row) == 3 for row in FONT_3X5[ch])
        assert ch in FONT_5X7, f"FONT_5X7 missing {ch}"
        assert len(FONT_5X7[ch]) == 7
        assert all(len(row) == 5 for row in FONT_5X7[ch])
    # Hollow zero (no slash pixel at center)
    assert FONT_5X7["0"][3] == "#...#"


def test_scenes_match_canonical_track01_hex():
    by_id = {s["id"]: s["color"].upper() for s in SCENES}
    for sid, expected in SCENE_HEX.items():
        assert by_id[sid] == expected.upper()


def test_track02_borderless_alerts_have_black_corners():
    for style in ("success", "error", "warning", "meeting", "info"):
        frames = render_notification_frames("BUILD", "PASSED", style)
        assert len(frames) == 10
        im = frames[2]
        assert im.size == (64, 64)
        for pt in ((0, 0), (1, 1), (63, 0), (62, 62)):
            assert im.getpixel(pt) == (0, 0, 0), f"{style} corner {pt} should be unlit black"


def test_track02_weather_bg_preserves_right_safe_margin():
    raw = render_weather_clock_bg_gif(6, "cloudy", "Berlin")
    im = Image.open(io.BytesIO(raw)).convert("RGB")
    assert im.size == (64, 64)
    # Rightmost column x=63 must remain unlit black (safe margin)
    assert all(im.getpixel((63, y)) == (0, 0, 0) for y in range(64))


def test_track02_regenerated_mode_gifs_compact_and_true_black():
    gifs_dir = Path("gifs")
    expected = [
        "09_mode_deep_focus.gif",
        "10_mode_coding.gif",
        "11_mode_on_air_meeting.gif",
        "12_mode_do_not_disturb.gif",
        "13_mode_coffee_break.gif",
        "17_mode_away_brb.gif",
        "18_mode_done_offline.gif",
        "22_mode_sleep.gif",
        "28_mode_build_failed.gif",
    ]
    for fn in expected:
        p = gifs_dir / fn
        assert p.exists(), f"Missing {fn}"
        assert p.stat().st_size < 12_000, f"{fn} too large for fast BLE: {p.stat().st_size}"
        im = Image.open(p)
        assert (im.width, im.height) == (64, 64)
        rgb = im.convert("RGB")
        assert rgb.getpixel((0, 0)) == (0, 0, 0)
        assert rgb.getpixel((63, 63)) == (0, 0, 0)


def test_track04_alert_priority_ordering_and_dedup():
    alerts = [
        {"id": "info:1", "level": "info", "text": "Joined"},
        {"id": "claude:loy", "level": "attention", "text": "Needs you"},
        {"id": "mtg:now", "level": "urgent", "text": "Meeting now"},
        {"id": "claude:loy", "level": "error", "text": "Escalated"},
    ]
    out = prioritize_alerts(alerts, dismissed={"info:1"})
    assert [a["id"] for a in out] == ["mtg:now", "claude:loy"]
    assert out[0]["priority"] == 5
    assert out[1]["priority"] == 4


def test_track04_additive_standby_layout_config(tmp_path):
    import asyncio
    from app.desk_os import DeskOS

    os_hub = DeskOS(tmp_path / "desk.json", "Mac")
    os_hub.displays = [{"id": "d1", "name": "Samsung", "kind": "android", "role": "display", "tokenHash": "x"}]
    # Default layout_msg has no standby key (old clients unchanged)
    assert "standby" not in os_hub.layout_msg(os_hub.displays[0])
    asyncio.run(os_hub.set_standby("d1", {"pages": ["clock", "today", "invalid"], "clockFace": "pixel"}))
    msg = os_hub.layout_msg(os_hub.displays[0])
    assert msg["standby"] == {"pages": ["clock", "today"], "clockFace": "pixel"}
