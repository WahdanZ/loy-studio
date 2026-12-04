"""
Mac-only /api/desk/admin/* routes for the opt-in local intelligence: audio capture sessions,
meeting notes and the contextual assistant.
"""
import asyncio

from aiohttp import web

from app.desk_admin import DESK_KEY


async def handle_desk_admin_audio_state(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"enabled": False})
    displays = [
        {"id": d["id"], "name": d.get("name", ""), "kind": d.get("kind", ""), "online": d["id"] in desk.conns}
        for d in desk.displays
    ]
    return web.json_response(desk.audio_engine.state_snapshot(connected_displays=displays))


async def handle_desk_admin_audio_start(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    data = await req.json() if req.can_read_body else {}
    session = await desk.audio_engine.start_session(
        consent=bool(data.get("consent", False)),
        source=str(data.get("source") or "mac_mic"),
        model_id=data.get("model_id"),
        language=str(data.get("language") or "auto"),
        processor_id=str(data.get("processor_id") or "mac_metal"),
        file_path=data.get("file_path"),
        title=data.get("title"),
    )
    return web.json_response({"ok": True, "session": session})


async def handle_desk_admin_audio_pause(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    return web.json_response({"ok": True, "session": await desk.audio_engine.pause_session()})


async def handle_desk_admin_audio_resume(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    return web.json_response({"ok": True, "session": await desk.audio_engine.resume_session()})


async def handle_desk_admin_audio_stop(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    session = await desk.audio_engine.stop_session()
    return web.json_response({"ok": True, "session": session})


async def handle_desk_admin_audio_cancel(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    await desk.audio_engine.cancel_session()
    return web.json_response({"ok": True})


async def handle_desk_admin_audio_bookmark(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    data = await req.json() if req.can_read_body else {}
    bm = await desk.audio_engine.add_bookmark(str(data.get("label") or "Bookmark"))
    return web.json_response({"ok": True, "bookmark": bm})


async def handle_desk_admin_audio_save(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    data = await req.json() if req.can_read_body else {}
    saved = await desk.audio_engine.save_active_session(title=data.get("title"))
    return web.json_response({"ok": True, "session": saved})


async def handle_desk_admin_audio_discard(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    await desk.audio_engine.discard_active_session()
    return web.json_response({"ok": True})


async def handle_desk_admin_audio_sessions(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"enabled": False, "sessions": []})
    q = req.query.get("q", "")
    return web.json_response({"enabled": True, "sessions": desk.audio_engine.store.list_sessions(query=q)})


async def handle_desk_admin_audio_session_get(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    sess = desk.audio_engine.store.get_session(req.match_info["id"])
    if not sess:
        return web.json_response({"error": "Session not found"}, status=404)
    return web.json_response({"ok": True, "session": sess})


async def handle_desk_admin_audio_session_export(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    fmt = req.query.get("format", "md")
    res = desk.audio_engine.store.export_session(req.match_info["id"], fmt=fmt)
    if not res:
        return web.json_response({"error": "Session not found"}, status=404)
    ctype, body = res
    return web.Response(text=body, headers={"Content-Type": ctype})


async def handle_desk_admin_audio_session_delete(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    deleted = desk.audio_engine.store.delete_session(req.match_info["id"])
    if not deleted:
        return web.json_response({"error": "Session not found"}, status=404)
    return web.json_response({"ok": True})


async def handle_desk_admin_audio_privacy(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    from app.audio_intelligence.store import AudioPrivacyPrefs
    data = await req.json() if req.can_read_body else {}
    cur = desk.audio_engine.store.get_privacy_prefs().to_dict()
    cur.update({k: v for k, v in data.items() if k in cur})
    saved = desk.audio_engine.store.save_privacy_prefs(AudioPrivacyPrefs.from_dict(cur))
    return web.json_response({"ok": True, "privacy": saved.to_dict()})


async def handle_desk_admin_meeting_models(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.meeting_intelligence_enabled or desk.meeting_pipeline is None:
        return web.json_response({"enabled": False, "available": False, "models": []})
    info = await asyncio.to_thread(desk.meeting_pipeline.list_local_models)
    return web.json_response({"enabled": True, **info})


async def handle_desk_admin_meeting_generate(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.meeting_intelligence_enabled or desk.meeting_pipeline is None:
        return web.json_response({"error": "Local Meeting Intelligence is disabled"}, status=400)
    sid = req.match_info["id"]
    data = await req.json() if req.can_read_body else {}
    try:
        art = await desk.meeting_pipeline.generate_for_session(sid, model_id=data.get("model_id"))
        return web.json_response({"ok": True, "artifact": art})
    except KeyError as exc:
        return web.json_response({"error": str(exc)}, status=404)
    except asyncio.CancelledError:
        return web.json_response({"ok": False, "cancelled": True}, status=499)


async def handle_desk_admin_meeting_cancel(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.meeting_intelligence_enabled or desk.meeting_pipeline is None:
        return web.json_response({"error": "Local Meeting Intelligence is disabled"}, status=400)
    cancelled = await desk.meeting_pipeline.cancel_generation(req.match_info["id"])
    return web.json_response({"ok": True, "cancelled": cancelled})


async def handle_desk_admin_meeting_artifact_get(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    sid = req.match_info["id"]
    art = desk.audio_engine.store.get_meeting_artifact(sid)
    prog = desk.meeting_pipeline.generation_status(sid) if desk.meeting_pipeline else {"status": "disabled"}
    return web.json_response({"ok": True, "artifact": art, "progress": prog})


async def handle_desk_admin_meeting_artifact_update(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    sid = req.match_info["id"]
    data = await req.json() if req.can_read_body else {}
    art = desk.audio_engine.store.update_meeting_artifact(
        sid,
        executive_summary=data.get("executive_summary"),
        reviewed=data.get("reviewed"),
        decisions=data.get("decisions"),
    )
    if not art:
        return web.json_response({"error": "Meeting artifact not found"}, status=404)
    if desk.meeting_pipeline is not None and art.get("reviewed"):
        sess = desk.audio_engine.store.get_session(sid)
        if sess:
            await desk.broadcast_meeting_summary(desk.meeting_pipeline._build_personal_summary_event(sess, art))
    return web.json_response({"ok": True, "artifact": art})


async def handle_desk_admin_meeting_action_update(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    sid = req.match_info["id"]
    item_id = req.match_info["item_id"]
    data = await req.json() if req.can_read_body else {}
    updated = desk.audio_engine.store.update_action_item(
        sid,
        item_id,
        description=data.get("description") if "description" in data else None,
        owner=data.get("owner") if "owner" in data else ...,
        deadline=data.get("deadline") if "deadline" in data else ...,
        confirmed=data.get("confirmed") if "confirmed" in data else None,
        completed=data.get("completed") if "completed" in data else None,
    )
    if not updated:
        return web.json_response({"error": "Action item not found"}, status=404)
    return web.json_response({"ok": True, "action_item": updated})


async def handle_desk_admin_meeting_actions_export(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.audio_intelligence_enabled or desk.audio_engine is None:
        return web.json_response({"error": "Local Audio Intelligence is disabled"}, status=400)
    res = desk.audio_engine.store.export_confirmed_actions(req.match_info["id"], fmt=req.query.get("format", "md"))
    if not res:
        return web.json_response({"error": "Session or artifact not found"}, status=404)
    ctype, body = res
    return web.Response(text=body, headers={"Content-Type": ctype})


async def handle_desk_admin_meeting_ask(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.meeting_intelligence_enabled or desk.meeting_pipeline is None:
        return web.json_response({"error": "Local Meeting Intelligence is disabled"}, status=400)
    sid = req.match_info["id"]
    data = await req.json() if req.can_read_body else {}
    try:
        ans = await desk.meeting_pipeline.ask_meeting(
            sid,
            str(data.get("question") or ""),
            model_id=data.get("model_id"),
        )
        return web.json_response({"ok": True, **ans})
    except KeyError as exc:
        return web.json_response({"error": str(exc)}, status=404)


async def handle_desk_admin_assistant_state(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.assistant_enabled or desk.assistant is None:
        return web.json_response({"enabled": False})
    from app.assistant.models import ASSISTANT_CATALOG
    llm = (
        await asyncio.to_thread(desk.meeting_pipeline.list_local_models)
        if desk.meeting_pipeline is not None
        else {"available": False, "models": []}
    )
    return web.json_response({
        "enabled": True,
        "context_revision": desk.current_context_revision(),
        "catalog": [s.to_dict() for s in ASSISTANT_CATALOG.values()],
        "suggestions": desk.get_contextual_suggestions(None),
        "suggestions_enabled": bool(desk.suggestions and desk.suggestions.enabled),
        "llm": llm,
    })


async def handle_desk_admin_assistant_resolve(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.assistant_enabled or desk.assistant is None:
        return web.json_response({"error": "Contextual Assistant is disabled"}, status=400)
    data = await req.json() if req.can_read_body else {}
    resolved = await desk.assistant.resolve(
        str(data.get("utterance") or ""),
        selected_meeting_id=data.get("selected_meeting_id"),
        use_llm_fallback=bool(data.get("use_llm", True)),
        model_id=data.get("model_id"),
        actor_id="mac_local_admin",
    )
    return web.json_response({"ok": True, "intent": resolved.to_dict()})


async def handle_desk_admin_assistant_execute(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.assistant_enabled or desk.assistant is None:
        return web.json_response({"error": "Contextual Assistant is disabled"}, status=400)
    data = await req.json() if req.can_read_body else {}
    res = await desk.assistant.execute(
        intent_id=str(data.get("intent_id") or ""),
        params=data.get("params") if isinstance(data.get("params"), dict) else {},
        display=None,
        request_id=str(data.get("request_id") or ""),
        context_revision=int(data.get("context_revision") or 0),
        confirmed=bool(data.get("confirmed", False)),
        confirmation_token=data.get("confirmation_token"),
        is_tls=True,
    )
    return web.json_response(res)


async def handle_desk_admin_assistant_suggestions_action(req: web.Request) -> web.Response:
    desk = req.app[DESK_KEY]
    if not desk.assistant_enabled or desk.suggestions is None:
        return web.json_response({"error": "Contextual Assistant is disabled"}, status=400)
    data = await req.json() if req.can_read_body else {}
    op = str(data.get("op") or "")
    sid = str(data.get("suggestion_id") or "")
    if op == "dismiss" and sid:
        desk.suggestions.dismiss(sid)
    elif op == "snooze" and sid:
        desk.suggestions.snooze(sid, minutes=int(data.get("minutes") or 30))
    elif op == "config":
        desk.suggestions.set_enabled(bool(data.get("enabled", True)))
    return web.json_response({"ok": True, "suggestions": desk.get_contextual_suggestions(None)})


# --- Saved meetings: always on, so meetings sent from a phone can be read without live recording ---

def _meetings_list_item(s: dict) -> dict:
    return {
        "id": s["session_id"],
        "title": s["title"],
        "source": s["source"],
        "startedAt": s["started_at_ms"],
        "durationMs": s["duration_ms"],
        "lines": s["segment_count"],
    }


async def handle_desk_admin_meetings(req: web.Request) -> web.Response:
    store = req.app[DESK_KEY].meeting_store()
    sessions = await asyncio.to_thread(store.list_sessions, req.query.get("q", ""), 200)
    return web.json_response({"meetings": [_meetings_list_item(s) for s in sessions]})


async def handle_desk_admin_meeting_export(req: web.Request) -> web.Response:
    fmt = req.query.get("format", "md")
    if fmt not in ("md", "txt"):
        return web.json_response({"error": "format must be md or txt"}, status=400)
    store = req.app[DESK_KEY].meeting_store()
    res = await asyncio.to_thread(store.export_session, req.match_info["id"], fmt)
    if not res:
        return web.json_response({"error": "Meeting not found"}, status=404)
    ctype, body = res
    headers = {"Content-Type": ctype}
    if req.query.get("download") == "1":
        headers["Content-Disposition"] = f'attachment; filename="meeting.{fmt}"'
    return web.Response(text=body, headers=headers)


async def handle_desk_admin_meeting_delete(req: web.Request) -> web.Response:
    store = req.app[DESK_KEY].meeting_store()
    if not await asyncio.to_thread(store.delete_session, req.match_info["id"]):
        return web.json_response({"error": "Meeting not found"}, status=404)
    return web.json_response({"ok": True})
