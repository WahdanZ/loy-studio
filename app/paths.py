"""
Where LOY Studio's files live: the bundled assets and the user's data folder.

Frozen macOS builds keep user data in ~/Library/Application Support/LOY Studio (never inside the
.app, so in-app updates never wipe it); a dev checkout uses `app/`; LOY_DATA_DIR overrides both.
"""
from __future__ import annotations

import os
import shutil
import sys
from pathlib import Path
from typing import Optional

PROJECT_ROOT = Path(__file__).resolve().parent.parent
BUNDLE_ROOT = Path(getattr(sys, "_MEIPASS", PROJECT_ROOT))
STATIC_DIR = BUNDLE_ROOT / "app" / "static"
GIFS_DIR = BUNDLE_ROOT / "gifs"


def _resolve_data_dir() -> Path:
    """Use a persistent data folder outside the .app bundle when frozen, or `app/` in dev."""
    override = os.environ.get("LOY_DATA_DIR", "").strip()
    if override:  # tests / custom installs
        target = Path(override).expanduser()
        target.mkdir(parents=True, exist_ok=True)
        return target
    if getattr(sys, "frozen", False):
        exe_path = Path(sys.executable).resolve()
        app_bundle = next((p for p in exe_path.parents if p.suffix == ".app"), None)
        if sys.platform == "darwin" and app_bundle is not None:
            # Always keep macOS user data outside the .app bundle so in-app updates never wipe it
            # and macOS App Translocation / codesign never breaks.
            target = Path.home() / "Library" / "Application Support" / "LOY Studio"
            try:
                target.mkdir(parents=True, exist_ok=True)
            except OSError:
                target = Path.home() / ".loy-studio"
                target.mkdir(parents=True, exist_ok=True)
            # One-time migration from legacy inside-bundle LOY-Studio-Data if present
            legacy = exe_path.parent / "LOY-Studio-Data"
            if legacy.is_dir() and not any(target.iterdir()):
                try:
                    for item in legacy.iterdir():
                        dst = target / item.name
                        if not dst.exists():
                            if item.is_dir():
                                shutil.copytree(item, dst)
                            else:
                                shutil.copy2(item, dst)
                except Exception:
                    pass
            return target
        candidate = exe_path.parent / "LOY-Studio-Data"
        try:
            candidate.mkdir(parents=True, exist_ok=True)
            test_file = candidate / ".write_test"
            test_file.write_text("ok", encoding="utf-8")
            test_file.unlink(missing_ok=True)
            return candidate
        except OSError:
            fallback = Path.home() / ".loy-studio"
            fallback.mkdir(parents=True, exist_ok=True)
            return fallback
    return Path(__file__).resolve().parent


DATA_DIR = _resolve_data_dir()
LIBRARY_FILE = DATA_DIR / "local_library.json"
LAST_DEVICE_FILE = DATA_DIR / ".last_device.json"
SCHEDULE_FILE = DATA_DIR / "work_schedule.json"
SMART_CONFIG_FILE = DATA_DIR / "smart_config.json"
LAN_AUTH_FILE = DATA_DIR / ".lan_auth.json"
GH_TOKEN_FILE = DATA_DIR / ".github_token"
NOW_PLAYING_FILE = DATA_DIR / ".now_playing.json"
DISPLAY_STATE_FILE = DATA_DIR / ".display_state.json"
USER_GIFS_DIR = DATA_DIR / "user_gifs"  # GIFs saved by the user (never inside the read-only app bundle)


def _resolve_gif(name: str) -> Optional[Path]:
    """Find a GIF by bare file name in the bundled pack or the user's saved GIFs (no path traversal)."""
    fname = Path(str(name or "")).name
    if not fname:
        return None
    for base in (GIFS_DIR, USER_GIFS_DIR):
        cand = base / fname
        if cand.is_file():
            return cand
    return None
