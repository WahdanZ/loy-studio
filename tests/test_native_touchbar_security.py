"""Security, scope, rate-limit, stale-context, revocation, and cleanup tests for Native Touch Bar."""
from __future__ import annotations

import asyncio
from typing import Any, Dict, List

from app.release_config import Features
from app.desk_os import DeskOS
from app.security_core.scopes import (
    PRIVACY_PERSONAL,
    PRIVACY_ROOM_SAFE,
    SCOPE_CONTROL_DECK,
    SCOPE_READ_PERSONAL,
    SCOPE_READ_ROOM_SAFE,
    SCOPE_TOUCHBAR_INTERACT,
    SCOPE_TOUCHBAR_VIEW,
)


class _FakeWs:
    def __init__(self) -> None:
        self.sent: List[Dict[str, Any]] = []
        self.closed = False

    async def send_json(self, obj: Dict[str, Any]) -> None:
        self.sent.append(obj)

    async def close(self) -> None:
        self.closed = True


class _FakeBridge:
    def __init__(self) -> None:
        self.started = False
        self.stopped = 0
        self.touches: List[tuple] = []
        self.latest_frame = {"type": "touchbar.frame", "v": 1, "w": 2170, "h": 60, "ax_trusted": True, "png": "AA=="}

    async def start(self) -> None:
        self.started = True

    async def stop(self) -> None:
        self.started = False
        self.stopped += 1

    async def post_touch(self, phase: str, x: float, y: float) -> bool:
        self.touches.append((phase, x, y))
        return True


def _make_desk(tmp_path) -> DeskOS:
    async def _noop_led(*_a, **_kw):
        return None

    desk = DeskOS(
        tmp_path / "desk_os.json",
        "Test Mac",
        _noop_led,
        features=Features(security=True),
        tls_spki="sha256/TESTPIN",
    )
    desk.native_touchbar_enabled = True
    desk.native_touchbar = _FakeBridge()
    return desk


def test_native_touchbar_permissions_isolation_stale_context_rate_limit_and_revocation(tmp_path):
    async def _run():
        desk = _make_desk(tmp_path)

        # 1. Shared/browser display (room_safe) and display with only control.deck MUST NOT receive frames
        shared_dev = {"id": "shared_tv", "name": "TV", "kind": "browser", "role": "display",
                      "scopes": [SCOPE_READ_ROOM_SAFE, SCOPE_TOUCHBAR_VIEW], "privacyClass": PRIVACY_ROOM_SAFE}
        deck_only_dev = {"id": "phone_deck", "name": "Phone", "kind": "android", "role": "display",
                         "scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_DECK], "privacyClass": PRIVACY_PERSONAL}
        view_only_dev = {"id": "phone_view", "name": "Flip5 View", "kind": "android", "role": "display",
                         "scopes": [SCOPE_READ_PERSONAL, SCOPE_TOUCHBAR_VIEW], "privacyClass": PRIVACY_PERSONAL}
        full_dev = {"id": "phone_full", "name": "Flip5 Full", "kind": "android", "role": "display",
                    "scopes": [SCOPE_READ_PERSONAL, SCOPE_TOUCHBAR_VIEW, SCOPE_TOUCHBAR_INTERACT],
                    "privacyClass": PRIVACY_PERSONAL}
        desk.displays = [shared_dev, deck_only_dev, view_only_dev, full_dev]

        ws_shared, ws_deck, ws_view, ws_full = _FakeWs(), _FakeWs(), _FakeWs(), _FakeWs()
        await desk.connect(shared_dev, ws_shared, is_tls=True)
        await desk.connect(deck_only_dev, ws_deck, is_tls=True)
        await desk.connect(view_only_dev, ws_view, is_tls=True)
        await desk.connect(full_dev, ws_full, is_tls=True)

        await desk._broadcast_touchbar_frame({"type": "touchbar.frame", "v": 1, "png": "BB=="})
        assert not any(m.get("type") == "touchbar.frame" for m in ws_shared.sent), "Shared display received native Touch Bar!"
        assert not any(m.get("type") == "touchbar.frame" for m in ws_deck.sent), "control.deck-only display received native Touch Bar!"
        assert any(m.get("type") == "touchbar.frame" for m in ws_view.sent)
        assert any(m.get("type") == "touchbar.frame" for m in ws_full.sent)

        # 2. Separate interaction permission: view-only device CANNOT inject touches
        res = await desk.handle_touchbar_touch(view_only_dev, {"phase": "down", "x": 0.5, "y": 0.5, "context_revision": desk.current_context_revision()}, is_tls=True)
        assert res["ok"] is False and res["reason"] == "forbidden"

        # 3. Plaintext (is_tls=False) touch is rejected
        res = await desk.handle_touchbar_touch(full_dev, {"phase": "down", "x": 0.5, "y": 0.5, "context_revision": desk.current_context_revision()}, is_tls=False)
        assert res["ok"] is False and res["reason"] == "forbidden"

        # 4. Invalid coordinates / phase rejected
        for bad in (
            {"phase": "hover", "x": 0.5, "y": 0.5},
            {"phase": "down", "x": -0.1, "y": 0.5},
            {"phase": "down", "x": 1.5, "y": 0.5},
            {"phase": "down", "x": float("nan"), "y": 0.5},
        ):
            r = await desk.handle_touchbar_touch(full_dev, bad, is_tls=True)
            assert r["ok"] is False and r["reason"] == "invalid_input"

        # 5. Stale context_revision rejected
        desk.context_revision = 7
        r = await desk.handle_touchbar_touch(full_dev, {"phase": "down", "x": 0.5, "y": 0.5, "context_revision": 6}, is_tls=True)
        assert r["ok"] is False and r["reason"] == "stale_context"

        # Valid touch accepted
        r = await desk.handle_touchbar_touch(full_dev, {"phase": "down", "x": 0.5, "y": 0.5, "context_revision": 7}, is_tls=True)
        assert r["ok"] is True
        assert len(desk.native_touchbar.touches) == 1

        # 6. Rate limiting (60 events/sec cap)
        for _ in range(59):
            ok_r = await desk.handle_touchbar_touch(full_dev, {"phase": "move", "x": 0.5, "y": 0.5, "context_revision": 7}, is_tls=True)
            assert ok_r["ok"] is True
        limited = await desk.handle_touchbar_touch(full_dev, {"phase": "move", "x": 0.5, "y": 0.5, "context_revision": 7}, is_tls=True)
        assert limited["ok"] is False and limited["reason"] == "rate_limited"

        # 7. Immediate scope revocation clears client and stops helper when last viewer loses scope
        await desk.set_display_scopes("phone_full", [SCOPE_READ_PERSONAL, SCOPE_CONTROL_DECK])
        assert any(m.get("type") == "touchbar.revoked" for m in ws_full.sent)
        await desk.set_display_scopes("phone_view", [SCOPE_READ_PERSONAL])
        assert any(m.get("type") == "touchbar.revoked" for m in ws_view.sent)
        assert desk.native_touchbar.stopped >= 1

        await desk.stop()

    asyncio.run(_run())
