"""
Desk displays hub (app/desk_hub.py) against a fake Desk Panel phone. No network, no Mac commands.
"""
from __future__ import annotations

import asyncio
import json
import os
import sys
import time
from pathlib import Path
from typing import Any, Dict, List

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from aiohttp import web  # noqa: E402
from aiohttp.test_utils import TestServer  # noqa: E402

from app import desk_hub as H  # noqa: E402


class FakePhone:
    """The Wi-Fi Display API v1 of Desk Panel, in memory."""

    def __init__(self) -> None:
        self.code = "123456"
        self.token = "t" * 64
        self.mode = None
        self.layouts: List[Dict[str, Any]] = []
        self.feeds: List[Dict[str, Any]] = []
        self.events: List[Dict[str, Any]] = []
        app = web.Application()
        app.router.add_get("/api/v1/info", self.info)
        app.router.add_post("/api/v1/pair", self.pair)
        app.router.add_post("/api/v1/mode", self.set_mode)
        app.router.add_post("/api/v1/layout", self.layout)
        app.router.add_post("/api/v1/feed", self.feed)
        app.router.add_get("/api/v1/events", self.get_events)
        self.server = TestServer(app)

    @property
    def address(self) -> str:
        return f"127.0.0.1:{self.server.port}"

    def _auth(self, req: web.Request) -> None:
        if req.headers.get("Authorization") != f"Bearer {self.token}":
            raise web.HTTPUnauthorized(text=json.dumps({"error": "Pair first"}), content_type="application/json")

    async def info(self, _req):
        return web.json_response({"api": 1, "name": "Test phone", "features": ["mode", "layout", "feed", "events"]})

    async def pair(self, req):
        body = await req.json()
        if body.get("code") != self.code:
            return web.json_response({"error": "Wrong code"}, status=403)
        return web.json_response({"token": self.token, "name": "Test phone"})

    async def set_mode(self, req):
        self._auth(req)
        self.mode = (await req.json()).get("mode")
        return web.json_response({"mode": self.mode})

    async def layout(self, req):
        self._auth(req)
        self.layouts.append(await req.json())
        return web.json_response({"ok": True})

    async def feed(self, req):
        self._auth(req)
        self.feeds.append(await req.json())
        return web.json_response({"ok": True})

    async def get_events(self, req):
        self._auth(req)
        out, self.events = self.events, []
        if not out:
            await asyncio.sleep(0.05)
        return web.json_response({"events": out})


def run(coro_fn):
    async def _main():
        phone = FakePhone()
        await phone.server.start_server()
        try:
            return await coro_fn(phone)
        finally:
            await phone.server.close()
    return asyncio.run(_main())


def make_hub(tmp_path: Path, **kw) -> H.DeskHub:
    return H.DeskHub(tmp_path / "desk.json", "Test Mac", feed_fn=lambda: {"hub": "Test Mac", "stats": {"cpu": 5}}, **kw)


def test_pair_stores_token_privately_and_pushes_layout(tmp_path):
    async def go(phone):
        hub = make_hub(tmp_path)
        d = await hub.add(phone.address, "123 456")
        assert d["name"] == "Test phone"
        saved = json.loads((tmp_path / "desk.json").read_text())
        assert saved["displays"][0]["token"] == phone.token
        assert oct(os.stat(tmp_path / "desk.json").st_mode & 0o777) == "0o600"
        assert "token" not in json.dumps(hub.public())
        assert phone.layouts[-1]["cards"] == list(H.CARD_IDS)
        assert [b["id"] for b in phone.layouts[-1]["deck"]] == [b["id"] for b in H.DEFAULT_DECK]
        assert "kind" not in phone.layouts[-1]["deck"][0]  # the phone never learns what a button runs
    run(go)


def test_wrong_code_and_bad_address(tmp_path):
    async def go(phone):
        hub = make_hub(tmp_path)
        with pytest.raises(ValueError, match="Wrong code"):
            await hub.add(phone.address, "000000")
        with pytest.raises(ValueError, match="6 digits"):
            await hub.add(phone.address, "12")
        assert hub.displays == []
    run(go)
    with pytest.raises(ValueError):
        H.normalize_address("http://x/path")
    assert H.normalize_address("192.168.1.20") == "http://192.168.1.20:8787"
    assert H.normalize_address("http://192.168.1.20:9000/") == "http://192.168.1.20:9000"


def test_mode_goes_to_phones_and_led(tmp_path):
    played = []

    async def play(mode, auto):
        played.append((mode, auto))

    async def go(phone):
        hub = make_hub(tmp_path, play_mode=play)
        await hub.add(phone.address, "123456")
        await hub.set_mode("on_air")
        assert phone.mode == "on_air"
        assert played == [("on_air", False)]
        with pytest.raises(ValueError):
            await hub.set_mode("nap")
    run(go)


def test_cards_and_deck_validation(tmp_path):
    async def go(phone):
        hub = make_hub(tmp_path)
        d = await hub.add(phone.address, "123456")
        await hub.set_cards(d["id"], ["clock", "mac_stats", "bogus"])
        assert phone.layouts[-1]["cards"] == ["clock", "mac_stats"]
        await hub.set_deck([{"label": "Slack", "kind": "app", "value": "Slack", "emoji": "💬"}])
        assert phone.layouts[-1]["deck"] == [{"id": "b1", "label": "Slack", "emoji": "💬"}]
    run(go)
    for bad in (
        [{"kind": "shell", "value": "rm -rf /"}],
        [{"kind": "url", "value": "file:///etc/passwd"}],
        [{"kind": "app", "value": "-a"}],
        [{"kind": "media", "value": "louder"}],
    ):
        with pytest.raises(ValueError):
            H.clean_deck(bad)


def test_phone_events_run_deck_media_and_follow_mode(tmp_path):
    ran, media, played = [], [], []

    async def play(mode, auto):
        played.append((mode, auto))

    async def go(phone):
        hub = make_hub(tmp_path, play_mode=play, deck_runner=lambda b: ran.append(b["id"]) or "ok",
                       media_runner=lambda a: media.append(a) or "ok")
        d = await hub.add(phone.address, "123456")
        await hub.handle_event(d, {"type": "deck", "id": "mute_mic"})
        await hub.handle_event(d, {"type": "deck", "id": "not-a-button"})
        await hub.handle_event(d, {"type": "media", "action": "next"})
        await hub.handle_event(d, {"type": "media", "action": "rm"})
        await hub.handle_event(d, {"type": "mode", "mode": "on_air", "auto": True})
        assert ran == ["mute_mic"]
        assert media == ["next"]
        assert played == [("on_air", True)]
        assert phone.mode is None  # the phone that sent the mode is not told again
    run(go)


def test_loops_push_feed_and_pick_up_events(tmp_path):
    ran = []

    async def go(phone):
        hub = make_hub(tmp_path, deck_runner=lambda b: ran.append(b["id"]) or "ok")
        await hub.add(phone.address, "123456")
        phone.events.append({"type": "deck", "id": "next"})
        await hub.start()
        try:
            for _ in range(50):
                if phone.feeds and ran:
                    break
                await asyncio.sleep(0.05)
        finally:
            await hub.stop()
        assert phone.feeds[0]["stats"] == {"cpu": 5}
        assert ran == ["next"]
        assert hub.public()["displays"][0]["online"] is True
    run(go)


def _session_file(root: Path, folder: str, name: str, records: List[Dict[str, Any]], age_s: float) -> None:
    d = root / ".claude" / "projects" / folder
    d.mkdir(parents=True, exist_ok=True)
    f = d / f"{name}.jsonl"
    f.write_text("\n".join(json.dumps(r) for r in records) + "\n")
    t = time.time() - age_s
    os.utime(f, (t, t))


def test_claude_sessions_share_state_not_content(tmp_path):
    tool = {"type": "assistant", "cwd": "/w/desk-panel", "gitBranch": "feat/x",
            "message": {"content": [{"type": "text", "text": "SECRET"}, {"type": "tool_use", "name": "Bash"}]}}
    done = {"type": "assistant", "cwd": "/w/api", "gitBranch": "HEAD", "message": {"content": [{"type": "text", "text": "SECRET"}]}}
    old = {"type": "user", "cwd": "/w/old", "message": {"content": "SECRET"}}
    _session_file(tmp_path, "a", "1", [tool, {"type": "last-prompt"}], age_s=10)
    _session_file(tmp_path, "b", "2", [done], age_s=300)
    _session_file(tmp_path, "c", "3", [old], age_s=3 * 3600)  # too old
    got = H.claude_sessions(home=tmp_path)
    assert got == [
        {"project": "desk-panel", "branch": "feat/x", "status": "working", "detail": "Bash", "minutesAgo": 0},
        {"project": "api", "branch": None, "status": "waiting", "detail": None, "minutesAgo": 5},
    ]
    assert "SECRET" not in json.dumps(got)
