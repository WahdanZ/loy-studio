"""
Comprehensive automated tests for P3A: Unified Notification Ingestion, Privacy Redaction,
Routing Policies, Secure WSS Sync, Source Ownership, Disconnect Cleanup & Latency.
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
from app.events import (
    EventStore,
    NotificationEngine,
    NotificationRouter,
    NotificationRoutingConfig,
    is_sensitive_text,
)
from app.security_core import (
    SCOPE_CONTROL_DECK,
    SCOPE_NOTIF_ACK,
    SCOPE_NOTIF_PUBLISH,
    SCOPE_READ_PERSONAL,
    build_local_client_ssl_context,
    parse_pairing_qr_uri,
)


def test_privacy_redaction_defaults_and_routing_policies(tmp_path: Path) -> None:
    store = EventStore(tmp_path / "notif_p3a.db")
    cfg = NotificationRoutingConfig()
    assert cfg.sharing_enabled is False
    assert len(cfg.allowed_packages) == 0

    eng = NotificationEngine(store, router=NotificationRouter(cfg))
    t0 = 1_700_000_000_000

    # 1. Default OFF rejects ingestion
    res, err = eng.ingest_android_notification(
        authenticated_device_id="dev1",
        msg={"action": "posted", "package": "com.slack", "source_key": "k1"},
        now_ms=t0,
    )
    assert res is None and err == "sharing_disabled"

    # 2. Enable sharing with per-app allowlist; unallowed package & LOY self-package rejected
    cfg.update({"sharing_enabled": True, "allowed_packages": ["com.slack"], "preview_packages": ["com.slack"]})
    _, err_unallowed = eng.ingest_android_notification(
        authenticated_device_id="dev1",
        msg={"action": "posted", "package": "com.whatsapp", "source_key": "k2"},
        now_ms=t0,
    )
    assert err_unallowed == "package_not_allowed"

    _, err_self = eng.ingest_android_notification(
        authenticated_device_id="dev1",
        msg={"action": "posted", "package": "io.github.wahdanz.loystudio", "source_key": "k-self"},
        now_ms=t0,
    )
    assert err_self == "self_notification_ignored"

    # 3. Sensitive OTP / password / card details are ALWAYS redacted before persistence
    assert is_sensitive_text("Your verification code is 492011") is True
    assert is_sensitive_text("Card 4111-2222-3333-4444 declined") is True
    res_otp, err_otp = eng.ingest_android_notification(
        authenticated_device_id="dev1",
        msg={
            "action": "posted",
            "package": "com.slack",
            "app_name": "Slack",
            "source_key": "k-otp",
            "title": "Security",
            "preview": "Your 2FA code is 991204",
        },
        now_ms=t0 + 1000,
    )
    assert err_otp is None and res_otp is not None
    assert "991204" not in json.dumps(res_otp["notification"])
    assert "redacted" in res_otp["notification"]["subtitle"].lower()

    # 4. Update & removal lifecycle + grouped notification metadata
    res_up, _ = eng.ingest_android_notification(
        authenticated_device_id="dev1",
        msg={
            "action": "updated",
            "package": "com.slack",
            "app_name": "Slack",
            "source_key": "k-grp",
            "group_key": "grp-eng",
            "title": "Eng",
            "preview": "Build green",
        },
        now_ms=t0 + 2000,
    )
    assert res_up is not None and res_up["notification"]["title"] == "Eng"
    res_rm, _ = eng.ingest_android_notification(
        authenticated_device_id="dev1",
        msg={"action": "removed", "package": "com.slack", "source_key": "k-grp"},
        now_ms=t0 + 3000,
    )
    assert res_rm is not None and res_rm["notification"]["state"] == "dismissed_source"

    # 5. Routing rules: meeting suppresses LED; room_safe suppresses personal; focus distinguishes LOY vs OS Focus
    d_led_mtg = eng.router.route(
        privacy="personal", priority="normal", package="com.slack",
        scene="meeting", rule_now="meeting", destination_kind="led", destination_privacy_class="personal",
    )
    assert d_led_mtg.deliver is False and d_led_mtg.reason == "meeting_quiet"

    d_led_focus = eng.router.route(
        privacy="personal", priority="normal", package="com.slack",
        scene="focus", rule_now=None, destination_kind="led", destination_privacy_class="personal",
    )
    assert d_led_focus.deliver is False and d_led_focus.reason == "loy_focus_quiet"

    d_tv = eng.router.route(
        privacy="personal", priority="urgent", package="com.slack",
        scene="coding", rule_now=None, destination_kind="tv", destination_privacy_class="room_safe",
    )
    assert d_tv.deliver is False and d_tv.reason == "room_safe_privacy_filter"
    store.close()


def test_p3a_wss_notification_ingest_routing_disconnect_scope_and_latency(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_NOTIFICATIONS", "1")

    led_alerts: List[Dict[str, Any]] = []

    async def _run() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        desk = app[srv.DESK_KEY]
        assert desk.notifications_enabled is True
        desk.signals_fn = None
        desk.scene = "coding"
        desk.rule_now = None

        async def cap_led(p: Dict[str, Any]) -> None:
            led_alerts.append(p)

        desk.led_alert = cap_led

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
            await sess.post(f"{base}/api/desk/admin/join/{j['id']}", json={"allow": True})
            async with sess.get(f"{base}/api/desk/join/{j['id']}") as r:
                tok = (await r.json())["token"]
            return desk.display_for_token(tok)["id"], tok

        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                # Enable sharing for com.slack via loopback admin
                async with sess.post(
                    f"{base}/api/desk/admin/notifications/config",
                    json={"sharing_enabled": True, "allowed_packages": ["com.slack"], "preview_packages": ["com.slack"]},
                ) as r:
                    assert r.status == 200

                ph_id, ph_tok = await pair(sess, "Phone", "android")
                tv_id, tv_tok = await pair(sess, "RoomTV", "browser")

                # Negative test: device with ONLY read.personal (no notifications.publish) CANNOT publish notifications
                async with sess.ws_connect(ws_url) as ws_readonly_ph:
                    await ws_readonly_ph.send_json({"type": "hello", "versions": [1], "token": ph_tok})
                    await ws_readonly_ph.send_json({
                        "type": "notification.ingest", "v": 1, "action": "posted",
                        "package": "com.slack", "source_key": "denied-no-publish-scope",
                    })
                    denied_pub = None
                    for _ in range(10):
                        m = await ws_readonly_ph.receive_json(timeout=5)
                        if m.get("type") == "notifications.error":
                            denied_pub = m
                            break
                    assert denied_pub is not None and denied_pub["error"] == "scope_denied"

                # Explicitly grant Phone distinct notification scopes: read.personal + notifications.publish + notifications.ack
                async with sess.post(
                    f"{base}/api/desk/admin/displays/{ph_id}/scopes",
                    json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_NOTIF_PUBLISH, SCOPE_NOTIF_ACK]},
                ) as r:
                    assert r.status == 200

                async with sess.ws_connect(ws_url) as ws_ph, sess.ws_connect(ws_url) as ws_tv:
                    await ws_ph.send_json({"type": "hello", "versions": [1], "token": ph_tok, "subscribe_events": True})
                    await ws_tv.send_json({"type": "hello", "versions": [1], "token": tv_tok, "subscribe_events": True})

                    # Drain initial snapshots
                    for _ in range(8):
                        m = await ws_ph.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot":
                            break
                    for _ in range(8):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot":
                            assert m["privacy_class"] == "room_safe" and m["items"] == []
                            break

                    # Room TV (lacking read.personal) CANNOT ingest notifications
                    await ws_tv.send_json({
                        "type": "notification.ingest", "v": 1, "action": "posted",
                        "package": "com.slack", "source_key": "spoof-1",
                    })
                    tv_err = None
                    for _ in range(8):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "notifications.error":
                            tv_err = m
                            break
                    assert tv_err is not None and tv_err["error"] == "scope_denied"

                    # Phone ingests 5 notifications & measures actual ingest-to-WSS-broadcast latency
                    lats = []
                    for i in range(5):
                        t0 = time.perf_counter()
                        await ws_ph.send_json({
                            "type": "notification.ingest", "v": 1, "action": "posted",
                            "package": "com.slack", "app_name": "Slack", "source_key": f"k-{i}",
                            "title": f"Msg {i}", "preview": "Deploy ready",
                        })
                        for _ in range(10):
                            m = await ws_ph.receive_json(timeout=5)
                            if m.get("type") == "notifications.snapshot" and m["total_active"] >= i + 1:
                                lats.append((time.perf_counter() - t0) * 1000.0)
                                break
                    assert len(lats) == 5 and max(lats) < 500.0

                    # Room TV still sees ZERO personal notifications
                    for _ in range(8):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot":
                            assert m["items"] == []
                            assert "Deploy ready" not in json.dumps(m)
                            break

                    # Phone acknowledges one notification -> unread_count drops by 1 without dismissing on source
                    async with sess.get(f"{base}/api/desk/admin/notifications") as r:
                        inbox = await r.json()
                    nid0 = inbox["items"][0]["notification_id"]
                    await ws_ph.send_json({"type": "notification.action", "v": 1, "notification_id": nid0, "action": "acknowledged"})
                    for _ in range(10):
                        m = await ws_ph.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot" and m["unread_count"] == 4:
                            break
                    st0 = desk.event_store.get_notification_state(nid0)
                    assert st0 is not None and st0["acknowledged_at"] is not None and st0["dismissed_source_at"] is None

                    # Locally dismiss one notification -> must NOT be resurrected on reconnect/reconcile
                    nid1 = inbox["items"][1]["notification_id"]
                    await ws_ph.send_json({"type": "notification.action", "v": 1, "notification_id": nid1, "action": "dismissed_loy"})
                    for _ in range(10):
                        m = await ws_ph.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot" and m["total_active"] == 4:
                            break

                # After temporary phone disconnect, inbox is PRESERVED (marked source_unavailable, NOT destroyed!)
                await asyncio.sleep(0.05)
                async with sess.get(f"{base}/api/desk/admin/notifications") as r:
                    after_dc = await r.json()
                assert after_dc["total_active"] == 4
                assert all(it["source_unavailable"] is True for it in after_dc["items"])

                # Reconnect phone and send authoritative reconcile snapshot (only k-0 remains active on phone)
                async with sess.ws_connect(ws_url) as ws_ph2:
                    await ws_ph2.send_json({"type": "hello", "versions": [1], "token": ph_tok})
                    await ws_ph2.send_json({
                        "type": "notification.reconcile", "v": 1,
                        "active": [{"package": "com.slack", "source_key": "k-0"}],
                    })
                    for _ in range(10):
                        m = await ws_ph2.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot" and m["total_active"] == 1:
                            assert m["items"][0]["source_unavailable"] is False
                            break

                    # Scope downgrade immediately clears personal notifications from phone snapshot
                    await sess.post(f"{base}/api/desk/admin/displays/{ph_id}/scopes", json={"scopes": ["read.room_safe"]})
                    cleared = False
                    for _ in range(15):
                        m = await ws_ph2.receive_json(timeout=5)
                        if m.get("type") == "notifications.snapshot" and m["privacy_class"] == "room_safe" and m["items"] == []:
                            cleared = True
                            break
                    assert cleared is True
        finally:
            await runner.cleanup()

    asyncio.run(_run())


def test_notifications_flag_off_and_dependency_check(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_NOTIFICATIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "0")
    app = srv.create_app()
    assert app[srv.DESK_KEY].notifications_enabled is False
    assert app[srv.DESK_KEY].notification_engine is None
