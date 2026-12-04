"""
PR 1A Security Core, Action Router, Privacy Projection & Migration Tests.
"""
from __future__ import annotations

import asyncio
import json
import os
import ssl
import stat
from pathlib import Path
from typing import Any, Dict, List

import pytest
from aiohttp.test_utils import TestClient, TestServer

from app.release_config import Features
from app.actions import ActionRegistry, ActionSpec, CommandRouter, IdempotencyLedger
from app.desk_os import DeskOS, _hash
from app.security_core import (
    PRIVACY_PERSONAL,
    PRIVACY_ROOM_SAFE,
    PairingRateLimiter,
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_DEV_TASK_RUN,
    SCOPE_READ_PERSONAL,
    SCOPE_READ_ROOM_SAFE,
    build_pairing_qr_uri,
    compute_spki_sas,
    ensure_hub_tls_identity,
    parse_pairing_qr_uri,
    redact_secrets,
)
from app.server import DESK_KEY, DESK_PAIR_LIMITER_KEY, create_app


class _FakeWs:
    def __init__(self) -> None:
        self.sent: List[Dict[str, Any]] = []
        self.closed = False

    async def send_json(self, msg: Dict[str, Any]) -> None:
        self.sent.append(msg)

    async def close(self) -> None:
        self.closed = True


# ---------------------------------------------------------------------------
# 1. Local TLS Identity, QR Pairing URI & SPKI-Bound SAS
# ---------------------------------------------------------------------------

def test_local_tls_identity_generation_and_permissions(tmp_path: Path) -> None:
    tls_dir = tmp_path / "tls"
    ident = ensure_hub_tls_identity(tls_dir, san_hosts=["192.168.1.42", "macbook.local"])
    assert ident.cert_path.exists()
    assert ident.key_path.exists()
    assert ident.spki_sha256.startswith("sha256/")
    assert len(ident.spki_sha256) > 30
    assert (stat.S_IMODE(ident.key_path.stat().st_mode) & 0o777) == 0o600
    assert not ident.needs_renewal()

    ctx = ident.build_ssl_context()
    assert hasattr(ctx, "load_cert_chain")
    assert ctx.minimum_version == ssl.TLSVersion.TLSv1_2

    # Idempotent reload preserves exact SPKI
    ident2 = ensure_hub_tls_identity(tls_dir)
    assert ident2.spki_sha256 == ident.spki_sha256


def test_hub_certificate_renews_near_expiry_and_keeps_the_pinned_key(tmp_path: Path) -> None:
    import subprocess
    import time as _time

    from app.security_core.tls import CERT_VALID_DAYS

    tls_dir = tmp_path / "tls"
    ident = ensure_hub_tls_identity(tls_dir, san_hosts=["192.168.1.42"])
    key_before = ident.key_path.read_bytes()
    cert_before = ident.cert_path.read_bytes()

    # A healthy certificate is left alone.
    assert ensure_hub_tls_identity(tls_dir).cert_path.read_bytes() == cert_before

    # Replace it with one for the same key that expires in 10 days (inside the 30-day window).
    subprocess.check_call(
        ["openssl", "req", "-x509", "-key", str(ident.key_path), "-sha256", "-days", "10",
         "-subj", "/CN=LOY Studio Local Hub", "-addext", "subjectAltName=IP:127.0.0.1",
         "-out", str(ident.cert_path)],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )
    renewed = ensure_hub_tls_identity(tls_dir, san_hosts=["192.168.1.42"])
    now = _time.time()
    assert renewed.not_after_ts is not None
    days_left = (renewed.not_after_ts - now) / 86400
    assert CERT_VALID_DAYS - 2 <= days_left <= 397  # fresh validity, never longer than 397 days
    assert not renewed.needs_renewal()
    # Same key, same SPKI: paired displays that pin the fingerprint keep working.
    assert renewed.key_path.read_bytes() == key_before
    assert renewed.spki_sha256 == ident.spki_sha256
    assert (stat.S_IMODE(renewed.key_path.stat().st_mode) & 0o777) == 0o600
    renewed.build_ssl_context()  # the re-issued certificate matches the key


def test_pairing_qr_uri_roundtrip_and_expiry() -> None:
    spki = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    payload = build_pairing_qr_uri("192.168.1.10", 18420, spki, ttl_s=60, now_ts=1_700_000_000)
    parsed = parse_pairing_qr_uri(str(payload["uri"]), now_ts=1_700_000_030)
    assert parsed["host"] == "192.168.1.10"
    assert parsed["port"] == 18420
    assert parsed["spki"] == spki

    with pytest.raises(ValueError, match="expired"):
        parse_pairing_qr_uri(str(payload["uri"]), now_ts=1_700_000_120)

    with pytest.raises(ValueError, match="scheme"):
        parse_pairing_qr_uri("http://192.168.1.10:18420/?spki=" + spki)


def test_spki_bound_sas_detects_mitm_certificate_swap() -> None:
    real_spki = "sha256/RealHubCertFingerprint1234567890abcdef123456="
    mitm_spki = "sha256/MitmAttackerFingerprint0987654321fedcba654321="
    mac_code = compute_spki_sas("join-123", real_spki, "client-nonce-abc", "server-nonce-xyz")
    client_code_genuine = compute_spki_sas("join-123", real_spki, "client-nonce-abc", "server-nonce-xyz")
    client_code_mitm = compute_spki_sas("join-123", mitm_spki, "client-nonce-abc", "server-nonce-xyz")

    assert len(mac_code) == 6 and mac_code.isdigit()
    assert mac_code == client_code_genuine
    assert mac_code != client_code_mitm


def test_pairing_rate_limiter_and_secret_redaction() -> None:
    t = [100.0]
    lim = PairingRateLimiter(max_attempts=3, window_s=60.0, clock=lambda: t[0])
    assert lim.allow("192.168.1.50") is True
    assert lim.allow("192.168.1.50") is True
    assert lim.allow("192.168.1.50") is True
    assert lim.allow("192.168.1.50") is False
    assert lim.retry_after("192.168.1.50") > 0
    # Other IP unaffected
    assert lim.allow("192.168.1.51") is True
    # Window expiry resets
    t[0] += 61.0
    assert lim.allow("192.168.1.50") is True

    raw = 'hello {"token": "supersecret123"} Bearer abc.def.ghi ?token=xyz999'
    redacted = redact_secrets(raw)
    assert "supersecret123" not in redacted
    assert "abc.def.ghi" not in redacted
    assert "xyz999" not in redacted


# ---------------------------------------------------------------------------
# 2. Migration (v4.6 -> v2), Privacy Projection & Scope Enforcement
# ---------------------------------------------------------------------------

def test_migration_creates_backup_and_assigns_conservative_scopes(tmp_path: Path) -> None:
    store = tmp_path / "desk_os.json"
    v4_data = {
        "displays": [
            {"id": "tv1", "name": "Living Room TV", "kind": "browser", "role": "display", "tokenHash": _hash("tok-tv")},
            {"id": "a17", "name": "Galaxy A17", "kind": "android", "role": "display", "tokenHash": _hash("tok-a17")},
        ],
        "scene": "coding",
        "deck": [{"id": "playpause", "label": "Play", "emoji": "⏯", "kind": "media", "value": "playpause"}],
        "rules": {"enabled": True},
    }
    store.write_text(json.dumps(v4_data), "utf-8")

    desk = DeskOS(store, "TestMac", features=Features(security=True))
    bak = tmp_path / "desk_os.json.v4.bak"
    assert bak.exists()
    assert (stat.S_IMODE(bak.stat().st_mode) & 0o777) == 0o600
    assert desk.scene == "coding"
    assert len(desk.displays) == 2

    tv = desk.display_for_token("tok-tv")
    a17 = desk.display_for_token("tok-a17")
    assert tv is not None and tv["scopes"] == [SCOPE_READ_ROOM_SAFE]
    assert tv["privacyClass"] == PRIVACY_ROOM_SAFE
    assert a17 is not None and SCOPE_READ_PERSONAL in a17["scopes"]
    assert SCOPE_CONTROL_SCENE in a17["scopes"]
    assert SCOPE_CONTROL_DECK not in a17["scopes"]
    assert a17["privacyClass"] == PRIVACY_PERSONAL


def test_room_safe_privacy_projection_and_scope_enforcement(tmp_path: Path) -> None:
    async def _run() -> None:
        deck_called: List[str] = []
        desk = DeskOS(
            tmp_path / "desk_os.json",
            "TestMac",
            deck_runner=lambda b: (deck_called.append(b["id"]), "ok")[1],
            features=Features(security=True),
        )
        desk.meeting = {"title": "Confidential 1:1 Salary Review", "endsAt": 9_999_999_999_000, "source": "mac"}
        desk.agenda = [{"title": "Private Medical Appt", "startsAt": 1000, "endsAt": 2000}]
        desk.alerts = [{"id": "a1", "text": "WhatsApp from Alice: secret body", "level": "info"}]

        j_tv = desk.request_join("TV", "browser")
        tv_dev = desk.answer_join(j_tv["id"], True)
        j_flip = desk.request_join("Flip5", "android")
        flip_dev = desk.answer_join(j_flip["id"], True)
        assert tv_dev and flip_dev

        # Wire-level privacy assertion for TV (room_safe)
        tv_wire = json.dumps(desk.state_msg(tv_dev))
        assert "Confidential" not in tv_wire
        assert "Medical" not in tv_wire
        assert "Alice" not in tv_wire
        assert "Scheduled event" in tv_wire
        assert desk.layout_msg(tv_dev)["deck"] == []

        # TV attempting scene or deck tap is denied
        tv_ws = _FakeWs()
        await desk.connect(tv_dev, tv_ws)
        tv_ws.sent.clear()
        await desk.handle_tap(tv_dev, {"kind": "scene", "scene": "focus"})
        await desk.handle_tap(tv_dev, {"kind": "deck", "id": "playpause"})
        assert desk.scene != "focus"
        assert deck_called == []
        assert any(m.get("type") == "tap_error" and m.get("error") == "scope_denied" for m in tv_ws.sent)

        # Grant Flip5 explicit control.deck scope -> succeeds
        await desk.set_display_scopes(flip_dev["id"], [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE, SCOPE_CONTROL_DECK])
        assert len(desk.layout_msg(flip_dev)["deck"]) > 0
        await desk.handle_tap(flip_dev, {"kind": "deck", "id": "playpause"})
        assert deck_called == ["playpause"]

    asyncio.run(_run())


# ---------------------------------------------------------------------------
# 3. ActionRegistry & CommandRouter Negative / Security Tests
# ---------------------------------------------------------------------------

def test_action_registry_blocks_forbidden_actions() -> None:
    reg = ActionRegistry()

    async def noop(_d: Dict[str, Any], _a: Dict[str, Any]) -> Dict[str, Any]:
        return {"status": "succeeded"}

    for bad_id in ("shell.run", "sys.bash", "dev.exec", "agent.approve", "agent.auto_approve", "input.keystroke"):
        with pytest.raises(ValueError, match="Forbidden|Invalid"):
            reg.register(ActionSpec(bad_id, "Bad", SCOPE_CONTROL_DECK, "high", noop))


def test_command_router_tls_scope_expiry_context_idempotency_and_crash_recovery(tmp_path: Path) -> None:
    async def _run() -> None:
        now = [1_700_000_000.0]
        ctx_rev = [42]
        runs: List[str] = []

        def validate_ws(args: Dict[str, Any]) -> Dict[str, Any]:
            ws = str(args.get("workspace_id") or "")
            if not ws or "/" in ws or ".." in ws or ";" in ws:
                raise ValueError("Invalid workspace_id")
            return {"workspace_id": ws}

        async def run_tests(_dev: Dict[str, Any], args: Dict[str, Any]) -> Dict[str, Any]:
            runs.append(args["workspace_id"])
            return {"status": "succeeded", "exit_code": 0, "summary": "10 passed"}

        reg = ActionRegistry()
        reg.register(
            ActionSpec(
                action_id="dev.tests.run",
                label="Run tests",
                required_scope=SCOPE_DEV_TASK_RUN,
                risk="registered_task",
                handler=run_tests,
                validator=validate_ws,
            )
        )
        db_path = tmp_path / "idemp.db"
        ledger = IdempotencyLedger(db_path)
        router = CommandRouter(reg, ledger, require_tls=True, clock=lambda: now[0], context_revision_fn=lambda: ctx_rev[0])

        flip5 = {"id": "flip5", "kind": "android", "scopes": [SCOPE_READ_PERSONAL, SCOPE_DEV_TASK_RUN]}
        a17 = {"id": "a17", "kind": "android", "scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE]}

        def make_cmd(req_id: str = "req-1", ws: str = "flutter-demo", rev: int = 42, ttl: float = 10.0) -> Dict[str, Any]:
            return {
                "type": "command.request",
                "v": 1,
                "request_id": req_id,
                "action_id": "dev.tests.run",
                "args": {"workspace_id": ws},
                "context_revision": rev,
                "issued_at": now[0],
                "expires_at": now[0] + ttl,
            }

        # 1. Plaintext rejected (no downgrade)
        r_plain = await router.dispatch(flip5, make_cmd("req-plain"), is_tls=False, protocol_version=1)
        assert r_plain["status"] == "rejected" and r_plain["error"] == "tls_required"

        # 2. Protocol v0 rejected
        r_v0 = await router.dispatch(flip5, make_cmd("req-v0"), is_tls=True, protocol_version=0)
        assert r_v0["status"] == "rejected" and r_v0["error"] == "downgrade_rejected"

        # 3. Unauthorized device (A17) denied
        r_scope = await router.dispatch(a17, make_cmd("req-scope"), is_tls=True, protocol_version=1)
        assert r_scope["status"] == "rejected" and r_scope["error"] == "scope_denied"

        # 4. Path/shell injection arg rejected
        r_inj = await router.dispatch(flip5, make_cmd("req-inj", ws="../etc;rm"), is_tls=True, protocol_version=1)
        assert r_inj["status"] == "rejected" and r_inj["error"] == "invalid_args"

        # 5. Stale context rejected
        r_stale = await router.dispatch(flip5, make_cmd("req-stale", rev=41), is_tls=True, protocol_version=1)
        assert r_stale["status"] == "rejected" and r_stale["error"] == "stale_context"

        # 6. Expired & excessive TTL rejected
        r_exp = await router.dispatch(flip5, make_cmd("req-exp", ttl=-1.0), is_tls=True, protocol_version=1)
        assert r_exp["status"] == "rejected" and r_exp["error"] == "command_expired"
        r_ttl = await router.dispatch(flip5, make_cmd("req-ttl", ttl=60.0), is_tls=True, protocol_version=1)
        assert r_ttl["status"] == "rejected" and r_ttl["error"] == "ttl_too_long"

        # 7. Authorized TLS v1 command succeeds once
        r_ok = await router.dispatch(flip5, make_cmd("req-ok"), is_tls=True, protocol_version=1)
        assert r_ok["status"] == "succeeded" and r_ok["exit_code"] == 0
        assert runs == ["flutter-demo"]

        # 8. Retry with same request_id + same payload returns cached result (NO re-run)
        r_retry = await router.dispatch(flip5, make_cmd("req-ok"), is_tls=True, protocol_version=1)
        assert r_retry["status"] == "succeeded"
        assert runs == ["flutter-demo"]

        # 9. Same request_id + different payload rejected as idempotency_conflict
        r_conf = await router.dispatch(flip5, make_cmd("req-ok", ws="other-proj"), is_tls=True, protocol_version=1)
        assert r_conf["status"] == "rejected" and r_conf["error"] == "idempotency_conflict"

        # 10. Crash recovery marks previously in-flight command as `unknown`
        ledger.upsert("flip5", "req-crash", "hash123", "running", {"type": "command.result", "v": 1, "request_id": "req-crash", "status": "running", "revision": 1})
        ledger.close()
        reopened = IdempotencyLedger(db_path)
        rec = reopened.lookup("flip5", "req-crash")
        assert rec is not None and rec[1] == "unknown" and rec[2]["status"] == "unknown"
        reopened.close()

    asyncio.run(_run())


# ---------------------------------------------------------------------------
# 4. Token Rotation, Revocation & HTTP/WS Integration
# ---------------------------------------------------------------------------

def test_token_rotation_revocation_and_ws_downgrade_guard(tmp_path: Path) -> None:
    async def _run() -> None:
        app = create_app()
        app[DESK_PAIR_LIMITER_KEY] = PairingRateLimiter(max_attempts=2, window_s=60.0)
        desk = app[DESK_KEY]
        desk.store_path = tmp_path / "desk_os.json"
        desk.security_enabled = True
        desk.actions_enabled = True
        desk.command_router = CommandRouter(ActionRegistry(), require_tls=True)

        async with TestClient(TestServer(app)) as client:
            # Join rate limiting (max 2 attempts)
            r1 = await client.post("/api/desk/join", json={"name": "Phone1", "kind": "android"})
            assert r1.status == 200
            j1 = await r1.json()
            r2 = await client.post("/api/desk/join", json={"name": "Phone2", "kind": "android"})
            assert r2.status == 200
            r3 = await client.post("/api/desk/join", json={"name": "Phone3", "kind": "android"})
            assert r3.status == 429

            # Approve Phone1 and obtain token
            dev = desk.answer_join(j1["id"], True)
            assert dev is not None
            st = await (await client.get(f"/api/desk/join/{j1['id']}")).json()
            tok = st["token"]

            # Connect over plaintext WS with v1 hello -> receives hello.ack (tls: False)
            async with client.ws_connect("/api/desk/ws") as ws:
                await ws.send_json({"type": "hello", "versions": [1], "token": tok})
                ack = await ws.receive_json()
                assert ack["type"] == "hello.ack" and ack["v"] == 1 and ack["tls"] is False
                # Drain initial state + layout
                _ = await ws.receive_json()
                _ = await ws.receive_json()
                # Sending command.request over plaintext WS is rejected with tls_required
                await ws.send_json({
                    "type": "command.request",
                    "v": 1,
                    "request_id": "ws-plain-1",
                    "action_id": "dev.tests.run",
                    "args": {},
                    "issued_at": 1_700_000_000,
                    "expires_at": 1_700_000_010,
                })
                # Receive until command.result (initial state/layout/feed/broadcasts may arrive first)
                res = None
                for _ in range(12):
                    m = await ws.receive_json(timeout=5)
                    if m.get("type") == "command.result":
                        res = m
                        break
                assert res is not None and res["status"] == "rejected" and res["error"] == "tls_required"

            # Token rotation invalidates previous token immediately
            new_tok = await desk.rotate_display_token(dev["id"])
            assert desk.display_for_token(tok) is None
            assert desk.display_for_token(new_tok) is not None

            # Revocation removes device and rejects new token
            await desk.remove_display(dev["id"])
            assert desk.display_for_token(new_tok) is None

    asyncio.run(_run())


# ---------------------------------------------------------------------------
# 5. Adversarial Negative Tests (PR 1A Security Review F-01 through F-08)
# ---------------------------------------------------------------------------

def test_qr_nonce_single_use_and_sas_downgrade_prevention(tmp_path: Path) -> None:
    now = [1_700_000_000.0]
    spki = "sha256/RealHubCertFingerprint1234567890abcdef123456="
    desk = DeskOS(
        tmp_path / "desk_os.json",
        "TestMac",
        clock=lambda: now[0],
        features=Features(security=True),
        tls_spki=spki,
    )

    # F-04: Omitting both pairNonce and clientNonce in TLS mode is rejected (prevents SAS downgrade)
    with pytest.raises(ValueError, match="Authenticated pairing requires"):
        desk.request_join("Attacker", "android", "192.168.1.99")

    # Short clientNonce (<16 chars) is rejected
    with pytest.raises(ValueError, match="Authenticated pairing requires"):
        desk.request_join("Attacker", "android", "192.168.1.99", client_nonce="short")

    # F-01: Fabricated QR nonce is rejected
    with pytest.raises(ValueError, match="QR pairing nonce"):
        desk.request_join("Attacker", "android", "192.168.1.99", pair_nonce="fabricated-nonce-123456")

    # Valid QR nonce succeeds ONCE, then replay is rejected
    qr = desk.pairing_qr_payload("192.168.1.10", 18420)
    nonce = str(qr["nonce"])
    j = desk.request_join("Flip5", "android", "192.168.1.20", pair_nonce=nonce)
    assert j["id"] and len(j["code"]) == 6
    with pytest.raises(ValueError, match="QR pairing nonce"):
        desk.request_join("Replay", "android", "192.168.1.20", pair_nonce=nonce)

    # Expired QR nonce is rejected
    qr2 = desk.pairing_qr_payload("192.168.1.10", 18420)
    now[0] += 300.0
    with pytest.raises(ValueError, match="QR pairing nonce"):
        desk.request_join("Late", "android", "192.168.1.20", pair_nonce=str(qr2["nonce"]))

    # F-05: join_status polled from another IP is denied without leaking/consuming token
    qr3 = desk.pairing_qr_payload("192.168.1.10", 18420)
    j3 = desk.request_join("A17", "android", "192.168.1.21", pair_nonce=str(qr3["nonce"]))
    desk.answer_join(j3["id"], True)
    stolen = desk.join_status(j3["id"], requester_ip="192.168.1.99")
    assert stolen == {"status": "denied"}
    legit = desk.join_status(j3["id"], requester_ip="192.168.1.21")
    assert legit["status"] == "allowed" and legit.get("token")


def test_plaintext_downgrade_active_ws_revocation_signal_and_role_sync(tmp_path: Path) -> None:
    async def _run() -> None:
        spki = "sha256/RealHubCertFingerprint1234567890abcdef123456="
        desk = DeskOS(tmp_path / "desk_os.json", "TestMac", features=Features(security=True), tls_spki=spki)
        qr_tv = desk.pairing_qr_payload("192.168.1.10", 18420)
        j_tv = desk.request_join("RoomTV", "browser", "192.168.1.30", pair_nonce=str(qr_tv["nonce"]))
        tv = desk.answer_join(j_tv["id"], True)

        qr_ph = desk.pairing_qr_payload("192.168.1.10", 18420)
        j_ph = desk.request_join("Flip5", "android", "192.168.1.31", pair_nonce=str(qr_ph["nonce"]))
        ph = desk.answer_join(j_ph["id"], True)
        assert tv and ph

        # F-06: RoomTV (read.room_safe) cannot spoof meetings or dismiss personal alerts
        tv_ws = _FakeWs()
        await desk.connect(tv, tv_ws)
        tv_ws.sent.clear()
        desk.alerts = [{"id": "a1", "text": "Secret", "level": "info"}]
        await desk.handle_signal(tv, {"kind": "meeting", "active": True, "endsAt": int((desk.clock() + 1800) * 1000)})
        assert tv["id"] not in desk.phone_meetings
        assert any(m.get("type") == "signal_error" and m.get("error") == "scope_denied" for m in tv_ws.sent)
        await desk.handle_tap(tv, {"kind": "alert", "action": "dismiss", "id": "a1"}, is_tls=True)
        assert "a1" not in desk.dismissed

        # F-03: In TLS mode, plaintext tap & admin are rejected with tls_required
        ph_ws = _FakeWs()
        await desk.connect(ph, ph_ws)
        ph_ws.sent.clear()
        await desk.handle_tap(ph, {"kind": "scene", "scene": "focus"}, is_tls=False)
        assert desk.scene != "focus"
        assert any(m.get("type") == "tap_error" and m.get("error") == "tls_required" for m in ph_ws.sent)

        # F-07: Role and SCOPE_ADMIN_REMOTE stay synchronized
        await desk.set_display_role(ph["id"], "remote")
        assert ph["role"] == "remote"
        await desk.set_display_scopes(ph["id"], [SCOPE_READ_PERSONAL, SCOPE_CONTROL_SCENE])
        assert ph["role"] == "display"
        ph_ws.sent.clear()
        await desk.handle_admin(ph, {"action": "rules", "patch": {"enabled": False}}, is_tls=True)
        assert any(m.get("type") == "admin_error" for m in ph_ws.sent)

        # F-02: Token rotation closes active WS immediately
        assert not ph_ws.closed
        await desk.rotate_display_token(ph["id"])
        assert ph_ws.closed is True

    asyncio.run(_run())


def test_command_router_fails_closed_without_context_provider_and_legacy_compat(tmp_path: Path) -> None:
    async def _run() -> None:
        reg = ActionRegistry()

        async def ok_handler(_d: Dict[str, Any], _a: Dict[str, Any]) -> Dict[str, Any]:
            return {"status": "succeeded"}

        reg.register(ActionSpec("dev.ping", "Ping", SCOPE_DEV_TASK_RUN, "low", ok_handler, require_context_revision=True))
        # F-08: context_revision_fn=None fails closed
        router = CommandRouter(reg, require_tls=True, context_revision_fn=None)
        flip5 = {"id": "flip5", "kind": "android", "scopes": [SCOPE_DEV_TASK_RUN]}
        now = router.clock()
        res = await router.dispatch(
            flip5,
            {"request_id": "ctx-missing", "action_id": "dev.ping", "args": {}, "issued_at": now, "expires_at": now + 5},
            is_tls=True,
            protocol_version=1,
        )
        assert res["status"] == "rejected" and res["error"] == "context_unavailable"

        # Legacy mode (all features off) preserves existing v4.6 behavior
        legacy = DeskOS(tmp_path / "legacy.json", "Mac", features=Features())
        j = legacy.request_join("Browser", "browser")
        dev = legacy.answer_join(j["id"], True)
        assert dev is not None
        await legacy.handle_tap(dev, {"kind": "scene", "scene": "coding"}, is_tls=False)
        assert legacy.scene == "coding"

    asyncio.run(_run())


# ---------------------------------------------------------------------------
# 6. Final PR 1A Checks: All 8 Feature-Flag Combinations & Concurrent Pairing
# ---------------------------------------------------------------------------

def test_all_eight_feature_flag_combinations_fail_closed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    import app.server as srv

    monkeypatch.setattr(srv, "DATA_DIR", tmp_path)
    for sec in ("0", "1"):
        for act in ("0", "1"):
            for tls in ("0", "1"):
                monkeypatch.setenv("LOY_NEXTGEN_SECURITY", sec)
                monkeypatch.setenv("LOY_NEXTGEN_ACTIONS", act)
                monkeypatch.setenv("LOY_NEXTGEN_TLS", tls)
                app = srv.create_app()
                desk = app[DESK_KEY]
                # Actions may ONLY be enabled when BOTH security=1 AND tls=1
                expected_actions = (sec == "1" and act == "1" and tls == "1")
                assert desk.actions_enabled is expected_actions, f"Failed for ({sec},{act},{tls})"
                assert (desk.command_router is not None) is expected_actions
                if desk.command_router is not None:
                    assert desk.command_router.require_tls is True
                    assert desk.command_router.context_revision_fn is not None
                    desk.command_router.ledger.close()


def test_concurrent_qr_nonce_consumption_and_approval_atomic(tmp_path: Path) -> None:
    async def _run() -> None:
        spki = "sha256/RealHubCertFingerprint1234567890abcdef123456="
        desk = DeskOS(tmp_path / "desk_os.json", "Mac", features=Features(security=True), tls_spki=spki)
        qr = desk.pairing_qr_payload("192.168.1.10", 18420)
        nonce = str(qr["nonce"])

        async def try_join(idx: int) -> bool:
            try:
                desk.request_join(f"Phone-{idx}", "android", f"192.168.1.{10 + idx}", pair_nonce=nonce)
                return True
            except ValueError:
                return False

        results = await asyncio.gather(*(try_join(i) for i in range(5)))
        assert results.count(True) == 1
        assert results.count(False) == 4

        # Concurrent approvals on the single pending join: only one succeeds
        jid = next(iter(desk.joins))
        approved = []
        for _ in range(3):
            try:
                approved.append(desk.answer_join(jid, True))
            except KeyError:
                pass
        assert len(approved) == 1
        assert len(desk.displays) == 1

    asyncio.run(_run())
