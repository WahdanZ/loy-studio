"""
Who may call the hub: loopback vs Wi-Fi clients, the request guard middleware, and the phone password/session routes.
"""
import asyncio
import hmac
from typing import Awaitable, Callable, Optional

from aiohttp import web

from app.paths import LAN_AUTH_FILE
from app.security import LanAuthStore, LoginRateLimiter, host_allowed, same_origin

LAN_AUTH = LanAuthStore(LAN_AUTH_FILE)
LOGIN_LIMITER = LoginRateLimiter()


def _is_loopback_req(req: web.Request) -> bool:
    peer = req.remote or ""
    return peer in ("127.0.0.1", "::1", "::ffff:127.0.0.1") or peer.startswith("127.")


def _req_token(req: web.Request) -> str:
    tok = req.headers.get("X-LOY-Token") or req.cookies.get("loy_session") or ""
    # Query-string tokens leak into logs/history; only accept them for the WebSocket upgrade,
    # where browsers cannot set custom headers.
    if not tok and req.path == "/ws":
        tok = req.query.get("token", "")
    return tok


def _is_lan_authenticated(req: web.Request) -> bool:
    if _is_loopback_req(req):
        return True
    return LAN_AUTH.validate_session(_req_token(req))


# Paths a phone on Wi-Fi may never call, even when signed in: they change who can access
# the Mac or replace the app itself.
LOOPBACK_ONLY_PREFIXES = (
    "/api/display/repair",
    "/api/desk/admin/",  # Desk OS settings: approving displays, scenes, deck buttons that run on the Mac
    "/api/auth/set_password",
    "/api/auth/sessions",
    "/api/update/",
)
PUBLIC_PATHS = ("/", "/api/auth/status", "/api/auth/login", "/api/auth/logout")
_MUTATING_METHODS = ("POST", "PUT", "PATCH", "DELETE")


@web.middleware
async def local_auth_middleware(req: web.Request, handler):
    """
    Request guard for every endpoint:
      1. Host allowlist (blocks DNS-rebinding from malicious websites).
      2. Origin must match Host when a browser sends one (blocks CSRF / cross-site WebSocket).
      3. Mutating requests with a body must be JSON (forces a CORS preflight for browsers).
      4. Embedded loopback WebView listener isolation (exact Host, CSRF, per-launch secret,
         no Desk WS/pairing bypass when LAN TLS is active).
      5. Loopback-only paths (password, sessions, updater) are refused from the LAN.
      6. Non-loopback clients need a valid per-device session token.
    """
    if not host_allowed(req.host):
        return web.json_response({"error": "Forbidden host"}, status=403)
    origin = req.headers.get("Origin")
    if origin is not None and not same_origin(origin, req.host):
        return web.json_response({"error": "Cross-origin request blocked"}, status=403)
    if req.headers.get("Sec-Fetch-Site", "").lower() == "cross-site":
        return web.json_response({"error": "Cross-site request blocked"}, status=403)
    if req.method in _MUTATING_METHODS and req.body_exists and req.content_type != "application/json":
        return web.json_response({"error": "Content-Type must be application/json"}, status=415)

    loopback = _is_loopback_req(req)

    # Embedded desktop WebView loopback listener hardening:
    # strictly isolated to 127.0.0.1:<ui_port>, requires per-launch HttpOnly SameSite=Strict
    # session cookie for API/WS access, and blocks Desk display pairing/WS endpoints so it can
    # never bypass P1 TLS/WSS policies.
    wv_cfg = req.app.get(WEBVIEW_LOOPBACK_KEY)
    if wv_cfg is not None:
        sock = req.transport.get_extra_info("sockname") if req.transport is not None else None
        local_port = sock[1] if isinstance(sock, tuple) and len(sock) >= 2 else None
        ui_port = int(wv_cfg.get("port") or 0)
        if ui_port and local_port == ui_port:
            expected_host = f"127.0.0.1:{ui_port}"
            if not loopback or req.host != expected_host:
                return web.json_response({"error": "Forbidden host on embedded UI listener"}, status=403)
            if origin is not None and origin != f"http://{expected_host}":
                return web.json_response({"error": "Cross-origin request blocked on embedded UI listener"}, status=403)
            if req.path in ("/display", "/api/desk/ws", "/api/desk/join") or req.path.startswith("/api/desk/join/"):
                return web.json_response(
                    {"error": "Desk display and pairing endpoints require TLS on the main hub port"},
                    status=403,
                )
            expected_tok = str(wv_cfg.get("token") or "")
            boot_tok = req.query.get("_loy_ui_boot", "")
            if req.method == "GET" and req.path == "/" and boot_tok:
                if expected_tok and hmac.compare_digest(boot_tok, expected_tok) and not wv_cfg.get("boot_consumed"):
                    wv_cfg["boot_consumed"] = True
                    resp = web.HTTPFound("/")
                    resp.set_cookie(
                        "loy_ui_token",
                        expected_tok,
                        httponly=True,
                        samesite="Strict",
                        path="/",
                    )
                    return resp
                return web.json_response({"error": "Invalid or already used desktop UI bootstrap token"}, status=403)
            if req.path.startswith("/api/") or req.path == "/ws":
                presented = req.cookies.get("loy_ui_token") or req.headers.get("X-LOY-UI-Token") or ""
                if not expected_tok or not hmac.compare_digest(presented, expected_tok):
                    return web.json_response({"error": "Embedded desktop session token required"}, status=401)
    if not loopback and req.path.startswith(LOOPBACK_ONLY_PREFIXES):
        return web.json_response(
            {"error": "This action is only available on the Mac running LOY Studio."}, status=403
        )
    if (
        loopback
        or req.path in PUBLIC_PATHS
        or req.path.startswith("/static/")
        or req.path.startswith("/gifs/")
        or req.path.startswith("/user_gifs/")
        or req.path.startswith("/api/hw_clock_preview/")
        # Desk OS displays: approval on the Mac + a per-display token, not the Wi-Fi password.
        or req.path in ("/display", "/api/desk/ws", "/api/desk/join")
        or req.path.startswith("/api/desk/join/")
    ):
        return await handler(req)

    if not _is_lan_authenticated(req):
        return web.json_response(
            {"error": "Password required to access LOY Studio over Wi-Fi.", "auth_required": True},
            status=401,
        )
    return await handler(req)


async def handle_auth_status(req: web.Request) -> web.Response:
    pwd_set = LAN_AUTH.password_set
    return web.json_response({
        "authenticated": _is_lan_authenticated(req),
        "is_local": _is_loopback_req(req),
        "password_enabled": pwd_set,
        "password_set": pwd_set,
        "setup_required": not pwd_set,
        "is_default_password": False,
    })


async def handle_auth_login(req: web.Request) -> web.Response:
    ip = req.remote or "?"
    wait = LOGIN_LIMITER.retry_after(ip)
    if wait > 0:
        return web.json_response(
            {"error": f"Too many attempts. Try again in {int(wait) + 1}s."},
            status=429,
            headers={"Retry-After": str(int(wait) + 1)},
        )
    if not LAN_AUTH.password_set:
        return web.json_response(
            {
                "error": "Phone access is locked. Set a Wi-Fi password on your Mac first (Device → Phone Access).",
                "setup_required": True,
            },
            status=403,
        )
    try:
        body = await req.json()
    except Exception:
        body = {}
    password = str(body.get("password", ""))
    # PBKDF2 is deliberately slow: keep it off the event loop
    ok = await asyncio.to_thread(LAN_AUTH.verify_password, password)
    if not ok:
        LOGIN_LIMITER.record_failure(ip)
        return web.json_response({"error": "Incorrect password"}, status=401)
    LOGIN_LIMITER.record_success(ip)
    token = LAN_AUTH.create_session(ip, req.headers.get("User-Agent", ""))
    resp = web.json_response({"ok": True, "token": token})
    resp.set_cookie("loy_session", token, httponly=True, samesite="Strict", max_age=86400 * 30)
    return resp


async def handle_auth_set_password(req: web.Request) -> web.Response:
    """Loopback-only (enforced by middleware). Empty password = lock phone access."""
    body = await req.json()
    new_pwd = str(body.get("password", "")).strip()
    try:
        await asyncio.to_thread(LAN_AUTH.set_password, new_pwd)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    # Every phone session was revoked: disconnect their live WebSockets too
    if _on_password_changed is not None:
        await _on_password_changed()
    return web.json_response({"ok": True, "password_enabled": LAN_AUTH.password_set})


async def handle_auth_sessions(req: web.Request) -> web.Response:
    """Loopback-only: list signed-in phones (GET) or revoke one (POST {"id": ...})."""
    if req.method == "POST":
        body = await req.json()
        ok = LAN_AUTH.revoke_session_id(str(body.get("id", "")))
        return web.json_response({"ok": ok, "sessions": LAN_AUTH.list_sessions()})
    return web.json_response({"sessions": LAN_AUTH.list_sessions()})


async def handle_auth_logout(req: web.Request) -> web.Response:
    tok = _req_token(req)
    if tok:
        LAN_AUTH.revoke_session(tok)
    resp = web.json_response({"ok": True})
    resp.del_cookie("loy_session")
    return resp


WEBVIEW_LOOPBACK_KEY = web.AppKey("webview_loopback", dict)


# Set by add_routes: the server closes the phones' live WebSockets after a password change.
_on_password_changed: Optional[Callable[[], Awaitable[None]]] = None


def add_routes(router: web.UrlDispatcher, *, on_password_changed: Callable[[], Awaitable[None]]) -> None:
    global _on_password_changed
    _on_password_changed = on_password_changed
    router.add_get("/api/auth/status", handle_auth_status)
    router.add_post("/api/auth/login", handle_auth_login)
    router.add_post("/api/auth/set_password", handle_auth_set_password)
    router.add_post("/api/auth/logout", handle_auth_logout)
    router.add_get("/api/auth/sessions", handle_auth_sessions)
    router.add_post("/api/auth/sessions", handle_auth_sessions)
