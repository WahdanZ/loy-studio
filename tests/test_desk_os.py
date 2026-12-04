"""
Desk OS hub (app/desk_os.py): joining, scenes, live sync and the focus timer, plus a real
WebSocket round trip through LOY Studio's server. No BLE, no network, no Mac commands.
"""
from __future__ import annotations

import asyncio
import json
import os
import sys
from pathlib import Path
from typing import Any, Dict, List

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from aiohttp.test_utils import TestClient, TestServer  # noqa: E402

from app import desk_os as D  # noqa: E402


class FakeWS:
    def __init__(self) -> None:
        self.sent: List[Dict[str, Any]] = []
        self.closed = False

    async def send_json(self, msg):
        self.sent.append(msg)

    async def close(self):
        self.closed = True

    def last(self, kind):
        return next(m for m in reversed(self.sent) if m["type"] == kind)


def make(tmp_path, **kw):
    led = []

    async def led_fn(scene, prev):
        led.append((scene, prev))

    desk = D.DeskOS(tmp_path / "desk.json", "Test Mac", led_fn, feed_fn=lambda: {"hub": "Test Mac"}, **kw)
    return desk, led


def join(desk, name="Phone", kind="android"):
    j = desk.request_join(name, kind)
    desk.answer_join(j["id"], True)
    res = desk.join_status(j["id"])
    assert res["status"] == "allowed"
    return res["token"]


def test_join_needs_approval_and_hands_the_token_once(tmp_path):
    desk, _ = make(tmp_path)
    j = desk.request_join("Galaxy A17", "android")
    assert len(j["code"]) == 6
    assert desk.join_status(j["id"]) == {"status": "pending", "code": j["code"]}
    pub = desk.public()
    assert pub["joins"][0]["name"] == "Galaxy A17"
    assert set(pub) >= {"scenes", "deck", "deckKinds", "displayList", "timer"}  # what the Desk card reads
    desk.answer_join(j["id"], True)
    token = desk.join_status(j["id"])["token"]
    assert desk.join_status(j["id"]) == {"status": "expired"}  # only once
    assert desk.display_for_token(token)["name"] == "Galaxy A17"
    assert desk.display_for_token("wrong") is None
    saved = (tmp_path / "desk.json").read_text()
    assert token not in saved  # only a hash is stored
    assert oct(os.stat(tmp_path / "desk.json").st_mode & 0o777) == "0o600"

    d = desk.request_join("Stranger", "browser")
    desk.answer_join(d["id"], False)
    assert desk.join_status(d["id"]) == {"status": "denied"}
    assert len(desk.displays) == 1


def test_join_requests_expire_and_are_limited(tmp_path):
    now = [1000.0]
    desk, _ = make(tmp_path, clock=lambda: now[0])
    ids = [desk.request_join(f"d{i}", "browser")["id"] for i in range(D.MAX_PENDING_JOINS)]
    with pytest.raises(ValueError):
        desk.request_join("one more", "browser")
    now[0] += D.JOIN_TTL_S + 1
    assert desk.join_status(ids[0]) == {"status": "expired"}
    with pytest.raises(KeyError):
        desk.answer_join(ids[1], True)


def test_scene_goes_to_every_display_and_the_led(tmp_path):
    async def go():
        desk, led = make(tmp_path)
        a, b = FakeWS(), FakeWS()
        await desk.connect(desk.display_for_token(join(desk, "A")), a)
        await desk.connect(desk.display_for_token(join(desk, "B", "browser")), b)
        assert a.last("state")["displays"][1:] == [
            {"name": "A", "kind": "android", "online": True}, {"name": "B", "kind": "browser", "online": True}]
        await desk.handle_tap(desk.displays[0], {"type": "tap", "kind": "scene", "scene": "meeting"})
        for ws in (a, b):
            assert ws.last("state")["scene"] == "meeting"
            assert ws.last("state")["mode"] == "on_air"
            assert ws.last("layout")["cards"][:2] == ["clock", "meeting"]
        assert led == [("meeting", None)]
        await desk.handle_tap(desk.displays[1], {"type": "tap", "kind": "mode", "mode": "focus"})
        assert a.last("state")["scene"] == "focus"
        assert a.last("layout")["page"] == "focus"
        assert a.last("layout")["items"][0] == {"card": "pomodoro", "w": 2, "h": 2}
        assert "notes" not in b.last("layout")["cards"]  # a browser can't show phone-only cards
        with pytest.raises(ValueError):
            await desk.set_scene("party")
        await desk.disconnect(desk.displays[1]["id"], b)
        assert a.last("state")["displays"][2]["online"] is False
    asyncio.run(go())


def test_focus_timer_runs_focus_then_break_then_returns(tmp_path, monkeypatch):
    async def go():
        desk, led = make(tmp_path)
        await desk.set_scene("coding")
        desk.timer.update(focusMin=1, breakMin=1)
        real_sleep = asyncio.sleep
        monkeypatch.setattr(D.asyncio, "sleep", lambda s: real_sleep(0.01))
        await desk.start_timer()
        assert desk.scene == "focus" and desk.timer["phase"] == "focus"
        for _ in range(50):
            if desk.timer["phase"] == "idle":
                break
            await real_sleep(0.01)
        assert desk.scene == "coding" and desk.timer["phase"] == "idle"
        assert [s for s, _ in led] == ["coding", "focus", "break", "coding"]

        await desk.start_timer()
        await desk.set_scene("meeting")  # a scene picked by hand ends the timer
        assert desk.timer["phase"] == "idle" and desk.scene == "meeting"
    asyncio.run(go())


def test_deck_and_media_taps_run_only_known_buttons(tmp_path):
    ran, played = [], []

    async def go():
        desk, _ = make(tmp_path, deck_runner=lambda b: ran.append(b["id"]) or "ok",
                       media_runner=lambda a: played.append(a) or "ok")
        d = desk.display_for_token(join(desk))
        await desk.handle_tap(d, {"kind": "deck", "id": "mute_mic"})
        await desk.handle_tap(d, {"kind": "deck", "id": "rm -rf"})
        await desk.handle_tap(d, {"kind": "media", "action": "next"})
        await desk.handle_tap(d, {"kind": "media", "action": "shutdown"})
    asyncio.run(go())
    assert ran == ["mute_mic"] and played == ["next"]


# --- through the real server -------------------------------------------------------------------

@pytest.fixture()
def server_mod(tmp_path, monkeypatch):
    monkeypatch.setenv("LOY_DATA_DIR", str(tmp_path))
    from app import server as S
    monkeypatch.setattr(S, "DATA_DIR", tmp_path)
    return S


def test_websocket_round_trip(server_mod):
    S = server_mod

    async def go():
        app = S.create_app()
        app.on_startup.clear()
        async with TestClient(TestServer(app)) as client:
            r = await client.post("/api/desk/join", json={"name": "Tablet", "kind": "browser"})
            j = await r.json()
            r = await client.get("/api/desk/admin/state")
            assert (await r.json())["joins"][0]["code"] == j["code"]
            r = await client.post(f"/api/desk/admin/join/{j['id']}", json={"allow": True})
            assert r.status == 200
            token = (await (await client.get(f"/api/desk/join/{j['id']}")).json())["token"]

            bad = await client.ws_connect("/api/desk/ws")
            await bad.send_json({"type": "hello", "token": "nope"})
            assert (await bad.receive_json())["error"] == "not_paired"
            await bad.close()

            ws = await client.ws_connect("/api/desk/ws")
            await ws.send_json({"type": "hello", "token": token})
            kinds = [(await ws.receive_json())["type"] for _ in range(3)]
            assert kinds[:2] == ["state", "layout"]
            await ws.send_json({"type": "tap", "kind": "scene", "scene": "break"})
            for _ in range(10):
                m = await ws.receive_json()
                if m["type"] == "state" and m["scene"] == "break":
                    break
            else:
                raise AssertionError("no break state")
            r = await client.post("/api/desk/admin/scene", json={"scene": "night"})
            assert (await r.json())["scene"] == "night"
            await ws.close()
    asyncio.run(go())


def test_weather_shared_in_state_msg(tmp_path):
    from app.desk_os import DeskOS
    desk = DeskOS(
        tmp_path / "desk.json",
        "Mac",
        weather_fn=lambda: {"city": "Berlin", "tempC": 0, "code": 3, "isDay": True},
    )
    st = desk.state_msg()
    assert st["weather"] == {"city": "Berlin", "tempC": 0, "code": 3, "isDay": True}


def test_desk_led_status_drops_oversized_data_uri(server_mod, monkeypatch):
    S = server_mod
    small_data = "data:image/gif;base64," + ("A" * 100)
    monkeypatch.setattr(S.state, "now_playing", {"title": "Canvas", "preview_url": small_data})
    assert S.desk_led_status()["preview"] == small_data

    big_data = "data:image/gif;base64," + ("A" * (S.DESK_PREVIEW_MAX_BYTES + 1))
    monkeypatch.setattr(S.state, "now_playing", {"title": "Huge", "preview_url": big_data})
    assert S.desk_led_status()["preview"] == ""

    monkeypatch.setattr(S.state, "now_playing", {"title": "BRB", "preview_url": "/gifs/17_mode_away_brb.gif"})
    assert S.desk_led_status()["preview"] == "/gifs/17_mode_away_brb.gif"


# --- review fixes: LED override restore and scene holds ---------------------------------------------

def test_same_scene_or_resume_repaints_led_after_an_led_only_override(tmp_path):
    """Clearing an override must also put the scene back on the panel, or the two disagree (UX-01)."""
    async def body():
        desk, led = make(tmp_path)
        await desk.set_scene("coding")
        assert led == [("coding", None)]

        await desk.set_led_override("27_mode_ship_it.gif", "Ship It")
        await desk.set_scene("coding")  # same scene again
        assert desk.led_override is None
        assert led[-1] == ("coding", None) and len(led) == 2

        await desk.set_scene("coding")  # no override this time: nothing to repaint
        assert len(led) == 2

        await desk.set_led_override("27_mode_ship_it.gif", "Ship It")
        await desk.resume_auto()  # no rule active, so the scene stays and the panel is repainted
        assert desk.scene == "coding" and desk.led_override is None
        assert led[-1] == ("coding", None) and len(led) == 3
    asyncio.run(body())


def _rules_on(desk):
    desk.rules_settings["enabled"] = True
    desk.rules_settings["rules"].update({"meeting": True, "away": True, "night": False, "coding": False})


MEETING = {"macMeeting": {"title": "Standup", "endsIn": 30}, "minuteOfDay": 600}
IDLE = {"idleSeconds": 3600, "minuteOfDay": 600}
QUIET = {"minuteOfDay": 600}


@pytest.mark.parametrize("until", ["keep", "hour", "tomorrow"])
def test_a_held_scene_keeps_lower_rules_out_but_not_a_meeting(tmp_path, until):
    now = [1_700_000_000.0]

    async def body():
        desk, _ = make(tmp_path, clock=lambda: now[0])
        _rules_on(desk)
        await desk.set_scene("focus", until=until)

        await desk.evaluate(IDLE)  # away is a lower rule: held off
        assert desk.scene == "focus" and desk.manual

        await desk.evaluate({**IDLE, **MEETING})  # a meeting breaks through
        assert desk.scene == "meeting" and not desk.manual

        now[0] += 60
        await desk.evaluate(IDLE)  # meeting over, hold not run out: back to the held scene, still held
        assert desk.scene == "focus" and desk.manual
        await desk.evaluate(IDLE)
        assert desk.scene == "focus"
    asyncio.run(body())


def test_until_next_lets_a_meeting_take_over_but_not_away(tmp_path):
    async def body():
        desk, _ = make(tmp_path)
        _rules_on(desk)
        await desk.set_scene("focus", until="next")
        await desk.evaluate(IDLE)  # away is not allowed to replace a scene picked by hand
        assert desk.scene == "focus" and desk.manual
        await desk.evaluate({**MEETING, "idleSeconds": 3600})
        assert desk.scene == "meeting" and not desk.manual
    asyncio.run(body())


def test_default_scene_pick_is_until_next(tmp_path):
    """Phone taps and API calls without "until": the next meeting, call or night takes over."""
    async def body():
        desk, _ = make(tmp_path)
        _rules_on(desk)
        await desk.set_scene("focus")
        assert desk.manual_until_mode == "next"
        await desk.evaluate(MEETING)
        assert desk.scene == "meeting"
    asyncio.run(body())


def test_a_hold_that_ran_out_during_a_meeting_is_not_restored(tmp_path):
    now = [1_700_000_000.0]

    async def body():
        desk, _ = make(tmp_path, clock=lambda: now[0])
        _rules_on(desk)
        await desk.set_scene("focus", until="hour")
        await desk.evaluate(MEETING)
        assert desk.scene == "meeting"
        now[0] += 2 * 3600
        await desk.evaluate(IDLE)
        assert desk.scene == "away" and not desk.manual
    asyncio.run(body())


def test_custom_scene_phone_tap_color_validation_and_layout_cleanup(tmp_path):
    async def body():
        desk, _ = make(tmp_path)
        req = desk.request_join("Pixel 4a", "android")
        d = desk.answer_join(req["id"], True)
        assert d is not None

        # Invalid hex color falls back to #3B82F6 on add
        bad = await desk.add_custom_scene("Writing", color="not-a-color")
        assert bad["color"] == "#3B82F6"
        good = await desk.add_custom_scene("Reading", color="#10b981")
        assert good["color"] == "#10b981"

        # Phone tap can select a custom scene
        await desk.handle_tap(d, {"kind": "scene", "scene": good["id"]})
        assert desk.scene == good["id"]

        # Store a custom layout for the custom scene, then delete the scene -> layout is cleaned up
        await desk.set_layout(d["id"], good["id"], [{"card": "clock", "w": 2, "h": 2}])
        assert good["id"] in d.get("layouts", {})
        await desk.delete_custom_scene(good["id"])
        assert good["id"] not in d.get("layouts", {})
        assert desk.scene is None

        # Corrupt color in stored JSON falls back to #3B82F6 on reload
        raw = json.loads(desk.store_path.read_text("utf-8"))
        raw["customScenes"][0]["color"] = "#GGGGGG"
        desk.store_path.write_text(json.dumps(raw), "utf-8")
        reloaded, _ = make(tmp_path)
        assert reloaded.custom_scenes[0]["color"] == "#3B82F6"
    asyncio.run(body())
