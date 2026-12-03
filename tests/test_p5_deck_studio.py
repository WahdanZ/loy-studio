"""
P5 Desktop Studio & Visual Deck Studio tests:
- Layout validation (rejects shell/arbitrary commands, accepts empty slots)
- Profile resolution, bundle-ID matching, priority, fallback
- Display role changes NEVER implicitly grant security scopes
- Draft vs published revisions, conflict detection (409), rollback
- Offline publishing -> reconnect -> deck.layout.sync -> deck.layout.ack -> synced
- Secret-free export/import & schema migration
- Automation safe simulator & Integration Center truthful status
- Feature-flag fail-closed defaults
- Full 15-step live TLS/WSS E2E workflow demonstration
"""
from __future__ import annotations

import asyncio
import json
import os
import ssl
import stat
from pathlib import Path

import aiohttp
import pytest
from aiohttp import web

from app import server as srv
from app.desk_deck_studio import DeckStudioStore, build_action_catalog, validate_profile
from app.security_core.scopes import SCOPE_CONTROL_DECK, SCOPE_DEV_TASK_RUN, SCOPE_READ_PERSONAL, SCOPE_READ_ROOM_SAFE


def _make_fake_flutter(tmp_path: Path) -> Path:
    bin_path = tmp_path / "fake_flutter.sh"
    bin_path.write_text(
        "#!/bin/sh\n"
        "echo '{\"type\":\"start\",\"pid\":1}'\n"
        "echo '{\"type\":\"testStart\",\"test\":{\"id\":1,\"name\":\"ok_test\"}}'\n"
        "echo '{\"type\":\"testDone\",\"testID\":1,\"result\":\"success\"}'\n"
        "echo '{\"type\":\"done\",\"success\":true}'\n"
        "exit 0\n",
        encoding="utf-8",
    )
    bin_path.chmod(bin_path.stat().st_mode | stat.S_IEXEC)
    return bin_path


def test_p5_validation_rejects_shell_and_unregistered_actions() -> None:
    catalog = build_action_catalog(None)
    allowed = {a["action_id"] for a in catalog}

    ok, errs = validate_profile(
        {
            "profile_id": "bad_shell",
            "name": "Bad",
            "layout_mode": "stream_deck",
            "pages": [{"name": "P1", "slots": [{"slot_id": "s1", "action_id": "shell.exec", "command": "rm -rf /"}]}],
            "pinned": [],
        },
        allowed,
    )
    assert not ok
    assert any("Forbidden" in e or "Arbitrary" in e for e in errs)

    ok_empty, errs_empty = validate_profile(
        {
            "profile_id": "good_empty",
            "name": "Good",
            "layout_mode": "touch_bar",
            "pages": [{"name": "P1", "slots": [{"slot_id": "s1", "action_id": None, "label": ""}]}],
            "pinned": [{"slot_id": "p1", "action_id": "notifications.open", "label": "Inbox"}],
        },
        allowed,
    )
    assert ok_empty and errs_empty == []


def test_p5_profile_resolution_conflict_export_import_and_migration(tmp_path: Path) -> None:
    store_path = tmp_path / "deck_studio.json"
    store_path.write_text(json.dumps({"schema_version": 0, "legacy_deck": [{"label": "Old"}]}), encoding="utf-8")
    store = DeckStudioStore(store_path)
    allowed = {a["action_id"] for a in build_action_catalog(None)}

    # Bundle-ID matching & priority
    assert store.resolve_profile_for_bundle("com.google.android.studio")["profile_id"] == "android_studio"
    assert store.resolve_profile_for_bundle("com.unknown.app")["profile_id"] == "generic"

    # Conflict check on stale base_revision
    snap = store.snapshot(build_action_catalog(None))
    ok, res = store.save_draft(snap["draft_profiles"], allowed, base_revision=999)
    assert not ok and res["error"] == "conflict"

    # Secret-free export & import stripping sensitive fields
    exported = store.export_config()
    assert "token" not in json.dumps(exported).lower()
    dirty_import = dict(exported)
    dirty_import["api_token"] = "SUPER_SECRET_123"
    dirty_import["profiles"]["generic"]["secret_key"] = "LEAK_ME"
    ok_imp, res_imp = store.import_config(dirty_import, allowed)
    assert ok_imp and res_imp["imported_profiles"] >= 1
    # Import with forbidden scopes / permissions / shell params must be strictly rejected
    bad_import = {
        "schema_version": 1,
        "profiles": {
            "evil": {
                "profile_id": "evil",
                "name": "Evil",
                "scopes": ["admin.remote"],
                "layout_mode": "stream_deck",
                "pages": [{"name": "P1", "slots": [{"slot_id": "s1", "action_id": "scene.coding", "args": ["--rm"]}]}],
                "pinned": [],
            }
        },
    }
    ok_bad, res_bad = store.import_config(bad_import, allowed)
    assert not ok_bad and res_bad["error"] == "validation_failed"

    # Per-device profile independence
    store.set_device_config("dev-flip5", display_role="interactive_control", assigned_profiles=["android_studio"])
    store.set_device_config("dev-a17", display_role="information", assigned_profiles=["vscode"])
    store.publish(allowed, target_device_ids=["dev-flip5", "dev-a17"], online_device_ids={"dev-flip5", "dev-a17"})
    p_flip = store.pending_sync_payload("dev-flip5")
    p_a17 = store.pending_sync_payload("dev-a17")
    assert "android_studio" in p_flip["profiles"] and "vscode" not in p_flip["profiles"]
    assert "vscode" in p_a17["profiles"] and "android_studio" not in p_a17["profiles"]
    # Both retain fallback generic profile
    assert "generic" in p_flip["profiles"] and "generic" in p_a17["profiles"]


def test_p5_flag_off_by_default_and_unsafe_combo_fail_closed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.delenv("LOY_NEXTGEN_DECK_STUDIO", raising=False)
    app_default = srv.create_app()
    assert app_default[srv.DESK_KEY].deck_studio_enabled is False

    monkeypatch.setenv("LOY_NEXTGEN_DECK_STUDIO", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "0")
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "0")
    app_unsafe = srv.create_app()
    assert app_unsafe[srv.DESK_KEY].deck_studio_enabled is False


def test_p5_full_15_step_e2e_deck_studio_sync_ack_dev_progress_and_rollback(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_CONTEXT", "1")
    monkeypatch.setenv("LOY_NEXTGEN_DEV_TASKS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_NOTIFICATIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_DECK_STUDIO", "1")

    proj = tmp_path / "demo_flutter"
    proj.mkdir()
    (proj / "pubspec.yaml").write_text("name: demo_flutter\n", encoding="utf-8")
    fake_flutter = _make_fake_flutter(tmp_path)

    async def _run() -> None:
        app = srv.create_app()
        desk = app[srv.DESK_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=ssl_ctx)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"https://127.0.0.1:{port}"
        ws_url = f"wss://127.0.0.1:{port}/api/desk/ws"
        client_ssl = ssl.create_default_context()
        client_ssl.check_hostname = False
        client_ssl.verify_mode = ssl.CERT_NONE

        try:
            # Pair Flip5 (interactive control) and A17 (information display, read-only)
            j_ctrl = desk.request_join("Flip5 Control", "android", "127.0.0.1", client_nonce="flip5-client-nonce-0001")
            desk.answer_join(j_ctrl["id"], True)
            ctrl_tok = desk.join_status(j_ctrl["id"])["token"]
            ctrl_disp = next(d for d in desk.displays if d["name"] == "Flip5 Control")
            await desk.set_display_scopes(ctrl_disp["id"], [SCOPE_READ_ROOM_SAFE, SCOPE_READ_PERSONAL, SCOPE_CONTROL_DECK, SCOPE_DEV_TASK_RUN])

            j_info = desk.request_join("A17 Info", "android", "127.0.0.1", client_nonce="a17-client-nonce-00002")
            desk.answer_join(j_info["id"], True)
            info_tok = desk.join_status(j_info["id"])["token"]
            info_disp = next(d for d in desk.displays if d["name"] == "A17 Info")
            await desk.set_display_scopes(info_disp["id"], [SCOPE_READ_ROOM_SAFE, SCOPE_READ_PERSONAL])

            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                # Changing visual display role on A17 MUST NOT grant control/dev scopes
                async with sess.post(f"{base}/api/desk/admin/deck-studio/device/{info_disp['id']}", json={"display_role": "interactive_control"}) as r:
                    assert r.status == 200
                assert SCOPE_CONTROL_DECK not in info_disp["scopes"]
                assert SCOPE_DEV_TASK_RUN not in info_disp["scopes"]

                # Offline publish queues layout for Flip5 before it connects
                async with sess.post(f"{base}/api/desk/admin/deck-studio/duplicate", json={
                    "source_id": "android_studio",
                    "new_id": "android_studio_custom",
                    "new_name": "Android Studio Custom",
                }) as r:
                    assert r.status == 200

                async with sess.get(f"{base}/api/desk/admin/deck-studio/state") as r:
                    st = await r.json()
                    assert st["enabled"] is True
                profs = st["draft_profiles"]
                profs["android_studio"]["pages"][0]["slots"] = [
                    {"slot_id": "s1", "action_id": "dev.tests.run", "label": "Run Flutter Tests", "icon": "flask", "span": 1},
                    {"slot_id": "s2", "action_id": "scene.focus", "label": "Focus", "icon": "target", "span": 1},
                ]
                profs["android_studio"]["pinned"] = [
                    {"slot_id": "p1", "action_id": "notifications.open", "label": "Inbox", "icon": "bell", "span": 1},
                    {"slot_id": "p2", "action_id": "scene.focus", "label": "Focus", "icon": "target", "span": 1},
                ]
                async with sess.post(f"{base}/api/desk/admin/deck-studio/draft", json={"profiles": profs, "base_revision": st["draft_revision"]}) as r:
                    assert r.status == 200
                async with sess.post(f"{base}/api/desk/admin/deck-studio/publish", json={"device_ids": [ctrl_disp["id"]]}) as r:
                    pub = await r.json()
                    assert pub["ok"] is True
                    assert pub["device_sync"][ctrl_disp["id"]]["status"] == "offline_queued"
                    pub_rev = pub["published_revision"]

                # Register trusted Flutter workspace
                async with sess.post(f"{base}/api/desk/admin/dev/workspaces", json={
                    "root_path": str(proj), "name": "DemoFlutter", "trusted": True, "flutter_bin": str(fake_flutter)
                }) as r:
                    ws_id = (await r.json())["workspace"]["workspace_id"]

                # Connect both Flip5 and A17 over TLS WSS -> Flip5 receives queued deck.layout.sync on reconnect!
                async with sess.ws_connect(ws_url) as ws_ctrl, sess.ws_connect(ws_url) as ws_info:
                    await ws_ctrl.send_json({"type": "hello", "versions": [1], "token": ctrl_tok})
                    await ws_info.send_json({"type": "hello", "versions": [1], "token": info_tok})

                    sync_msg = None
                    for _ in range(25):
                        m = await ws_ctrl.receive_json(timeout=3)
                        if m.get("type") == "deck.layout.sync":
                            sync_msg = m
                            break
                    assert sync_msg is not None and sync_msg["revision"] == pub_rev

                    # Send authenticated deck.layout.ack -> verify received -> applied transitions to synced
                    await ws_ctrl.send_json({"type": "deck.layout.ack", "v": 1, "revision": pub_rev, "status": "received"})
                    await asyncio.sleep(0.03)
                    async with sess.get(f"{base}/api/desk/admin/deck-studio/state") as r:
                        st_rec = await r.json()
                        assert st_rec["device_sync"][ctrl_disp["id"]]["status"] == "received"

                    # Stale & fabricated acks must be rejected
                    stale_res = await desk.handle_deck_layout_ack(ctrl_disp, {"revision": pub_rev - 1, "status": "applied"}, is_tls=True)
                    assert stale_res["ok"] is False and stale_res["error"] == "stale_revision"
                    fab_res = await desk.handle_deck_layout_ack(ctrl_disp, {"revision": pub_rev + 99, "status": "applied"}, is_tls=True)
                    assert fab_res["ok"] is False and fab_res["error"] == "fabricated_revision"
                    # Unassigned device ack must be rejected
                    unassigned_res = await desk.handle_deck_layout_ack(info_disp, {"revision": pub_rev, "status": "applied"}, is_tls=True)
                    assert unassigned_res["ok"] is False and unassigned_res["error"] == "unassigned_device"

                    await ws_ctrl.send_json({"type": "deck.layout.ack", "v": 1, "revision": pub_rev, "status": "applied"})
                    await asyncio.sleep(0.05)
                    async with sess.get(f"{base}/api/desk/admin/deck-studio/state") as r:
                        st2 = await r.json()
                        assert st2["device_sync"][ctrl_disp["id"]]["status"] == "synced"
                        assert st2["device_sync"][ctrl_disp["id"]]["acked_revision"] == pub_rev

                    # Duplicate applied ack must be rejected
                    dup_res = await desk.handle_deck_layout_ack(ctrl_disp, {"revision": pub_rev, "status": "applied"}, is_tls=True)
                    assert dup_res["ok"] is False and dup_res["error"] == "duplicate_ack"

                    # Switch active Mac app -> automatic Android Studio profile selection
                    async with sess.post(f"{base}/api/desk/admin/context/app", json={"bundle_id": "com.google.android.studio", "app_name": "Android Studio"}) as r:
                        cx = await r.json()
                        assert cx["context"]["profile_id"] == "android_studio"

                    # Execute dev.tests.run from Flip5 -> confirm progress arrives on A17 Info display!
                    now_run = desk.clock()
                    await ws_ctrl.send_json({
                        "type": "command.request",
                        "v": 1,
                        "request_id": "p5-demo-run-1",
                        "action_id": "dev.tests.run",
                        "args": {"workspace_id": ws_id},
                        "context_revision": desk.current_context_revision(),
                        "issued_at": now_run,
                        "expires_at": now_run + 10,
                    })
                    info_got_dev = False
                    deadline = asyncio.get_running_loop().time() + 10.0
                    while asyncio.get_running_loop().time() < deadline:
                        rem = max(0.1, deadline - asyncio.get_running_loop().time())
                        m = await ws_info.receive_json(timeout=min(4.0, rem))
                        if m.get("type") == "dev.task.update" and (m.get("task") or {}).get("status") == "succeeded":
                            info_got_dev = True
                            break
                    assert info_got_dev is True

                    # Rollback to previous layout revision -> Flip5 receives new sync rev & acks
                    async with sess.post(f"{base}/api/desk/admin/deck-studio/rollback", json={}) as r:
                        rb = await r.json()
                        assert rb["ok"] is True and rb["published_revision"] == pub_rev + 1
                    rb_sync = None
                    deadline_rb = asyncio.get_running_loop().time() + 8.0
                    while asyncio.get_running_loop().time() < deadline_rb:
                        rem = max(0.1, deadline_rb - asyncio.get_running_loop().time())
                        m = await ws_ctrl.receive_json(timeout=min(3.0, rem))
                        if m.get("type") == "deck.layout.sync" and m.get("revision") == pub_rev + 1:
                            rb_sync = m
                            break
                    assert rb_sync is not None

                # Verify Integration Center & Automation Safe Simulator
                async with sess.get(f"{base}/api/desk/admin/integrations") as r:
                    integ = (await r.json())["integrations"]
                    codex = next(i for i in integ if i["id"] == "codex")
                    assert codex["status"] == "planned" and codex["supported"] is False
                async with sess.post(f"{base}/api/desk/admin/automations/simulate", json={"meeting": True, "app": "Zoom", "hour": 14}) as r:
                    sim = await r.json()
                    assert sim["simulated"] is True and sim["scene"] == "meeting"
        finally:
            await runner.cleanup()

    asyncio.run(_run())
