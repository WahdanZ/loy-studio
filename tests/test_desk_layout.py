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
    assert phone == ["pomodoro", "notes", "controls", "music", "mode"]
    assert browser == ["pomodoro", "controls", "mode"]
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


# --- pages ------------------------------------------------------------------------------------

def _rows(items):
    return max((p["y"] + p["h"] for p in L.place(items)), default=0)


def test_cards_keep_their_page_and_page_one_is_left_out():
    out = L.clean_items([{"card": "clock", "w": 2, "h": 2}, {"card": "deck", "page": 2}, {"card": "mode", "page": 9}], "android")
    assert out == [{"card": "clock", "w": 2, "h": 2}, {"card": "deck", "w": 2, "h": 1, "page": 2},
                   {"card": "mode", "w": 2, "h": 1, "page": L.MAX_PAGES - 1}]
    with pytest.raises(ValueError):
        L.clean_items([{"card": "deck", "page": "two"}], "android")


def test_built_in_pages_fit_a_phone_on_its_side():
    for scene in L.DEFAULTS:
        for kind in ("android", "browser"):
            for page in L.pages(L.default_items(scene, kind), rows_fit=3):
                assert _rows(page) <= 3, (scene, kind)
            # nothing moves onto an extra page on a 3-row screen: the built-in pages already fit
            assert len(L.pages(L.default_items(scene, kind), rows_fit=3)) == \
                len({it.get("page", 0) for it in L.default_items(scene, kind)})


def test_cards_that_do_not_fit_move_to_an_extra_page_in_order():
    items = [{"card": "clock", "w": 4, "h": 2}, {"card": "deck", "w": 4, "h": 1}, {"card": "mode", "w": 4, "h": 1},
             {"card": "led", "w": 1, "h": 1, "page": 1}]
    split = L.pages(items, rows_fit=3)
    assert [[it["card"] for it in p] for p in split] == [["clock", "deck"], ["mode"], ["led"]]
    assert [[it["card"] for it in p] for p in L.pages(items, rows_fit=6)] == [["clock", "deck", "mode"], ["led"]]
    # a card taller than the screen still shows, on a page of its own
    assert [[it["card"] for it in p] for p in L.pages([{"card": "clock", "w": 4, "h": 3}], rows_fit=1)] == [["clock"]]


def test_slideshow_is_saved_per_display_and_sent_with_the_layout(tmp_path):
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
        assert desk.layout_msg(d)["slideshow"] == 0
        await desk.set_display_slideshow(d["id"], 20)
        assert ws.sent[-1]["type"] == "layout" and ws.sent[-1]["slideshow"] == 20
        assert desk.public()["displayList"][0]["slideshow"] == 20
        assert D.DeskOS(tmp_path / "d.json", "Mac").displays[0]["slideshow"] == 20  # saved
        with pytest.raises(ValueError):
            await desk.set_display_slideshow(d["id"], 7)
        with pytest.raises(KeyError):
            await desk.set_display_slideshow("nope", 10)
        await desk.set_display_slideshow(d["id"], 0)
        assert "slideshow" not in desk.displays[0] and ws.sent[-1]["slideshow"] == 0
    asyncio.run(go())
