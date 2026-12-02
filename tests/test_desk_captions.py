"""Tests for LOY Intelligence live transcription sync over Desk OS (authorization, ordering, dedup)."""
from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any, Dict, List

import pytest

from app.desk_os import DeskOS


class FakeWs:
    def __init__(self) -> None:
        self.sent: List[Dict[str, Any]] = []
        self.closed = False

    async def send_json(self, msg: Dict[str, Any]) -> None:
        self.sent.append(msg)

    async def close(self) -> None:
        self.closed = True


def _pair(desk: DeskOS, name: str, kind: str = "browser"):
    req = desk.request_join(name, kind)
    d = desk.answer_join(req["id"], True)
    assert d is not None
    return d


def test_captions_require_explicit_authorization_and_deduplicate(tmp_path: Path) -> None:
    async def run() -> None:
        desk = DeskOS(tmp_path / "desk_os.json", "Mac Hub")
        phone = _pair(desk, "Desk Phone", "android")
        tv_allowed = _pair(desk, "Living Room TV", "browser")
        tv_denied = _pair(desk, "Office Display", "browser")

        ws_phone, ws_allowed, ws_denied = FakeWs(), FakeWs(), FakeWs()
        await desk.connect(phone, ws_phone)
        await desk.connect(tv_allowed, ws_allowed)
        await desk.connect(tv_denied, ws_denied)

        # Default: captions are OFF for every display
        assert not desk.gets_captions(tv_allowed)
        assert not desk.gets_captions(tv_denied)

        # Authorize only tv_allowed
        await desk.set_display_captions(tv_allowed["id"], True)
        assert desk.gets_captions(tv_allowed)
        assert not desk.gets_captions(tv_denied)

        ws_phone.sent.clear()
        ws_allowed.sent.clear()
        ws_denied.sent.clear()

        ev1 = {
            "type": "ai.transcription",
            "sessionId": "session-1",
            "sequence": 1,
            "text": "Hello from local Whisper",
            "language": "en",
            "isFinal": False,
            "timestamp": 1796130000000,
            "state": "listening",
        }
        assert await desk.handle_transcription(phone, ev1) is True

        # Only authorized non-sender receives it
        assert len(ws_allowed.sent) == 1
        assert ws_allowed.sent[0]["type"] == "ai.transcription"
        assert ws_allowed.sent[0]["text"] == "Hello from local Whisper"
        assert ws_allowed.sent[0]["source"] == "Desk Phone"
        assert ws_phone.sent == []
        assert ws_denied.sent == []

        # Duplicate or out-of-order sequence is rejected
        assert await desk.handle_transcription(phone, ev1) is False
        assert await desk.handle_transcription(phone, {**ev1, "sequence": 0}) is False
        assert len(ws_allowed.sent) == 1

        # Next sequence (final Arabic text) succeeds
        ev2 = {**ev1, "sequence": 2, "text": "أهلاً بكم في استوديو لوي", "language": "ar", "isFinal": True}
        assert await desk.handle_transcription(phone, ev2) is True
        assert len(ws_allowed.sent) == 2
        assert ws_allowed.sent[1]["isFinal"] is True
        assert ws_allowed.sent[1]["language"] == "ar"

    asyncio.run(run())
