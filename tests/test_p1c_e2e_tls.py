"""
PR 1C End-to-End Production HTTPS/WSS Integration Tests.

Boots the ACTUAL production `app.server.create_app()` with `LOY_NEXTGEN_TLS=1`,
`LOY_NEXTGEN_SECURITY=1`, and `LOY_NEXTGEN_ACTIONS=1` on a real `aiohttp.web.TCPSite`
with `ssl_context=app[DESK_TLS_CTX_KEY]`, verifying real HTTPS/WSS pairing, restart
persistence, scope enforcement, idempotency, live scope changes, revocation, and
plaintext rejection.
"""
from __future__ import annotations

import asyncio
import json
import ssl
from pathlib import Path
from typing import Any, Dict, List

import aiohttp
import pytest
from aiohttp import web

import app.server as srv
from app.actions import ActionSpec
from app.security_core import (
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_DEV_TASK_RUN,
    SCOPE_READ_PERSONAL,
    build_local_client_ssl_context,
    compute_spki_sas,
    ensure_hub_tls_identity,
    parse_pairing_qr_uri,
)


def _client_ssl_for_cert(cert_path: Path) -> ssl.SSLContext:
    """Strict OpenSSL client SSLContext trusting ONLY the generated local hub certificate."""
    return build_local_client_ssl_context(cert_path)


def test_production_https_wss_end_to_end_lifecycle(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")

    async def _run() -> None:
        app1 = srv.create_app()
        tls_id_1 = app1[srv.DESK_TLS_ID_KEY]
        ssl_ctx_1 = app1[srv.DESK_TLS_CTX_KEY]
        desk1 = app1[srv.DESK_KEY]
        desk1.meeting = {"title": "Confidential Board Sync", "endsAt": 9_999_999_999_000, "source": "mac"}

        # Register a non-destructive test action for E2E verification
        ping_runs: List[str] = []

        async def ping_handler(_dev: Dict[str, Any], args: Dict[str, Any]) -> Dict[str, Any]:
            ping_runs.append(str(args.get("tag", "ok")))
            return {"status": "succeeded", "exit_code": 0, "summary": "pong"}

        assert desk1.command_router is not None
        desk1.command_router.registry.register(
            ActionSpec("dev.ping", "Test Ping", SCOPE_DEV_TASK_RUN, "low", ping_handler)
        )

        runner1 = web.AppRunner(app1)
        await runner1.setup()
        site1 = web.TCPSite(runner1, "127.0.0.1", 0, ssl_context=ssl_ctx_1)
        await site1.start()
        port1 = site1._server.sockets[0].getsockname()[1]
        base1 = f"https://127.0.0.1:{port1}"
        ws_url1 = f"wss://127.0.0.1:{port1}/api/desk/ws"
        client_ssl = _client_ssl_for_cert(tls_id_1.cert_path)

        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                # 1. Admin state reports tlsEnabled=True and https:// lanUrl
                async with sess.get(f"{base1}/api/desk/admin/state") as r:
                    assert r.status == 200
                    st = await r.json()
                    assert st["tlsEnabled"] is True
                    assert st["lanUrl"].startswith("https://")

                # 2. Fresh QR pairing over real HTTPS + SPKI-bound SAS verification
                async with sess.get(f"{base1}/api/desk/admin/pairing-qr") as r:
                    assert r.status == 200
                    qr = await r.json()
                parsed_qr = parse_pairing_qr_uri(qr["uri"])
                assert parsed_qr["spki"] == tls_id_1.spki_sha256

                client_nonce = "e2e-client-nonce-1234567890"
                async with sess.post(
                    f"{base1}/api/desk/join",
                    json={"name": "Galaxy A17 Test", "kind": "android", "pairNonce": parsed_qr["nonce"], "clientNonce": client_nonce},
                ) as r:
                    assert r.status == 200
                    j = await r.json()
                expected_sas = compute_spki_sas(j["id"], tls_id_1.spki_sha256, client_nonce, j["serverNonce"])
                assert j["code"] == expected_sas

                # Replay of consumed QR nonce is rejected (400)
                async with sess.post(
                    f"{base1}/api/desk/join",
                    json={"name": "Replay", "kind": "android", "pairNonce": parsed_qr["nonce"], "clientNonce": client_nonce},
                ) as r:
                    assert r.status == 400

                # Approve on Mac & fetch one-time token
                async with sess.post(f"{base1}/api/desk/admin/join/{j['id']}", json={"allow": True}) as r:
                    assert r.status == 200
                async with sess.get(f"{base1}/api/desk/join/{j['id']}") as r:
                    assert r.status == 200
                    js = await r.json()
                    assert js["status"] == "allowed"
                    token = js["token"]
                dev = desk1.display_for_token(token)
                assert dev is not None

                # Also pair a read-only room_safe browser display
                async with sess.get(f"{base1}/api/desk/admin/pairing-qr") as r:
                    qr_tv = await r.json()
                async with sess.post(
                    f"{base1}/api/desk/join",
                    json={"name": "Room TV", "kind": "browser", "pairNonce": qr_tv["nonce"], "clientNonce": "tv-nonce-1234567890"},
                ) as r:
                    assert r.status == 200
                    j_tv = await r.json()
                async with sess.post(f"{base1}/api/desk/admin/join/{j_tv['id']}", json={"allow": True}) as r:
                    assert r.status == 200
                async with sess.get(f"{base1}/api/desk/join/{j_tv['id']}") as r:
                    tv_tok = (await r.json())["token"]

                # 3. Room TV connects over real WSS -> receives redacted state & is denied dev.ping
                async with sess.ws_connect(ws_url1) as ws_tv:
                    await ws_tv.send_json({"type": "hello", "versions": [1], "token": tv_tok})
                    ack_tv = await ws_tv.receive_json(timeout=5)
                    assert ack_tv["type"] == "hello.ack" and ack_tv["tls"] is True and ack_tv["privacy_class"] == "room_safe"
                    st_tv = await ws_tv.receive_json(timeout=5)
                    assert "Confidential" not in json.dumps(st_tv)
                    now = desk1.clock()
                    await ws_tv.send_json({
                        "type": "command.request", "v": 1, "request_id": "tv-denied-1",
                        "action_id": "dev.ping", "args": {}, "context_revision": desk1.context_revision,
                        "issued_at": now, "expires_at": now + 10,
                    })
                    res_tv = None
                    for _ in range(10):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "command.result":
                            res_tv = m
                            break
                    assert res_tv is not None and res_tv["status"] == "rejected" and res_tv["error"] == "scope_denied"

                # 4. Grant Android device developer.task.run -> command succeeds, duplicate cached, live scope revoke takes effect immediately
                async with sess.post(
                    f"{base1}/api/desk/admin/displays/{dev['id']}/scopes",
                    json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE, SCOPE_CONTROL_DECK, SCOPE_DEV_TASK_RUN]},
                ) as r:
                    assert r.status == 200

                async with sess.ws_connect(ws_url1) as ws_ph:
                    await ws_ph.send_json({"type": "hello", "versions": [1], "token": token})
                    ack = await ws_ph.receive_json(timeout=5)
                    assert ack["type"] == "hello.ack" and ack["tls"] is True
                    assert SCOPE_DEV_TASK_RUN in ack["scopes"]

                    async def send_and_wait_result(req_payload: Dict[str, Any]) -> Dict[str, Any]:
                        await ws_ph.send_json(req_payload)
                        for _ in range(12):
                            m = await ws_ph.receive_json(timeout=5)
                            if m.get("type") == "command.result" and m.get("request_id") == req_payload["request_id"]:
                                return m
                        raise AssertionError("Did not receive command.result")

                    now = desk1.clock()
                    cmd1 = {
                        "type": "command.request", "v": 1, "request_id": "e2e-ping-1",
                        "action_id": "dev.ping", "args": {"tag": "first"}, "context_revision": desk1.context_revision,
                        "issued_at": now, "expires_at": now + 10,
                    }
                    r_ok = await send_and_wait_result(cmd1)
                    assert r_ok["status"] == "succeeded" and ping_runs == ["first"]

                    # Duplicate request_id returns cached result (no re-execution)
                    r_dup = await send_and_wait_result(cmd1)
                    assert r_dup["status"] == "succeeded" and ping_runs == ["first"]

                    # Live scope removal takes effect immediately on active WS
                    async with sess.post(
                        f"{base1}/api/desk/admin/displays/{dev['id']}/scopes",
                        json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE]},
                    ) as r:
                        assert r.status == 200
                    cmd2 = {
                        "type": "command.request", "v": 1, "request_id": "e2e-ping-2",
                        "action_id": "dev.ping", "args": {"tag": "second"}, "context_revision": desk1.context_revision,
                        "issued_at": now, "expires_at": now + 10,
                    }
                    r_revoked_scope = await send_and_wait_result(cmd2)
                    assert r_revoked_scope["status"] == "rejected" and r_revoked_scope["error"] == "scope_denied"

                # 5. Plaintext HTTP attempt to TLS port fails closed
                async with aiohttp.ClientSession() as plain_sess:
                    with pytest.raises(Exception):
                        async with plain_sess.get(f"http://127.0.0.1:{port1}/api/desk/admin/state", timeout=aiohttp.ClientTimeout(total=2)):
                            pass
        finally:
            await runner1.cleanup()

        # 6. Mac Restart: second production create_app() preserves exact SPKI & paired device, then revocation kicks active WS
        app2 = srv.create_app()
        tls_id_2 = app2[srv.DESK_TLS_ID_KEY]
        assert tls_id_2.spki_sha256 == tls_id_1.spki_sha256
        runner2 = web.AppRunner(app2)
        await runner2.setup()
        site2 = web.TCPSite(runner2, "127.0.0.1", 0, ssl_context=app2[srv.DESK_TLS_CTX_KEY])
        await site2.start()
        port2 = site2._server.sockets[0].getsockname()[1]
        base2 = f"https://127.0.0.1:{port2}"
        ws_url2 = f"wss://127.0.0.1:{port2}/api/desk/ws"

        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                async with sess.ws_connect(ws_url2) as ws2:
                    await ws2.send_json({"type": "hello", "versions": [1], "token": token})
                    ack2 = await ws2.receive_json(timeout=5)
                    assert ack2["type"] == "hello.ack" and ack2["tls"] is True
                    # Revoke device during active connection
                    async with sess.delete(f"{base2}/api/desk/admin/displays/{dev['id']}") as r:
                        assert r.status == 200
                    # Socket closes cleanly / refuses reconnect
                    closed = False
                    for _ in range(10):
                        msg = await ws2.receive(timeout=3)
                        if msg.type in (aiohttp.WSMsgType.CLOSE, aiohttp.WSMsgType.CLOSED, aiohttp.WSMsgType.CLOSING):
                            closed = True
                            break
                    assert closed is True
        finally:
            await runner2.cleanup()

    asyncio.run(_run())


def test_desktop_loopback_clients_secure_and_legacy_modes(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    """Verify desktop_app._status_line and _post_local_async in both HTTPS (verified) and legacy HTTP modes."""
    import concurrent.futures
    import time

    import desktop_app

    # 1. Secure HTTPS mode: verified local SSLContext succeeds; unverified/missing context fails closed.
    secure_dir = tmp_path / "secure"
    secure_dir.mkdir()
    monkeypatch.setattr(srv, "DATA_DIR", secure_dir)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")

    async def _run_secure() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        client_ctx = build_local_client_ssl_context(tls_id.cert_path)
        assert client_ctx.verify_mode == ssl.CERT_REQUIRED
        assert client_ctx.check_hostname is True

        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=ssl_ctx)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"https://127.0.0.1:{port}"
        loop = asyncio.get_running_loop()
        try:
            # Verified HTTPS _status_line succeeds
            status_ok = await loop.run_in_executor(None, desktop_app._status_line, base, client_ctx)
            assert "Display not connected" in status_ok or "●" in status_ok

            # Calling HTTPS without the trusted local CA fails closed (does not bypass cert verification)
            status_untrusted = await loop.run_in_executor(None, desktop_app._status_line, base, None)
            assert "not responding" in status_untrusted

            # Verified HTTPS _post_local_async reaches the server
            feedback: List[str] = []
            monkeypatch.setattr(desktop_app, "_MENU_FEEDBACK", feedback.append)
            desktop_app._post_local_async(base, "/api/desk/admin/scene", {"scene": "focus"}, ssl_ctx=client_ctx)
            # Poll briefly for background thread completion
            deadline = time.monotonic() + 3.0
            while time.monotonic() < deadline and app[srv.DESK_KEY].scene != "focus":
                await asyncio.sleep(0.05)
            assert app[srv.DESK_KEY].scene == "focus"
            assert feedback == []
        finally:
            await runner.cleanup()

    asyncio.run(_run_secure())

    # 2. Legacy HTTP mode (all flags off): works unchanged with ssl_ctx=None
    legacy_dir = tmp_path / "legacy"
    legacy_dir.mkdir()
    monkeypatch.setattr(srv, "DATA_DIR", legacy_dir)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "0")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "0")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "0")

    async def _run_legacy() -> None:
        app = srv.create_app()
        assert app.get(srv.DESK_TLS_CTX_KEY) is None
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"http://127.0.0.1:{port}"
        loop = asyncio.get_running_loop()
        try:
            status_ok = await loop.run_in_executor(None, desktop_app._status_line, base, None)
            assert "Display not connected" in status_ok or "●" in status_ok

            desktop_app._post_local_async(base, "/api/desk/admin/scene", {"scene": "break"}, ssl_ctx=None)
            deadline = time.monotonic() + 3.0
            while time.monotonic() < deadline and app[srv.DESK_KEY].scene != "break":
                await asyncio.sleep(0.05)
            assert app[srv.DESK_KEY].scene == "break"
        finally:
            await runner.cleanup()

    asyncio.run(_run_legacy())

    # 3. Race-free TLS context creation under active truststore.inject_into_ssl()
    tls_id = ensure_hub_tls_identity(secure_dir / "tls")
    try:
        import truststore  # type: ignore

        truststore.inject_into_ssl()
        injected_cls = ssl.SSLContext
    except Exception:
        injected_cls = ssl.SSLContext

    def _build_pair(_idx: int) -> tuple[ssl.SSLContext, ssl.SSLContext]:
        srv_ctx = tls_id.build_ssl_context()
        cli_ctx = build_local_client_ssl_context(tls_id.cert_path)
        return srv_ctx, cli_ctx

    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        results = list(pool.map(_build_pair, range(12)))
    assert len(results) == 12
    for s_ctx, c_ctx in results:
        assert s_ctx.minimum_version == ssl.TLSVersion.TLSv1_2
        assert c_ctx.minimum_version == ssl.TLSVersion.TLSv1_2
        assert c_ctx.verify_mode == ssl.CERT_REQUIRED
        assert c_ctx.check_hostname is True
    # Global ssl.SSLContext was never mutated/removed during concurrent calls
    assert ssl.SSLContext is injected_cls
