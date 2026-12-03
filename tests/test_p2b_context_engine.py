"""
Comprehensive automated tests for PR 2B: Intelligent Context Engine, Adaptive Action
Providers, Application Profiles, Accessibility Handling, and 10-Step Live WSS Demo.
"""
from __future__ import annotations

import asyncio
import json
import statistics
import time
from pathlib import Path
from typing import Any, Dict, List

import aiohttp
import pytest
from aiohttp import web

import app.server as srv
from app.context import ContextEngine, resolve_profile_id
from app.security_core import (
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_READ_PERSONAL,
    build_local_client_ssl_context,
    parse_pairing_qr_uri,
)


def test_profile_resolution_fallback_and_scene_separation() -> None:
    assert resolve_profile_id("com.google.android.studio") == "android_studio"
    assert resolve_profile_id("com.microsoft.VSCode") == "vscode"
    assert resolve_profile_id("com.apple.Safari") == "browser"
    assert resolve_profile_id("com.apple.finder") == "finder"
    assert resolve_profile_id("com.spotify.client") == "media"
    assert resolve_profile_id("us.zoom.xos") == "meeting"
    assert resolve_profile_id("com.unknown.unsupported.app") == "generic"

    # Manual override wins over bundle ID
    assert resolve_profile_id("com.apple.finder", manual_override="android_studio") == "android_studio"

    # Scene, active app, and profile remain strictly separate concepts
    eng = ContextEngine(accessibility_fn=lambda: "denied", frontmost_fn=lambda: None, debounce_ms=0)
    eng.update_scene("focus")
    eng.report_foreground_app("com.google.android.studio", "Android Studio", immediate=True)
    snap = eng.snapshot()
    assert snap.bundle_id == "com.google.android.studio"
    assert snap.profile_id == "android_studio"
    assert snap.scene == "focus"  # Focus scene remains intact while Android Studio is active


def test_debouncing_accessibility_denial_and_action_maturity() -> None:
    changes: List[str] = []
    eng = ContextEngine(
        accessibility_fn=lambda: "denied",
        frontmost_fn=lambda: None,
        debounce_ms=40,
        on_change=lambda s: changes.append(s.bundle_id),
    )
    # Rapid switches within 40ms debounce window collapse to the final app
    eng.report_foreground_app("com.apple.Safari", "Safari")
    eng.report_foreground_app("com.apple.finder", "Finder")
    eng.report_foreground_app("com.google.android.studio", "Android Studio")
    time.sleep(0.09)
    assert eng.snapshot().bundle_id == "com.google.android.studio"
    assert changes == ["com.google.android.studio"]

    # Accessibility denied: curated AX actions are marked unavailable with clear permission reason;
    # future PR 2C Flutter actions are never presented as working controls.
    bundle = eng.resolve_bundle()
    by_id = {a.action_id: a for a in bundle.actions}
    assert by_id["ax.studio.reformat"].available is False
    assert by_id["ax.studio.reformat"].required_permission == "accessibility"
    assert by_id["dev.tests.run"].available is False
    assert by_id["dev.flutter.hot_reload"].available is False
    assert by_id["dev.flutter.hot_reload"].maturity == "integration_required"
    assert by_id["scene.coding"].available is True

    # Stale revision & bundle mismatch validation
    cur_rev = eng.context_revision
    assert eng.validate_execution_context(expected_revision=cur_rev, applicable_bundles=("com.google.android.studio",)) is None
    assert eng.validate_execution_context(expected_revision=cur_rev - 1) == "stale_context"
    assert eng.validate_execution_context(expected_revision=cur_rev, applicable_bundles=("com.apple.Safari",)) == "app_context_mismatch"


def test_ten_step_live_wss_adaptive_touchbar_demo_and_latency(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    """
    Executes the full 10-step PR 2B working demonstration over real HTTPS/WSS
    and measures actual foreground-switch-to-client-update latency.
    """
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_CONTEXT", "1")

    async def _run() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        desk = app[srv.DESK_KEY]
        assert desk.context_enabled is True and desk.context_engine is not None
        desk.context_engine.debounce_ms = 0

        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=ssl_ctx)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"https://127.0.0.1:{port}"
        ws_url = f"wss://127.0.0.1:{port}/api/desk/ws"
        client_ssl = build_local_client_ssl_context(tls_id.cert_path)

        async def pair(sess: aiohttp.ClientSession, name: str, kind: str) -> tuple[str, str]:
            async with sess.get(f"{base}/api/desk/admin/pairing-qr") as r:
                qr = await r.json()
            parsed = parse_pairing_qr_uri(qr["uri"])
            async with sess.post(
                f"{base}/api/desk/join",
                json={"name": name, "kind": kind, "pairNonce": parsed["nonce"], "clientNonce": f"cn-{name}-1234567890"},
            ) as r:
                j = await r.json()
            async with sess.post(f"{base}/api/desk/admin/join/{j['id']}", json={"allow": True}) as r:
                assert r.status == 200
            async with sess.get(f"{base}/api/desk/join/{j['id']}") as r:
                tok = (await r.json())["token"]
            dev = desk.display_for_token(tok)
            assert dev is not None
            return dev["id"], tok

        async def wait_for_type(ws: aiohttp.ClientWebSocketResponse, want: str) -> Dict[str, Any]:
            for _ in range(20):
                m = await ws.receive_json(timeout=5)
                if m.get("type") == want:
                    return m
            raise AssertionError(f"Did not receive {want}")

        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                ph_id, ph_tok = await pair(sess, "AndroidDeck", "android")
                tv_id, tv_tok = await pair(sess, "RoomTV", "browser")

                # Grant phone scene + deck scopes
                async with sess.post(
                    f"{base}/api/desk/admin/displays/{ph_id}/scopes",
                    json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE, SCOPE_CONTROL_DECK]},
                ) as r:
                    assert r.status == 200

                # Room TV (read-only) sees all control actions marked unavailable (scope-aware)
                async with sess.ws_connect(ws_url) as ws_tv:
                    await ws_tv.send_json({"type": "hello", "versions": [1], "token": tv_tok})
                    snap_tv = await wait_for_type(ws_tv, "context.snapshot")
                    assert all(a["available"] is False for a in snap_tv["actions"])

                # Connect Android display over pinned WSS
                async with sess.ws_connect(ws_url) as ws_ph:
                    await ws_ph.send_json({"type": "hello", "versions": [1], "token": ph_tok, "subscribe_events": True})
                    snap = await wait_for_type(ws_ph, "context.snapshot")
                    assert snap["context"]["context_revision"] >= 1

                    # Switch between Android Studio, Finder, Safari, and unsupported app + measure real latency
                    switches = [
                        ("com.google.android.studio", "Android Studio", "android_studio"),
                        ("com.apple.finder", "Finder", "finder"),
                        ("com.apple.Safari", "Safari", "browser"),
                        ("com.example.unsupported", "UnknownApp", "generic"),
                        ("com.google.android.studio", "Android Studio", "android_studio"),
                    ]
                    latencies_ms: List[float] = []
                    latest_rev = snap["context"]["context_revision"]
                    for bid, name, expected_prof in switches:
                        t0 = time.perf_counter()
                        async with sess.post(
                            f"{base}/api/desk/admin/context/app",
                            json={"bundle_id": bid, "app_name": name},
                        ) as r:
                            assert r.status == 200
                        upd = await wait_for_type(ws_ph, "context.update")
                        latencies_ms.append((time.perf_counter() - t0) * 1000.0)
                        assert upd["context"]["bundle_id"] == bid
                        assert upd["context"]["profile_id"] == expected_prof
                        assert upd["context"]["context_revision"] > latest_rev
                        latest_rev = upd["context"]["context_revision"]
                    assert max(latencies_ms) < 500.0

                    # Execute supported non-destructive semantic action (`scene.coding`) at current revision
                    now = desk.clock()
                    await ws_ph.send_json({
                        "type": "command.request",
                        "v": 1,
                        "request_id": "pr2b-cmd-1",
                        "action_id": "scene.coding",
                        "args": {},
                        "context_revision": latest_rev,
                        "issued_at": now,
                        "expires_at": now + 10,
                    })
                    res_ok = await wait_for_type(ws_ph, "command.result")
                    assert res_ok["status"] == "succeeded"
                    assert desk.scene == "coding"

                    # Switch app to Safari -> stale revision command MUST be rejected
                    async with sess.post(
                        f"{base}/api/desk/admin/context/app",
                        json={"bundle_id": "com.apple.Safari", "app_name": "Safari"},
                    ) as r:
                        assert r.status == 200
                    upd_safari = await wait_for_type(ws_ph, "context.update")
                    assert upd_safari["context"]["context_revision"] > latest_rev

                    await ws_ph.send_json({
                        "type": "command.request",
                        "v": 1,
                        "request_id": "pr2b-cmd-stale",
                        "action_id": "scene.focus",
                        "args": {},
                        "context_revision": latest_rev,  # stale!
                        "issued_at": now,
                        "expires_at": now + 10,
                    })
                    res_stale = await wait_for_type(ws_ph, "command.result")
                    assert res_stale["status"] == "rejected" and res_stale["error"] == "stale_context"

                    # Manual profile override over WS -> updates context immediately
                    await ws_ph.send_json({"type": "context.override", "v": 1, "profile": "meeting"})
                    upd_ov = await wait_for_type(ws_ph, "context.update")
                    assert upd_ov["context"]["profile_id"] == "meeting"
                    assert upd_ov["context"]["manual_override_profile"] == "meeting"

                # Disconnect & reconnect -> current context & timeline restored immediately
                async with sess.ws_connect(ws_url) as ws_ph2:
                    await ws_ph2.send_json({"type": "hello", "versions": [1], "token": ph_tok, "subscribe_events": True})
                    snap2 = await wait_for_type(ws_ph2, "context.snapshot")
                    assert snap2["context"]["bundle_id"] == "com.apple.Safari"
                    assert snap2["context"]["profile_id"] == "meeting"
        finally:
            await runner.cleanup()

    asyncio.run(_run())


def test_context_flag_off_preserves_legacy_behavior(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_CONTEXT", "0")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "0")
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "0")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "0")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "0")

    app = srv.create_app()
    desk = app[srv.DESK_KEY]
    assert desk.context_enabled is False
    assert desk.context_engine is None
