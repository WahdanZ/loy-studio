"""The Matter bridge reaches the HTTPS hub with no LOY_URL, trusting only the hub's own certificate."""
from __future__ import annotations

import asyncio
import json
import os
import shutil
import socket
from pathlib import Path

import pytest
from aiohttp import web

from app.security_core.tls import ensure_hub_tls_identity

REPO_ROOT = Path(__file__).resolve().parent.parent
pytestmark = pytest.mark.skipif(shutil.which("node") is None, reason="node is not installed")


def _free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


async def _run_client(env: dict) -> tuple[int, dict]:
    proc = await asyncio.create_subprocess_exec(
        "node", str(REPO_ROOT / "matter" / "loy_client.mjs"), "/api/status",
        env=env, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
    )
    out, err = await asyncio.wait_for(proc.communicate(), timeout=20)
    return proc.returncode, json.loads((out or err).decode().strip().splitlines()[-1])


def test_bridge_client_uses_https_with_the_hub_certificate(tmp_path):
    hub_dir, other_dir = tmp_path / "hub", tmp_path / "other"
    hub_id = ensure_hub_tls_identity(hub_dir / "tls", san_hosts=[])
    ensure_hub_tls_identity(other_dir / "tls", san_hosts=[])  # a different hub's certificate
    port = _free_port()

    async def body() -> None:
        app = web.Application()
        app.router.add_get("/api/status", lambda _r: web.json_response({"connected": False}))
        runner = web.AppRunner(app)
        await runner.setup()
        await web.TCPSite(runner, "127.0.0.1", port, ssl_context=hub_id.build_ssl_context()).start()
        base_env = {"PATH": os.environ["PATH"], "HOME": str(tmp_path), "LOY_PORT": str(port)}
        try:
            code, res = await _run_client({**base_env, "LOY_DATA_DIR": str(hub_dir)})
            assert code == 0 and res["ok"] and res["base"].startswith("https://127.0.0.1:")
            assert res["status"] == {"connected": False}
            # Only the hub's own certificate is trusted: another certificate is refused.
            code, res = await _run_client({**base_env, "LOY_CERT": str(other_dir / "tls" / "hub.crt"),
                                           "LOY_DATA_DIR": str(tmp_path / "none")})
            assert code != 0 and not res["ok"]
        finally:
            await runner.cleanup()
    asyncio.run(body())


_FOLLOW_SCRIPT = """
import { createHubClient } from %s;
import readline from "node:readline";
const client = createHubClient();
const lines = readline.createInterface({ input: process.stdin });
for await (const _ of lines) {
  try {
    const status = await client.request("GET", "/api/status", undefined, { timeoutMs: 5000 });
    console.log(JSON.stringify({ ok: true, base: client.hub.base, status }));
  } catch (err) {
    console.log(JSON.stringify({ ok: false, base: client.hub.base, error: err.message }));
  }
}
"""


def test_bridge_client_follows_the_hub_across_scheme_changes(tmp_path):
    """The bridge keeps one client for its lifetime: it must follow an HTTP gateway that restarts
    on HTTPS (new certificate) and back, without being restarted itself."""
    data_dir = tmp_path / "data"
    data_dir.mkdir()
    port = _free_port()
    script = _FOLLOW_SCRIPT % json.dumps((REPO_ROOT / "matter" / "loy_client.mjs").as_uri())

    async def serve(ssl_context, label):
        app = web.Application()
        app.router.add_get("/api/status", lambda _r: web.json_response({"hub": label}))
        runner = web.AppRunner(app)
        await runner.setup()
        await web.TCPSite(runner, "127.0.0.1", port, ssl_context=ssl_context).start()
        return runner

    async def body() -> None:
        env = {"PATH": os.environ["PATH"], "HOME": str(tmp_path), "LOY_PORT": str(port), "LOY_DATA_DIR": str(data_dir)}
        proc = await asyncio.create_subprocess_exec(
            "node", "--input-type=module", "-e", script, env=env,
            stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
        )

        async def ask() -> dict:
            proc.stdin.write(b"go\n")
            await proc.stdin.drain()
            return json.loads((await asyncio.wait_for(proc.stdout.readline(), timeout=20)).decode())

        try:
            runner = await serve(None, "http")  # an upgraded --lan gateway: no certificate yet
            res = await ask()
            assert res["ok"] and res["status"] == {"hub": "http"} and res["base"].startswith("http://")
            await runner.cleanup()

            hub_id = ensure_hub_tls_identity(data_dir / "tls", san_hosts=[])  # restarted with --https
            runner = await serve(hub_id.build_ssl_context(), "https")
            res = await ask()
            assert res["ok"] and res["status"] == {"hub": "https"} and res["base"].startswith("https://")
            await runner.cleanup()

            runner = await serve(None, "http-again")  # back to --http, certificate still on disk
            res = await ask()
            assert res["ok"] and res["status"] == {"hub": "http-again"} and res["base"].startswith("http://")
            await runner.cleanup()
        finally:
            proc.stdin.close()
            await proc.wait()
    asyncio.run(body())
