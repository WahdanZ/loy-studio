"""
Desk OS remote role (docs/desk-os.md, "Remote mode"): role grants, admin_state filtering,
remote admin actions, security boundaries, and HTTP/WebSocket round trips.
"""
from __future__ import annotations

import asyncio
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

    def last(self, kind: str):
        return next(m for m in reversed(self.sent) if m["type"] == kind)

    def of(self, kind: str):
        return [m for m in self.sent if m["type"] == kind]


def make(tmp_path, **kw):
    async def led_fn(scene, prev):
        pass

    return D.DeskOS(tmp_path / "desk.json", "Test Mac", led_fn, feed_fn=lambda: {"hub": "Test Mac"}, **kw)


def join(desk: D.DeskOS, name="Phone", kind="android"):
    j = desk.request_join(name, kind)
    desk.answer_join(j["id"], True)
    res = desk.join_status(j["id"])
    assert res["status"] == "allowed"
    return desk.display_for_token(res["token"])


def test_role_persists_and_state_includes_you(tmp_path):
    async def go():
        desk = make(tmp_path)
        d = join(desk, "Galaxy A17")
        assert d["role"] == "display"
        ws = FakeWS()
        await desk.connect(d, ws)
        assert ws.last("state")["you"] == {"id": d["id"], "name": "Galaxy A17", "role": "display"}
        assert ws.of("admin_state") == []

        await desk.set_display_role(d["id"], "remote")
        assert ws.last("state")["you"]["role"] == "remote"
        admin = ws.last("admin_state")
        assert "deckKinds" not in admin
        assert "lastAction" not in admin
        for b in admin["deck"]:
            assert set(b.keys()) == {"id", "label", "emoji"}
            assert "kind" not in b and "value" not in b

        # Reload from disk: role persists.
        desk2 = make(tmp_path)
        assert desk2.displays[0]["role"] == "remote"

        with pytest.raises(ValueError):
            await desk.set_display_role(d["id"], "superuser")
        with pytest.raises(KeyError):
            await desk.set_display_role("missing", "remote")

    asyncio.run(go())


def test_display_cannot_use_admin(tmp_path):
    async def go():
        desk = make(tmp_path)
        d = join(desk, "Viewer")
        ws = FakeWS()
        await desk.connect(d, ws)

        j = desk.request_join("New Screen", "browser")
        await desk.handle_admin(d, {"type": "admin", "action": "join", "id": j["id"], "allow": True})
        assert ws.last("admin_error")["error"] == "Remote rights needed"
        assert desk.join_status(j["id"])["status"] == "pending"

        await desk.handle_admin(d, {"type": "admin", "action": "rules", "patch": {"enabled": False}})
        assert desk.rules_settings["enabled"] is True

    asyncio.run(go())


def test_remote_can_manage_joins_layouts_alerts_rules_and_displays(tmp_path):
    async def go():
        desk = make(tmp_path)
        remote = join(desk, "Remote Phone")
        other = join(desk, "Tablet", "browser")
        rws, ows = FakeWS(), FakeWS()
        await desk.connect(remote, rws)
        await desk.connect(other, ows)
        await desk.set_display_role(remote["id"], "remote")

        # Incoming join request triggers an admin_state broadcast to remotes.
        before_count = len(rws.of("admin_state"))
        j = desk.request_join("Laptop", "browser")
        await asyncio.sleep(0.01)  # let scheduled broadcast task run
        assert len(rws.of("admin_state")) > before_count
        admin = rws.last("admin_state")
        assert any(x["id"] == j["id"] and x["name"] == "Laptop" for x in admin["joins"])
        assert "deckKinds" not in admin
        assert all("kind" not in b and "value" not in b for b in admin["deck"])

        # Remote allows join -> new display always starts as role "display".
        await desk.handle_admin(remote, {"type": "admin", "action": "join", "id": j["id"], "allow": True})
        assert desk.join_status(j["id"])["status"] == "allowed"
        laptop = next(x for x in desk.displays if x["name"] == "Laptop")
        assert laptop["role"] == "display"

        # Remote changes layout for another display and broadcasts.
        await desk.handle_admin(
            remote,
            {"type": "admin", "action": "layout", "display": other["id"], "scene": "coding",
             "items": [{"card": "clock", "w": 4, "h": 2}]},
        )
        assert other["layouts"]["coding"] == [{"card": "clock", "w": 4, "h": 2}]
        assert ows.last("layout")["items"] == [{"card": "clock", "w": 4, "h": 2}]
        assert any(x["id"] == other["id"] and x["layouts"]["coding"] == [{"card": "clock", "w": 4, "h": 2}]
                   for x in rws.last("admin_state")["displayList"])

        # Remote toggles alerts.
        await desk.handle_admin(remote, {"type": "admin", "action": "alerts", "display": other["id"], "on": True})
        assert desk.gets_alerts(other) is True

        # Remote updates rules.
        await desk.handle_admin(remote, {"type": "admin", "action": "rules", "patch": {"rules": {"away": False}}})
        assert desk.rules_settings["rules"]["away"] is False

        # Remote removes a regular display.
        await desk.handle_admin(remote, {"type": "admin", "action": "remove", "display": laptop["id"]})
        assert all(x["id"] != laptop["id"] for x in desk.displays)

    asyncio.run(go())


def test_remote_cannot_edit_deck_grant_roles_or_remove_remote(tmp_path):
    async def go():
        desk = make(tmp_path)
        r1 = join(desk, "Remote 1")
        r2 = join(desk, "Remote 2")
        ws1 = FakeWS()
        await desk.connect(r1, ws1)
        await desk.set_display_role(r1["id"], "remote")
        await desk.set_display_role(r2["id"], "remote")

        # Cannot remove another remote (or self).
        await desk.handle_admin(r1, {"type": "admin", "action": "remove", "display": r2["id"]})
        assert "remote" in ws1.last("admin_error")["error"].lower()
        assert any(x["id"] == r2["id"] for x in desk.displays)

        # Cannot grant roles or edit deck commands.
        deck_before = list(desk.deck)
        await desk.handle_admin(r1, {"type": "admin", "action": "role", "display": r1["id"], "role": "display"})
        assert ws1.last("admin_error")["error"] == "Unknown admin action"
        await desk.handle_admin(r1, {"type": "admin", "action": "deck", "deck": []})
        assert ws1.last("admin_error")["error"] == "Unknown admin action"
        assert desk.deck == deck_before

    asyncio.run(go())


def test_server_role_route_and_ws_admin_roundtrip(tmp_path, monkeypatch):
    from app import server

    async def go():
        monkeypatch.setattr(server, "DATA_DIR", tmp_path)
        app = server.create_app()
        # No background loops: they read this Mac's real calendar, idle time and Claude sessions
        # and send extra messages, which made this test flaky.
        app.on_startup.clear()
        async with TestClient(TestServer(app)) as client:
            r = await client.post("/api/desk/join", json={"name": "Remote Phone", "kind": "android"})
            jid = (await r.json())["id"]
            r = await client.post(f"/api/desk/admin/join/{jid}", json={"allow": True})
            assert r.status == 200
            did = (await r.json())["displayList"][0]["id"]
            token = (await (await client.get(f"/api/desk/join/{jid}")).json())["token"]

            r = await client.post(f"/api/desk/admin/displays/{did}/role", json={"role": "remote"})
            assert r.status == 200
            assert (await r.json())["displayList"][0]["role"] == "remote"

            async with client.ws_connect("/api/desk/ws") as ws:
                await ws.send_json({"type": "hello", "token": token})
                async def wait_for(match, seconds=5.0):
                    """Read messages until one matches; fail after `seconds`, however many arrive."""
                    loop = asyncio.get_running_loop()
                    end = loop.time() + seconds
                    while loop.time() < end:
                        try:
                            m = await ws.receive_json(timeout=max(0.05, end - loop.time()))
                        except asyncio.TimeoutError:
                            break
                        if match(m):
                            return m
                    raise AssertionError("expected message did not arrive")

                await wait_for(lambda m: m["type"] == "admin_state")

                await ws.send_json({"type": "admin", "action": "rules", "patch": {"rules": {"night": False}}})
                await wait_for(lambda m: m["type"] == "admin_state" and m["rules"]["rules"]["night"] is False)

    asyncio.run(go())


def test_led_status_in_state_and_led_tap_controls_hub(tmp_path):
    async def go():
        led_state = {"connected": True, "powerOn": True, "brightness": 8, "name": "YSTL", "nowPlaying": "Coding", "preview": "/gifs/10_mode_coding.gif"}
        calls = []

        async def led_ctrl(action, msg):
            calls.append((action, msg.get("delta")))
            if action == "toggle_power":
                led_state["powerOn"] = not led_state["powerOn"]
            elif action == "brightness":
                led_state["brightness"] = max(1, min(15, led_state["brightness"] + int(msg.get("delta") or 0)))

        desk = D.DeskOS(
            tmp_path / "desk.json",
            "Test Mac",
            feed_fn=lambda: {"hub": "Test Mac"},
            led_status_fn=lambda: dict(led_state),
            led_ctrl_fn=led_ctrl,
        )
        d = join(desk, "Galaxy A17")
        ws = FakeWS()
        await desk.connect(d, ws)
        assert ws.last("state")["led"]["nowPlaying"] == "Coding"
        assert ws.last("state")["led"]["powerOn"] is True

        await desk.handle_tap(d, {"type": "tap", "kind": "led", "action": "toggle_power"})
        assert ws.last("state")["led"]["powerOn"] is False

        await desk.handle_tap(d, {"type": "tap", "kind": "led", "action": "brightness", "delta": 2})
        assert ws.last("state")["led"]["brightness"] == 10
        assert calls == [("toggle_power", None), ("brightness", 2)]

    asyncio.run(go())
