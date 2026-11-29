#!/usr/bin/env python3
"""
Generate golden fixtures that pin the JS protocol port (mobile/protocol/) to the Python
reference implementation (protocol/) byte for byte.

    .venv/bin/python tools/gen_js_fixtures.py          # rewrite the fixture file
    .venv/bin/python tools/gen_js_fixtures.py --check  # exit 1 if the committed file is stale

Each case name here has a twin in mobile/test/protocol.test.mjs that runs the JS builder with
the same inputs. Image inputs are generated from the same pixel formulas on both sides.
"""

from __future__ import annotations

import datetime
import hashlib
import json
import sys
from dataclasses import asdict, is_dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from PIL import Image  # noqa: E402

import protocol as p  # noqa: E402
from protocol.constants import TLV  # noqa: E402

OUT = ROOT / "mobile" / "test" / "fixtures" / "protocol_golden.json"
HEX_LIMIT = 2048  # bytes; larger outputs are stored as sha256 + length to keep the file small


def blob(data: bytes) -> dict:
    if len(data) <= HEX_LIMIT:
        return {"hex": data.hex()}
    return {"sha256": hashlib.sha256(data).hexdigest(), "len": len(data)}


def frames(fs) -> list:
    return [blob(f) for f in fs]


# --- deterministic inputs (mirrored in mobile/test/inputs.mjs) ---------------------------

def gen_frame(w: int, h: int, f: int, k: int) -> bytes:
    """k > 0: palette of k colors; k == 0: gradient with thousands of colors."""
    out = bytearray()
    for y in range(h):
        for x in range(w):
            if k == 0:
                out += bytes([(x * 4) & 0xFF, (y * 4) & 0xFF, (f * 16 + x + y) & 0xFF])
            else:
                idx = (x * 3 + y * 5 + f * 7) % k
                out += bytes([(idx * 37) & 0xFF, (idx * 91) & 0xFF, (idx * 53) & 0xFF])
    return bytes(out)


def gen_source(w: int, h: int) -> bytes:
    out = bytearray()
    for y in range(h):
        for x in range(w):
            out += bytes([(x * 5) & 0xFF, (y * 7) & 0xFF, (x * y) & 0xFF])
    return bytes(out)


def fake_gif(n: int) -> bytes:
    return b"GIF89a" + bytes((i * 7) & 0xFF for i in range(n))


# --- cases -------------------------------------------------------------------------------

def command_cases() -> dict:
    dt = datetime.datetime(2026, 11, 26, 14, 5, 9, 123456)
    period = p.encode_period_pro_tlv(
        ["08:00-12:00", "13:30-18:00"], weekdays=[1, 3, 5], start_date="2026-02-03", end_date="2027-12-31"
    )
    c = {
        "get_dev_info_all": p.cmd_get_dev_info_all(sno=7),
        "get_dev_info_all_key": p.cmd_get_dev_info_all(sno=8, dev_key="abc123"),
        "get_dev_info": p.cmd_get_dev_info(sno=2, dev_key="k"),
        "get_param_dev": p.cmd_get_param_dev(3),
        "get_power": p.cmd_get_power(4),
        "get_light": p.cmd_get_light(5),
        "get_rotate": p.cmd_get_rotate(6),
        "get_mirror": p.cmd_get_mirror(65535),
        "set_power_on": p.cmd_set_power(True, sno=9),
        "set_power_off": p.cmd_set_power(False),
        "brightness_0": p.cmd_set_brightness(0),
        "brightness_7": p.cmd_set_brightness(7, sno=300),
        "brightness_99": p.cmd_set_brightness(99),
        "brightness_schedule": p.cmd_set_brightness_schedule([("08:00", 12), ("22:30", 2), (" 6:05 ", 20)]),
        "power_schedule": p.cmd_set_power_schedule(["08:00-23:00", "01:15-02:45"], sno=12),
        "rotation_0": p.cmd_set_rotation(0),
        "rotation_90": p.cmd_set_rotation(90),
        "rotation_270": p.cmd_set_rotation(270),
        "rotation_neg90": p.cmd_set_rotation(-90),
        "rotation_450": p.cmd_set_rotation(450),
        "mirror_on": p.cmd_set_mirror(True, sno=13),
        "sync_time": p.cmd_sync_time(dt, sno=14),
        "delete_all": p.cmd_delete_all(),
        "format_flash": p.cmd_format_flash(sno=15),
        "delete_programs": p.cmd_delete_programs([1, 2, 9]),
        "dispatch_default": p.cmd_dispatch_program(2),
        "dispatch_fixed": p.cmd_dispatch_program(3, play_fixed_time=30, sno=16),
        "dispatch_loop": p.cmd_dispatch_program(1, play_loop=5, ignore_pgm_cmd=1),
        "pgm_play_single": p.cmd_pgm_play(model=1, index=1, sno=17),
        "pgm_play_custom": p.cmd_pgm_play(2, 0, [1, 3, 4]),
        "rt_draw_rect": p.cmd_rt_draw_rect(0, 0, 63, 63, (255, 0, 128), sno=11, unack=True),
        "rt_draw_pixels": p.cmd_rt_draw_pixels([(3, 4), (10, 4), (5, 9), (17, 20)], (1, 2, 3)),
        "rt_draw_pixel_one": p.cmd_rt_draw_pixels([(0, 0)], (9, 9, 9), unack=True),
        "clock_mode_plain": p.cmd_set_clock_mode(1),
        "clock_mode_styled": p.cmd_set_clock_mode(0, clock_style=2, date_style=1, color=(9, 8, 7), sno=18),
        "countdown": p.cmd_set_countdown(1, 2, 3, 1),
        "scoreboard": p.cmd_set_scoreboard(300, 7, 0),
        "stopwatch": p.cmd_set_stopwatch(1),
        "spectrum_mic": p.cmd_set_music_spectrum(3),
        "spectrum_bars": p.cmd_set_music_spectrum(2, use_device_mic=False, bars=[0, 100, 300, -5, 255], unack=True),
        "spectrum_default_bars": p.cmd_set_music_spectrum(1, use_device_mic=False),
        "ambient_dynamic": p.cmd_set_ambient_light(0, 3, colors=[(1, 2, 3), (4, 5, 6)], speed=200),
        "ambient_solid": p.cmd_set_ambient_light(1, 0, color=(10, 20, 30)),
        "ambient_plain": p.cmd_set_ambient_light(0, 1),
        "game_launch": p.cmd_game_launch(3),
        "game_left": p.cmd_game_action("LEFT"),
        "game_start_unack": p.cmd_game_action("start", unack=True),
        "global_ani_default": p.cmd_set_global_ani(),
        "global_ani_disable": p.cmd_set_global_ani(disable=True),
        "global_ani_partial": p.cmd_set_global_ani(-1, 5, -1),
        "ble_pwd_set": p.cmd_set_ble_password(1, "1234"),
        "ble_pwd_clear": p.cmd_set_ble_password(2, "ignored"),
        "ble_pwd_query": p.cmd_set_ble_password(3),
        "period_pro": period,
        "period_pro_all_days": p.encode_period_pro_tlv(["00:00-23:59"], weekdays=[]),
        "text_clock_placeholders": p.encode_text_clock_placeholders("{hh}:{mm}:{ss} {w} {YYYY}-{MM}-{DD} {YY}"),
    }
    return {k: blob(v) for k, v in c.items()}


def program_cases() -> dict:
    solid = p.encode_solid_color_ystp01(64, 64, 255, 0, 0)
    grad = p.encode_ystp01([gen_frame(64, 64, 0, 0)], 64, 64)
    period = p.encode_period_pro_tlv(["08:00-12:00"], weekdays=[6, 7])
    regions = [
        {"template": "{hh}:{mm}", "x": 0, "y": 0, "w": 64, "h": 32, "color": [255, 0, 0], "font_size": 16},
        {"template": "{DD}/{MM} {w}", "x": 0, "y": 32, "w": 64, "h": 32, "scroll": "left",
         "align_h": "left", "align_v": "bottom", "bg_color": [0, 0, 40]},
    ]
    c = {
        "image_solid": p.build_image_program_frames(solid, 64, 64, program_id=1, start_sno=10, show_now=False),
        "image_gradient": p.build_image_program_frames(grad, 64, 64, program_id=2, play_fixed_time=15, start_sno=65530),
        "gif_ram": p.build_gif_program_frames(fake_gif(5000), 64, 64, program_id=3, data_save=1, start_sno=100),
        "gif_period": p.build_gif_program_frames(fake_gif(300), 64, 64, program_id=4, period_pro_tlv=period, show_now=False),
        "gif_small_chunks": p.build_gif_program_frames(fake_gif(700), 64, 64, chunk_size=200, time_stay=5, speed=3),
        "text_up": p.build_text_program_frames("Hello LOY", 64, 64, color=(255, 0, 0), scroll="up", program_id=3),
        "text_default": p.build_text_program_frames("Hi", 64, 32),
        "text_long": p.build_text_program_frames("A" * 1200, 64, 64, scroll="unknown", font_size=12, start_sno=40),
        "text_clock_plain": p.build_text_clock_program_frames("{hh}:{mm}", 64, 64, start_sno=5),
        "text_clock_mask": p.build_text_clock_program_frames(
            "{hh}:{mm}:{ss}", 64, 64, background_resource=fake_gif(1500), bg_mode="mask", scroll="right",
            align_h="left", align_v="top", program_id=2, color=(1, 2, 3), font_size=24),
        "text_clock_behind": p.build_text_clock_program_frames(
            "{w}", 64, 64, background_resource=solid, scroll="up", data_save=1, show_now=False),
        "multi_region": p.build_multi_region_hw_clock_frames(regions, 64, 64, program_id=2, start_sno=20),
        "multi_region_bg": p.build_multi_region_hw_clock_frames(
            regions, 64, 64, background_resource=fake_gif(2500), bg_mode="mask", period_pro_tlv=period),
    }
    return {k: frames(v) for k, v in c.items()}


def image_cases() -> dict:
    def enc(specs, w, h, **kw):
        return p.encode_ystp01([gen_frame(w, h, f, k) for f, k in specs], w, h, **kw)

    c = {
        "ystp_2colors": enc([(0, 2)], 16, 8),
        "ystp_3colors": enc([(0, 3)], 13, 5),
        "ystp_4colors_2frames": enc([(0, 4), (1, 4)], 10, 6),
        "ystp_16colors": enc([(0, 16)], 17, 9),
        "ystp_200colors": enc([(0, 200)], 64, 64),
        "ystp_256colors_3frames": enc([(0, 256), (1, 256), (2, 256)], 32, 32),
        "ystp_gradient_24": enc([(0, 0)], 64, 64),
        "ystp_palette_overflow_across_frames": enc([(0, 200), (1, 0)], 20, 20),
        "ystp_gamma": enc([(0, 16)], 16, 16, gamma=2.2),
        "ystp_gamma_24": enc([(0, 0)], 16, 16, gamma=0.8),
        "ystp_len_valid": enc([(0, 4)], 8, 8, len_valid=3),
        "ystp_force24": enc([(0, 2)], 8, 4, force_rgb24=True),
        "solid": p.encode_solid_color_ystp01(64, 64, 12, 34, 56),
        "solid_gamma": p.encode_solid_color_ystp01(8, 8, 200, 100, 50, gamma=2.2),
    }
    for (w, h) in [(37, 23), (100, 100), (640, 480), (7, 3), (64, 64), (333, 777), (99, 101), (2, 200)]:
        img = Image.frombytes("RGB", (w, h), gen_source(w, h))
        c[f"pil_{w}x{h}_stretch"] = p.pil_image_to_ystp01(img, 64, 64)
        c[f"pil_{w}x{h}_aspect"] = p.pil_image_to_ystp01(img, 64, 64, keep_aspect=True)
    return {k: blob(v) for k, v in c.items()}


def _jsonable(obj):
    if is_dataclass(obj):
        return asdict(obj)
    if isinstance(obj, dict):
        return {k: _jsonable(v) for k, v in obj.items()}
    if isinstance(obj, list):
        return [_jsonable(v) for v in obj]
    return obj


def response_frames() -> dict:
    """Device -> host frames (built with the Python framer), fed to both decoders."""
    def resp(tlv: bytes, sno: int, cmd_type: int) -> bytes:
        return p.build_frame(tlv, sno=sno, cmd_type=cmd_type, flags=0x81)

    param16 = bytes([0]) + (64).to_bytes(2, "little") + (32).to_bytes(2, "little") + bytes([0, 0, 3, 9]) + bytes(7)
    return {
        "dev_info_full": resp(p.encode_tlv(TLV.DEV_INFO, b"YS123,EXYC,V2.8.7,64x64,0,CID9,[diy],x1,x2"), 5, 131),
        "dev_info_short": resp(p.encode_tlv(TLV.DEV_INFO, b"YS1,EX"), 5, 131),
        "dev_info_nonascii": resp(p.encode_tlv(TLV.DEV_INFO, b"YS\xff1,A,B,C"), 5, 131),
        "get_all": resp(
            p.encode_tlv(TLV.PARAM_DEV, param16)
            + p.encode_tlv(TLV.POWER, bytes([0, 1]))
            + p.encode_tlv(TLV.LIGHT, bytes([0, 12]))
            + p.encode_tlv(TLV.ROTATE, bytes([3]))
            + p.encode_tlv(TLV.MIRROR, bytes([1]))
            + p.encode_tlv(TLV.PGM_PLAY, bytes([1, 1, 0, 1, 2])),
            6, 131),
        "param_short": resp(p.encode_tlv(TLV.PARAM_DEV, bytes([1, 64, 0, 64, 0])), 7, 131),
        "param_tiny": resp(p.encode_tlv(TLV.PARAM_DEV, bytes([1, 64])), 7, 131),
        "power_raw": resp(p.encode_tlv(TLV.POWER, bytes([2, 1, 127])), 8, 131),
        "light_raw": resp(p.encode_tlv(TLV.LIGHT, bytes([1])), 8, 131),
        "unknown_tag_long": resp(p.encode_tlv(99, bytes(range(200))), 9, 131),
        "upload": resp(p.encode_tlv(TLV.POWER, bytes([0, 0])), 10, 6),
        "set_ok": resp(bytes([0]), 11, 130),
        "set_fail": resp(bytes([3]), 12, 130),
        "set_empty": resp(b"", 13, 130),
        "upgrade_ack": resp(bytes([0]), 14, 132),
        "unknown_type": resp(bytes([1, 2, 3]), 15, 9),
        "no_checksum": p.build_frame(bytes([0]), sno=16, cmd_type=130, flags=0x01),
    }


def decoder_cases(resps: dict) -> dict:
    out = {}
    for name, raw in resps.items():
        pkts = p.PacketParser().feed(raw)
        out[name] = {"raw": raw.hex(), "decoded": [_jsonable(p.decode_response(k)) for k in pkts]}
    return out


def parser_stream_case(resps: dict) -> dict:
    good = [resps["set_ok"], resps["get_all"], resps["dev_info_full"], resps["no_checksum"]]
    corrupt = bytearray(resps["set_fail"])
    corrupt[-1] ^= 0xFF
    bad_len = bytes([0xAA, 0x55, 0xFF, 0xFF, 0xFF, 0x7F, 0, 0, 0x81, 130])
    stream = (
        b"\x00\x13garbage" + good[0] + bytes(corrupt) + bad_len + good[1] + b"\xaa" + good[2] + good[3] + b"\x01\xaa"
    )
    chunks = [stream[i : i + n] for i, n in _chunk_plan(len(stream))]
    parser = p.PacketParser()
    decoded = []
    for ch in chunks:
        decoded.extend(_jsonable(p.decode_response(k)) for k in parser.feed(ch))
    return {"chunks": [c.hex() for c in chunks], "decoded": decoded, "leftover": bytes(parser._buf).hex()}


def _chunk_plan(total: int):
    sizes = [1, 2, 3, 20, 7, 180, 5, 64]
    i = 0
    j = 0
    while i < total:
        n = sizes[j % len(sizes)]
        yield i, n
        i += n
        j += 1


def build() -> dict:
    resps = response_frames()
    return {
        "_comment": "Generated by tools/gen_js_fixtures.py from the Python protocol package. Do not edit.",
        "commands": command_cases(),
        "programs": program_cases(),
        "images": image_cases(),
        "decoder": decoder_cases(resps),
        "parser_stream": parser_stream_case(resps),
    }


def main() -> int:
    text = json.dumps(build(), indent=1, sort_keys=True) + "\n"
    if "--check" in sys.argv:
        if not OUT.exists() or OUT.read_text() != text:
            print(f"{OUT.relative_to(ROOT)} is stale: run .venv/bin/python tools/gen_js_fixtures.py")
            return 1
        print("JS protocol fixtures are up to date")
        return 0
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text)
    print(f"wrote {OUT.relative_to(ROOT)} ({len(text) // 1024} KB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
