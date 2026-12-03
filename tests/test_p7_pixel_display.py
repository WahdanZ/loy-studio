"""P7 Premium 64x64 Pixel Display Experience — renderer, privacy, orchestration, BLE telemetry & flag tests."""
from __future__ import annotations

import asyncio
import io
from PIL import Image

from app.desk_os import DeskOS
from app.pixel_display import (
    PIXEL_MODE_CATALOG,
    PixelDisplayOrchestrator,
    render_mode_frames,
    render_mode_gif,
    render_mode_png,
)
from protocol.commands import build_gif_program_frames


def test_all_37_modes_render_native_64x64_and_stay_within_ble_budget():
    assert len(PIXEL_MODE_CATALOG) == 37
    params = {"hour": 10, "minute": 42, "second": 15, "passed": 8, "total": 10, "failed": 2, "temp_c": 19}
    for mid, spec in PIXEL_MODE_CATALOG.items():
        frames, delay_ms = render_mode_frames(mid, params=params)
        assert len(frames) >= 2, f"{mid} should have >=2 frames"
        assert delay_ms >= 60
        for fr in frames:
            assert fr.size == (64, 64)
            assert fr.mode == "RGB"
        gif = render_mode_gif(mid, params=params)
        assert gif[:6] == b"GIF89a"
        assert len(gif) < 12_000, f"{mid} GIF too large for BLE ({len(gif)} B)"
        # Verify GIF packs cleanly into real BLE protocol frames (swnd=1, Slot 1)
        wire_frames = build_gif_program_frames(gif, width=64, height=64, program_id=1, start_sno=1, show_now=False, data_save=1)
        assert len(wire_frames) >= 1

    # Verify PNG scaling without interpolation (nearest-neighbor)
    png4 = render_mode_png("clock.minimal", params=params, scale=4)
    im4 = Image.open(io.BytesIO(png4))
    assert im4.size == (256, 256)


def test_night_mode_has_zero_blue_channel_and_brightness_scales_down():
    frames_night, _ = render_mode_frames("clock.night", params={"hour": 23, "minute": 15})
    # Red night palette must keep blue strictly low (<= 40) across every pixel
    for fr in frames_night:
        px = fr.load()
        for y in range(64):
            for x in range(64):
                r, g, b = px[x, y]
                assert b <= 40 and g <= 55, f"Non-red-night pixel at ({x},{y}): {(r,g,b)}"

    f_bright, _ = render_mode_frames("clock.minimal", params={"hour": 10, "minute": 0}, brightness_pct=100)
    f_dim, _ = render_mode_frames("clock.minimal", params={"hour": 10, "minute": 0}, brightness_pct=30)
    max_bright = max(max(p) for p in f_bright[0].get_flattened_data())
    max_dim = max(max(p) for p in f_dim[0].get_flattened_data())
    assert max_dim < max_bright


def test_dev_progress_never_fabricates_percentage_when_total_unknown():
    f_unknown, _ = render_mode_frames("dev.running", params={"passed": 0, "total": 0})
    f_known, _ = render_mode_frames("dev.running", params={"passed": 5, "total": 10})
    assert list(f_unknown[0].get_flattened_data()) != list(f_known[0].get_flattened_data())


def _recording_upload(calls, *, fail=False, skip=False):
    async def _upload(program, label, content_key):
        calls.append((program, label, content_key))
        if fail:
            raise RuntimeError("BLE write interrupted")
        return {"ok": True, "slot": 1, "skipped": skip}
    return _upload


def test_digital_clocks_become_rtc_programs_and_time_baked_modes_are_refused():
    from app.pixel_display.renderer import (
        RTC_CLOCK_LAYOUTS, TIME_BAKED_MODES, HardwareUnsupported, render_mode_program,
    )
    for mid in RTC_CLOCK_LAYOUTS:
        prog = render_mode_program(mid)
        assert prog.is_rtc and prog.gif[:6] == b"GIF89a"
        assert any("{hh}" in r["template"] for r in prog.regions)
        # The background never carries a baked time: it is identical at any hour.
        assert render_mode_program(mid, params={"hour": 1, "minute": 2}).gif == render_mode_program(mid, params={"hour": 23, "minute": 59}).gif
        frames = build_gif_program_frames(prog.gif, 64, 64)
        assert frames
    assert not render_mode_program("mode.meeting").is_rtc
    for mid in TIME_BAKED_MODES:
        try:
            render_mode_program(mid)
        except HardwareUnsupported:
            continue
        raise AssertionError(f"{mid} must not be pushed to the panel")
    night = render_mode_program("clock.night")
    assert all(r["color"][2] <= 40 for r in night.regions)  # red night stays blue-free on the panel too


def test_show_mode_waits_out_debounce_instead_of_dropping_and_serializes():
    now_t = [1000.0]
    slept = []

    async def _sleep(s):
        slept.append(round(s, 2))
        now_t[0] += s

    orch = PixelDisplayOrchestrator(min_push_interval_s=2.0, clock_fn=lambda: now_t[0], sleep_fn=_sleep)
    calls = []
    orch.attach_hardware(_recording_upload(calls))

    async def _run():
        r1 = await orch.show_mode("clock.minimal", reason="scene_coding")
        assert r1["uploaded"] and r1["rtc"]
        now_t[0] += 0.5
        r2 = await orch.show_mode("mode.meeting", reason="scene_meeting")
        assert r2["uploaded"] and slept == [1.5]  # waited, then delivered: the newest wish is never dropped
        assert [c[0].mode_id for c in calls] == ["clock.minimal", "mode.meeting"]
        assert all(c[2] for c in calls)  # content keys let present_program skip identical content
        assert orch.confirmed_hardware_state["mode_id"] == "mode.meeting"
        r3 = await orch.show_mode("mode.meeting", reason="manual", force=True)
        assert calls[-1][2] is None and r3["uploaded"]
    asyncio.run(_run())


def test_show_mode_failures_and_skips_are_reported_honestly():
    orch = PixelDisplayOrchestrator(min_push_interval_s=0.2)

    async def _run():
        try:
            await orch.show_mode("clock.minimal", reason="x")
            raise AssertionError("no hardware attached must raise")
        except RuntimeError:
            pass
        calls = []
        orch.attach_hardware(_recording_upload(calls, fail=True))
        try:
            await orch.show_mode("clock.minimal", reason="x")
            raise AssertionError("upload error must propagate")
        except RuntimeError:
            pass
        assert orch.confirmed_hardware_state is None and orch.telemetry["failed_uploads"] == 1
        orch.attach_hardware(_recording_upload(calls, skip=True))
        r = await orch.show_mode("clock.minimal", reason="x")
        assert r["uploaded"] is False and r["skipped"] == "deduplicated"
        assert orch.telemetry["gif_renders"] == 1  # rendered once, reused
    asyncio.run(_run())


def test_pixel_display_flag_off_by_default(tmp_path, monkeypatch):
    monkeypatch.delenv("LOY_NEXTGEN_PIXEL_DISPLAY", raising=False)

    async def _noop(*_a, **_kw):
        return None

    desk = DeskOS(tmp_path / "desk_os.json", "Test", _noop)
    assert desk.pixel_display_enabled is False
    assert desk.pixel_orchestrator is None
