"""
Comprehensive automated tests for PR 2A: Unified Event Engine, SQLite WAL Store,
Snapshot/Delta WebSocket Sync, Privacy Filtering, Notification Lifecycle & Adapters.
"""
from __future__ import annotations

import asyncio
import concurrent.futures
import json
import os
import stat
from pathlib import Path
from typing import Any, Dict, List

import aiohttp
import pytest
from aiohttp import web

import app.server as srv
from app.actions import ActionSpec
from app.events import (
    CURRENT_DB_SCHEMA_VERSION,
    DeskEventBridge,
    EventInput,
    EventStore,
    sanitize_payload,
)
from app.security_core import (
    SCOPE_DEV_TASK_RUN,
    SCOPE_READ_PERSONAL,
    build_local_client_ssl_context,
    parse_pairing_qr_uri,
)


def test_schema_migration_wal_permissions_and_restart_persistence(tmp_path: Path) -> None:
    db_path = tmp_path / "desk_events.db"
    store1 = EventStore(db_path, max_rows=500, retention_days=14)
    assert store1.schema_version() == CURRENT_DB_SCHEMA_VERSION
    mode = stat.S_IMODE(os.stat(db_path).st_mode)
    assert mode == 0o600

    # Verify WAL journal mode
    jm = store1._conn.execute("PRAGMA journal_mode;").fetchone()[0]
    assert str(jm).lower() == "wal"

    rec1, ins1 = store1.append(
        EventInput(
            event_type="scene.changed",
            source="desk_os",
            source_event_id="scene:1",
            category="scene",
            privacy="room_safe",
            title="Coding",
            subtitle="Manual",
        ),
        now_ms=1_700_000_000_000,
    )
    assert ins1 is True and rec1.seq == 1
    store1.close()

    # Re-open simulates Mac hub restart
    store2 = EventStore(db_path, max_rows=500, retention_days=14)
    assert store2.schema_version() == CURRENT_DB_SCHEMA_VERSION
    assert store2.latest_seq() == 1
    events = store2.query_events(privacy_class="personal", limit=10)
    assert len(events) == 1 and events[0]["title"] == "Coding" and events[0]["seq"] == 1
    store2.close()


def test_deduplication_ordering_and_payload_sanitization(tmp_path: Path) -> None:
    store = EventStore(tmp_path / "events.db")
    ev = EventInput(
        event_type="notification.received",
        source="notifications",
        source_event_id="dup-key-1",
        category="notification",
        privacy="personal",
        title="New message",
        payload={
            "app": "Messages",
            "body": "SECRET OTP 999999",
            "raw_body": "DO NOT STORE",
            "token": "tok_secret_abc",
            "raw_audio": "pcm_bytes",
            "stdout_raw": "sensitive_env_dump",
            "nested": {"password": "hunter2", "safe_flag": True},
        },
    )
    r1, ins1 = store.append(ev, now_ms=1_700_000_000_000)
    r2, ins2 = store.append(ev, now_ms=1_700_000_001_000)
    assert ins1 is True and ins2 is False
    assert r1.seq == r2.seq == 1
    assert store.row_count() == 1

    # Verify explicit allowlist stripped sensitive AND arbitrary/nested keys before storage
    assert "body" not in r1.payload
    assert "raw_body" not in r1.payload
    assert "token" not in r1.payload
    assert "raw_audio" not in r1.payload
    assert "stdout_raw" not in r1.payload
    assert "nested" not in r1.payload
    assert r1.payload == {"app": "Messages"}

    # Monotonic seq ordering
    seqs = [r1.seq]
    for i in range(2, 12):
        r, ins = store.append(
            EventInput(event_type="automation.activity", source="desk_os", source_event_id=f"ev-{i}", title=f"E{i}"),
            now_ms=1_700_000_000_000 + i * 1000,
        )
        assert ins is True
        seqs.append(r.seq)
    assert seqs == sorted(seqs) and len(set(seqs)) == len(seqs)
    store.close()


def test_concurrent_reads_and_writes_safety(tmp_path: Path) -> None:
    store = EventStore(tmp_path / "concurrent.db", max_rows=2000)

    def _writer(worker_id: int) -> int:
        written = 0
        for i in range(30):
            _, ins = store.append(
                EventInput(
                    event_type="automation.activity",
                    source=f"worker-{worker_id}",
                    source_event_id=f"w{worker_id}-ev{i}",
                    title=f"W{worker_id}-{i}",
                )
            )
            if ins:
                written += 1
        return written

    def _reader(_worker_id: int) -> int:
        total = 0
        for _ in range(20):
            snap = store.snapshot(privacy_class="personal", limit=50)
            total += len(snap["timeline"]["completed"])
            store.deltas_since(0, privacy_class="room_safe", limit=50)
        return total

    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        w_futs = [pool.submit(_writer, i) for i in range(4)]
        r_futs = [pool.submit(_reader, i) for i in range(4)]
        assert sum(f.result() for f in w_futs) == 120
        for f in r_futs:
            assert f.result() >= 0

    assert store.row_count() == 120
    assert store.latest_seq() == 120
    store.close()


def test_retention_pruning_and_retention_gap_recovery(tmp_path: Path) -> None:
    store = EventStore(tmp_path / "bounded.db", max_rows=20, retention_days=7)
    base_ms = 1_700_000_000_000
    for i in range(1, 41):
        store.append(
            EventInput(
                event_type="automation.activity",
                source="desk_os",
                source_event_id=f"seq-{i}",
                privacy="room_safe",
                title=f"Event {i}",
            ),
            now_ms=base_ms + i * 1000,
        )
    assert store.row_count() == 20
    assert store.latest_seq() == 40
    assert store.min_retained_seq() == 21

    # Stale cursor before min_retained_seq triggers retention_gap resync
    gap = store.deltas_since(5, privacy_class="room_safe")
    assert gap["resync_required"] is True
    assert gap["reason"] == "retention_gap"
    assert gap["min_seq"] == 21

    # Cursor ahead of latest_seq triggers cursor_ahead resync
    ahead = store.deltas_since(999, privacy_class="room_safe")
    assert ahead["resync_required"] is True
    assert ahead["reason"] == "cursor_ahead"

    # Valid cursor within window returns exact monotonic deltas
    ok = store.deltas_since(35, privacy_class="room_safe")
    assert ok["resync_required"] is False
    assert [e["seq"] for e in ok["events"]] == [36, 37, 38, 39, 40]

    # Age-based retention pruning
    far_future = base_ms + 30 * 86_400 * 1000
    deleted = store.prune(now_ms=far_future)
    assert deleted == 20
    assert store.row_count() == 0
    store.close()


def test_calendar_updates_and_cancellations_without_duplicates(tmp_path: Path) -> None:
    store = EventStore(tmp_path / "cal.db")
    now = 1_700_000_000_000
    bridge = DeskEventBridge(store, clock_ms=lambda: now)

    # 1. Initial planned meeting
    agenda1 = [{"uid": "mtg-1", "title": "1:1 Confidential Review", "startsAt": now + 600_000, "endsAt": now + 2_400_000}]
    e1 = bridge.sync_calendar_agenda(agenda1, now_ms=now)
    assert len(e1) == 1 and e1[0].event_type == "calendar.event.planned"

    # 2. Re-syncing identical agenda emits ZERO duplicate events
    assert bridge.sync_calendar_agenda(agenda1, now_ms=now + 1000) == []

    # 3. Updating time & title emits calendar.event.updated and keeps 1 upcoming item (no duplicate)
    agenda2 = [{"uid": "mtg-1", "title": "1:1 Rescheduled Review", "startsAt": now + 900_000, "endsAt": now + 2_700_000}]
    e2 = bridge.sync_calendar_agenda(agenda2, now_ms=now + 2000)
    assert len(e2) == 1 and e2[0].event_type == "calendar.event.updated"

    proj_personal = store.timeline_projection(privacy_class="personal", now_ms=now + 2000)
    assert len(proj_personal["upcoming"]) == 1
    assert proj_personal["upcoming"][0]["title"] == "1:1 Rescheduled Review"

    # Room-safe projection redacts personal calendar title to "Busy"
    proj_room = store.timeline_projection(privacy_class="room_safe", now_ms=now + 2000)
    assert len(proj_room["upcoming"]) == 1
    assert proj_room["upcoming"][0]["title"] == "Busy"
    assert "Confidential" not in json.dumps(proj_room)
    assert "Rescheduled" not in json.dumps(proj_room)

    # 4. Removing from agenda emits calendar.event.cancelled and removes from upcoming
    e3 = bridge.sync_calendar_agenda([], now_ms=now + 3000)
    assert len(e3) == 1 and e3[0].event_type == "calendar.event.cancelled"
    proj_after = store.timeline_projection(privacy_class="personal", now_ms=now + 3000)
    assert proj_after["upcoming"] == []
    store.close()


def test_notification_lifecycle_ack_separate_from_source_dismiss(tmp_path: Path) -> None:
    store = EventStore(tmp_path / "notif.db")
    t0 = 1_700_000_000_000
    _, s1 = store.transition_notification(
        notification_id="n-100", state="received", source="slack", title="DM from Alice", privacy="personal", now_ms=t0
    )
    assert s1["state"] == "received"
    assert s1["acknowledged_at"] is None
    assert s1["dismissed_loy_at"] is None
    assert s1["dismissed_source_at"] is None

    _, s2 = store.transition_notification(
        notification_id="n-100", state="updated", title="DM from Alice (2)", now_ms=t0 + 1000
    )
    assert s2["state"] == "updated"

    # Acknowledge in LOY does NOT dismiss on source or in LOY
    _, s3 = store.transition_notification(notification_id="n-100", state="acknowledged", now_ms=t0 + 2000)
    assert s3["state"] == "acknowledged"
    assert s3["acknowledged_at"] == t0 + 2000
    assert s3["dismissed_loy_at"] is None
    assert s3["dismissed_source_at"] is None

    # Dismiss in LOY does NOT mark dismissed_source
    _, s4 = store.transition_notification(notification_id="n-100", state="dismissed_loy", now_ms=t0 + 3000)
    assert s4["state"] == "dismissed_loy"
    assert s4["dismissed_loy_at"] == t0 + 3000
    assert s4["dismissed_source_at"] is None

    # Dismiss on source is explicitly recorded separately
    _, s5 = store.transition_notification(notification_id="n-100", state="dismissed_source", now_ms=t0 + 4000)
    assert s5["state"] == "dismissed_source"
    assert s5["dismissed_source_at"] == t0 + 4000
    assert s5["acknowledged_at"] == t0 + 2000

    # Expired state
    _, s6 = store.transition_notification(notification_id="n-101", state="received", title="Ephemeral", now_ms=t0)
    assert s6["state"] == "received"
    _, s7 = store.transition_notification(notification_id="n-101", state="expired", now_ms=t0 + 5000)
    assert s7["state"] == "expired"
    store.close()


def test_ws_snapshot_delta_reconnect_privacy_and_v0_compat(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")

    async def _run() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        desk = app[srv.DESK_KEY]
        assert desk.events_enabled is True and desk.event_store is not None

        async def ok_action(_dev: Dict[str, Any], _args: Dict[str, Any]) -> Dict[str, Any]:
            return {"status": "succeeded", "exit_code": 0, "summary": "ok"}

        desk.command_router.registry.register(ActionSpec("dev.check", "Check", SCOPE_DEV_TASK_RUN, "low", ok_action))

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

        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                ph_id, ph_tok = await pair(sess, "Phone", "android")
                tv_id, tv_tok = await pair(sess, "RoomTV", "browser")
                unauth_id, unauth_tok = await pair(sess, "NoScope", "browser")

                # Remove ALL scopes from NoScope device to test unauthorized subscription rejection
                async with sess.post(f"{base}/api/desk/admin/displays/{unauth_id}/scopes", json={"scopes": []}) as r:
                    assert r.status == 200

                # Seed a personal Claude session + personal alert + room_safe scene
                await desk.set_scene("coding", manual=True, by="you")
                assert desk.event_bridge is not None
                desk.event_bridge.sync_claude_sessions([{"id": "c1", "project": "SecretRepo", "state": "waiting"}])
                desk.event_bridge.sync_alerts([{"id": "a1", "title": "Private Alert", "detail": "Needs input"}])

                # 1. Unauthorized subscription: room_safe device requesting personal stream is rejected with scope_denied
                async with sess.ws_connect(ws_url) as ws_unauth:
                    await ws_unauth.send_json({
                        "type": "hello",
                        "versions": [1],
                        "token": unauth_tok,
                        "subscribe_events": True,
                        "events_privacy": "personal",
                    })
                    ack = await ws_unauth.receive_json(timeout=5)
                    assert ack["type"] == "hello.ack"
                    err_msg = None
                    for _ in range(8):
                        m = await ws_unauth.receive_json(timeout=5)
                        if m.get("type") == "events.error":
                            err_msg = m
                            break
                    assert err_msg is not None and err_msg["error"] == "scope_denied"
                    assert "SecretRepo" not in json.dumps(err_msg)

                # 2. Legacy v0 client receives ZERO events.* messages
                async with sess.ws_connect(ws_url) as ws_v0:
                    await ws_v0.send_json({"type": "hello", "token": ph_tok})
                    seen_types = []
                    for _ in range(3):
                        m = await ws_v0.receive_json(timeout=5)
                        seen_types.append(m.get("type"))
                    assert all(not str(t).startswith("events.") for t in seen_types)

                # 3. Room TV (room_safe) gets snapshot with ZERO personal/Claude/alert leakage
                async with sess.ws_connect(ws_url) as ws_tv:
                    await ws_tv.send_json({"type": "hello", "versions": [1], "token": tv_tok, "subscribe_events": True})
                    snap_tv = None
                    for _ in range(10):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "events.snapshot":
                            snap_tv = m
                            break
                    assert snap_tv is not None and snap_tv["privacy_class"] == "room_safe"
                    raw_tv = json.dumps(snap_tv)
                    assert "SecretRepo" not in raw_tv
                    assert "Private Alert" not in raw_tv

                    # Emit a personal event while TV is live -> TV must NOT receive any delta for it
                    desk.event_bridge.sync_claude_sessions([{"id": "c1", "project": "SecretRepo", "state": "working"}])
                    # Emit a room_safe scene event -> TV DOES receive delta for it
                    await desk.set_scene("focus", manual=True, by="you")
                    delta_tv = None
                    for _ in range(12):
                        m = await ws_tv.receive_json(timeout=5)
                        if m.get("type") == "events.delta":
                            delta_tv = m
                            break
                    assert delta_tv is not None
                    assert "SecretRepo" not in json.dumps(delta_tv)
                    assert any(e["event_type"] == "scene.changed" for e in delta_tv["events"])

                # 4. Personal phone gets full snapshot, disconnects, misses events, reconnects with cursor -> gets exact delta
                async with sess.ws_connect(ws_url) as ws_ph:
                    await ws_ph.send_json({"type": "hello", "versions": [1], "token": ph_tok, "subscribe_events": True})
                    snap_ph = None
                    for _ in range(10):
                        m = await ws_ph.receive_json(timeout=5)
                        if m.get("type") == "events.snapshot":
                            snap_ph = m
                            break
                    assert snap_ph is not None and snap_ph["privacy_class"] == "personal"
                    cursor = snap_ph["seq"]
                    assert "SecretRepo" in json.dumps(snap_ph)

                # Emit two events while phone is disconnected
                await desk.set_scene("break", manual=True, by="you")
                await desk.set_scene("coding", manual=True, by="you")

                async with sess.ws_connect(ws_url) as ws_ph2:
                    await ws_ph2.send_json({"type": "hello", "versions": [1], "token": ph_tok, "events_cursor": cursor})
                    delta_ph = None
                    for _ in range(10):
                        m = await ws_ph2.receive_json(timeout=5)
                        if m.get("type") == "events.delta":
                            delta_ph = m
                            break
                    assert delta_ph is not None
                    assert all(e["seq"] > cursor for e in delta_ph["events"])
                    assert any(e["title"] == "Break" for e in delta_ph["events"])
                    assert any(e["title"] == "Coding" for e in delta_ph["events"])

                # 5. Loopback admin HTTP timeline & notification ack endpoints
                desk.event_store.transition_notification(
                    notification_id="a-ack-test",
                    state="received",
                    source="loy_alerts",
                    title="Ack Test Alert",
                    privacy="personal",
                    now_ms=int(desk.clock() * 1000),
                )
                async with sess.get(f"{base}/api/desk/admin/events/timeline") as r:
                    assert r.status == 200
                    tl = await r.json()
                    assert tl["enabled"] is True
                    assert len(tl["completed"]) >= 3
                async with sess.post(f"{base}/api/desk/admin/events/notifications/a-ack-test", json={"action": "acknowledged"}) as r:
                    assert r.status == 200
                    na = await r.json()
                    assert na["notification"]["state"] == "acknowledged"
                    assert na["notification"]["dismissed_source_at"] is None
        finally:
            await runner.cleanup()

    asyncio.run(_run())


def test_events_flag_off_preserves_legacy_behavior(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "0")
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "0")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "0")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "0")

    app = srv.create_app()
    desk = app[srv.DESK_KEY]
    assert desk.events_enabled is False
    assert desk.event_store is None
    assert not (tmp_path / "desk_events.db").exists()


def test_pr2a_hardening_epoch_stale_updates_scope_downgrade_and_overflow(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    # 1. Store recreation changes epoch -> deltas_since triggers store_recreated resync
    db_path = tmp_path / "recreate.db"
    s1 = EventStore(db_path)
    epoch1 = s1.store_epoch()
    s1.append(EventInput(event_type="scene.changed", source="desk_os", source_event_id="s1", title="Coding"))
    s1.close()
    db_path.unlink()
    s2 = EventStore(db_path)
    epoch2 = s2.store_epoch()
    assert epoch1 != epoch2
    s2.append(EventInput(event_type="scene.changed", source="desk_os", source_event_id="s1", title="Focus"))
    res = s2.deltas_since(1, expected_epoch=epoch1)
    assert res["resync_required"] is True and res["reason"] == "store_recreated"

    # 2. Stale calendar update & invalid notification transition rejected
    t0 = 1_700_000_000_000
    assert s2.upsert_calendar_item(source="cal", calendar_uid="u1", title="New", starts_at=t0 + 60_000, ends_at=t0 + 120_000, now_ms=t0 + 5000) is not None
    assert s2.upsert_calendar_item(source="cal", calendar_uid="u1", title="Stale", starts_at=t0 + 60_000, ends_at=t0 + 120_000, now_ms=t0 + 1000) is None
    s2.transition_notification(notification_id="n-term", state="received", title="Hi", now_ms=t0)
    s2.transition_notification(notification_id="n-term", state="expired", now_ms=t0 + 2000)
    with pytest.raises(ValueError):
        s2.transition_notification(notification_id="n-term", state="received", now_ms=t0 + 3000)
    s2.close()

    # 3. Live scope downgrade immediately sends events.resync_required (scope_changed) + redacted snapshot
    ws_dir = tmp_path / "ws_hardening"
    ws_dir.mkdir()
    monkeypatch.setattr(srv, "DATA_DIR", ws_dir)
    monkeypatch.setenv("LOY_NEXTGEN_TLS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_SECURITY", "1")
    monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", "1")
    monkeypatch.setenv("LOY_NEXTGEN_EVENTS", "1")

    async def _run() -> None:
        app = srv.create_app()
        tls_id = app[srv.DESK_TLS_ID_KEY]
        ssl_ctx = app[srv.DESK_TLS_CTX_KEY]
        desk = app[srv.DESK_KEY]
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=ssl_ctx)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        base = f"https://127.0.0.1:{port}"
        ws_url = f"wss://127.0.0.1:{port}/api/desk/ws"
        client_ssl = build_local_client_ssl_context(tls_id.cert_path)
        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=client_ssl)) as sess:
                async with sess.get(f"{base}/api/desk/admin/pairing-qr") as r:
                    qr = await r.json()
                parsed = parse_pairing_qr_uri(qr["uri"])
                async with sess.post(
                    f"{base}/api/desk/join",
                    json={"name": "Phone", "kind": "android", "pairNonce": parsed["nonce"], "clientNonce": "cn-hardening-123456"},
                ) as r:
                    j = await r.json()
                async with sess.post(f"{base}/api/desk/admin/join/{j['id']}", json={"allow": True}) as r:
                    assert r.status == 200
                async with sess.get(f"{base}/api/desk/join/{j['id']}") as r:
                    tok = (await r.json())["token"]
                dev = desk.display_for_token(tok)
                assert dev is not None

                desk.event_bridge.sync_claude_sessions([{"id": "c9", "project": "TopSecret", "state": "waiting"}])
                async with sess.ws_connect(ws_url) as ws:
                    await ws.send_json({"type": "hello", "versions": [1], "token": tok, "subscribe_events": True})
                    got_snap = False
                    for _ in range(10):
                        m = await ws.receive_json(timeout=5)
                        if m.get("type") == "events.snapshot":
                            assert "TopSecret" in json.dumps(m)
                            got_snap = True
                            break
                    assert got_snap

                    # Downgrade scope from read.personal -> read.room_safe while subscribed
                    async with sess.post(
                        f"{base}/api/desk/admin/displays/{dev['id']}/scopes",
                        json={"scopes": ["read.room_safe"]},
                    ) as r:
                        assert r.status == 200

                    resync_seen = False
                    redacted_snap_seen = False
                    for _ in range(12):
                        m = await ws.receive_json(timeout=5)
                        if m.get("type") == "events.resync_required" and m.get("reason") == "scope_changed":
                            resync_seen = True
                        elif m.get("type") == "events.snapshot" and m.get("privacy_class") == "room_safe":
                            assert "TopSecret" not in json.dumps(m)
                            redacted_snap_seen = True
                            break
                    assert resync_seen and redacted_snap_seen
        finally:
            await runner.cleanup()

    asyncio.run(_run())
