"""Security regression tests for the embedded desktop WebView loopback listener."""
from __future__ import annotations

import asyncio
import secrets
from aiohttp import ClientSession, CookieJar, web

from app.server import WEBVIEW_LOOPBACK_KEY, create_app


def test_webview_loopback_listener_enforces_isolation_csrf_dns_rebinding_and_auth(monkeypatch, tmp_path):
    monkeypatch.setenv("LOY_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")

    async def _run():
        app = create_app()
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, host="127.0.0.1", port=0)
        await site.start()
        ui_port = site._server.sockets[0].getsockname()[1]
        token = secrets.token_urlsafe(32)
        app[WEBVIEW_LOOPBACK_KEY].update({"port": ui_port, "token": token, "boot_consumed": False})
        base = f"http://127.0.0.1:{ui_port}"

        try:
            async with ClientSession(cookie_jar=CookieJar(unsafe=True)) as session:
                # 1. Unauthenticated admin request on loopback UI port -> 401
                async with session.get(f"{base}/api/desk/admin/state") as r:
                    assert r.status == 401

                # 2. Unauthenticated Studio WebSocket /ws -> 401
                async with session.get(f"{base}/ws") as r:
                    assert r.status == 401

                # 3. Desk display / pairing endpoints are strictly isolated (403) even with valid token
                async with session.post(
                    f"{base}/api/desk/join",
                    json={"name": "Rogue", "kind": "android"},
                    headers={"X-LOY-UI-Token": token},
                ) as r:
                    assert r.status == 403
                async with session.get(f"{base}/api/desk/ws", headers={"X-LOY-UI-Token": token}) as r:
                    assert r.status == 403
                async with session.get(f"{base}/display", headers={"X-LOY-UI-Token": token}) as r:
                    assert r.status == 403

                # 4. DNS-rebinding / Host header mismatch -> 403
                async with session.get(
                    f"{base}/api/desk/admin/state",
                    headers={"Host": f"localhost:{ui_port}", "X-LOY-UI-Token": token},
                ) as r:
                    assert r.status == 403
                async with session.get(
                    f"{base}/api/desk/admin/state",
                    headers={"Host": "evil.example:18429", "X-LOY-UI-Token": token},
                ) as r:
                    assert r.status == 403

                # 5. Cross-origin / CSRF (Origin mismatch & Sec-Fetch-Site: cross-site) -> 403
                async with session.get(
                    f"{base}/api/desk/admin/state",
                    headers={"Origin": "http://evil.example", "X-LOY-UI-Token": token},
                ) as r:
                    assert r.status == 403
                async with session.get(
                    f"{base}/api/desk/admin/state",
                    headers={"Sec-Fetch-Site": "cross-site", "X-LOY-UI-Token": token},
                ) as r:
                    assert r.status == 403

                # 6. One-time bootstrap sets HttpOnly SameSite=Strict cookie and cannot be replayed
                async with session.get(f"{base}/?_loy_ui_boot={token}", allow_redirects=False) as r:
                    assert r.status == 302
                    set_cookie = r.headers.get("Set-Cookie", "")
                    assert "loy_ui_token=" in set_cookie
                    assert "HttpOnly" in set_cookie
                    assert "SameSite=Strict" in set_cookie

                # Replay of bootstrap token -> 403
                async with session.get(f"{base}/?_loy_ui_boot={token}", allow_redirects=False) as r:
                    assert r.status == 403

                # 7. Authenticated admin request using the HttpOnly cookie -> 200
                async with session.get(f"{base}/api/desk/admin/state") as r:
                    assert r.status == 200
        finally:
            await runner.cleanup()

    asyncio.run(_run())
