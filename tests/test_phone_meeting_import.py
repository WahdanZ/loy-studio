"""Meetings sent from a LOY Desk phone into the Mac's meeting store (`meeting.import`)."""
from __future__ import annotations

import asyncio
from typing import Any, Dict, List

import pytest

from app.audio_intelligence.phone_import import meeting_import_record, store_imported_meeting
from app.audio_intelligence.store import AudioSessionStore
from app.desk_os import DeskOS
from app.release_config import Features
from app.security_core.scopes import PRIVACY_PERSONAL, PRIVACY_ROOM_SAFE, SCOPE_READ_PERSONAL, SCOPE_READ_ROOM_SAFE


def _meeting(**over: Any) -> Dict[str, Any]:
    m = {
        "id": "mtg_1796229698713",
        "title": "Weekly sync",
        "startedAt": 1_796_229_698_713,
        "endedAt": 1_796_229_698_713 + 120_000,
        "manualNotes": "Bring the slides",
        "summary": "We agreed on the plan.",
        "summarySource": "offline",
        "transcript": [
            {"ts": 1_796_229_698_713 + 1_000, "text": "Hello everyone"},
            {"ts": 1_796_229_698_713 + 30_000, "text": "  "},
            {"ts": 1_796_229_698_713 + 60_000, "text": "Next item"},
        ],
        "todos": [{"id": 1, "text": "Send notes", "done": False}, {"id": 2, "text": "Book room", "done": True}],
    }
    m.update(over)
    return m


def test_record_maps_lines_todos_and_skips_blank_lines():
    rec = meeting_import_record(_meeting())
    assert rec["session_id"] == "phone-mtg_1796229698713"
    assert [s["text"] for s in rec["segments"]] == ["Hello everyone", "Next item"]
    assert [s["seq"] for s in rec["segments"]] == [0, 1]
    assert rec["segments"][0]["start_ms"] == 1_000
    assert rec["segments"][0]["end_ms"] == 60_000
    assert rec["segments"][1]["end_ms"] == 120_000
    assert [t["completed"] for t in rec["todos"]] == [False, True]


@pytest.mark.parametrize(
    "over, code",
    [
        ({"id": ""}, "bad_id"),
        ({"id": "../etc"}, "bad_id"),
        ({"startedAt": 0}, "bad_start"),
        ({"transcript": [{"ts": 1, "text": "x"}] * 20_001}, "too_long"),
    ],
)
def test_record_rejects_bad_input(over, code):
    with pytest.raises(ValueError, match=code):
        meeting_import_record(_meeting(**over))


def test_store_is_idempotent_and_export_has_summary_notes_and_todos(tmp_path):
    store = AudioSessionStore(tmp_path / "audio_sessions.db")
    rec = meeting_import_record(_meeting())
    store_imported_meeting(store, rec)
    store_imported_meeting(store, rec)  # a retry replaces, never duplicates
    sessions = store.list_sessions()
    assert len(sessions) == 1
    sess = store.get_session("phone-mtg_1796229698713")
    assert sess["title"] == "Weekly sync"
    assert sess["segment_count"] == 2
    assert sess["raw_audio_retained"] is False
    _mime, md = store.export_session("phone-mtg_1796229698713", "md")
    for text in ("Hello everyone", "We agreed on the plan.", "Bring the slides", "Send notes", "[x] Book room"):
        assert text in md


class _FakeWs:
    def __init__(self) -> None:
        self.sent: List[Dict[str, Any]] = []

    async def send_json(self, obj: Dict[str, Any]) -> None:
        self.sent.append(obj)

    async def close(self) -> None:
        pass


def _results(ws: _FakeWs) -> List[Dict[str, Any]]:
    return [m for m in ws.sent if m.get("type") == "meeting.import.result"]


def test_hub_saves_meetings_only_from_personal_devices_over_tls(tmp_path):
    async def _run():
        async def _noop_led(*_a, **_kw):
            return None

        desk = DeskOS(
            tmp_path / "desk_os.json",
            "Test Mac",
            _noop_led,
            features=Features(security=True, audio_intelligence=True),
            tls_spki="sha256/TESTPIN",
        )
        phone = {"id": "flip5", "name": "Flip5", "kind": "android", "role": "display",
                 "scopes": [SCOPE_READ_PERSONAL], "privacyClass": PRIVACY_PERSONAL}
        tv = {"id": "tv", "name": "TV", "kind": "browser", "role": "display",
              "scopes": [SCOPE_READ_ROOM_SAFE], "privacyClass": PRIVACY_ROOM_SAFE}
        desk.displays = [phone, tv]
        ws_phone, ws_tv = _FakeWs(), _FakeWs()
        await desk.connect(phone, ws_phone, is_tls=True)
        await desk.connect(tv, ws_tv, is_tls=True)

        msg = {"type": "meeting.import", "meeting": _meeting()}
        await desk.handle_meeting_import(tv, msg, is_tls=True)
        assert _results(ws_tv)[-1] == {"type": "meeting.import.result", "v": 1, "id": "mtg_1796229698713",
                                       "ok": False, "error": "scope_denied"}
        await desk.handle_meeting_import(phone, msg, is_tls=False)
        assert _results(ws_phone)[-1]["error"] == "tls_required"
        assert desk.audio_engine.store.list_sessions() == []

        await desk.handle_meeting_import(phone, msg, is_tls=True)
        await desk.handle_meeting_import(phone, msg, is_tls=True)
        ok = _results(ws_phone)[-1]
        assert ok["ok"] is True and ok["sessionId"] == "phone-mtg_1796229698713"
        assert len(desk.audio_engine.store.list_sessions()) == 1

        await desk.handle_meeting_import(phone, {"type": "meeting.import", "meeting": {"id": "x"}}, is_tls=True)
        assert _results(ws_phone)[-1]["error"] == "bad_start"
        await desk.stop()

    asyncio.run(_run())


def test_hub_saves_and_lists_phone_meetings_with_live_recording_off(tmp_path):
    async def _run():
        async def _noop_led(*_a, **_kw):
            return None

        desk = DeskOS(tmp_path / "desk_os.json", "Test Mac", _noop_led,
                      features=Features(security=True, audio_intelligence=False), tls_spki="sha256/TESTPIN")
        assert desk.audio_engine is None
        phone = {"id": "p", "name": "P", "kind": "android", "role": "display",
                 "scopes": [SCOPE_READ_PERSONAL], "privacyClass": PRIVACY_PERSONAL}
        desk.displays = [phone]
        ws = _FakeWs()
        await desk.connect(phone, ws, is_tls=True)
        await desk.handle_meeting_import(phone, {"type": "meeting.import", "meeting": _meeting()}, is_tls=True)
        assert _results(ws)[-1]["ok"] is True
        assert [m["title"] for m in desk.meeting_store().list_sessions()] == ["Weekly sync"]
        await desk.stop()

    asyncio.run(_run())


def test_retention_never_removes_phone_meetings(tmp_path):
    store = AudioSessionStore(tmp_path / "audio_sessions.db")
    store_imported_meeting(store, meeting_import_record(_meeting()))
    store.save_session(session_id="mac-old", title="Old Mac session", source="microphone", processor_id="p",
                       model_id="m", language="en", started_at_ms=1000, ended_at_ms=2000, duration_ms=1000,
                       segments=[{"seq": 0, "start_ms": 0, "end_ms": 1, "text": "old"}], bookmarks=[])
    store.purge_expired(now_ms=1_796_229_698_713 + 400 * 86_400_000)
    assert [s["session_id"] for s in store.list_sessions()] == ["phone-mtg_1796229698713"]
    assert store.get_session("phone-mtg_1796229698713")["segment_count"] == 2


def test_mac_meetings_routes_list_export_and_delete(monkeypatch, tmp_path):
    from aiohttp.test_utils import TestClient, TestServer

    import app.server as srv

    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)

    async def _run():
        app = srv.create_app()
        desk = app[srv.DESK_KEY]
        store_imported_meeting(desk.meeting_store(), meeting_import_record(_meeting()))
        async with TestClient(TestServer(app)) as client:
            r = await client.get("/api/desk/admin/meetings")
            meetings = (await r.json())["meetings"]
            assert meetings == [{"id": "phone-mtg_1796229698713", "title": "Weekly sync", "source": "phone",
                                 "startedAt": 1_796_229_698_713, "durationMs": 120_000, "lines": 2}]
            r = await client.get("/api/desk/admin/meetings/phone-mtg_1796229698713/export?format=txt&download=1")
            assert r.status == 200 and "attachment" in r.headers["Content-Disposition"]
            txt = await r.text()
            assert txt.startswith("Weekly sync (from phone)\n")
            for part in ("SUMMARY\nWe agreed on the plan.", "[ ] Send notes", "NOTES\nBring the slides", "TRANSCRIPT", "Hello everyone"):
                assert part in txt
            r = await client.get("/api/desk/admin/meetings/phone-mtg_1796229698713/export?format=json")
            assert r.status == 400
            r = await client.delete("/api/desk/admin/meetings/phone-mtg_1796229698713")
            assert (await r.json()) == {"ok": True}
            r = await client.delete("/api/desk/admin/meetings/phone-mtg_1796229698713")
            assert r.status == 404
        await desk.stop()

    asyncio.run(_run())


def test_meeting_sent_over_wss_lands_in_the_mac_store_once(monkeypatch, tmp_path):
    """Through the real server: pair a phone, grant personal access, send a 90 KB meeting (over the old 64 KB limit) twice."""
    import aiohttp
    from aiohttp import web

    import app.server as srv
    from app.security_core import build_local_client_ssl_context, parse_pairing_qr_uri

    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    for flag in ("TLS", "SECURITY", "AUDIO_INTELLIGENCE"):
        monkeypatch.setenv(f"LOY_NEXTGEN_{flag}", "1")

    async def _run():
        app = srv.create_app()
        desk = app[srv.DESK_KEY]
        assert desk.audio_engine is not None
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=app[srv.DESK_TLS_CTX_KEY])
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"https://127.0.0.1:{port}"
        ssl = build_local_client_ssl_context(app[srv.DESK_TLS_ID_KEY].cert_path)
        long_meeting = _meeting(transcript=[{"ts": 1_796_229_698_713 + i * 1000, "text": f"Line {i} " + "x" * 80} for i in range(900)])
        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=ssl)) as sess:
                async with sess.get(f"{base}/api/desk/admin/pairing-qr") as r:
                    nonce = parse_pairing_qr_uri((await r.json())["uri"])["nonce"]
                async with sess.post(f"{base}/api/desk/join", json={"name": "Flip5", "kind": "android",
                                                                     "pairNonce": nonce, "clientNonce": "cn-flip5-1234567890"}) as r:
                    jid = (await r.json())["id"]
                await sess.post(f"{base}/api/desk/admin/join/{jid}", json={"allow": True})
                async with sess.get(f"{base}/api/desk/join/{jid}") as r:
                    tok = (await r.json())["token"]
                did = desk.display_for_token(tok)["id"]
                async with sess.post(f"{base}/api/desk/admin/displays/{did}/scopes", json={"scopes": [SCOPE_READ_PERSONAL]}) as r:
                    assert r.status == 200
                async with sess.ws_connect(f"wss://127.0.0.1:{port}/api/desk/ws") as ws:
                    await ws.send_json({"type": "hello", "versions": [1], "token": tok})
                    for _ in range(2):
                        await ws.send_json({"type": "meeting.import", "v": 1, "meeting": long_meeting})
                        res = None
                        for _ in range(30):
                            m = await ws.receive_json(timeout=5)
                            if m.get("type") == "meeting.import.result":
                                res = m
                                break
                        assert res == {"type": "meeting.import.result", "v": 1, "id": "mtg_1796229698713",
                                       "ok": True, "sessionId": "phone-mtg_1796229698713"}
            sessions = desk.audio_engine.store.list_sessions()
            assert len(sessions) == 1 and sessions[0]["title"] == "Weekly sync"
            assert desk.audio_engine.store.get_session("phone-mtg_1796229698713")["segment_count"] == 900
        finally:
            await runner.cleanup()
            await desk.stop()

    asyncio.run(_run())
