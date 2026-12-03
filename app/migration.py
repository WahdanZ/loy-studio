"""
P8 Safe Migration & Rollback Utility (v4.6.x -> v5.0.0-rc.1).

Preserves user content (layouts, clock preferences, GIFs/artwork, automation settings, trusted
workspaces, privacy choices) while NEVER copying plaintext auth tokens or insecure legacy pairing
credentials (forcing clean TLS/SAS re-pairing for paired displays). Always creates a timestamped
backup before writing and supports deterministic rollback.
"""
from __future__ import annotations

import json
import shutil
import time
from pathlib import Path
from typing import Any, Dict, List

PRESERVED_FILES = (
    "deck_studio.json",
    "work_schedule.json",
    "workspaces.json",
    "pixel_config.json",
    "smart_config.json",
)

PRESERVED_DIRS = (
    "user_gifs",
)

# Fields stripped from desk_os.json during migration so legacy plaintext credentials are NEVER copied
_SENSITIVE_DISPLAY_KEYS = ("token", "tokenHash", "secret", "authToken", "password", "apiKey")


def sanitize_desk_os_config(raw: Dict[str, Any]) -> Dict[str, Any]:
    """Preserve scenes, custom scenes, rules, timer, layouts, and display metadata while stripping legacy tokens."""
    out = dict(raw)
    out["schemaVersion"] = 2
    out["migratedFromVersion"] = raw.get("schemaVersion", 1)
    out["migratedAt"] = int(time.time() * 1000)

    # Strip any legacy host password / raw secret fields if present
    for k in ("password", "authPassword", "legacyToken", "secret"):
        out.pop(k, None)

    cleaned_displays: List[Dict[str, Any]] = []
    for d in raw.get("displays", []):
        if not isinstance(d, dict):
            continue
        item = {k: v for k, v in d.items() if k not in _SENSITIVE_DISPLAY_KEYS}
        item["requiresRepairing"] = True
        item["revoked"] = False
        cleaned_displays.append(item)
    out["displays"] = cleaned_displays
    return out


def migrate_data_dir(
    source_dir: Path,
    target_dir: Path,
    *,
    backup_root: Path | None = None,
) -> Dict[str, Any]:
    """
    Non-destructively migrate a v4.6 LOY Studio data directory into a new v5.0 target directory.
    Never modifies source_dir. Creates a timestamped backup if target_dir already exists.
    """
    src = Path(source_dir).resolve()
    dst = Path(target_dir).resolve()
    if not src.exists():
        raise FileNotFoundError(f"Source data directory does not exist: {src}")
    if src == dst:
        raise ValueError("Refusing in-place migration: target_dir must be separate from source_dir.")

    backup_path: Path | None = None
    if dst.exists():
        b_root = Path(backup_root) if backup_root else dst.parent / f"{dst.name}.backup-{int(time.time())}"
        shutil.copytree(dst, b_root)
        backup_path = b_root
    else:
        dst.mkdir(parents=True, exist_ok=True)

    copied_files: List[str] = []
    copied_dirs: List[str] = []
    displays_requiring_repairing = 0

    # 1. Sanitize and migrate desk_os.json
    src_desk = src / "desk_os.json"
    if src_desk.exists():
        raw = json.loads(src_desk.read_text(encoding="utf-8"))
        sanitized = sanitize_desk_os_config(raw)
        displays_requiring_repairing = len(sanitized.get("displays", []))
        (dst / "desk_os.json").write_text(json.dumps(sanitized, indent=2), encoding="utf-8")
        copied_files.append("desk_os.json")

    # 2. Preserve user config JSONs
    for fname in PRESERVED_FILES:
        sp = src / fname
        if sp.exists():
            shutil.copy2(sp, dst / fname)
            copied_files.append(fname)

    # 3. Preserve user GIFs & artwork directories
    for dname in PRESERVED_DIRS:
        sd = src / dname
        if sd.is_dir():
            dd = dst / dname
            if dd.exists():
                shutil.rmtree(dd)
            shutil.copytree(sd, dd)
            copied_dirs.append(dname)

    return {
        "ok": True,
        "source_dir": str(src),
        "target_dir": str(dst),
        "backup_dir": str(backup_path) if backup_path else None,
        "copied_files": copied_files,
        "copied_dirs": copied_dirs,
        "displays_requiring_repairing": displays_requiring_repairing,
    }


def rollback_data_dir(target_dir: Path, backup_dir: Path) -> Dict[str, Any]:
    """Restore target_dir from a timestamped backup created before migration."""
    dst = Path(target_dir).resolve()
    bkp = Path(backup_dir).resolve()
    if not bkp.exists():
        raise FileNotFoundError(f"Backup directory does not exist: {bkp}")
    if dst.exists():
        shutil.rmtree(dst)
    shutil.copytree(bkp, dst)
    return {"ok": True, "restored_to": str(dst), "from_backup": str(bkp)}
