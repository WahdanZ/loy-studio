"""
In-app self-updater: checks GitHub Releases, downloads the portable build for this OS and CPU,
verifies it (SHA256SUMS + optional Ed25519 signature, app/update_signing.py), and swaps it in
with a small helper script after the app exits.

The official repository is public, so checks run anonymously; a token saved in Settings (private
forks) or LOY_GITHUB_TOKEN is the only credential ever sent. Routes: `add_routes()`.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Awaitable, Callable, Dict, List, Optional

from aiohttp import web

from app.paths import DATA_DIR, GH_TOKEN_FILE
from app.release_config import RELEASE_VERSION as APP_VERSION
from app.update_signing import verify_release

log = logging.getLogger("loy.server")

GITHUB_REPO = "WahdanZ/loy-studio"


async def _no_restart_hook(_reason: str) -> None:
    return None


# Called right before the app exits for the swap (the server disconnects BLE gracefully here).
_before_restart: Callable[[str], Awaitable[None]] = _no_restart_hook


def add_routes(router: web.UrlDispatcher, *, before_restart: Callable[[str], Awaitable[None]]) -> None:
    """Register /api/update/*; `before_restart` runs before the process exits to install an update."""
    global _before_restart
    _before_restart = before_restart
    router.add_get("/api/update/check", handle_update_check)
    router.add_post("/api/update/token", handle_update_token)
    router.add_post("/api/update/apply", handle_update_apply)



def _parse_semver(v: str) -> tuple[int, ...]:
    nums = [int(p) for p in re.findall(r"\d+", str(v or "0"))]
    return tuple(nums[:3] + [0] * max(0, 3 - len(nums)))


def _get_github_token() -> str:
    """Optional token for a private fork: one the user saved in Settings, else LOY_GITHUB_TOKEN.

    The official repo is public, so the update check normally runs anonymously. We never borrow
    the user's general credentials (`gh auth token`, a shell-wide GITHUB_TOKEN): those carry far
    more scope than reading releases and would leave the machine on every update check.
    """
    try:
        tok = GH_TOKEN_FILE.read_text(encoding="utf-8").strip() if GH_TOKEN_FILE.exists() else ""
    except OSError:
        tok = ""
    return tok or (os.environ.get("LOY_GITHUB_TOKEN") or "").strip()


def _machine_arch() -> str:
    import platform

    m = platform.machine().lower()
    if m in ("arm64", "aarch64"):
        return "arm64"
    if m in ("x86_64", "amd64"):
        return "x64"
    return m


def _pick_release_asset(assets: List[Dict[str, Any]]) -> tuple[Optional[Dict[str, Any]], Optional[str]]:
    """Choose the portable zip for this OS *and* CPU. Returns (asset, error)."""
    want_os = "macos" if sys.platform == "darwin" else ("windows" if sys.platform == "win32" else "linux")
    arch = _machine_arch()
    arch_aliases = {"arm64": ("arm64", "aarch64", "universal"), "x64": ("x64", "x86_64", "amd64", "intel", "universal")}
    zips = [a for a in assets if str(a.get("name", "")).lower().endswith(".zip") and want_os in str(a.get("name", "")).lower()]
    if not zips:
        return None, f"No {want_os} build in this release"
    for alias in arch_aliases.get(arch, (arch,)):
        for a in zips:
            if alias in str(a.get("name", "")).lower():
                return a, None
    named_archs = [al for als in arch_aliases.values() for al in als]
    untagged = [a for a in zips if not any(al in str(a.get("name", "")).lower() for al in named_archs)]
    if untagged:
        return untagged[0], None
    return None, f"This release has no {want_os} build for your CPU ({arch})"


def _check_github_update() -> Dict[str, Any]:
    from app.smart_features import _build_ssl_context

    tok = _get_github_token()
    headers = {"Accept": "application/vnd.github+json", "User-Agent": f"LOY-Studio/{APP_VERSION}"}
    req = urllib.request.Request(f"https://api.github.com/repos/{GITHUB_REPO}/releases/latest", headers=headers)
    if tok:
        req.add_unredirected_header("Authorization", f"Bearer {tok}")
    try:
        with urllib.request.urlopen(req, timeout=8, context=_build_ssl_context()) as r:
            rel = json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        if e.code in (401, 403, 404):
            return {
                "ok": False,
                "current_version": APP_VERSION,
                "auth_needed": True,
                "error": "GitHub refused the update check. For a private fork, add a read-only token in Device → App Updates.",
            }
        raise

    tag = str(rel.get("tag_name") or "").lstrip("vV")
    assets = rel.get("assets") or []
    chosen, asset_error = _pick_release_asset(assets)
    by_name = {str(a.get("name", "")): a for a in assets}
    sums = by_name.get("SHA256SUMS")
    sig = by_name.get("SHA256SUMS.sig")
    return {
        "ok": True,
        "current_version": APP_VERSION,
        "latest_version": tag,
        "update_available": _parse_semver(tag) > _parse_semver(APP_VERSION),
        "release_url": rel.get("html_url") or f"https://github.com/{GITHUB_REPO}/releases",
        "release_notes": (rel.get("body") or "")[:600],
        "asset_name": chosen.get("name") if chosen else None,
        "asset_error": asset_error,
        "asset_api_url": chosen.get("url") if chosen else None,
        "asset_download_url": chosen.get("browser_download_url") if chosen else None,
        "sums_url": (sums or {}).get("url"),
        "sig_url": (sig or {}).get("url"),
        "signed_release": bool(sig),
        "is_portable": bool(getattr(sys, "frozen", False)),
        "has_token": bool(tok),
    }


async def handle_update_check(_req: web.Request) -> web.Response:
    try:
        info = await asyncio.to_thread(_check_github_update)
        return web.json_response(info)
    except Exception as exc:
        return web.json_response({"ok": False, "current_version": APP_VERSION, "error": str(exc)}, status=500)


async def handle_update_token(req: web.Request) -> web.Response:
    """Loopback-only (middleware)."""
    body = await req.json()
    tok = str(body.get("token") or "").strip()
    if tok:
        if len(tok) > 400 or any(c.isspace() for c in tok):
            return web.json_response({"error": "That does not look like a GitHub token"}, status=400)
        atomic_write_text_private(GH_TOKEN_FILE, tok)
    else:
        GH_TOKEN_FILE.unlink(missing_ok=True)
    return web.json_response({"ok": True, "has_token": bool(tok)})


def atomic_write_text_private(path: Path, text: str) -> None:
    from app.storage import atomic_write_text

    atomic_write_text(path, text, private=True)


def _github_download(url: str, dest: Optional[Path], tok: str, max_bytes: int) -> bytes:
    """Download a release asset via the API URL. The token is never forwarded on the CDN redirect."""
    from app.smart_features import _build_ssl_context

    req = urllib.request.Request(url, headers={"Accept": "application/octet-stream", "User-Agent": f"LOY-Studio/{APP_VERSION}"})
    if tok and urllib.parse.urlsplit(url).hostname == "api.github.com":
        req.add_unredirected_header("Authorization", f"Bearer {tok}")
    h = hashlib.sha256()
    buf = bytearray()
    total = 0
    with urllib.request.urlopen(req, timeout=120, context=_build_ssl_context()) as r:
        out = dest.open("wb") if dest else None
        try:
            for chunk in iter(lambda: r.read(1 << 20), b""):
                total += len(chunk)
                if total > max_bytes:
                    raise ValueError("Download is larger than expected")
                h.update(chunk)
                if out:
                    out.write(chunk)
                else:
                    buf.extend(chunk)
        finally:
            if out:
                out.close()
    return h.hexdigest().encode("ascii") if dest else bytes(buf)


# The swap scripts take every path as a positional argument (never string-interpolated into
# shell code), wait for this process to exit, then atomically swap and relaunch.
_MAC_SWAP_SH = r'''#!/bin/sh
LOG="$1"; OLD_PID="$2"; NEW_APP="$3"; TARGET="$4"; TMP_DIR="$5"
STAGE="$TARGET.new"; BACKUP="$TARGET.old"
echo "=== LOY Studio update started $(date) ===" > "$LOG"
echo "Installing $NEW_APP -> $TARGET (waiting for PID $OLD_PID)" >> "$LOG"
i=0
while kill -0 "$OLD_PID" 2>/dev/null && [ $i -lt 120 ]; do sleep 0.25; i=$((i + 1)); done
sleep 0.4
rm -rf "$STAGE" "$BACKUP" >> "$LOG" 2>&1
if ! ditto "$NEW_APP" "$STAGE" >> "$LOG" 2>&1; then echo "ERROR: ditto failed" >> "$LOG"; exit 1; fi
xattr -cr "$STAGE" >> "$LOG" 2>&1 || true
if [ -e "$TARGET" ]; then
  if ! mv "$TARGET" "$BACKUP" >> "$LOG" 2>&1; then echo "ERROR: could not move existing app to backup" >> "$LOG"; rm -rf "$STAGE"; exit 1; fi
fi
if ! mv "$STAGE" "$TARGET" >> "$LOG" 2>&1; then
  echo "ERROR: could not move staged app into place; restoring backup" >> "$LOG"
  [ -e "$BACKUP" ] && mv "$BACKUP" "$TARGET" >> "$LOG" 2>&1
  exit 1
fi
rm -rf "$BACKUP" >> "$LOG" 2>&1 || true
echo "Launching $TARGET" >> "$LOG"
open -n "$TARGET" >> "$LOG" 2>&1 || open "$TARGET" >> "$LOG" 2>&1
rm -rf "$TMP_DIR" >> "$LOG" 2>&1 || true
echo "=== Update complete $(date) ===" >> "$LOG"
'''

_WIN_SWAP_BAT = (
    "@echo off\r\n"
    "setlocal\r\n"
    'set "NEW_EXE=%~1"\r\n'
    'set "TARGET=%~2"\r\n'
    'set "TMP_DIR=%~3"\r\n'
    'set "OLD_PID=%~4"\r\n'
    ":waitloop\r\n"
    'tasklist /FI "PID eq %OLD_PID%" 2>nul | find "%OLD_PID%" >nul\r\n'
    "if not errorlevel 1 (\r\n"
    "  timeout /t 1 /nobreak >nul\r\n"
    "  goto waitloop\r\n"
    ")\r\n"
    'copy /y "%NEW_EXE%" "%TARGET%.new" >nul\r\n'
    "if errorlevel 1 exit /b 1\r\n"
    'move /y "%TARGET%.new" "%TARGET%" >nul\r\n'
    'start "" "%TARGET%"\r\n'
    'rmdir /s /q "%TMP_DIR%" >nul 2>&1\r\n'
)

_update_lock = asyncio.Lock()


async def handle_update_apply(_req: web.Request) -> web.Response:
    """Loopback-only (middleware). Download, VERIFY, then swap & relaunch."""
    if _update_lock.locked():
        return web.json_response({"ok": False, "error": "An update is already in progress"}, status=409)
    async with _update_lock:
        return await _apply_update()


async def _apply_update() -> web.Response:
    try:
        info = await asyncio.to_thread(_check_github_update)
    except Exception as exc:
        return web.json_response({"ok": False, "error": f"Update check failed: {exc}"}, status=500)

    if not info.get("ok"):
        return web.json_response(info, status=400)
    asset_url = info.get("asset_api_url") or info.get("asset_download_url")
    if not asset_url:
        return web.json_response({"ok": False, "error": info.get("asset_error") or "No matching portable asset found"}, status=404)

    if not getattr(sys, "frozen", False):
        return web.json_response({
            "ok": True,
            "mode": "browser",
            "release_url": info["release_url"],
            "message": "Running from source — open the Release URL or run git pull.",
        })
    if not info.get("sums_url"):
        return web.json_response({
            "ok": False,
            "error": "This release has no SHA256SUMS, so it can't be verified. Download it manually from the release page.",
            "release_url": info["release_url"],
        }, status=400)

    tok = _get_github_token()
    tmp_dir = Path(tempfile.mkdtemp(prefix="loy_update_"))
    asset_name = str(info.get("asset_name") or "update.zip")
    zip_path = tmp_dir / Path(asset_name).name

    try:
        sums = await asyncio.to_thread(_github_download, info["sums_url"], None, tok, 64 * 1024)
        sig = await asyncio.to_thread(_github_download, info["sig_url"], None, tok, 4096) if info.get("sig_url") else None
        zip_sha = (await asyncio.to_thread(_github_download, asset_url, zip_path, tok, 600 * 1024 * 1024)).decode("ascii")
        verdict = verify_release(sums, sig, asset_name, zip_sha)
        log.info("Update %s verified (sha256 %s, signed=%s)", asset_name, zip_sha, verdict["signed"])
    except Exception as exc:
        shutil.rmtree(tmp_dir, ignore_errors=True)
        log.warning("Update download/verification failed: %s", exc)
        return web.json_response({"ok": False, "error": f"Update not installed: {exc}"}, status=500)

    install_path = ""
    log_path = str(DATA_DIR / "update.log")
    cur_pid = os.getpid()

    try:
        if sys.platform == "darwin":
            exe_path = Path(sys.executable).resolve()
            app_bundle = next((p for p in exe_path.parents if p.suffix == ".app"), None)
            if not app_bundle:
                return web.json_response({"ok": False, "error": "Could not locate .app bundle path"}, status=500)

            extract_dir = tmp_dir / "extracted"
            extract_dir.mkdir(exist_ok=True)
            await asyncio.to_thread(subprocess.check_call, ["ditto", "-x", "-k", str(zip_path), str(extract_dir)])
            new_app = next(extract_dir.rglob("*.app"), None)
            if not new_app:
                return web.json_response({"ok": False, "error": "Downloaded archive did not contain a .app bundle"}, status=500)

            # macOS App Translocation (read-only random mount) or a non-writable parent: install to Applications
            is_translocated = "/AppTranslocation/" in str(app_bundle)
            if is_translocated or not os.access(app_bundle.parent, os.W_OK):
                apps_dir = Path("/Applications")
                if apps_dir.is_dir() and os.access(apps_dir, os.W_OK):
                    target_app = apps_dir / new_app.name
                else:
                    user_apps = Path.home() / "Applications"
                    user_apps.mkdir(parents=True, exist_ok=True)
                    target_app = user_apps / new_app.name
            else:
                target_app = app_bundle

            install_path = str(target_app)
            swap_sh = tmp_dir / "swap.sh"
            swap_sh.write_text(_MAC_SWAP_SH, encoding="utf-8")
            swap_sh.chmod(0o700)
            # Gracefully disconnect BLE (waits for any transfer) before launching the swap script
            await _before_restart("in-app update")
            subprocess.Popen(
                ["/bin/sh", str(swap_sh), log_path, str(cur_pid), str(new_app), str(target_app), str(tmp_dir)],
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                start_new_session=True,
            )
        elif sys.platform == "win32":
            import zipfile

            exe_path = Path(sys.executable).resolve()
            extract_dir = tmp_dir / "extracted"

            def _extract_win() -> None:
                with zipfile.ZipFile(zip_path, "r") as zf:
                    zf.extractall(extract_dir)

            await asyncio.to_thread(_extract_win)
            new_exe = next(extract_dir.rglob("*.exe"), None)
            if not new_exe:
                return web.json_response({"ok": False, "error": "Downloaded archive did not contain an .exe"}, status=500)

            install_path = str(exe_path)
            bat = tmp_dir / "swap.bat"
            bat.write_text(_WIN_SWAP_BAT, encoding="utf-8")
            await _before_restart("in-app update")
            subprocess.Popen(
                ["cmd", "/c", str(bat), str(new_exe), str(exe_path), str(tmp_dir), str(cur_pid)],
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                creationflags=0x00000008,
            )
        else:
            shutil.rmtree(tmp_dir, ignore_errors=True)
            return web.json_response({
                "ok": True,
                "mode": "browser",
                "release_url": info["release_url"],
                "message": "Auto-replace is supported on macOS & Windows; opened GitHub Release page.",
            })
    except Exception as exc:
        shutil.rmtree(tmp_dir, ignore_errors=True)
        log.exception("Preparing update install failed")
        return web.json_response({"ok": False, "error": f"Install preparation failed: {exc}"}, status=500)

    # Exit shortly after returning HTTP 200 so the swap script replaces & relaunches cleanly
    asyncio.get_running_loop().call_later(0.6, lambda: os._exit(0))
    return web.json_response({
        "ok": True,
        "restarting": True,
        "latest_version": info["latest_version"],
        "install_path": install_path,
        "log_path": log_path,
        "signed": verdict["signed"],
    })
