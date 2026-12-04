"""
Server-level tests: slot/double-buffer invariants, concurrency, LAN auth guards, scheduler,
on-device Flash schedule, updater integrity and graceful BLE shutdown.

Runs fully offline against MockTransport + aiohttp's TestClient (no BLE, no network).
"""

from __future__ import annotations

import asyncio
import base64
import hashlib
import json
import os
import shutil
import sys
import tempfile
from pathlib import Path
from typing import Any, Dict, List, Optional

import aiohttp
import pytest

ROOT = Path(__file__).resolve().parent.parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

# Isolate all user data BEFORE importing the server (DATA_DIR is resolved at import time)
# (tests/conftest.py sets it first; this keeps the module runnable on its own.)
_DATA_DIR = Path(os.environ.get("LOY_DATA_DIR") or tempfile.mkdtemp(prefix="loy_test_data_"))
os.environ["LOY_DATA_DIR"] = str(_DATA_DIR)

from aiohttp.test_utils import TestClient, TestServer  # noqa: E402

from app import server as S  # noqa: E402
from app import update_signing as U  # noqa: E402
from app import lan as LAN
from app import lan_access as ACCESS
from app import updater as UPD
from app import work_schedule as WS  # noqa: E402
from app.security import LanAuthStore, LoginRateLimiter, host_allowed, same_origin  # noqa: E402
from app.storage import read_json  # noqa: E402
from protocol import TLV, MockTransport, PacketParser  # noqa: E402
from protocol.framing import decode_tlv_length  # noqa: E402

LIVE = set(S.LIVE_SLOTS)


# ---------------------------------------------------------------------------
# A mock panel that models what is VISIBLE and flags writes to the visible program
# ---------------------------------------------------------------------------

def _tlvs(payload: bytes) -> List[tuple]:
    out, i = [], 0
    while i < len(payload):
        tag = payload[i]
        length, used = decode_tlv_length(payload, i + 1)
        start = i + 1 + used
        out.append((tag, payload[start:start + length]))
        i = start + length
    return out


class PanelMock(MockTransport):
    def __init__(self, *a: Any, **kw: Any) -> None:
        super().__init__(*a, **kw)
        self.visible: Any = None          # 1-based program id, "sequence", or None
        self.writes: List[Dict[str, Any]] = []
        self.violations: List[str] = []
        self.deleted: List[int] = []

    async def send_frame(self, frame: bytes, *, wait_ack: bool = True, timeout: float = 5.0) -> Optional[Dict[str, Any]]:
        pkt = PacketParser().feed(frame)[0]
        tags = dict(_tlvs(pkt.payload))
        if TLV.ID_PRO in tags:
            prog = tags[TLV.ID_PRO][0] + 1
            ram = tags.get(TLV.DATA_SAVE, b"\x01")[0] == 0
            if prog == self.visible:
                self.violations.append(f"wrote to VISIBLE program {prog}")
            if not self.writes or self.writes[-1]["prog"] != prog or self.writes[-1]["sno_end"] != pkt.sno - 1:
                self.writes.append({"prog": prog, "ram": ram, "sno_end": pkt.sno})
            else:
                self.writes[-1]["sno_end"] = pkt.sno
        if TLV.DISPATCH in tags and tags[TLV.DISPATCH][0] == 2 and TLV.ID_PRO not in tags:
            self.visible = tags[TLV.DISPATCH][1] + 1
        if TLV.PGM_PLAY in tags:
            model, index = tags[TLV.PGM_PLAY][0], tags[TLV.PGM_PLAY][1]
            self.visible = index + 1 if model == 1 else ("sequence" if model == 0 else self.visible)
        if TLV.DELETE in tags:
            ids = [b + 1 for b in tags[TLV.DELETE][1:]]
            self.deleted.extend(ids)
            if self.visible in ids:
                self.violations.append(f"deleted VISIBLE program {self.visible}")
        return await super().send_frame(frame, wait_ack=wait_ack, timeout=timeout)


@pytest.fixture(autouse=True)
def fresh_server(monkeypatch: pytest.MonkeyPatch):
    """Fresh data dir + fresh controller state for every test."""
    for p in _DATA_DIR.iterdir():
        shutil.rmtree(p) if p.is_dir() else p.unlink()
    monkeypatch.setattr(S, "state", S.ControllerState())
    monkeypatch.setattr(ACCESS, "LAN_AUTH", LanAuthStore(ACCESS.LAN_AUTH_FILE))
    monkeypatch.setattr(ACCESS, "LOGIN_LIMITER", LoginRateLimiter())
    monkeypatch.setattr(S, "MockTransport", PanelMock)
    WS._schedule_cache.update(mtime=None, data=None)
    yield


def run(coro_fn):
    """Run `coro_fn(client)` against a live test server."""
    async def _main():
        app = S.create_app()
        app.on_startup.clear()  # no background loops in tests
        async with TestClient(TestServer(app)) as client:
            return await coro_fn(client)
    return asyncio.run(_main())


async def _connect(client) -> PanelMock:
    r = await client.post("/api/connect", json={"mock": True})
    assert r.status == 200, await r.text()
    return S.state.transport


FRAME = base64.b64encode(bytes(64 * 64 * 3)).decode()


# ---------------------------------------------------------------------------
# 1. Slot invariants across uploads, alerts and schedule rules
# ---------------------------------------------------------------------------

def test_slot_invariants_uploads_alerts_and_rules():
    async def body(c):
        panel = await _connect(c)
        steps = [
            ("/api/gif_pack/send", {"filename": "10_mode_coding.gif"}),
            ("/api/gif_pack/send", {"filename": "11_mode_on_air_meeting.gif"}),
            ("/api/upload_frames", {"frames": [FRAME], "width": 64, "height": 64}),
            ("/api/hw_text_clock", {"shape": "hw_neon_ring"}),
            ("/api/send_text", {"text": "HELLO"}),
            ("/api/work_schedule/test_rule", {"rule": {"name": "T", "kind": "gif", "target": "13_mode_coffee_break.gif",
                                                       "days": ["mon"], "start": "09:00", "end": "10:00"}}),
        ]
        seen_slots = []
        for path, payload in steps:
            r = await c.post(path, json=payload)
            data = await r.json()
            assert r.status == 200, (path, data)
            assert panel.visible == S.state.active_slot, path
            seen_slots.append(S.state.active_slot)
        assert set(seen_slots) <= LIVE
        assert all(a != b for a, b in zip(seen_slots, seen_slots[1:])), "must ping-pong 1<->2"

        # Alert: RAM slot 3, then automatic restore to the live slot and slot 3 deleted
        live_before = S.state.active_slot
        r = await c.post("/api/notify", json={"title": "BUILD", "duration_s": 1})
        assert r.status == 200
        assert panel.visible == S.ALERT_SLOT and S.state.temp_alert_active
        assert panel.writes[-1] == {**panel.writes[-1], "prog": S.ALERT_SLOT, "ram": True}
        await asyncio.sleep(1.4)
        assert panel.visible == live_before and not S.state.temp_alert_active
        assert S.ALERT_SLOT in panel.deleted

        # Upload while an alert is showing: new content appears, alert removed, no flicker
        await c.post("/api/notify", json={"title": "X", "duration_s": 30})
        r = await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        assert r.status == 200
        assert panel.visible == S.state.active_slot in LIVE and not S.state.temp_alert_active
        assert S.state.notify_restore_task is None

        assert panel.violations == []
        assert all(w["prog"] in LIVE | {S.ALERT_SLOT} for w in panel.writes)
        # mirror kept in sync for every path
        st = await (await c.get("/api/status")).json()
        assert st["now_playing"]["title"] == "Coding"
    run(body)


def test_live_slots_are_always_flash_and_alerts_clear_slot3_first():
    """Hardware finding: RAM over a Flash live slot corrupts the panel's position-based program list."""
    import inspect
    assert "persist" not in inspect.signature(S.present_program).parameters  # no RAM option for live slots

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        await S._apply_schedule_rule(
            {"id": "a", "name": "auto", "kind": "gif", "target": "13_mode_coffee_break.gif"},
        )
        assert all(not w["ram"] for w in panel.writes if w["prog"] in LIVE)
        before = len(panel.deleted)
        await c.post("/api/notify", json={"title": "X", "duration_s": 30})
        assert panel.deleted[before:] == [S.ALERT_SLOT]  # cleared before the RAM write
        assert [w for w in panel.writes if w["ram"]] and all(w["prog"] == S.ALERT_SLOT for w in panel.writes if w["ram"])
        assert panel.violations == []
    run(body)


def _fake_weather(monkeypatch: pytest.MonkeyPatch, temp: List[int]) -> None:
    monkeypatch.setattr(S, "fetch_open_meteo_weather", lambda city: {"city": city, "temp_c": temp[0], "kind": "cloudy"})


def _program_writes(panel: PanelMock) -> List[int]:
    return [w["prog"] for w in panel.writes if w["prog"] in LIVE]


def test_auto_refresh_skips_unchanged_rtc_clock(monkeypatch: pytest.MonkeyPatch):
    """B1: three identical automatic weather refreshes write Flash once; a change uploads again."""
    temp = [7]
    _fake_weather(monkeypatch, temp)

    async def body(c):
        panel = await _connect(c)
        results = [await S._upload_weather_clock("Berlin", source="Auto", dedupe=True) for _ in range(3)]
        assert [r.get("skipped", False) for r in results] == [False, True, True]
        assert len(_program_writes(panel)) == 1
        assert results[1]["slot"] == results[0]["slot"] == S.state.active_slot == panel.visible
        temp[0] = 8
        r = await S._upload_weather_clock("Berlin", source="Auto", dedupe=True)
        assert not r.get("skipped") and len(_program_writes(panel)) == 2
        assert panel.violations == []
    run(body)


def test_skip_still_syncs_rtc_and_updates_mirror(monkeypatch: pytest.MonkeyPatch):
    _fake_weather(monkeypatch, [7])

    async def body(c):
        panel = await _connect(c)
        await S._upload_weather_clock("Berlin", source="App", dedupe=True)
        sent: List[bytes] = []
        orig = panel.send_frame

        async def spy(frame: bytes, **kw: Any):
            sent.append(frame)
            return await orig(frame, **kw)
        panel.send_frame = spy  # type: ignore[method-assign]
        r = await S._upload_weather_clock("Berlin", source="Auto", dedupe=True)
        assert r["skipped"] and len(sent) == 1  # only the RTC time sync, no program frames
        assert S.state.now_playing["subtitle"].endswith("via Auto")
    run(body)


def test_manual_upload_and_interruptions_never_skip(monkeypatch: pytest.MonkeyPatch):
    """Manual clicks always upload; an alert, other content, manual control or a reconnect invalidate the key."""
    _fake_weather(monkeypatch, [7])

    async def body(c):
        panel = await _connect(c)
        auto = lambda: S._upload_weather_clock("Berlin", source="Auto", dedupe=True)  # noqa: E731
        await auto()
        assert not (await S._upload_weather_clock("Berlin", source="App")).get("skipped")
        n = len(_program_writes(panel))
        assert not (await auto()).get("skipped")  # manual upload carried no key
        assert len(_program_writes(panel)) == n + 1

        # An alert on screen must be replaced, not skipped
        await c.post("/api/notify", json={"title": "X", "duration_s": 30})
        assert not (await auto()).get("skipped") and not S.state.temp_alert_active

        # Other content in between
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        assert not (await auto()).get("skipped")

        # Manual control (e.g. delete_slots) and a reconnect drop the fingerprint
        assert (await auto())["skipped"]
        await c.post("/api/control", json={"action": "sync_time"})
        assert not (await auto()).get("skipped")
        await _connect(c)
        assert not (await auto()).get("skipped")
        assert panel.violations == []
    run(body)


def test_after_wipe_slot1_is_written_first():
    """pgm_play selects by list position, so after a wipe Slot 1 must be re-created before Slot 2."""
    async def body(c):
        await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        await c.post("/api/control", json={"action": "delete_all"})
        d = await (await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})).json()
        assert d["slot"] == S.LIVE_SLOTS[0]
    run(body)


# ---------------------------------------------------------------------------
# 2. Concurrency: simultaneous clients never collide on a slot
# ---------------------------------------------------------------------------

def test_concurrent_uploads_never_hit_the_visible_slot():
    async def body(c):
        panel = await _connect(c)
        reqs = [
            c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"}),
            c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"}),
            c.post("/api/upload_frames", json={"frames": [FRAME], "width": 64, "height": 64}),
        ]
        results = await asyncio.gather(*reqs)
        assert all(r.status == 200 for r in results)
        assert panel.violations == []
        assert panel.visible == S.state.active_slot
    run(body)


# ---------------------------------------------------------------------------
# 3. LAN auth / CSRF / DNS-rebinding guards
# ---------------------------------------------------------------------------

@pytest.fixture
def as_lan_client(monkeypatch: pytest.MonkeyPatch):
    """Requests carrying X-Test-LAN: 1 are treated as coming from a phone on Wi-Fi."""
    monkeypatch.setattr(ACCESS, "_is_loopback_req", lambda req: req.headers.get("X-Test-LAN") != "1")
    return {"X-Test-LAN": "1"}


def test_request_guards_block_cross_site_and_rebinding():
    async def body(c):
        assert (await c.get("/api/status", headers={"Host": "evil.example:18420"})).status == 403
        r = await c.post("/api/control", json={"action": "sync_time"}, headers={"Origin": "https://evil.example"})
        assert r.status == 403
        r = await c.post("/api/auth/set_password", data='{"password":""}', headers={"Content-Type": "text/plain"})
        assert r.status == 415
        ws_bad = await c.get("/ws", headers={"Origin": "https://evil.example"})
        assert ws_bad.status == 403
        ok = await c.get("/api/status")
        assert ok.status == 200
        assert "script-src 'self'" in ok.headers["Content-Security-Policy"]
    run(body)
    assert host_allowed("127.0.0.1:18420") and host_allowed("[::1]:1") and host_allowed("my-mac.local:18420")
    assert host_allowed("192.168.1.20:18420") and not host_allowed("attacker.com:18420")
    assert same_origin("http://192.168.1.20:18420", "192.168.1.20:18420")
    assert not same_origin("null", "127.0.0.1:18420")


def test_lan_locked_until_password_then_sessions(as_lan_client):
    lan = as_lan_client

    async def body(c):
        r = await c.post("/api/auth/login", json={"password": "1234"}, headers=lan)
        assert r.status == 403 and (await r.json())["setup_required"]
        assert (await c.get("/api/status", headers=lan)).status == 401
        # Password can only be set from the Mac, and must be long enough
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"}, headers=lan)).status == 403
        assert (await c.post("/api/auth/set_password", json={"password": "123"})).status == 400
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"})).status == 200

        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        token = (await r.json())["token"]
        assert "loy_session" in r.cookies
        c.session.cookie_jar.clear()  # test the header / query paths on their own
        auth = {**lan, "X-LOY-Token": token}
        assert (await c.get("/api/status", headers=auth)).status == 200
        assert (await c.post("/api/update/apply", json={}, headers=auth)).status == 403  # Mac only
        assert (await c.get("/api/status", headers={**lan, "X-LOY-Token": "nope"})).status == 401
        # Query-string tokens only work for the WebSocket
        assert (await c.get(f"/api/status?token={token}", headers=lan)).status == 401

        await c.post("/api/auth/logout", headers=auth)
        assert (await c.get("/api/status", headers=auth)).status == 401

        # Changing the password signs every phone out
        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        auth2 = {**lan, "X-LOY-Token": (await r.json())["token"]}
        c.session.cookie_jar.clear()
        await c.post("/api/auth/set_password", json={"password": "another-pw"})
        assert (await c.get("/api/status", headers=auth2)).status == 401
    run(body)


def test_password_change_closes_phone_websockets(as_lan_client):
    lan = as_lan_client

    async def body(c):
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"})).status == 200
        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        token = (await r.json())["token"]
        phone = await c.ws_connect(f"/ws?token={token}", headers=lan)
        mac = await c.ws_connect("/ws")
        assert (await phone.receive_json())["event"] == "status_update"
        assert (await mac.receive_json())["event"] == "status_update"
        await c.post("/api/auth/set_password", json={"password": "another-pw"})
        while (msg := await phone.receive(timeout=5)).type != aiohttp.WSMsgType.CLOSE:
            assert msg.type == aiohttp.WSMsgType.TEXT, msg
        assert msg.data == 4401
        assert not mac.closed
        await mac.close()
    run(body)


def test_login_rate_limited(as_lan_client):
    lan = as_lan_client

    async def body(c):
        await c.post("/api/auth/set_password", json={"password": "secret-pw"})
        codes = [(await c.post("/api/auth/login", json={"password": "wrong"}, headers=lan)).status for _ in range(7)]
        assert codes[:5] == [401] * 5 and 429 in codes[5:]
        # Even the right password is refused while locked out
        assert (await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)).status == 429
    run(body)


def test_legacy_auth_file_migration(tmp_path: Path):
    import json as _json
    legacy_default = tmp_path / "a.json"
    legacy_default.write_text(_json.dumps({"enabled": True, "salt": "s", "hash": hashlib.sha256(b"s:1234").hexdigest(),
                                           "session_secret": "x", "is_default": True}))
    store = LanAuthStore(legacy_default)
    assert store.password_set is False  # old default "1234" no longer unlocks anything

    legacy_custom = tmp_path / "b.json"
    legacy_custom.write_text(_json.dumps({"enabled": True, "salt": "s", "hash": hashlib.sha256(b"s:hunter22").hexdigest(),
                                          "session_secret": "x", "is_default": False}))
    store2 = LanAuthStore(legacy_custom)
    assert store2.verify_password("hunter22") and not store2.verify_password("nope")
    assert _json.loads(legacy_custom.read_text())["algo"] == "pbkdf2_sha256"  # upgraded on login
    assert LanAuthStore(legacy_custom).verify_password("hunter22")


def test_corrupt_json_is_moved_aside_not_reset(tmp_path: Path):
    f = tmp_path / "x.json"
    f.write_text("{not json")
    assert read_json(f, dict) == {}
    assert not f.exists() and list(tmp_path.glob("x.json.corrupt-*"))


# ---------------------------------------------------------------------------
# 4. Protocol safety through the API
# ---------------------------------------------------------------------------

def test_ble_profile_endpoint_blocks_sliding_window_on_hardware():
    async def body(c):
        S.state.transport = S.BleTransport()  # real transport type (never connected here)
        r = await c.post("/api/ble_profile", json={"profile": "balanced"})
        assert r.status == 400 and "sliding window" in (await r.json())["error"]
        assert (await c.post("/api/ble_profile", json={"profile": "ys_l_fast"})).status == 200
        listing = await (await c.get("/api/ble_profile")).json()
        assert listing["profiles"]["fast"]["blocked_on_hardware"] is True
    run(body)


# ---------------------------------------------------------------------------
# 5. API request shapes from every client + scheduler
# ---------------------------------------------------------------------------

def test_brightness_accepts_every_client_shape():
    async def body(c):
        await _connect(c)
        for payload, want in (({"action": "brightness", "level": 5}, 5),   # web UI
                              ({"action": "brightness", "value": 9}, 9),   # legacy menu bar / Matter
                              ({"action": "brightness", "level": 99}, 15)):
            r = await c.post("/api/control", json=payload)
            assert r.status == 200 and S.state.brightness == want
        assert (await c.post("/api/control", json={"action": "brightness"})).status == 400
    run(body)


def test_schedule_matching_table():
    import datetime as dt
    rules = [
        {"id": "night", "enabled": True, "days": ["mon"], "start": "22:30", "end": "08:00"},
        {"id": "work", "enabled": True, "days": ["mon", "tue"], "start": "09:00", "end": "17:00"},
    ]
    mon = dt.datetime(2026, 11, 23)  # a Monday
    at = lambda d, h, m: S._match_schedule_rule(rules, d + dt.timedelta(hours=h, minutes=m))  # noqa: E731
    assert at(mon, 23, 0)["id"] == "night"
    assert at(mon + dt.timedelta(days=1), 7, 59)["id"] == "night"  # after midnight belongs to Monday's rule
    assert at(mon + dt.timedelta(days=1), 8, 0) is None
    assert at(mon, 9, 0)["id"] == "work" and at(mon, 17, 0) is None


def test_overnight_rule_on_specific_days_splits_into_following_day():
    progs = S._rule_device_programs({"days": ["fri"], "start": "22:00", "end": "06:00"})
    assert progs == [{"days": ["fri"], "windows": ["22:00-23:59"]}, {"days": ["sat"], "windows": ["00:00-06:00"]}]
    every_day = S._rule_device_programs({"days": list(S.DAY_KEYS), "start": "22:00", "end": "06:00"})
    assert len(every_day) == 1 and every_day[0]["windows"] == ["22:00-23:59", "00:00-06:00"]


def test_malformed_rules_rejected_and_never_break_status():
    async def body(c):
        r = await c.post("/api/work_schedule", json={"rules": [{"kind": "gif", "start": "9am"}]})
        assert r.status == 400
        r = await c.post("/api/work_schedule", json={"rules": [{"name": "<img src=x onerror=alert(1)>", "kind": "gif",
                                                                "target": "10_mode_coding.gif", "days": ["mon"],
                                                                "start": "09:00", "end": "10:00"}]})
        assert r.status == 200
        # A hand-edited, broken file must not take /api/status (and every WebSocket) down
        WS.SCHEDULE_FILE.write_text('{"enabled": true, "rules": [{"kind": "gif"}, 42]}')
        WS._schedule_cache.update(mtime=None, data=None)
        assert (await c.get("/api/status")).status == 200
    run(body)


def test_device_schedule_is_off_by_default():
    """Hardware finding: on-device schedules show the logo and disturb switching on EXYC-A."""
    assert S.DEVICE_SCHEDULE_ENABLED is False

    async def body(c):
        await _connect(c)
        r = await c.post("/api/work_schedule/flash_device", json={})
        assert r.status == 409 and (await r.json())["disabled"]
        r = await c.post("/api/work_schedule/device_mode", json={"action": "resume"})
        assert r.status == 409
        # "stop" stays available to clean up panels flashed by older versions
        assert (await c.post("/api/work_schedule/device_mode", json={"action": "stop"})).status == 200
    run(body)


def test_flash_device_uses_schedule_slots_and_survives_live_uploads(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(S, "DEVICE_SCHEDULE_ENABLED", True)  # experimental opt-in

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        r = await c.post("/api/work_schedule/flash_device", json={})
        data = await r.json()
        assert r.status == 200, data
        flashed = [f["slot"] for f in data["flashed"]]
        assert flashed and set(flashed) <= set(S.SCHEDULE_SLOTS)
        assert len(data["skipped"]) >= 1 and all(s["reason"] for s in data["skipped"])
        assert panel.visible == "sequence" and S.state.device_schedule_active
        assert set(S.LIVE_SLOTS) <= set(panel.deleted)  # sequence only cycles scheduled programs

        n_writes = len(panel.writes)
        await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})
        assert all(w["prog"] in LIVE for w in panel.writes[n_writes:]), "live uploads must not touch schedule slots"
        assert not S.state.device_schedule_active

        assert (await c.post("/api/work_schedule/device_mode", json={"action": "resume"})).status == 200
        assert panel.visible == "sequence"
        assert (await c.post("/api/work_schedule/device_mode", json={"action": "stop"})).status == 200
        assert set(S.SCHEDULE_SLOTS) <= set(panel.deleted)
        assert panel.violations == []
    run(body)


# ---------------------------------------------------------------------------
# 6. Updater integrity
# ---------------------------------------------------------------------------

def test_ed25519_rfc8032_vector():
    sk = bytes.fromhex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
    pk = U.public_key(sk)
    assert pk.hex() == "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
    sig = U.sign(sk, b"")
    assert sig.hex().startswith("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155")
    assert U.verify(pk, b"", sig) and not U.verify(pk, b"x", sig)


def test_verify_release_paths():
    sk = bytes(range(32))
    pk_hex = U.public_key(sk).hex()
    zip_sha = hashlib.sha256(b"zip").hexdigest()
    sums = f"{zip_sha}  LOY-Studio-macOS-arm64.zip\n".encode()
    sig_hex = (U.sign(sk, sums).hex() + "\n").encode()

    assert U.verify_release(sums, None, "LOY-Studio-macOS-arm64.zip", zip_sha, public_key_hex="") == {"signed": False}
    assert U.verify_release(sums, sig_hex, "LOY-Studio-macOS-arm64.zip", zip_sha, public_key_hex=pk_hex) == {"signed": True}
    with pytest.raises(ValueError, match="does not match"):
        U.verify_release(sums, None, "LOY-Studio-macOS-arm64.zip", "0" * 64, public_key_hex="")
    with pytest.raises(ValueError, match="missing"):
        U.verify_release(sums, None, "LOY-Studio-macOS-arm64.zip", zip_sha, public_key_hex=pk_hex)
    tampered = sums.replace(b"arm64", b"arm65")
    with pytest.raises(ValueError, match="INVALID"):
        U.verify_release(tampered, sig_hex, "LOY-Studio-macOS-arm65.zip", zip_sha, public_key_hex=pk_hex)


def test_release_asset_matches_os_and_cpu(monkeypatch: pytest.MonkeyPatch):
    assets = [{"name": "LOY-Studio-macOS-arm64.zip"}, {"name": "LOY-Studio-Windows-x64.zip"}, {"name": "SHA256SUMS"}]
    monkeypatch.setattr(S.sys, "platform", "darwin")
    monkeypatch.setattr(UPD, "_machine_arch", lambda: "arm64")
    assert UPD._pick_release_asset(assets)[0]["name"] == "LOY-Studio-macOS-arm64.zip"
    monkeypatch.setattr(UPD, "_machine_arch", lambda: "x64")  # Intel Mac must not get the arm64 build
    chosen, err = UPD._pick_release_asset(assets)
    assert chosen is None and "CPU" in err


# ---------------------------------------------------------------------------
# 7. Graceful BLE disconnect (CLAUDE.md constraint 5)
# ---------------------------------------------------------------------------

def test_shutdown_ble_disconnects_and_is_idempotent():
    async def body(c):
        panel = await _connect(c)
        await S.shutdown_ble("test")
        assert not panel.is_connected and S.state.auto_reconnect is False
        await S.shutdown_ble("test again")
    run(body)
    assert S._shutdown_ble_hook in S.create_app().on_shutdown


def test_ble_disconnect_still_disconnects_when_stop_notify_fails():
    calls = []

    class FakeClient:
        is_connected = True

        async def stop_notify(self, _uuid):
            calls.append("stop_notify")
            raise RuntimeError("characteristic gone")

        async def disconnect(self):
            calls.append("disconnect")

    t = S.BleTransport()
    t._client = FakeClient()
    asyncio.run(t.disconnect())
    assert calls == ["stop_notify", "disconnect"] and t._client is None


def test_repair_display_formats_and_rebuilds_slot1_first(as_lan_client):
    lan = as_lan_client

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        # Destructive + Mac only: a signed-in phone can't trigger it
        assert (await c.post("/api/display/repair", json={}, headers=lan)).status == 403
        r = await c.post("/api/display/repair", json={})
        assert r.status == 200, await r.text()
        formats = [f for f in panel.sent_frames if dict(_tlvs(PacketParser().feed(f)[0].payload)).get(TLV.DELETE) == b"\x03"]
        assert len(formats) == 1
        st = await (await c.get("/api/status")).json()
        assert st["now_playing"]["title"] == "Display repaired"
        d = await (await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})).json()
        assert d["slot"] == S.LIVE_SLOTS[0]
    run(body)


# ---------------------------------------------------------------------------
# 8. GIF Catalog, /api/gif_pack metadata, and clean Now Playing labels
# ---------------------------------------------------------------------------

def test_gif_catalog_files_exist_and_are_64x64():
    from PIL import Image
    from app.catalog import GIF_CATALOG

    gifs_dir = ROOT / "gifs"
    for filename in GIF_CATALOG:
        p = gifs_dir / filename
        assert p.is_file(), f"Missing catalog GIF: {filename}"
        with Image.open(p) as im:
            assert im.size == (64, 64), f"{filename} is {im.size}, expected (64, 64)"


def test_api_gif_pack_returns_labels_and_categories():
    from app.catalog import CATEGORIES, GIF_CATALOG

    async def body(c):
        r = await c.get("/api/gif_pack")
        assert r.status == 200
        data = await r.json()
        assert [cat["id"] for cat in data["categories"]] == [cid for cid, _ in CATEGORIES]
        by_file = {g["file"]: g for g in data["gifs"]}
        for fname, meta in GIF_CATALOG.items():
            assert fname in by_file, f"{fname} missing from /api/gif_pack"
            item = by_file[fname]
            assert item["label"] == meta["label"]
            assert item["emoji"] == meta["emoji"]
            assert item["category"] == meta["category"]
            assert item["blurb"] == meta["blurb"]
    run(body)


def test_now_playing_shows_catalog_label_not_filename():
    async def body(c):
        await _connect(c)
        r = await c.post("/api/gif_pack/send", json={"file": "27_mode_ship_it.gif"})
        assert r.status == 200
        st = await (await c.get("/api/status")).json()
        assert st["now_playing"]["title"] == "Ship It"
        assert "27_mode_ship_it" not in st["now_playing"]["title"]

        # Schedule rule also uses catalog label
        await S._apply_schedule_rule(
            {"id": "s1", "name": "Lunch Break", "kind": "gif", "target": "19_mode_lunch.gif"},
            source="Schedule",
        )
        st2 = await (await c.get("/api/status")).json()
        assert st2["now_playing"]["title"] == "Lunch"
        assert "19_mode_lunch" not in st2["now_playing"]["title"]
    run(body)


def test_lan_ip_picker_ignores_vpn_tunnels():
    picked = LAN._pick_best_lan_ip([
        ("utun3", "10.10.4.21"),
        ("utun4", "100.64.12.9"),
        ("lo0", "127.0.0.1"),
        ("en1", "169.254.10.2"),
        ("en0", "192.168.1.42"),
    ])
    assert picked == "192.168.1.42"
    # Still works if physical Wi-Fi itself is on a 10.0.0.x home router
    assert LAN._pick_best_lan_ip([("utun0", "10.10.0.5"), ("en0", "10.0.0.15")]) == "10.0.0.15"


def test_game_launch_blanks_via_slot3_and_exit_restores_live_slot():
    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"file": "10_mode_coding.gif"})
        live_before = S.state.active_slot
        r = await c.post("/api/control", json={"action": "game_launch", "game_id": 0})
        assert r.status == 200, await r.text()
        assert panel.visible == S.ALERT_SLOT and S.state.in_modal_mode and S.state.temp_alert_active
        assert panel.writes[-1]["prog"] == S.ALERT_SLOT and panel.writes[-1]["ram"] is True
        r2 = await c.post("/api/control", json={"action": "game_opt", "opt": "exit"})
        assert r2.status == 200
        assert panel.visible == live_before and not S.state.in_modal_mode and not S.state.temp_alert_active
        assert panel.violations == []
    run(body)


def test_desk_mac_meeting_turns_the_day_into_an_agenda(monkeypatch):
    import datetime as dt
    day = [(9 * 60, 9 * 60 + 15, "Standup"), (14 * 60, 15 * 60, "Planning")]
    monkeypatch.setattr(S._smart, "_fetch_upcoming_ics_event",
                        lambda url, within_minutes=120: {"source": "ics", "title": "Planning", "minutes_left": 30, "day": day})
    monkeypatch.setitem(S._desk_cal_cache, "ts", 0.0)
    got = S._desk_mac_meeting({"calendar_ics_url": "https://example.invalid/cal.ics"})
    midnight = dt.datetime.now().replace(hour=0, minute=0, second=0, microsecond=0)
    assert [a["title"] for a in got["agenda"]] == ["Standup", "Planning"]
    first = got["agenda"][0]
    assert first["startsAt"] == int((midnight + dt.timedelta(hours=9)).timestamp() * 1000)
    assert first["endsAt"] - first["startsAt"] == 15 * 60_000
    monkeypatch.setitem(S._desk_cal_cache, "ts", 0.0)


def test_led_shows_the_desk_scene_it_missed_while_disconnected(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        S._DESK_REF["desk"].scene = "meeting"  # DeskOS sets its scene, then tells the LED
        await S.desk_led_scene("meeting", "coding")  # a rule switched scenes while the LED was away
        pending = S._desk_led_pending.take()
        assert (pending["prev"], pending["scene"]) == ("coding", "meeting")
        await _connect(c)
        for _ in range(50):
            if S.state.now_playing.get("preview_url"):
                break
            await asyncio.sleep(0.05)
        gif = S.DESK_MODE_GIFS["on_air"]
        assert S.state.now_playing.get("preview_url", "").endswith(gif)
        assert not S._desk_led_pending.active
    run(body)


def test_led_reconnect_without_a_missed_scene_changes_nothing(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        await S.desk_led_scene("meeting", "coding")
        await S.desk_led_scene("coding", "meeting")  # changed and changed back while away
        await _connect(c)
        await asyncio.sleep(0.3)
        assert not S.state.now_playing.get("preview_url")  # the panel keeps what it showed
        assert not S._desk_led_pending.active
        await asyncio.sleep(0)
        await _connect(c)  # nothing missed at all
        await asyncio.sleep(0.3)
        assert not S.state.now_playing.get("preview_url")
    run(body)


def test_failed_desk_scene_upload_is_retried(monkeypatch):
    """B2: a scene upload that fails while connected stays pending and is retried, not dropped."""
    now = [100.0]
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending(clock=lambda: now[0]))

    async def body(c):
        panel = await _connect(c)
        orig = panel.send_frames
        fail = [True]

        async def flaky(frames, **kw):
            if fail[0]:
                raise TimeoutError("BLE write timed out")
            return await orig(frames, **kw)
        panel.send_frames = flaky  # type: ignore[method-assign]
        S._DESK_REF["desk"].scene = "meeting"
        with pytest.raises(RuntimeError):
            await S.desk_led_scene("meeting", "coding")
        assert S._desk_led_pending.active and not S._desk_led_pending.due()  # backing off
        fail[0] = False
        now[0] += 16
        assert S._desk_led_pending.due()
        await S._desk_led_retry()
        assert S.state.now_playing.get("preview_url", "").endswith(S.DESK_MODE_GIFS["on_air"])
        assert not S._desk_led_pending.active and panel.violations == []
    run(body)


def _flaky_panel(panel):
    """Make the panel's program uploads fail while `fail[0]` is True."""
    orig = panel.send_frames
    fail = [True]

    async def flaky(frames, **kw):
        if fail[0]:
            raise TimeoutError("BLE write timed out")
        return await orig(frames, **kw)
    panel.send_frames = flaky  # type: ignore[method-assign]
    return fail


def _showing(gif_name: str) -> bool:
    return S.state.now_playing.get("preview_url", "").endswith(gif_name)


def test_scene_retry_never_overwrites_a_newer_scene(monkeypatch):
    """PR 17 review: overlapping scene changes during backoff; the newest scene wins."""
    now = [100.0]
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending(clock=lambda: now[0]))

    async def body(c):
        panel = await _connect(c)
        fail = _flaky_panel(panel)
        desk = S._DESK_REF["desk"]
        desk.scene = "meeting"
        with pytest.raises(RuntimeError):
            await S.desk_led_scene("meeting", "coding")
        fail[0] = False
        desk.scene = "focus"  # a newer scene while the meeting retry backs off
        await S.desk_led_scene("focus", "meeting")
        assert _showing(S.DESK_MODE_GIFS["focus"])
        now[0] += 400
        await S._desk_led_retry()  # nothing stale left to paint
        assert _showing(S.DESK_MODE_GIFS["focus"]) and not S._desk_led_pending.active

        # Both fail: the pending entry follows the newest scene, never the older one.
        fail[0] = True
        desk.scene = "meeting"
        with pytest.raises(RuntimeError):
            await S.desk_led_scene("meeting", "focus")
        desk.scene = "away"
        with pytest.raises(RuntimeError):
            await S.desk_led_scene("away", "meeting")
        fail[0] = False
        now[0] += 400
        await S._desk_led_retry()
        assert _showing(S.DESK_MODE_GIFS["away"]) and not S._desk_led_pending.active
        assert panel.violations == []
    run(body)


def test_manual_upload_during_backoff_drops_the_pending_scene(monkeypatch):
    """PR 17 review: a manual selection during backoff stays on the panel."""
    now = [100.0]
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending(clock=lambda: now[0]))

    async def body(c):
        panel = await _connect(c)
        fail = _flaky_panel(panel)
        desk = S._DESK_REF["desk"]
        desk.scene = "meeting"
        with pytest.raises(RuntimeError):
            await S.desk_led_scene("meeting", "coding")
        fail[0] = False
        r = await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        assert r.status == 200, await r.text()
        assert desk.led_override is not None
        now[0] += 400
        await S._desk_led_retry()
        assert _showing("10_mode_coding.gif") and not S._desk_led_pending.active
    run(body)


def test_manual_upload_wins_while_a_scene_retry_waits_for_the_lock(monkeypatch):
    """The ownership check runs again under state.lock: a retry queued behind a manual upload gives up."""
    now = [100.0]
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending(clock=lambda: now[0]))

    async def body(c):
        panel = await _connect(c)
        fail = _flaky_panel(panel)
        S._DESK_REF["desk"].scene = "meeting"
        with pytest.raises(RuntimeError):
            await S.desk_led_scene("meeting", "coding")
        fail[0] = False
        now[0] += 400
        await S.state.lock.acquire()
        retry = asyncio.create_task(S._desk_led_retry())
        await asyncio.sleep(0.05)  # the retry passed its first check and waits for the lock
        S._desk_led_pending.bump()  # what a manual upload does under the lock
        S.state.lock.release()
        await retry
        assert not _showing(S.DESK_MODE_GIFS["on_air"]) and not S._desk_led_pending.active
    run(body)


def test_reconnect_shows_only_the_newest_missed_scene(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        desk = S._DESK_REF["desk"]
        desk.scene = "meeting"
        await S.desk_led_scene("meeting", "coding")  # missed while disconnected
        desk.scene = "focus"
        await S.desk_led_scene("focus", "meeting")  # newer, also missed
        await _connect(c)
        for _ in range(50):
            if S.state.now_playing.get("preview_url"):
                break
            await asyncio.sleep(0.05)
        assert _showing(S.DESK_MODE_GIFS["focus"]) and not S._desk_led_pending.active
    run(body)


def test_reconnect_keeps_a_manual_selection(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        desk = S._DESK_REF["desk"]
        desk.scene = "meeting"
        await S.desk_led_scene("meeting", "coding")  # missed while disconnected
        await desk.set_led_override("10_mode_coding.gif", "Coding", by="you")  # e.g. pinned from the phone
        await _connect(c)
        await asyncio.sleep(0.3)
        assert not _showing(S.DESK_MODE_GIFS["on_air"]) and not S._desk_led_pending.active
    run(body)


def _capture_alert_gifs(monkeypatch):
    calls = []
    real_text = S.render_notification_gif

    def text_gif(*a, **kw):
        calls.append(("text", kw.get("title"), kw.get("subtitle")))
        return real_text(*a, **kw)
    monkeypatch.setattr(S, "render_notification_gif", text_gif)
    import app.pixel_display as P7
    real_mode = P7.render_mode_gif

    def mode_gif(mode_id, **kw):
        calls.append(("pixel", mode_id, kw.get("params")))
        return real_mode(mode_id, **kw)
    monkeypatch.setattr(P7, "render_mode_gif", mode_gif)
    return calls


DEV_ALERTS = [
    {"id": "dev:1:run", "title": "TESTS", "detail": "RUNNING", "style": "info", "pixel": "dev.running", "params": {"passed": 0, "total": 0}},
    {"id": "dev:1:ok", "title": "PASS", "detail": "12 OK", "style": "success", "pixel": "dev.passed", "params": {"passed": 12}},
    {"id": "dev:1:fail", "title": "FAIL", "detail": "3 ERR", "style": "error", "pixel": "dev.failed", "params": {"failed": 3}},
    {"id": "dev:1:cancel", "title": "STOP", "detail": "CANCELLED", "style": "info", "pixel": "dev.cancelled"},
]


def test_developer_alerts_reach_the_led_with_their_own_text(monkeypatch):
    """PR 17 review: desk_os sends title/detail; the LED used to show a generic ALERT."""
    calls = _capture_alert_gifs(monkeypatch)

    async def body(c):
        await _connect(c)
        for a in DEV_ALERTS:
            await S.desk_led_alert(a)
        await S.desk_led_alert({"id": "claude:x", "kind": "claude", "led": ["CLAUDE", "NEEDS YOU"], "style": "warning"})
    run(body)
    assert calls == [("text", "TESTS", "RUNNING"), ("text", "PASS", "12 OK"), ("text", "FAIL", "3 ERR"),
                     ("text", "STOP", "CANCELLED"), ("text", "CLAUDE", "NEEDS YOU")]


def test_alerts_use_pixel_modes_with_the_pixel_display_on(monkeypatch):
    monkeypatch.setenv("LOY_NEXTGEN_PIXEL_DISPLAY", "1")
    calls = _capture_alert_gifs(monkeypatch)

    async def body(c):
        panel = await _connect(c)
        assert S._DESK_REF["desk"].pixel_orchestrator is not None
        for a in DEV_ALERTS:
            await S.desk_led_alert(a)
        await S.desk_led_alert({"id": "claude:x", "kind": "claude", "led": ["CLAUDE", "NEEDS YOU"], "style": "warning"})
        await S.desk_led_alert({"id": "m", "kind": "meeting_soon", "led": ["MEETING", "IN 3 MIN"], "style": "meeting", "minutes": 3})
        await S.desk_led_alert({"id": "notif:1", "title": "ALERT", "detail": "NEW", "style": "info", "pixel": "notif.new"})
        assert S.state.temp_alert_active and panel.violations == []
    run(body)
    assert [c[:2] for c in calls] == [("pixel", "dev.running"), ("pixel", "dev.passed"), ("pixel", "dev.failed"),
                                      ("pixel", "dev.cancelled"), ("pixel", "agent.review_required"),
                                      ("pixel", "notif.meeting_soon"), ("pixel", "notif.new")]
    assert calls[1][2] == {"passed": 12} and calls[5][2] == {"in_minutes": 3}


def test_every_pixel_mode_is_classified():
    """PR 17 review: all 37 Pixel Studio modes are automatic (with a trigger), manual or preview-only."""
    from app.pixel_display.renderer import PIXEL_MODE_CATALOG, TIME_BAKED_MODES
    roles = S.led_policy.PIXEL_MODE_ROLES
    assert set(roles) == set(PIXEL_MODE_CATALOG) and len(roles) == 37
    assert {m for m, r in roles.items() if r["role"] == "preview"} == set(TIME_BAKED_MODES)
    auto = {m for m, r in roles.items() if r["role"] == "automatic"}
    assert all(roles[m]["trigger"] for m in auto)
    assert {"dev.running", "dev.passed", "dev.failed", "dev.cancelled", "agent.review_required",
            "notif.meeting_soon", "notif.new", "mode.recording", "mode.meeting", "mode.away_night"} == auto
    assert not auto & set(TIME_BAKED_MODES)


def test_recording_indicator_is_held_and_restored(monkeypatch):
    monkeypatch.setenv("LOY_NEXTGEN_PIXEL_DISPLAY", "1")
    calls = _capture_alert_gifs(monkeypatch)

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        await S._led_recording(True)
        assert S.state.temp_alert_active and S.state.notify_restore_task is None  # held, no timer
        await S._led_recording(False)
        assert not S.state.temp_alert_active and panel.violations == []
        assert _showing("10_mode_coding.gif")
    run(body)
    assert ("pixel", "mode.recording", None) in calls


# --- Unified LED policy (PR 17 review item 4) -------------------------------------------------

def test_night_turns_the_screen_off_and_leaving_it_turns_it_on(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        await _connect(c)
        desk = S._DESK_REF["desk"]
        await desk.set_scene("night", manual=True)
        assert S.state.power_on is False
        await desk.set_scene("focus", manual=True)
        assert S.state.power_on is True and _showing(S.DESK_MODE_GIFS["focus"])
    run(body)


def test_desk_alerts_stay_quiet_at_night_and_other_alerts_keep_it_dark(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        panel = await _connect(c)
        desk = S._DESK_REF["desk"]
        await desk.set_scene("night", manual=True)
        await S.desk_led_alert(DEV_ALERTS[1])
        assert not S.state.temp_alert_active and S.state.power_on is False
        # A non-desk alert (e.g. hydration) may light the panel briefly, then it goes dark again.
        await S._flash_temporary_gif(S.render_hydration_gif(size=64), label="Hydration", duration_s=1.0)
        assert S.state.power_on is True
        await asyncio.sleep(1.3)
        assert not S.state.temp_alert_active and S.state.power_on is False and panel.violations == []
    run(body)


def test_meeting_shows_on_air_and_focus_shows_its_gif(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        await _connect(c)
        desk = S._DESK_REF["desk"]
        await desk.set_scene("meeting", manual=True)
        assert _showing(S.DESK_MODE_GIFS["on_air"])
        await desk.set_scene("focus", manual=True)
        assert _showing(S.DESK_MODE_GIFS["focus"])
    run(body)


def test_meeting_shows_pixel_on_air_with_the_pixel_display_on(monkeypatch):
    monkeypatch.setenv("LOY_NEXTGEN_PIXEL_DISPLAY", "1")
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        await _connect(c)
        desk = S._DESK_REF["desk"]
        desk.pixel_orchestrator.min_push_interval_s = 0
        await desk.set_scene("meeting", manual=True)
        assert desk.pixel_orchestrator.confirmed_hardware_state["mode_id"] == "mode.meeting"
    run(body)


def test_alert_during_a_scene_restores_the_scene(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        panel = await _connect(c)
        desk = S._DESK_REF["desk"]
        await desk.set_scene("focus", manual=True)
        slot = S.state.active_slot
        await S._flash_temporary_gif(S.render_hydration_gif(size=64), label="Alert", duration_s=1.0)
        assert S.state.temp_alert_active
        await asyncio.sleep(1.3)
        assert not S.state.temp_alert_active and S.state.active_slot == slot
        assert _showing(S.DESK_MODE_GIFS["focus"]) and panel.violations == []
    run(body)


def test_manual_pin_survives_auto_clocks_until_the_next_scene(monkeypatch):
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        await _connect(c)
        desk = S._DESK_REF["desk"]
        desk.rules_settings["enabled"] = True
        await desk.set_scene("focus", manual=True)
        r = await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        assert r.status == 200 and desk.led_override is not None
        gate = S._auto_clock_gate()
        assert not gate("weather") and not gate("calendar") and not gate("transit")
        await desk.set_scene("meeting", manual=True)
        assert desk.led_override is None and _showing(S.DESK_MODE_GIFS["on_air"])
    run(body)


def test_scene_policy_one_outcome_per_scene():
    """B3: every scene has exactly one LED outcome, written in app/led_policy.py."""
    P = S.led_policy
    t = lambda scene, mode=None, custom=None, base=None: P.scene_target(scene, mode, custom or {}, pixel_base_clock=base)  # noqa: E731
    assert t("night").screen_off and t("night", base="clock.minimal").screen_off
    assert t("meeting", "on_air").content == "11_mode_on_air_meeting.gif"
    assert t("meeting", "on_air", base="clock.minimal").pixel_mode == "mode.meeting"
    assert t("coding", "coding", base="clock.retro").pixel_mode == "clock.retro"
    assert t("focus", "focus", base="clock.minimal").content == "09_mode_deep_focus.gif"  # countdown would freeze
    assert t("away", None, base="clock.minimal").pixel_mode == "mode.away_night"
    assert t("coding", "coding", {"coding": "my.gif"}, base="clock.minimal").content == "my.gif"  # custom GIF wins
    assert t(None).content is None and t(None).pixel_mode is None
    from app.pixel_display.renderer import hardware_supported
    assert all(hardware_supported(m) for m in P.SCENE_PIXEL_MODES.values() if m != P.BASE_CLOCK)


def test_auto_clocks_yield_to_desk_scene_and_manual_pin():
    g = S.led_policy.auto_clock_may_show
    assert g("weather", active_pin="", desk_owns_panel=False, manual_pin=False)  # nothing above: may show
    assert not g("weather", active_pin="pinOnAir", desk_owns_panel=True, manual_pin=False)
    assert not g("calendar", active_pin="pinCoding", desk_owns_panel=False, manual_pin=True)
    assert g("weather", active_pin="pinWxClock", desk_owns_panel=True, manual_pin=True)  # keep its own clock right


def test_pixel_display_drives_the_panel_with_rtc_clocks(monkeypatch):
    """B2: with the Pixel Display on, the desk scene goes through the orchestrator to the real upload path."""
    monkeypatch.setenv("LOY_NEXTGEN_PIXEL_DISPLAY", "1")
    monkeypatch.setattr(S, "_desk_led_pending", S.led_policy.ScenePending())

    async def body(c):
        panel = await _connect(c)
        desk = S._DESK_REF["desk"]
        orch = desk.pixel_orchestrator
        assert orch is not None
        orch.min_push_interval_s = 0.2
        await S.desk_led_scene("coding", None)
        assert orch.confirmed_hardware_state["mode_id"] == "clock.minimal" and orch.confirmed_hardware_state["rtc"]
        assert S.state.now_playing["overlay_clock"] is True and panel.visible == S.state.active_slot
        n = len(panel.writes)
        await S.desk_led_scene("coding", "coding")  # same scene again: skipped, no Flash write
        assert len(panel.writes) == n and orch.telemetry["deduplicated_skips"] == 1
        await S.desk_led_scene("meeting", "coding")
        assert orch.confirmed_hardware_state["mode_id"] == "mode.meeting"

        r = await c.post("/api/desk/admin/pixel/push", json={"mode_id": "clock.analog"})
        assert r.status == 409 and "digital clock" in (await r.json())["error"]
        r = await c.post("/api/desk/admin/pixel/push", json={"mode_id": "clock.retro"})
        body_ = await r.json()
        assert r.status == 200 and body_["rtc"] and body_["uploaded"]
        assert desk.led_override and desk.led_override["content"] == "clock.retro"
        assert all(not w["ram"] for w in panel.writes if w["prog"] in LIVE) and panel.violations == []
    run(body)


def test_status_exposes_capabilities(monkeypatch):
    async def body(c):
        r = await c.get("/api/status")
        assert r.status == 200
        data = await r.json()
        # Existing keys stay intact
        for k in ("connected", "app_version", "mode", "now_playing", "schedule_summary"):
            assert k in data
        caps = data["capabilities"]
        expected = {
            "mac_context",
            "calendar_eventkit",
            "device_schedule",
            "pillow",
            "ffmpeg",
            "lan",
            "updater",
            "matter",
        }
        assert set(caps.keys()) == expected
        assert all(isinstance(v, bool) for v in caps.values())
        assert caps["device_schedule"] is False
        assert caps["pillow"] is True

        monkeypatch.setattr(S, "DEVICE_SCHEDULE_ENABLED", True)
        r2 = await c.get("/api/status")
        assert (await r2.json())["capabilities"]["device_schedule"] is True
    run(body)


def test_led_override_and_scene_until_and_activity():
    """SM-1..SM-4: LED-only sends set led.override; scene changes clear it; until expires; activity records events."""
    async def body(c):
        await _connect(c)
        r = await c.post("/api/desk/admin/scene", json={"scene": "coding", "until": "hour"})
        assert r.status == 200
        st = await r.json()
        assert st["scene"] == "coding"
        assert st["manualUntilMode"] == "hour"
        assert isinstance(st["manualUntil"], int) and st["manualUntil"] > 0
        assert st["led"]["override"] is None
        assert any(a["what"] == "Coding" for a in st["activity"])

        # LED-only GIF send sets explicit led.override
        r2 = await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})
        assert r2.status == 200
        st2 = await (await c.get("/api/desk/admin/state")).json()
        assert st2["led"]["override"] is not None
        assert st2["led"]["override"]["content"] == "11_mode_on_air_meeting.gif"
        assert st2["led"]["override"]["label"]
        assert any(a["what"].startswith("LED:") for a in st2["activity"])

        # Clearing override restores scene and clears led.override
        st3 = await (await c.post("/api/desk/admin/led/override/clear", json={})).json()
        assert st3["led"]["override"] is None

        # Another LED-only send followed by a scene change clears override
        await c.post("/api/gif_pack/send", json={"filename": "27_mode_ship_it.gif"})
        st4 = await (await c.get("/api/desk/admin/state")).json()
        assert st4["led"]["override"] is not None
        st5 = await (await c.post("/api/desk/admin/scene", json={"scene": "focus", "until": "next"})).json()
        assert st5["scene"] == "focus"
        assert st5["led"]["override"] is None
        assert st5["manualUntilMode"] == "next"

        # Resume automatic clears manual mode
        st6 = await (await c.post("/api/desk/admin/resume", json={})).json()
        assert st6["manual"] is False
        assert any(a["what"] == "Automatic resumed" for a in st6["activity"])
    run(body)


def test_manual_until_reverts_on_expiry_and_last_seen_on_disconnect(tmp_path):
    """SM-2 & SM-4 unit test on DeskOS directly with controllable clock."""
    from app.desk_os import DeskOS

    now = [1_700_000_000.0]

    async def body():
        desk = DeskOS(tmp_path / "desk.json", "Test Mac", clock=lambda: now[0])
        desk.rules_settings["enabled"] = True
        desk.rules_settings["rules"]["night"] = False
        await desk.set_scene("focus", manual=True, until=int((now[0] + 60) * 1000))
        assert desk.manual is True and desk.manual_until is not None

        # Before expiry: stays manual even if a rule matches (idle -> away)
        await desk.evaluate({"idleSeconds": 900, "minuteOfDay": 14 * 60})
        assert desk.scene == "focus" and desk.manual is True

        # After expiry: reverts to automatic rule (idle -> away)
        now[0] += 120
        await desk.evaluate({"idleSeconds": 900, "minuteOfDay": 14 * 60 + 2})
        assert desk.manual is False
        assert desk.scene == "away"
        assert desk.manual_until is None

        # lastSeen recorded on disconnect (SM-4)
        req = desk.request_join("Pixel 4a", "android")
        d = desk.answer_join(req["id"], True)
        assert d is not None

        class _WS:
            async def send_json(self, _m): pass
            async def close(self): pass

        ws = _WS()
        await desk.connect(d, ws)
        now[0] += 30
        await desk.disconnect(d["id"], ws)
        pub = desk.public()
        entry = next(x for x in pub["displayList"] if x["id"] == d["id"])
        assert entry["online"] is False
        assert entry["lastSeen"] == int(now[0] * 1000)

    asyncio.run(body())


def test_ux_redesign_static_assets_and_invariants():
    """Phase 6 regression gate: all new static modules serve 200 OK and UX invariants hold."""
    async def body(c):
        for path in (
            "/",
            "/display",
            "/static/tokens.css",
            "/static/style.css",
            "/static/ui.js",
            "/static/app.js",
            "/static/desk.js",
            "/static/home.js",
            "/static/screens.js",
            "/static/builder.js",
            "/static/automations.js",
            "/static/display.css",
            "/static/display.js",
        ):
            r = await c.get(path)
            assert r.status == 200, f"{path} returned {r.status}"

        idx = await (await c.get("/")).text()
        assert "btnTopSend" not in idx
        assert "TLV 0x33" not in idx
        assert 'id="homeDeskMount"' in idx
        assert 'id="screensMount"' in idx
        assert 'id="inspector"' in idx
        assert 'id="autoActivityMount"' in idx

        # Night hue is #A52B20 (Track 01 Red Night semantic token)
        from app.desk_os import SCENES
        night = next(s for s in SCENES if s["id"] == "night")
        assert night["color"].upper() == "#A52B20"
    run(body)


def test_custom_scenes_and_scene_led_binding():
    """P4-06: custom scenes can be created/deleted, built-ins are protected, and Library GIFs bind to scenes."""
    async def body(c):
        r = await c.post("/api/desk/admin/scenes", json={"label": "Deep Write", "color": "#10B981"})
        assert r.status == 200
        data = await r.json()
        cid = data["created"]["id"]
        assert cid == "deep_write"
        assert any(s["id"] == cid and s["builtin"] is False for s in data["scenes"])

        # Bind a Library GIF to the custom scene
        r2 = await c.post(f"/api/desk/admin/scenes/{cid}/led", json={"ledGif": "10_mode_coding.gif"})
        assert r2.status == 200
        s2 = next(s for s in (await r2.json())["scenes"] if s["id"] == cid)
        assert s2["ledGif"] == "10_mode_coding.gif"

        # A GIF that doesn't exist is refused (the binding stays as it was); a path is cut to its name
        bad = await c.post(f"/api/desk/admin/scenes/{cid}/led", json={"ledGif": "no_such.gif"})
        assert bad.status == 400 and "not found" in (await bad.json())["error"]
        sneaky = await c.post(f"/api/desk/admin/scenes/coding/led", json={"ledGif": "../../gifs/27_mode_ship_it.gif"})
        assert sneaky.status == 200
        assert next(s for s in (await sneaky.json())["scenes"] if s["id"] == "coding")["ledGif"] == "27_mode_ship_it.gif"

        # null goes back to the built-in animation
        reset = await c.post("/api/desk/admin/scenes/coding/led", json={"ledGif": None})
        assert next(s for s in (await reset.json())["scenes"] if s["id"] == "coding").get("ledGif") is None
        st = next(s for s in (await (await c.get("/api/desk/admin/state")).json())["scenes"] if s["id"] == cid)
        assert st["ledGif"] == "10_mode_coding.gif"

        # Built-in scenes cannot be deleted
        r3 = await c.delete("/api/desk/admin/scenes/coding")
        assert r3.status == 400

        # Custom scene can be deleted
        r4 = await c.delete(f"/api/desk/admin/scenes/{cid}")
        assert r4.status == 200
        assert not any(s["id"] == cid for s in (await r4.json())["scenes"])
    run(body)


def test_24h_schedule_waits_while_a_desk_rule_is_active_and_records_an_override(monkeypatch, tmp_path):
    """Desk rules outrank time rules; a time rule that does apply shows up as an LED-only override."""
    from app.desk_os import DeskOS

    rule = {"id": "r1", "name": "Lunch", "kind": "gif", "target": "19_mode_lunch.gif"}
    applied: List[str] = []

    async def fake_apply(r, **kw):
        applied.append(r["id"])
        S.state.last_applied_rule_id = r["id"]
        return {}

    class _Connected:
        is_connected = True

    monkeypatch.setattr(S, "_load_work_schedule", lambda: {"enabled": True, "rules": [rule]})
    monkeypatch.setattr(S, "_match_schedule_rule", lambda rules, now: rule)
    monkeypatch.setattr(S, "_apply_schedule_rule", fake_apply)
    monkeypatch.setattr(S, "_load_smart_config", lambda: {})
    monkeypatch.setattr(S.state, "transport", _Connected())
    monkeypatch.setattr(S.state, "context_override", None, raising=False)
    monkeypatch.setattr(S.state, "last_applied_rule_id", None, raising=False)

    async def body():
        desk = DeskOS(tmp_path / "desk.json", "Test Mac")
        monkeypatch.setitem(S._DESK_REF, "desk", desk)
        desk.rules_settings["enabled"] = True
        desk.rule_now = "meeting"
        await S._work_scheduler_tick()
        assert applied == []  # the meeting wins

        desk.rule_now = None
        await S._work_scheduler_tick()
        assert applied == ["r1"]
        assert desk.led_override and desk.led_override["label"] == "Schedule: Lunch"
        assert desk.led_override["by"] == "Schedule"

    asyncio.run(body())


def test_update_token_never_borrows_user_credentials(monkeypatch: pytest.MonkeyPatch):
    """B9: no `gh auth token` subprocess and no shell-wide GITHUB_TOKEN; only the saved token or LOY_GITHUB_TOKEN."""
    monkeypatch.delenv("LOY_GITHUB_TOKEN", raising=False)
    monkeypatch.setenv("GITHUB_TOKEN", "ghp_shell_wide")

    def boom(*a: Any, **kw: Any) -> Any:
        raise AssertionError("must not run a subprocess for the update token")
    monkeypatch.setattr(UPD.subprocess, "check_output", boom)
    UPD.GH_TOKEN_FILE.unlink(missing_ok=True)
    assert UPD._get_github_token() == ""
    monkeypatch.setenv("LOY_GITHUB_TOKEN", "ghp_env")
    assert UPD._get_github_token() == "ghp_env"
    UPD.atomic_write_text_private(UPD.GH_TOKEN_FILE, "ghp_saved")
    assert UPD._get_github_token() == "ghp_saved"


# ---------------------------------------------------------------------------
# Headless gateway: HTTPS by default, --http (and upgraded HTTP gateways) stay on plain HTTP
# ---------------------------------------------------------------------------

def test_headless_scheme_choice(tmp_path: Path):
    choose = S.headless_serves_http
    assert not choose(http=False, https=False, lan=False, data_dir=tmp_path)  # new localhost install
    assert not choose(http=False, https=False, lan=True, data_dir=tmp_path)  # new LAN install
    assert choose(http=True, https=False, lan=True, data_dir=tmp_path)
    (tmp_path / ".display_state.json").write_text("{}")
    assert choose(http=False, https=False, lan=True, data_dir=tmp_path)  # upgraded gateway, never had TLS
    assert not choose(http=False, https=False, lan=False, data_dir=tmp_path)
    assert not choose(http=False, https=True, lan=True, data_dir=tmp_path)
    (tmp_path / "tls").mkdir()
    (tmp_path / "tls" / "hub.crt").write_text("cert")
    assert not choose(http=False, https=False, lan=True, data_dir=tmp_path)  # already on HTTPS
    assert choose(http=True, https=False, lan=True, data_dir=tmp_path)


def test_http_gateway_serves_plain_http_with_standard_profile(monkeypatch: pytest.MonkeyPatch):
    """--http sets LOY_NEXTGEN_TLS=0 before the profile is applied: no TLS context, the REST API works over http."""
    from app.release_config import Features, apply_release_profile_to_env

    env: Dict[str, str] = {"LOY_NEXTGEN_TLS": "0"}
    apply_release_profile_to_env(env)
    for k, v in env.items():
        monkeypatch.setenv(k, v)
    feats = Features.from_env()
    assert not feats.tls and not feats.actions and not feats.deck_studio  # features that need TLS are off
    assert feats.security and feats.pixel_display

    app = S.create_app()
    assert app.get(S.DESK_TLS_CTX_KEY) is None

    async def body(c):
        assert c.make_url("/").scheme == "http"
        assert (await c.get("/api/status")).status == 200
        await _connect(c)
        r = await c.post("/api/control", json={"action": "brightness", "level": 10})
        assert r.status == 200, await r.text()
    run(body)

    plist = (ROOT / "macos" / "com.loystudio.gateway.plist").read_text()
    assert "<string>--lan</string>" in plist and "<string>--http</string>" in plist


def test_audio_routes_drive_the_recording_led_through_the_server(monkeypatch: pytest.MonkeyPatch):
    """app/intelligence_routes.py reaches the server's recording LED through the hook bound in create_app."""
    from app import intelligence_routes as IR

    seen: List[bool] = []

    async def fake_led(on: bool) -> None:
        seen.append(on)
    monkeypatch.setattr(S, "_led_recording", fake_led)

    async def body(_c):
        IR._recording_led(True)
        IR._recording_led(False)
        for _ in range(5):
            await asyncio.sleep(0)
        assert seen == [True, False]
    run(body)


# --- Automations: legacy Mac Context moves into the desk rules on start ------------------------------

def test_startup_folds_mac_context_into_rules():
    """A saved Mac Context auto-mode becomes rules once; the smart_config API keeps every key."""
    S.SMART_CONFIG_FILE.write_text(json.dumps({**S.DEFAULT_SMART_CONFIG, "context_enabled": True,
                                               "auto_idle_brb": False, "idle_minutes": 9,
                                               "weather_city": "Hamburg"}))
    app = S.create_app()
    desk = app[S.DESK_KEY]
    assert desk.rules_settings["enabled"] is True
    assert desk.rules_settings["rules"]["call"] is True
    assert desk.rules_settings["rules"]["away"] is False
    assert desk.rules_settings["rules"]["coding"] is True
    assert desk.rules_settings["rules"]["meeting"] is False and desk.rules_settings["rules"]["night"] is False
    assert desk.rules_settings["idleMinutes"] == 9
    saved = json.loads(S.SMART_CONFIG_FILE.read_text())
    assert saved["context_enabled"] is False and saved["weather_city"] == "Hamburg"
    on_disk = json.loads((S.DATA_DIR / "desk_os.json").read_text())
    assert on_disk["rules"]["enabled"] is True and on_disk["rules"]["rules"]["coding"] is True

    # Second start: nothing moves again, and rules the user changed since stay as they are.
    desk.rules_settings["rules"]["coding"] = False
    desk.save()
    app2 = S.create_app()
    assert app2[S.DESK_KEY].rules_settings["rules"]["coding"] is False
    assert set(S._load_smart_config()) == set(S.DEFAULT_SMART_CONFIG)  # every legacy key still served


def test_startup_without_mac_context_leaves_rules_alone():
    S.SMART_CONFIG_FILE.write_text(json.dumps({**S.DEFAULT_SMART_CONFIG, "context_enabled": False}))
    app = S.create_app()
    assert app[S.DESK_KEY].rules_settings["enabled"] is False
    assert json.loads(S.SMART_CONFIG_FILE.read_text())["context_enabled"] is False


def test_pixel_state_reports_hardware(monkeypatch: pytest.MonkeyPatch):
    """Regression: GET /api/desk/admin/pixel/state returned 500 (it read a missing state.device_address)."""
    monkeypatch.setenv("LOY_NEXTGEN_PIXEL_DISPLAY", "1")

    async def body(c):
        before = await c.get("/api/desk/admin/pixel/state")
        assert before.status == 200, await before.text()
        hw = (await before.json())["hardware"]
        assert hw["connected"] is False and hw["device_address"] == ""
        await _connect(c)
        S.state.address = "mock-address"
        r = await c.get("/api/desk/admin/pixel/state")
        assert r.status == 200, await r.text()
        hw = (await r.json())["hardware"]
        assert hw["connected"] is True and hw["device_address"] == "mock-address"
        assert (hw["width"], hw["height"]) == (64, 64)
    run(body)
