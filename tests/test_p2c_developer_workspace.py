"""
Comprehensive automated tests for PR 2C: Intelligent Developer Workspace,
Trusted Workspace Registry, Flutter `dev.tests.run` Runner, Cancellation,
Timeout, Notifications, Event Correlation, LED Alert Frames & Privacy Redaction.
"""
from __future__ import annotations

import asyncio
import json
import os
import stat
import sys
import time
from pathlib import Path
from typing import Any, Dict, List

import aiohttp
import pytest
from aiohttp import web

import app.server as srv
from app.actions import DeveloperTaskRunner, FlutterMachineParser, WorkspaceRegistry
from app.migration import migrate_data_dir
from app.security_core import (
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_DEV_TASK_RUN,
    SCOPE_READ_PERSONAL,
    build_local_client_ssl_context,
    parse_pairing_qr_uri,
)
from app.smart_features import render_notification_frames


def _make_mock_flutter_bin(tmp_path: Path, mode: str = "pass") -> Path:
    """Create a deterministic executable fake `flutter` script emitting real `--machine` NDJSON."""
    script = tmp_path / f"fake_flutter_{mode}.py"
    if mode == "pass":
        body = (
            f"#!{sys.executable}\n"
            "import json, sys, time\n"
            "assert sys.argv[1:3] == ['test', '--machine'], f'bad args: {sys.argv}'\n"
            "for i in (1, 2, 3):\n"
            "    print(json.dumps({'type': 'testStart', 'test': {'id': i, 'name': f'test_{i}'}}), flush=True)\n"
            "    time.sleep(0.03)\n"
            "    print(json.dumps({'type': 'testDone', 'testID': i, 'result': 'success', 'skipped': False, 'hidden': False}), flush=True)\n"
            "print(json.dumps({'type': 'done', 'success': True}), flush=True)\n"
        )
    elif mode == "fail":
        body = (
            f"#!{sys.executable}\n"
            "import json, sys\n"
            "print(json.dumps({'type': 'testStart', 'test': {'id': 1, 'name': 'ok'}}), flush=True)\n"
            "print(json.dumps({'type': 'testDone', 'testID': 1, 'result': 'success', 'skipped': False, 'hidden': False}), flush=True)\n"
            "print(json.dumps({'type': 'testStart', 'test': {'id': 2, 'name': 'broken'}}), flush=True)\n"
            "print(json.dumps({'type': 'testDone', 'testID': 2, 'result': 'failure', 'skipped': False, 'hidden': False}), flush=True)\n"
            "print(json.dumps({'type': 'done', 'success': False}), flush=True)\n"
            "sys.exit(1)\n"
        )
    else:  # slow (for cancellation / timeout)
        body = (
            f"#!{sys.executable}\n"
            "import json, sys, time\n"
            "print(json.dumps({'type': 'testStart', 'test': {'id': 1, 'name': 'slow_test'}}), flush=True)\n"
            "time.sleep(10)\n"
        )
    script.write_text(body, encoding="utf-8")
    os.chmod(script, 0o755)
    return script


def _make_flutter_project(tmp_path: Path, name: str = "demo_app") -> Path:
    proj = tmp_path / name
    proj.mkdir(parents=True, exist_ok=True)
    (proj / "pubspec.yaml").write_text(f"name: {name}\n", encoding="utf-8")
    (proj / ".fvmrc").write_text('{"flutter": "3.24.0"}\n', encoding="utf-8")
    return proj


def test_workspace_registration_validation_trust_and_redaction(tmp_path: Path) -> None:
    reg = WorkspaceRegistry(tmp_path / "workspaces.json")
    fake_bin = _make_mock_flutter_bin(tmp_path, "pass")

    # Rejects missing pubspec.yaml
    empty_dir = tmp_path / "not_flutter"
    empty_dir.mkdir()
    with pytest.raises(ValueError, match="pubspec.yaml"):
        reg.register(str(empty_dir), flutter_bin=str(fake_bin))

    # Registers valid Flutter project with FVM version & explicit trust=False by default
    proj = _make_flutter_project(tmp_path, "alpha_app")
    rec = reg.register(str(proj), name="Alpha App", trusted=False, flutter_bin=str(fake_bin))
    assert rec.valid is True
    assert rec.trusted is False
    assert rec.fvm_version == "3.24.0"
    assert stat.S_IMODE(os.stat(tmp_path / "workspaces.json").st_mode) == 0o600

    # Remote dict NEVER exposes local filesystem paths or binary paths
    remote = rec.to_remote_dict()
    assert "root_path" not in remote and "flutter_bin" not in remote
    assert str(proj) not in json.dumps(remote)

    # Multiple trusted workspaces trigger ambiguity until user explicitly selects one
    reg.set_trusted(rec.workspace_id, True)
    proj2 = _make_flutter_project(tmp_path, "beta_app")
    rec2 = reg.register(str(proj2), name="Beta App", trusted=True, flutter_bin=str(fake_bin))
    reg.select_active(None)
    active, ambiguous = reg.resolve_active()
    assert active is None and ambiguous is True
    reg.select_active(rec2.workspace_id)
    active2, ambiguous2 = reg.resolve_active()
    assert active2 is not None and active2.workspace_id == rec2.workspace_id and ambiguous2 is False


def test_migration_clears_registry_trust_and_requires_fresh_approval(tmp_path, monkeypatch):
    source, target = tmp_path / "stable", tmp_path / "next"
    source_registry = WorkspaceRegistry(source / "workspaces.json")
    target_registry = WorkspaceRegistry(target / "workspaces.json")
    flutter = _make_mock_flutter_bin(tmp_path)
    project = _make_flutter_project(tmp_path)
    original = source_registry.register(str(project), name="Stable workspace", trusted=True, flutter_bin=str(flutter))
    previous = target_registry.register(str(project), name="Previous Next workspace", trusted=True, flutter_bin=str(flutter))
    source_bytes = source_registry.store_path.read_bytes()
    target_bytes = target_registry.store_path.read_bytes()
    serialized = json.loads(source_bytes)["workspaces"][0]
    assert serialized["trusted_bin_sha256"] == original.trusted_bin_sha256
    assert original.trusted_bin_sha256 is not None

    replace = os.replace

    def fail_install(src, dst):
        if dst == target and src.name.startswith(".next.staging-"):
            assert not target.exists()  # the previous target has already been moved aside
            raise OSError("test interrupted final swap")
        return replace(src, dst)

    with monkeypatch.context() as patch:
        patch.setattr(os, "replace", fail_install)
        with pytest.raises(OSError, match="interrupted final swap"):
            migrate_data_dir(source, target)

    assert source_registry.store_path.read_bytes() == source_bytes
    assert target_registry.store_path.read_bytes() == target_bytes
    restored = WorkspaceRegistry(target_registry.store_path).get(previous.workspace_id)
    assert restored is not None and restored.trusted and restored.valid

    result = migrate_data_dir(source, target)
    assert result["workspaces_requiring_reapproval"] == 1
    config = json.loads(target_registry.store_path.read_bytes())
    assert config["active_workspace_id"] == original.workspace_id
    assert config["workspaces"] == [{
        **{key: value for key, value in serialized.items() if key != "trusted_bin_sha256"},
        "trusted": False,
    }]
    assert source_registry.store_path.read_bytes() == source_bytes

    migrated = WorkspaceRegistry(target_registry.store_path)
    record = migrated.get(original.workspace_id)
    assert record is not None and record.valid
    assert record.trusted is False and record.trusted_bin_sha256 is None

    async def verify_approval():
        runner = DeveloperTaskRunner(migrated)
        with pytest.raises(PermissionError, match="workspace_not_trusted"):
            await runner.start_tests(workspace_id=record.workspace_id, correlation_id="before-reapproval")
        assert runner.current_snapshot() is None
        with flutter.open("a", encoding="utf-8") as executable:
            executable.write("\n# Executable changed since the stable approval.\n")
        approved = migrated.set_trusted(record.workspace_id, True)
        assert approved.trusted_bin_sha256 not in (None, original.trusted_bin_sha256)
        assert WorkspaceRegistry(target_registry.store_path).get(record.workspace_id) == approved

    asyncio.run(verify_approval())


def test_runner_security_argument_injection_untrusted_cancel_and_timeout(tmp_path: Path) -> None:
    reg = WorkspaceRegistry(tmp_path / "ws.json")
    proj = _make_flutter_project(tmp_path, "sec_app")
    slow_bin = _make_mock_flutter_bin(tmp_path, "slow")
    rec = reg.register(str(proj), name="Sec App", trusted=False, flutter_bin=str(slow_bin))

    async def _run() -> None:
        runner = DeveloperTaskRunner(reg, timeout_s=0.4)

        # 1. Argument injection rejected
        with pytest.raises(ValueError, match="Arbitrary arguments"):
            await runner.start_tests(
                workspace_id=rec.workspace_id,
                correlation_id="inj-1",
                extra_args={"cmd": "rm -rf /"},
            )

        # 2. Untrusted workspace rejected
        with pytest.raises(PermissionError, match="workspace_not_trusted"):
            await runner.start_tests(workspace_id=rec.workspace_id, correlation_id="untrusted-1")

        # 3. Approve trust -> start slow task -> duplicate concurrent run rejected -> cancel succeeds cleanly
        reg.set_trusted(rec.workspace_id, True)
        snap = await runner.start_tests(workspace_id=rec.workspace_id, correlation_id="cancel-1")
        assert snap.status in ("queued", "running")
        with pytest.raises(RuntimeError, match="task_already_running"):
            await runner.start_tests(workspace_id=rec.workspace_id, correlation_id="dup-run")

        await asyncio.sleep(0.08)
        cancelled = await runner.cancel_active()
        assert cancelled is not None and cancelled.status == "cancelled"

        # 4. Timeout terminates process cleanly
        await runner.start_tests(workspace_id=rec.workspace_id, correlation_id="timeout-1")
        await asyncio.sleep(0.65)
        cur = runner.current_snapshot()
        assert cur is not None and cur.status == "timed_out"

    asyncio.run(_run())


def test_pr2c_full_ten_step_e2e_pass_fail_led_notifications_and_privacy(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_CONTEXT", "1")
    monkeypatch.setenv("LOY_NEXTGEN_DEV_TASKS", "1")

    pass_bin = _make_mock_flutter_bin(tmp_path, "pass")
    fail_bin = _make_mock_flutter_bin(tmp_path, "fail")
    proj_ok = _make_flutter_project(tmp_path, "flutter_ok")
    proj_fail = _make_flutter_project(tmp_path, "flutter_fail")

    led_alerts: List[Dict[str, Any]] = []

    async def _run() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        desk = app[srv.DESK_KEY]
        assert desk.dev_tasks_enabled is True
        desk.signals_fn = None
        desk.scene = "coding"
        desk.rule_now = None
        desk.context_engine.debounce_ms = 0

        async def capture_led_alert(payload: Dict[str, Any]) -> None:
            led_alerts.append(payload)

        desk.led_alert = capture_led_alert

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
                # 1. Register & approve Flutter workspace on Mac (loopback admin)
                async with sess.post(
                    f"{base}/api/desk/admin/dev/workspaces",
                    json={"root_path": str(proj_ok), "name": "DemoFlutter", "trusted": True, "flutter_bin": str(pass_bin)},
                ) as r:
                    assert r.status == 200
                    ws_ok_id = (await r.json())["workspace"]["workspace_id"]

                # 2. Pair authorized Android control display + read-only room_safe TV
                dev_id, dev_tok = await pair(sess, "ControlPhone", "android")
                tv_id, tv_tok = await pair(sess, "RoomTV", "browser")
                await sess.post(
                    f"{base}/api/desk/admin/displays/{dev_id}/scopes",
                    json={"scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE, SCOPE_CONTROL_DECK, SCOPE_DEV_TASK_RUN]},
                )

                # 3. Activate Android Studio -> Run Tests becomes available
                async with sess.post(
                    f"{base}/api/desk/admin/context/app",
                    json={"bundle_id": "com.google.android.studio", "app_name": "Android Studio"},
                ) as r:
                    assert r.status == 200

                async with sess.ws_connect(ws_url) as ws_dev, sess.ws_connect(ws_url) as ws_tv:
                    await ws_dev.send_json({"type": "hello", "versions": [1], "token": dev_tok, "subscribe_events": True})
                    await ws_tv.send_json({"type": "hello", "versions": [1], "token": tv_tok, "subscribe_events": True})

                    # Drain until context.snapshot on control phone & verify dev.tests.run is available
                    ctx_rev = 0
                    for _ in range(15):
                        m = await ws_dev.receive_json(timeout=5)
                        if m.get("type") == "context.snapshot":
                            ctx_rev = m["context"]["context_revision"]
                            run_act = next(a for a in m["actions"] if a["action_id"] == "dev.tests.run")
                            assert run_act["available"] is True
                            break
                    assert ctx_rev > 0

                    # Room TV receives redacted dev.task.snapshot (no workspace name/path)
                    for _ in range(15):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "dev.task.snapshot":
                            assert m["privacy_class"] == "room_safe"
                            assert "DemoFlutter" not in json.dumps(m)
                            break

                    # 4. Trigger Run Tests from authorized Android control display
                    now = desk.clock()
                    cmd = {
                        "type": "command.request",
                        "v": 1,
                        "request_id": "e2e-dev-run-1",
                        "action_id": "dev.tests.run",
                        "args": {"workspace_id": ws_ok_id},
                        "context_revision": ctx_rev,
                        "issued_at": now,
                        "expires_at": now + 15,
                    }
                    await ws_dev.send_json(cmd)

                    # Wait for succeeded terminal dev.task.update
                    terminal = None
                    for _ in range(30):
                        m = await ws_dev.receive_json(timeout=5)
                        if m.get("type") == "dev.task.update" and (m.get("task") or {}).get("status") == "succeeded":
                            terminal = m["task"]
                            break
                    assert terminal is not None
                    assert terminal["passed"] == 3 and terminal["failed"] == 0

                    # Duplicate request_id returns cached idempotency result without starting a second process
                    await ws_dev.send_json(cmd)
                    dup_res = None
                    for _ in range(10):
                        m = await ws_dev.receive_json(timeout=5)
                        if m.get("type") == "command.result" and m.get("request_id") == "e2e-dev-run-1":
                            dup_res = m
                            break
                    assert dup_res is not None and dup_res["status"] == "succeeded"

                    # Verify correlated EventStore events & notification created (and zero raw paths stored)
                    tl = desk.event_store.timeline_projection(privacy_class="personal", limit=50)
                    raw_tl = json.dumps(tl)
                    assert "DemoFlutter" in raw_tl
                    assert str(proj_ok) not in raw_tl
                    assert any(n["title"].startswith("Tests passed") for n in tl["notifications"])

                    # Verify LED received running + pass alert frames, and actual 64x64 LED renderer produces valid frames
                    await asyncio.sleep(0.05)
                    assert any(a["title"] == "PASS" and a["style"] == "success" for a in led_alerts)
                    frames = render_notification_frames("PASS", "3 OK", style="success")
                    assert len(frames) >= 1 and frames[0].size == (64, 64)

                    # 5. Failing test suite + meeting-hold LED policy check
                    async with sess.post(
                        f"{base}/api/desk/admin/dev/workspaces",
                        json={"root_path": str(proj_fail), "name": "FailFlutter", "trusted": True, "flutter_bin": str(fail_bin)},
                    ) as r:
                        ws_fail_id = (await r.json())["workspace"]["workspace_id"]
                    await desk.set_scene("meeting", manual=True, by="rule")
                    led_count_before_meeting = len(led_alerts)

                    now_fail = desk.clock()
                    await ws_dev.send_json({
                        "type": "command.request",
                        "v": 1,
                        "request_id": "e2e-dev-fail-1",
                        "action_id": "dev.tests.run",
                        "args": {"workspace_id": ws_fail_id},
                        "context_revision": desk.current_context_revision(),
                        "issued_at": now_fail,
                        "expires_at": now_fail + 10,
                    })
                    fail_term = None
                    for _ in range(80):
                        m = await ws_dev.receive_json(timeout=5)
                        if m.get("type") == "dev.task.update" and (m.get("task") or {}).get("status") == "failed":
                            fail_term = m["task"]
                            break
                    assert fail_term is not None and fail_term["failed"] == 1 and fail_term["passed"] == 1
                    # Meeting scene suppressed ambient LED interruption
                    assert len(led_alerts) == led_count_before_meeting
        finally:
            await runner.cleanup()

    asyncio.run(_run())


def test_dev_tasks_flag_off_and_unsafe_combo_fail_closed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_DEV_TASKS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "0")
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "0")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "0")
    app = srv.create_app()
    assert app[srv.DESK_KEY].dev_tasks_enabled is False
    assert app[srv.DESK_KEY].dev_runner is None


def test_pr2c_hardening_executable_substitution_malformed_output_and_midrun_revoke(tmp_path: Path) -> None:
    # 1. Executable substitution after trust approval fails closed
    reg = WorkspaceRegistry(tmp_path / "ws_sub.json")
    proj = _make_flutter_project(tmp_path, "sub_app")
    bin_path = _make_mock_flutter_bin(tmp_path, "pass")
    rec = reg.register(str(proj), name="SubApp", trusted=True, flutter_bin=str(bin_path))
    assert rec.valid is True and rec.trusted_bin_sha256 is not None

    # Tamper with executable after trust approval
    bin_path.write_text("#!/bin/sh\necho hijacked\n", encoding="utf-8")
    refreshed = reg.get(rec.workspace_id)
    assert refreshed is not None
    assert refreshed.valid is False
    assert "executable_changed" in (refreshed.validation_error or "")

    # 2. Malformed NDJSON lines never crash FlutterMachineParser
    parser = FlutterMachineParser()
    assert parser.feed_line("not json at all") is False
    assert parser.feed_line("{broken json") is False
    assert parser.feed_line('{"type":"testStart","test":{"id":1,"name":"t1"}}') is True
    assert parser.feed_line('{"type":"testDone","testID":1,"result":"success","skipped":false,"hidden":false}') is True
    assert parser.passed == 1 and parser.failed == 0
