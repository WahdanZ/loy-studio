"""Desk OS layouts (app/desk_layout.py) and the editor API on the hub."""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import desk_layout as L  # noqa: E402
from app import desk_os as D  # noqa: E402


def test_dense_packing_fills_gaps_in_order():
    items = [{"card": "clock", "w": 2, "h": 2}, {"card": "a", "w": 4, "h": 1},
             {"card": "b", "w": 2, "h": 1}, {"card": "c", "w": 1, "h": 1}]
    assert L.place(items) == [
        {"x": 0, "y": 0, "w": 2, "h": 2},
        {"x": 0, "y": 2, "w": 4, "h": 1},  # does not fit next to the clock
        {"x": 2, "y": 0, "w": 2, "h": 1},  # goes back up into the free spot
        {"x": 2, "y": 1, "w": 1, "h": 1},
    ]


def test_defaults_skip_cards_a_display_cannot_show():
    phone = [x["card"] for x in L.default_items("focus", "android")]
    browser = [x["card"] for x in L.default_items("focus", "browser")]
    assert phone == ["pomodoro", "notes", "mode", "music", "controls"]
    assert browser == ["pomodoro", "mode", "controls"]
    assert all(set(L.supported("browser")) >= {x["card"]} for x in L.default_items("break", "browser") for _ in [0])


def test_editor_input_is_validated():
    assert L.clean_items([{"card": "clock", "w": 9, "h": 0}], "android") == [{"card": "clock", "w": 4, "h": 1}]
    for bad, kind in (([{"card": "nope"}], "android"), ([{"card": "notes"}], "browser"),
                      ([{"card": "clock"}, {"card": "clock"}], "android"), ("clock", "android"),
                      ([{"card": "clock", "w": "big"}], "android"), ([{"card": "clock"}] * 17, "android")):
        with pytest.raises(ValueError):
            L.clean_items(bad, kind)


def test_saving_a_layout_shows_it_now_and_reset_brings_back_the_default(tmp_path):
    class WS:
        def __init__(self):
            self.sent = []

        async def send_json(self, m):
            self.sent.append(m)

        async def close(self):
            pass

    async def go():
        desk = D.DeskOS(tmp_path / "d.json", "Mac", feed_fn=lambda: {})
        j = desk.request_join("Phone", "android")
        desk.answer_join(j["id"], True)
        d = desk.displays[0]
        ws = WS()
        await desk.connect(d, ws)
        await desk.set_scene("coding")
        mine = [{"card": "deck", "w": 4, "h": 1}, {"card": "clock", "w": 4, "h": 2}]
        await desk.set_layout(d["id"], "coding", mine)
        assert ws.sent[-1]["type"] == "layout" and ws.sent[-1]["items"] == mine
        n = len(ws.sent)
        await desk.set_layout(d["id"], "night", [{"card": "clock", "w": 4, "h": 3}])
        assert len(ws.sent) == n  # another scene: saved, not sent now
        assert D.DeskOS(tmp_path / "d.json", "Mac").displays[0]["layouts"]["coding"] == mine  # saved to disk
        pub = desk.public()["displayList"][0]
        assert pub["custom"] == ["coding", "night"] and pub["layouts"]["coding"] == mine
        await desk.set_layout(d["id"], "coding", None)
        assert ws.sent[-1]["items"] == L.default_items("coding", "android")
        with pytest.raises(ValueError):
            await desk.set_layout(d["id"], "party", [])
        with pytest.raises(KeyError):
            await desk.set_layout("nope", "coding", [])
    asyncio.run(go())


def test_led_card_in_catalog_and_not_in_defaults():
    assert L.CARDS["led"] == {"label": "LED panel", "kinds": ("android", "browser"), "size": (1, 1)}
    assert "led" in L.supported("android") and "led" in L.supported("browser")
    for items in L.DEFAULTS.values():
        assert all(it["card"] != "led" for it in items)
    assert L.clean_items([{"card": "led"}], "android") == [{"card": "led", "w": 1, "h": 1}]
    assert L.clean_items([{"card": "led", "w": 2, "h": 2}], "browser") == [{"card": "led", "w": 2, "h": 2}]
