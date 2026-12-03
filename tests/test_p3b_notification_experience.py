"""
Comprehensive automated tests for P3B: Unified Notification Experience,
Quiet Hours, Per-Device Routing, Confirmed Source Dismissal (Pending/Confirm/Fail),
Notification History, StandBy Highest-Priority Selection & Native macOS Guard.
"""
from __future__ import annotations

import asyncio
from pathlib import Path

import aiohttp
import pytest
from aiohttp import web

import app.server as srv
from app.events import EventStore, NotificationEngine, NotificationRouter, NotificationRoutingConfig
from app.events.mac_notify import post_macos_loy_notification
from app.security_core import (
    SCOPE_NOTIF_ACK,
    SCOPE_NOTIF_DISMISS_SOURCE,
    SCOPE_NOTIF_PUBLISH,
    SCOPE_READ_PERSONAL,
    build_local_client_ssl_context,
    parse_pairing_qr_uri,
)


def test_quiet_hours_per_device_routing_and_priority_filtering(tmp_path: Path) -> None:
    cfg = NotificationRoutingConfig()
    cfg.update({
        "quiet_hours_enabled": True,
        "quiet_start_hour": 22,
        "quiet_end_hour": 8,
        "min_priority": "normal",
        "per_device_routing": {
            "tablet-1": {"enabled": False, "min_priority": "low"},
            "watch-1": {"enabled": True, "min_priority": "high"},
        },
    })
    router = NotificationRouter(cfg)

    # Below global min_priority suppressed
    assert router.route(
        privacy="personal", priority="low", package="com.slack", scene="coding",
        rule_now=None, destination_kind="android", destination_privacy_class="personal",
    ).deliver is False

    # Per-device disabled suppresses delivery to tablet-1
    assert router.route(
        privacy="personal", priority="urgent", package="com.slack", scene="coding",
        rule_now=None, destination_kind="android", destination_privacy_class="personal",
        destination_device_id="tablet-1",
    ).reason == "device_routing_disabled"

    # Per-device min_priority filters normal on watch-1, allows high
    assert router.route(
        privacy="personal", priority="normal", package="com.slack", scene="coding",
        rule_now=None, destination_kind="android", destination_privacy_class="personal",
        destination_device_id="watch-1",
    ).reason == "device_min_priority"
    assert router.route(
        privacy="personal", priority="high", package="com.slack", scene="coding",
        rule_now=None, destination_kind="android", destination_privacy_class="personal",
        destination_device_id="watch-1",
    ).deliver is True

    # Quiet hours at 23:00 suppresses normal LED alert, allows urgent
    assert router.route(
        privacy="personal", priority="normal", package="com.slack", scene="coding",
        rule_now=None, destination_kind="led", destination_privacy_class="personal",
        local_hour=23,
    ).reason == "quiet_hours"
    assert router.route(
        privacy="personal", priority="urgent", package="com.slack", scene="coding",
        rule_now=None, destination_kind="led", destination_privacy_class="personal",
        local_hour=23,
    ).deliver is True

    # Native macOS helper stays disabled by default
    assert asyncio.run(post_macos_loy_notification("Test", "Sub")) is False


def test_p3b_confirmed_source_dismissal_pending_failure_confirmation_and_history(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_NOTIFICATIONS", "1")

    async def _run() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        desk = app[srv.DESK_KEY]
        desk.signals_fn = None
        desk.scene = "coding"

        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=ssl_ctx)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"https://127.0.0.1:{port}"
        ws_url = f"wss://127.0.0.1:{port}/api/desk/ws"
        client_ssl = build_local_client_ssl_context(tls_id.cert_path)

        async def pair(sess: aiohttp.ClientSession, name: str) -> tuple[str, str]:
            async with sess.get(f"{base}/api/desk/admin/pairing-qr") as r:
                qr = await r.json()
            parsed = parse_pairing_qr_uri(qr["uri"])
            async with sess.post(
                f"{base}/api/desk/join",
                json={"name": name, "kind": "android", "pairNonce": parsed["nonce"], "clientNonce": f"cn-{name}-1234567890"},
            ) as r:
                j = await r.json()
            await sess.post(f"{base}/api/desk/admin/join/{j['id']}", json={"allow": True})
            async with sess.get(f"{base}/api/desk/join/{j['id']}") as r:
                tok = (await r.json())["token"]
            return desk.display_for_token(tok)["id"], tok

        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                await sess.post(
                    f"{base}/api/desk/admin/notifications/config",
                    json={"sharing_enabled": True, "allowed_packages": ["com.slack"], "allow_source_dismiss": True},
                )
                src_id, src_tok = await pair(sess, "SourcePhone")
                ctl_id, ctl_tok = await pair(sess, "ControlPhone")

                await sess.post(
                    f"{base}/api/desk/admin/displays/{src_id}/scopes",
                    json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_NOTIF_PUBLISH, SCOPE_NOTIF_ACK]},
                )
                await sess.post(
                    f"{base}/api/desk/admin/displays/{ctl_id}/scopes",
                    json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_NOTIF_ACK, SCOPE_NOTIF_DISMISS_SOURCE]},
                )

                async with sess.ws_connect(ws_url) as ws_src, sess.ws_connect(ws_url) as ws_ctl:
                    await ws_src.send_json({"type": "hello", "versions": [1], "token": src_tok})
                    await ws_ctl.send_json({"type": "hello", "versions": [1], "token": ctl_tok})

                    # SourcePhone posts a high-priority notification
                    await ws_src.send_json({
                        "type": "notification.ingest", "v": 1, "action": "posted",
                        "package": "com.slack", "app_name": "Slack", "source_key": "sk-1", "priority": "high",
                    })
                    nid = None
                    for _ in range(12):
                        m = await ws_ctl.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot" and m["total_active"] == 1:
                            assert m["highest_priority"]["priority"] == "high"
                            nid = m["items"][0]["notification_id"]
                            break
                    assert nid is not None

                    # 1. ControlPhone requests dismiss_source -> forwarded to SourcePhone, marked pending (NOT dismissed yet!)
                    await ws_ctl.send_json({
                        "type": "notification.action", "v": 1, "notification_id": nid, "action": "dismiss_source",
                    })
                    req_seen = False
                    for _ in range(12):
                        m = await ws_src.receive_json(timeout=5)
                        if m.get("type") == "notification.source_dismiss_request" and m["notification_id"] == nid:
                            req_seen = True
                            break
                    assert req_seen is True

                    # Notification is STILL active and pending (never falsely claimed dismissed)
                    st_pending = desk.event_store.get_notification_state(nid)
                    assert st_pending is not None and st_pending["state"] == "received"

                    # 2. SourcePhone reports failure (ok=False) -> clears pending, stays active
                    await ws_src.send_json({
                        "type": "notification.source_dismiss_result", "v": 1, "notification_id": nid, "ok": False,
                    })
                    for _ in range(10):
                        m = await ws_src.receive_json(timeout=5)
                        if m.get("type") == "notifications.error" and m["error"] == "source_dismiss_failed":
                            break
                    assert desk.event_store.get_notification_state(nid)["state"] == "received"

                    # 3. Retry & SourcePhone confirms ok=True -> transitions to dismissed_source & appears in history!
                    await ws_ctl.send_json({
                        "type": "notification.action", "v": 1, "notification_id": nid, "action": "dismiss_source",
                    })
                    await ws_src.send_json({
                        "type": "notification.source_dismiss_result", "v": 1, "notification_id": nid, "ok": True,
                    })
                    for _ in range(12):
                        m = await ws_ctl.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot" and m["total_active"] == 0:
                            assert len(m.get("history") or []) >= 1
                            assert m["history"][0]["state"] == "dismissed_source"
                            break
                    assert desk.event_store.get_notification_state(nid)["state"] == "dismissed_source"
        finally:
            await runner.cleanup()

    asyncio.run(_run())
