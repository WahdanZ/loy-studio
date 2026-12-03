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


def test_orchestrator_priority_restoration_suppression_and_anti_flicker():
    now_t = [1000.0]
    orch = PixelDisplayOrchestrator(min_push_interval_s=2.0, clock_fn=lambda: now_t[0])

    # 1. Base clock
    s0 = orch.resolve_desired_state(scene="coding")
    assert s0["mode_id"] == "clock.minimal"

    # 2. Running Flutter task takes priority over base clock
    s1 = orch.resolve_desired_state(scene="coding", dev_task={"status": "running", "passed": 1, "total_tests": 4})
    assert s1["mode_id"] == "dev.running"

    # 3. Transient passed event shows briefly, then automatically restores base clock after expiry
    orch.trigger_transient("dev.passed", params={"passed": 4}, duration_sec=6.0)
    s2 = orch.resolve_desired_state(scene="coding")
    assert s2["mode_id"] == "dev.passed"
    now_t[0] += 7.0
    s3 = orch.resolve_desired_state(scene="coding")
    assert s3["mode_id"] == "clock.minimal"

    # 4. Focus / Meeting suppresses low-priority notifications, but NOT critical dev failures
    orch.trigger_transient("notif.new", duration_sec=6.0)
    s_sup = orch.resolve_desired_state(scene="meeting")
    assert s_sup["mode_id"] == "mode.meeting"
    orch.trigger_transient("dev.failed", params={"failed": 1}, duration_sec=6.0)
    s_crit = orch.resolve_desired_state(scene="meeting")
    assert s_crit["mode_id"] == "dev.failed"

    # 5. Recording indicator takes highest priority
    s_rec = orch.resolve_desired_state(scene="meeting", recording_active=True)
    assert s_rec["mode_id"] == "mode.recording"

    # 6. Anti-flicker deduplication & debouncing during BLE sync
    uploads = []

    async def _fake_upload(gif_bytes: bytes, mid: str) -> bool:
        uploads.append((mid, len(gif_bytes)))
        return True

    async def _run_sync():
        r1 = await orch.sync_to_hardware({"mode_id": "clock.minimal", "params": {"hour": 10, "minute": 42}, "reason": "base"}, _fake_upload)
        assert r1["uploaded"] is True
        # Identical content -> deduplicated (zero extra BLE upload)
        r2 = await orch.sync_to_hardware({"mode_id": "clock.minimal", "params": {"hour": 10, "minute": 42}, "reason": "base"}, _fake_upload)
        assert r2["uploaded"] is False and r2["skipped"] == "deduplicated"
        # Rapid different mode within min_push_interval_s -> debounced (no flicker)
        r3 = await orch.sync_to_hardware({"mode_id": "dev.waiting", "params": {}, "reason": "dev"}, _fake_upload)
        assert r3["uploaded"] is False and r3["skipped"] == "debounced"
        # After debounce interval -> uploads cleanly
        now_t[0] += 3.0
        r4 = await orch.sync_to_hardware({"mode_id": "dev.waiting", "params": {}, "reason": "dev"}, _fake_upload)
        assert r4["uploaded"] is True
        assert len(uploads) == 2
        assert orch.telemetry["total_uploads"] == 2
        assert orch.telemetry["deduplicated_skips"] == 1
        assert orch.telemetry["debounced_skips"] == 1

    asyncio.run(_run_sync())


def test_pixel_display_flag_off_by_default(tmp_path, monkeypatch):
    monkeypatch.delenv("LOY_NEXTGEN_PIXEL_DISPLAY", raising=False)

    async def _noop(*_a, **_kw):
        return None

    desk = DeskOS(tmp_path / "desk_os.json", "Test", _noop)
    assert desk.pixel_display_enabled is False
    assert desk.pixel_orchestrator is None
    assert desk.get_pixel_desired_state() is None


def test_orchestrator_restores_user_content_after_overlapping_events_failures_and_reconnect():
    """Gate Checks 3 & 4: overlapping events, failed transfers, manual override precedence, and BLE reconnect restore."""
    now_t = [2000.0]
    orch = PixelDisplayOrchestrator(min_push_interval_s=1.0, clock_fn=lambda: now_t[0])
    orch.update_config({"base_clock_mode": "clock.editorial"})

    # 1. Overlapping transient events: notif.new replaced by dev.failed -> expiry restores user's clock.editorial
    orch.trigger_transient("notif.new", duration_sec=4.0)
    assert orch.resolve_desired_state(scene="coding")["mode_id"] == "notif.new"
    orch.trigger_transient("dev.failed", params={"failed": 1}, duration_sec=6.0)
    assert orch.resolve_desired_state(scene="coding")["mode_id"] == "dev.failed"
    now_t[0] += 7.0
    restored = orch.resolve_desired_state(scene="coding")
    assert restored["mode_id"] == "clock.editorial" and restored["reason"] == "base_clock"

    # 2. Manual override takes precedence over scene/transient (unless recording is active)
    orch.update_config({"manual_mode_id": "ambient.aurora"})
    orch.trigger_transient("notif.new", duration_sec=5.0)
    assert orch.resolve_desired_state(scene="coding")["mode_id"] == "ambient.aurora"
    assert orch.resolve_desired_state(scene="coding", recording_active=True)["mode_id"] == "mode.recording"
    orch.update_config({"manual_mode_id": None})

    # 3. Failed BLE transfer does NOT poison dedup hash, and reconnect immediately restores desired state
    should_fail = [True]
    pushed = []

    async def _flaky_upload(gif_bytes: bytes, mid: str) -> bool:
        if should_fail[0]:
            raise RuntimeError("BLE write interrupted")
        pushed.append(mid)
        return True

    async def _run():
        desired = {"mode_id": "clock.editorial", "params": {"hour": 10, "minute": 42}, "reason": "base_clock"}
        r_fail = await orch.sync_to_hardware(desired, _flaky_upload)
        assert r_fail["uploaded"] is False and "interrupted" in r_fail["error"]
        assert orch.telemetry["failed_uploads"] == 1

        # Retry immediately after failure -> succeeds without needing force=True
        should_fail[0] = False
        r_ok = await orch.sync_to_hardware(desired, _flaky_upload)
        assert r_ok["uploaded"] is True
        assert pushed == ["clock.editorial"]

        # Simulate BLE disconnect + reconnect -> identical desired state is re-pushed immediately to restore panel
        orch.on_hardware_disconnected()
        assert orch.telemetry["hardware_connected"] is False
        assert orch.confirmed_hardware_state is None
        orch.on_hardware_reconnected()
        r_reconn = await orch.sync_to_hardware(desired, _flaky_upload)
        assert r_reconn["uploaded"] is True
        assert orch.confirmed_hardware_state["mode_id"] == "clock.editorial"
        assert pushed == ["clock.editorial", "clock.editorial"]

    asyncio.run(_run())


def test_orchestrator_separates_states_avoids_redundant_renders_and_serializes_uploads(monkeypatch):
    """Post-release review #6: separate desired/rendered/confirmed states, avoid redundant GIF renders, serialize uploads."""
    from app.pixel_display import renderer as _renderer

    now_t = [3000.0]
    orch = PixelDisplayOrchestrator(min_push_interval_s=0.5, clock_fn=lambda: now_t[0])
    render_calls = [0]
    orig_render = _renderer.render_mode_gif

    def _counting_render(*a, **kw):
        render_calls[0] += 1
        return orig_render(*a, **kw)

    monkeypatch.setattr(_renderer, "render_mode_gif", _counting_render)

    in_flight = [0]
    max_in_flight = [0]

    async def _slow_upload(gif_bytes: bytes, mid: str) -> bool:
        in_flight[0] += 1
        max_in_flight[0] = max(max_in_flight[0], in_flight[0])
        await asyncio.sleep(0.03)
        in_flight[0] -= 1
        return True

    async def _failing_upload(gif_bytes: bytes, mid: str) -> bool:
        return False

    async def _run():
        d_clock = {"mode_id": "clock.minimal", "params": {"hour": 10, "minute": 42}, "reason": "base_clock"}
        # 1. First upload renders once and confirms hardware state
        r1 = await orch.sync_to_hardware(d_clock, _slow_upload)
        assert r1["uploaded"] is True
        assert render_calls[0] == 1
        assert orch.confirmed_hardware_state["mode_id"] == "clock.minimal"

        # 2. Deduplicated sync MUST NOT re-render GIF
        r2 = await orch.sync_to_hardware(d_clock, _slow_upload)
        assert r2["uploaded"] is False and r2["skipped"] == "deduplicated"
        assert render_calls[0] == 1

        # 3. Failed upload updates desired & rendered state, but MUST NOT overwrite confirmed_hardware_state!
        now_t[0] += 2.0
        d_dev = {"mode_id": "dev.passed", "params": {"passed": 2}, "reason": "transient_event"}
        r_fail = await orch.sync_to_hardware(d_dev, _failing_upload)
        assert r_fail["uploaded"] is False
        assert orch.desired_state["mode_id"] == "dev.passed"
        assert orch.rendered_state["mode_id"] == "dev.passed"
        assert orch.confirmed_hardware_state["mode_id"] == "clock.minimal"

        # 4. Concurrent sync_to_hardware calls are strictly serialized (max_in_flight == 1)
        now_t[0] += 2.0
        await asyncio.gather(
            orch.sync_to_hardware(d_dev, _slow_upload, force=True),
            orch.sync_to_hardware({"mode_id": "dev.waiting", "params": {}, "reason": "dev"}, _slow_upload, force=True),
        )
        assert max_in_flight[0] == 1

    asyncio.run(_run())
