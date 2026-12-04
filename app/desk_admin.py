"""
Desk OS web plumbing: the app keys, request helpers and the Mac-only /api/desk/admin/* settings routes
(displays, notifications, developer workspaces, context, timeline, Deck Studio, pairing).
"""
import asyncio
import base64
import io
import ssl
import subprocess
import sys
from typing import Any, Callable, Dict

from aiohttp import web

from app.context import list_profiles
from app.desk_os import DeskOS
from app.lan import _detect_lan_ip
from app.security_core import HubTlsIdentity, PairingRateLimiter
from app.smart_features import get_macos_calendar_auth_status

DESK_KEY = web.AppKey("desk", DeskOS)
DESK_MDNS_KEY = web.AppKey("desk_mdns", subprocess.Popen)
DESK_PAIR_LIMITER_KEY = web.AppKey("desk_pair_limiter", PairingRateLimiter)
DESK_TLS_ID_KEY = web.AppKey("desk_tls_id", HubTlsIdentity)
DESK_TLS_CTX_KEY = web.AppKey("desk_tls_ctx", ssl.SSLContext)


def _desk(req: web.Request) -> DeskOS:
    return req.app[DESK_KEY]


async def _desk_json(req: web.Request) -> Dict[str, Any]:
    try:
        body = await req.json()
    except Exception:
        body = None
    return body if isinstance(body, dict) else {}


async def handle_desk_admin_state(req: web.Request) -> web.Response:
    cal = await asyncio.to_thread(get_macos_calendar_auth_status) if sys.platform == "darwin" else "n/a"
    tls_on = req.app.get(DESK_TLS_CTX_KEY) is not None
    scheme = "https" if tls_on else "http"
    desk = _desk(req)
    return web.json_response({**desk.public(), "calendarAccess": cal,
                              "tlsEnabled": tls_on,
                              "eventsEnabled": desk.events_enabled,
                              "contextEnabled": desk.context_enabled,
                              "devTasksEnabled": desk.dev_tasks_enabled,
                              "notificationsEnabled": desk.notifications_enabled,
                              "context": desk.context_engine.snapshot().to_dict() if desk.context_engine else None,
                              "lanUrl": f"{scheme}://{_detect_lan_ip()}:{_state().bound_port or 18420}/display"})


async def handle_desk_admin_notifications(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.notifications_enabled or desk.notification_engine is None:
        return web.json_response({"enabled": False, "items": [], "history": [], "unread_count": 0})
    include_hist = req.query.get("include_history", "1") != "0"
    snap = desk.notification_engine.inbox_snapshot(
        privacy_class="personal",
        scene=desk.scene,
        rule_now=desk.rule_now,
        destination_kind="desktop",
        include_history=include_hist,
        now_ms=int(desk.clock() * 1000),
    )
    return web.json_response({
        "enabled": True,
        "config": desk.notification_engine.router.config.to_dict(),
        **snap,
    })


async def handle_desk_admin_notifications_config(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.notifications_enabled or desk.notification_engine is None:
        return web.json_response({"error": "Notifications engine disabled"}, status=404)
    body = await _desk_json(req)
    if isinstance(body, dict):
        desk.notification_engine.router.config.update(body)
        if "retention_days" in body and desk.event_store is not None:
            desk.event_store.retention_days = desk.notification_engine.router.config.retention_days
    await desk.broadcast_notifications()
    return web.json_response({"ok": True, "config": desk.notification_engine.router.config.to_dict()})


async def handle_desk_admin_notification_source_dismiss(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.notifications_enabled or desk.notification_engine is None:
        return web.json_response({"error": "Notifications engine disabled"}, status=404)
    nid = req.match_info["id"]
    req_info, err = desk.notification_engine.request_source_dismiss(nid, now_ms=int(desk.clock() * 1000))
    if err is not None or req_info is None:
        return web.json_response({"error": err or "source_dismiss_failed"}, status=400)
    await desk._send(
        req_info["target_device_id"],
        {
            "type": "notification.source_dismiss_request",
            "v": 1,
            "notification_id": req_info["notification_id"],
            "package": req_info["package"],
            "source_key": req_info["source_key"],
        },
    )
    await desk.broadcast_notifications()
    return web.json_response({"ok": True, "pending": True, "notification_id": nid})


async def handle_desk_admin_dev_state(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.dev_tasks_enabled or desk.workspace_registry is None or desk.dev_runner is None:
        return web.json_response({"enabled": False, "workspaces": [], "runner": {"active": None, "running": False, "history": []}})
    ws, ambiguous = desk.workspace_registry.resolve_active()
    return web.json_response({
        "enabled": True,
        "workspaces": desk.workspace_registry.list_local(),
        "active_workspace_id": ws.workspace_id if ws else None,
        "ambiguous": ambiguous,
        "runner": desk.dev_runner.state_dict(),
        "trust_boundary_notice": "Running Flutter tests executes trusted local project code on your Mac (not a sandbox). Only trust workspaces you own.",
    })


async def handle_desk_admin_dev_register(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.dev_tasks_enabled or desk.workspace_registry is None:
        return web.json_response({"error": "Developer workspaces disabled"}, status=404)
    body = await _desk_json(req)
    try:
        rec = desk.workspace_registry.register(
            str(body.get("root_path") or ""),
            name=body.get("name"),
            workspace_id=body.get("workspace_id"),
            trusted=bool(body.get("trusted", False)),
            flutter_bin=body.get("flutter_bin"),
        )
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    await desk.broadcast_dev_update()
    await desk.broadcast_context_update()
    return web.json_response({"ok": True, "workspace": rec.to_local_dict()})


async def handle_desk_admin_dev_trust(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.dev_tasks_enabled or desk.workspace_registry is None:
        return web.json_response({"error": "Developer workspaces disabled"}, status=404)
    body = await _desk_json(req)
    try:
        trusted = bool(body.get("trusted", False))
        rec = desk.workspace_registry.set_trusted(req.match_info["id"], trusted)
    except KeyError:
        return web.json_response({"error": "Workspace not found"}, status=404)
    if not trusted and desk.dev_runner is not None and desk.dev_runner.is_running:
        cur = desk.dev_runner.current_snapshot()
        if cur is not None and cur.workspace_id == req.match_info["id"]:
            await desk.dev_runner.cancel_active()
    await desk.broadcast_dev_update()
    await desk.broadcast_context_update()
    return web.json_response({"ok": True, "workspace": rec.to_local_dict()})


async def handle_desk_admin_dev_select(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.dev_tasks_enabled or desk.workspace_registry is None:
        return web.json_response({"error": "Developer workspaces disabled"}, status=404)
    try:
        rec = desk.workspace_registry.select_active(req.match_info["id"])
    except KeyError:
        return web.json_response({"error": "Workspace not found"}, status=404)
    await desk.broadcast_dev_update()
    await desk.broadcast_context_update()
    return web.json_response({"ok": True, "workspace": rec.to_local_dict() if rec else None})


async def handle_desk_admin_dev_remove(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.dev_tasks_enabled or desk.workspace_registry is None:
        return web.json_response({"error": "Developer workspaces disabled"}, status=404)
    ok = desk.workspace_registry.remove(req.match_info["id"])
    if not ok:
        return web.json_response({"error": "Workspace not found"}, status=404)
    await desk.broadcast_dev_update()
    await desk.broadcast_context_update()
    return web.json_response({"ok": True})


async def handle_desk_admin_dev_cancel(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.dev_tasks_enabled or desk.dev_runner is None:
        return web.json_response({"error": "Developer workspaces disabled"}, status=404)
    snap = await desk.dev_runner.cancel_active()
    return web.json_response({"ok": snap is not None, "task": snap.to_dict() if snap else None})


async def handle_desk_admin_context(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.context_enabled or desk.context_engine is None:
        return web.json_response({"enabled": False, "profiles": list_profiles(), "connectedDisplays": len(desk.conns)})
    bundle = desk.context_engine.resolve_bundle()
    return web.json_response({
        "enabled": True,
        "context": bundle.context.to_dict(),
        "actions": [a.to_dict() for a in bundle.actions],
        "profiles": list_profiles(),
        "connectedDisplays": len(desk.conns),
    })


async def handle_desk_admin_context_override(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.context_enabled or desk.context_engine is None:
        return web.json_response({"error": "Context engine is disabled"}, status=404)
    body = await _desk_json(req)
    prof = body.get("profile")
    try:
        snap = desk.context_engine.set_manual_override(str(prof) if prof else None)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    return web.json_response({"ok": True, "context": snap.to_dict()})


async def handle_desk_admin_context_app(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.context_enabled or desk.context_engine is None:
        return web.json_response({"error": "Context engine is disabled"}, status=404)
    body = await _desk_json(req)
    bid = str(body.get("bundle_id") or "").strip()
    name = str(body.get("app_name") or bid).strip()
    if not bid:
        return web.json_response({"error": "bundle_id is required"}, status=400)
    snap = desk.context_engine.report_foreground_app(bid, name, immediate=True)
    if snap is not None:
        desk._on_context_changed(snap)
    return web.json_response({"ok": True, "context": desk.context_engine.snapshot().to_dict()})


async def handle_desk_admin_events_timeline(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.events_enabled or desk.event_store is None:
        return web.json_response({"enabled": False, "upcoming": [], "current": [], "completed": [], "notifications": []})
    cat = req.query.get("category") or None
    try:
        limit = max(1, min(int(req.query.get("limit", "100")), 300))
    except ValueError:
        limit = 100
    proj = desk.event_store.timeline_projection(
        privacy_class="personal",
        now_ms=int(desk.clock() * 1000),
        category=cat,
        limit=limit,
    )
    return web.json_response({"enabled": True, **proj})


async def handle_desk_admin_notification_action(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.events_enabled or desk.event_store is None:
        return web.json_response({"error": "Events engine is disabled"}, status=404)
    body = await _desk_json(req)
    action = str(body.get("action") or "").strip()
    if action not in ("acknowledged", "dismissed_loy", "dismissed_source"):
        return web.json_response({"error": "Invalid notification action"}, status=400)
    nid = req.match_info["id"]
    rec, st = desk.event_store.transition_notification(
        notification_id=nid,
        state=action,
        now_ms=int(desk.clock() * 1000),
    )
    desk._on_event_recorded(rec)
    return web.json_response({"ok": True, "notification": st, "seq": rec.seq})


async def handle_desk_admin_deck_studio_state(req: web.Request) -> web.Response:
    from app.desk_deck_studio import build_action_catalog
    desk = _desk(req)
    reg = desk.command_router.registry if desk.command_router is not None else None
    catalog = build_action_catalog(reg)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"enabled": False, "action_catalog": catalog})
    return web.json_response({"enabled": True, **desk.deck_studio.snapshot(catalog)})


async def handle_desk_admin_deck_studio_draft(req: web.Request) -> web.Response:
    from app.desk_deck_studio import build_action_catalog
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    body = await _desk_json(req)
    reg = desk.command_router.registry if desk.command_router is not None else None
    allowed = {a["action_id"] for a in build_action_catalog(reg)}
    ok, res = desk.deck_studio.save_draft(
        body.get("profiles") or {},
        allowed,
        base_revision=body.get("base_revision"),
    )
    status = 200 if ok else (409 if res.get("error") == "conflict" else 400)
    return web.json_response(res, status=status)


async def handle_desk_admin_deck_studio_duplicate(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    body = await _desk_json(req)
    ok, res = desk.deck_studio.duplicate_profile(
        str(body.get("source_id") or ""),
        str(body.get("new_id") or ""),
        str(body.get("new_name") or ""),
    )
    return web.json_response(res, status=200 if ok else 400)


async def handle_desk_admin_deck_studio_reset(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    return web.json_response(desk.deck_studio.reset_defaults())


async def handle_desk_admin_deck_studio_publish(req: web.Request) -> web.Response:
    from app.desk_deck_studio import build_action_catalog
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    body = await _desk_json(req)
    reg = desk.command_router.registry if desk.command_router is not None else None
    allowed = {a["action_id"] for a in build_action_catalog(reg)}
    targets = body.get("device_ids")
    if not isinstance(targets, list) or not targets:
        targets = [d["id"] for d in desk.displays]
    online = set(desk.conns.keys())
    ok, res = desk.deck_studio.publish(
        allowed,
        target_device_ids=[str(t) for t in targets],
        online_device_ids=online,
        base_revision=body.get("base_revision"),
    )
    if not ok:
        return web.json_response(res, status=409 if res.get("error") == "conflict" else 400)
    for did in targets:
        if did in online:
            await desk.push_deck_layout_to_device(str(did))
    return web.json_response(res)


async def handle_desk_admin_deck_studio_rollback(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    targets = [d["id"] for d in desk.displays]
    online = set(desk.conns.keys())
    ok, res = desk.deck_studio.rollback(targets, online)
    if not ok:
        return web.json_response(res, status=400)
    for did in targets:
        if did in online:
            await desk.push_deck_layout_to_device(str(did))
    return web.json_response(res)


async def handle_desk_admin_deck_studio_device(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    did = req.match_info["id"]
    body = await _desk_json(req)
    ok, res = desk.deck_studio.set_device_config(
        did,
        display_role=body.get("display_role"),
        orientation=body.get("orientation"),
        layout_mode=body.get("layout_mode"),
        placement=body.get("placement"),
        assigned_profiles=body.get("assigned_profiles"),
    )
    return web.json_response(res, status=200 if ok else 400)


async def handle_desk_admin_deck_studio_export(req: web.Request) -> web.Response:
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    return web.json_response(desk.deck_studio.export_config())


async def handle_desk_admin_deck_studio_import(req: web.Request) -> web.Response:
    from app.desk_deck_studio import build_action_catalog
    desk = _desk(req)
    if not desk.deck_studio_enabled or desk.deck_studio is None:
        return web.json_response({"error": "Deck Studio disabled"}, status=404)
    body = await _desk_json(req)
    reg = desk.command_router.registry if desk.command_router is not None else None
    allowed = {a["action_id"] for a in build_action_catalog(reg)}
    ok, res = desk.deck_studio.import_config(body, allowed)
    return web.json_response(res, status=200 if ok else 400)


async def handle_desk_admin_integrations(req: web.Request) -> web.Response:
    from app.desk_deck_studio import integration_health_snapshot
    desk = _desk(req)
    led_connected = bool(getattr(_state(), "connected", False))
    return web.json_response({"integrations": integration_health_snapshot(desk, led_connected=led_connected)})


async def handle_desk_admin_automations_simulate(req: web.Request) -> web.Response:
    """Safe dry-run evaluation of desk rules against simulated signals (never mutates live desk state)."""
    from app.desk_rules import RULES, active_rule
    body = await _desk_json(req)
    desk = _desk(req)
    app_name = str(body.get("app") or "")
    hour = int(body.get("hour", 14))
    is_coding = any(k in app_name.lower() for k in ("studio", "code", "xcode", "cursor", "terminal", "iterm", "intellij"))
    sim_signals = {
        "macMeeting": {"title": "Simulated Meeting"} if bool(body.get("meeting", False)) else None,
        "inCall": bool(body.get("in_call", False)),
        "idleSeconds": int(body.get("idle", 0)),
        "minuteOfDay": max(0, min(1439, hour * 60)),
        "isCoding": is_coding,
        "frontApp": app_name,
    }
    sim_settings = {**desk.rules_settings, "enabled": True}
    hit = active_rule(sim_signals, sim_settings)
    matched, reason = hit if hit is not None else (None, None)
    return web.json_response({
        "simulated": True,
        "matched_rule": matched["id"] if matched else None,
        "scene": matched["scene"] if matched else None,
        "reason": reason or "No rule matched simulated inputs",
        "priority_order": [r["id"] for r in sorted(RULES, key=lambda x: x["priority"], reverse=True)],
    })


async def handle_desk_admin_pause(req: web.Request) -> web.Response:
    desk = _desk(req)
    body = await _desk_json(req)
    if desk.deck_studio is not None:
        res = desk.deck_studio.set_pause_flags(
            automation_paused=body.get("automation_paused"),
            notifications_paused=body.get("notifications_paused"),
        )
    else:
        res = {
            "automation_paused": bool(body.get("automation_paused", False)),
            "notifications_paused": bool(body.get("notifications_paused", False)),
        }
    if body.get("automation_paused") is not None:
        desk.rules_settings["enabled"] = not bool(body["automation_paused"])
    return web.json_response({"ok": True, **res})


async def handle_desk_admin_layout(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        await _desk(req).set_layout(req.match_info["id"], str(body.get("scene", "")), body.get("items"))
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_alerts(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        await _desk(req).set_display_alerts(req.match_info["id"], bool(body.get("on")))
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_captions(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        await _desk(req).set_display_captions(req.match_info["id"], bool(body.get("on")))
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_slideshow(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        await _desk(req).set_display_slideshow(req.match_info["id"], body.get("seconds", 0))
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_role(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        await _desk(req).set_display_role(req.match_info["id"], str(body.get("role", "")))
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_scopes(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        await _desk(req).set_display_scopes(req.match_info["id"], body.get("scopes"))
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_rotate_token(req: web.Request) -> web.Response:
    try:
        new_token = await _desk(req).rotate_display_token(req.match_info["id"])
    except KeyError:
        return web.json_response({"error": "No such display"}, status=404)
    return web.json_response({"ok": True, "token": new_token})


async def handle_desk_admin_pairing_qr(req: web.Request) -> web.Response:
    try:
        payload = _desk(req).pairing_qr_payload(_detect_lan_ip(), _state().bound_port or 18420)
    except RuntimeError as exc:
        return web.json_response({"error": str(exc)}, status=409)
    try:
        import qrcode  # type: ignore

        qr = qrcode.QRCode(border=2, box_size=6)
        qr.add_data(str(payload["uri"]))
        qr.make(fit=True)
        img = qr.make_image(fill_color="black", back_color="white")
        buf = io.BytesIO()
        img.save(buf, format="PNG")
        payload = {**payload, "qrDataUrl": "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode("ascii")}
    except Exception:
        pass
    return web.json_response(payload)


async def handle_desk_admin_rules(req: web.Request) -> web.Response:
    try:
        await _desk(req).update_rules(await _desk_json(req))
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    return web.json_response(_desk(req).public())


async def handle_desk_admin_join(req: web.Request) -> web.Response:
    body = await _desk_json(req)
    try:
        _desk(req).answer_join(req.match_info["id"], bool(body.get("allow")))
    except KeyError:
        return web.json_response({"error": "This request expired. Ask the display to try again."}, status=404)
    await _desk(req).broadcast_state()
    return web.json_response(_desk(req).public())


async def handle_desk_admin_remove(req: web.Request) -> web.Response:
    await _desk(req).remove_display(req.match_info["id"])
    return web.json_response(_desk(req).public())


# Set by the server (bind): returns the server's current ControllerState. Read at call time,
# so a test that swaps the server's state is seen here too.
_state_fn: Callable[[], Any] = lambda: None


def _state() -> Any:
    return _state_fn()


def bind(*, get_state: Callable[[], Any]) -> None:
    global _state_fn
    _state_fn = get_state
