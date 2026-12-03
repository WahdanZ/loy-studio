"""
P8 Safe Staged Migration & Rollback Utility (v4.6.x -> v5.0).

Safety & security invariants:
- Preserves user content (layouts, clock preferences, GIFs/artwork, automation settings, privacy choices)
  while NEVER copying plaintext auth tokens or insecure legacy credentials (forces TLS/SAS re-pairing).
- Resets migrated developer workspace execution trust (`trusted=False`) and removes the persisted executable
  trust hash (`trusted_bin_sha256`, as written by `WorkspaceRegistry.save()`), requiring explicit local reapproval.
- Paired displays are not carried over (their token hashes are credentials); they pair again on the target.
- Validates source, destination, and backup paths: rejects overlapping/nested directories and any symlinks.
- Uses atomic sibling staging + swap so an interrupted copy or failure NEVER deletes the only valid copy of user data.
- Validates backup integrity before rollback and stages rollback before replacing target data.
"""
from __future__ import annotations

import json
import os
import shutil
import time
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional

# Files the app really writes in DATA_DIR (app/server.py, app/desk_os.py). Secrets (.lan_auth.json,
# .github_token, tls/), runtime state (.display_state.json, .now_playing.json, .last_device.json)
# and history databases are deliberately left behind.
PRESERVED_JSON_FILES = (
    "deck_studio.json",
    "work_schedule.json",
    "smart_config.json",
    "local_library.json",  # the user's saved pixel art (a JSON list)
)

PRESERVED_DIRS = (
    "user_gifs",
)

_SENSITIVE_DISPLAY_KEYS = ("token", "tokenHash", "secret", "authToken", "password", "apiKey")
# `trusted_bin_sha256` is the field WorkspaceRegistry persists; the rest are defensive aliases.
_WORKSPACE_TRUST_HASH_KEYS = (
    "trusted_bin_sha256", "flutter_bin_sha256", "binary_sha256", "bin_sha256", "bin_hash", "trusted_at",
)


def _paths_overlap(a: Path, b: Path) -> bool:
    ra, rb = a.resolve(), b.resolve()
    return ra == rb or ra.is_relative_to(rb) or rb.is_relative_to(ra)


def _assert_no_symlinks(root: Path) -> None:
    if root.is_symlink():
        raise ValueError(f"Unsafe symlink rejected: {root}")
    if root.is_dir():
        for dirpath, dirnames, filenames in os.walk(root, followlinks=False):
            dp = Path(dirpath)
            for name in list(dirnames) + list(filenames):
                child = dp / name
                if child.is_symlink():
                    raise ValueError(f"Unsafe symlink rejected inside directory: {child}")


def _copy_dir_no_symlinks(src_dir: Path, dst_dir: Path) -> None:
    _assert_no_symlinks(src_dir)
    dst_dir.mkdir(parents=True, exist_ok=True)
    for dirpath, dirnames, filenames in os.walk(src_dir, followlinks=False):
        rel = Path(dirpath).relative_to(src_dir)
        out_dir = dst_dir / rel
        out_dir.mkdir(parents=True, exist_ok=True)
        for dname in dirnames:
            sp = Path(dirpath) / dname
            if sp.is_symlink():
                raise ValueError(f"Unsafe symlink rejected: {sp}")
        for fname in filenames:
            sp = Path(dirpath) / fname
            if sp.is_symlink():
                raise ValueError(f"Unsafe symlink rejected: {sp}")
            shutil.copy2(sp, out_dir / fname)


def sanitize_desk_os_config(raw: Dict[str, Any]) -> Dict[str, Any]:
    """Preserve scenes, custom scenes, rules, timer, layouts and the deck; drop paired displays and legacy secrets.

    DeskOS only loads displays that carry a `tokenHash` (app/desk_os.py `load()`), so a display
    without its credential would be silently discarded anyway. Dropping them here keeps the
    result honest: the caller reports how many displays must pair again.
    """
    out = dict(raw)
    out["schemaVersion"] = 2
    out["migratedFromVersion"] = raw.get("schemaVersion", 1)
    out["migratedAt"] = int(time.time() * 1000)

    for k in ("password", "authPassword", "legacyToken", "secret"):
        out.pop(k, None)
    out["displays"] = []
    return out


def displays_to_repair(raw: Dict[str, Any]) -> List[str]:
    """Names of the paired displays a migration leaves behind (they pair again on the target)."""
    return [str(d.get("name") or d.get("id") or "display") for d in raw.get("displays", []) if isinstance(d, dict)]


def sanitize_workspaces_config(raw: Dict[str, Any]) -> Dict[str, Any]:
    """Reset workspace execution trust and strip persisted binary hashes so explicit local reapproval is required."""
    out = dict(raw)
    cleaned: List[Dict[str, Any]] = []
    for ws in raw.get("workspaces", []):
        if not isinstance(ws, dict):
            continue
        item = {k: v for k, v in ws.items() if k not in _WORKSPACE_TRUST_HASH_KEYS}
        item["trusted"] = False
        cleaned.append(item)
    out["workspaces"] = cleaned
    return out


def _validate_directory_integrity(path: Path) -> None:
    """Verify a staged or backup directory is non-empty, symlink-free, and has valid JSON configs."""
    if not path.exists() or not path.is_dir():
        raise ValueError(f"Directory is missing or not a directory: {path}")
    _assert_no_symlinks(path)
    entries = list(path.iterdir())
    if not entries:
        raise ValueError(f"Directory is empty and cannot be trusted for migration/rollback: {path}")
    for jf in ("desk_os.json", "workspaces.json") + PRESERVED_JSON_FILES:
        jp = path / jf
        if jp.exists():
            try:
                parsed = json.loads(jp.read_text(encoding="utf-8"))
                if not isinstance(parsed, list if jf == "local_library.json" else dict):
                    raise ValueError(f"Corrupted JSON object in {jf}")
            except Exception as exc:
                raise ValueError(f"Corrupted config file {jf}: {exc}") from exc


def _atomic_swap_directory(staging: Path, target: Path) -> None:
    """Atomically swap `staging` into `target` without ever deleting the only valid copy of `target`."""
    prev_tmp: Optional[Path] = None
    try:
        if target.exists():
            prev_tmp = target.parent / f".{target.name}.prev-{uuid.uuid4().hex[:8]}"
            os.replace(target, prev_tmp)
        os.replace(staging, target)
    except Exception:
        # Restore original target if we already moved it aside
        if prev_tmp is not None and prev_tmp.exists() and not target.exists():
            os.replace(prev_tmp, target)
        raise
    else:
        if prev_tmp is not None and prev_tmp.exists():
            shutil.rmtree(prev_tmp, ignore_errors=True)


def migrate_data_dir(
    source_dir: Path,
    target_dir: Path,
    *,
    backup_root: Optional[Path] = None,
) -> Dict[str, Any]:
    """
    Non-destructively, atomically migrate a v4.6 LOY Studio data directory into a separate target directory.
    Never modifies source_dir. Stages all writes before swapping and keeps a verified backup of any prior target.
    """
    src_raw = Path(source_dir)
    dst_raw = Path(target_dir)
    if src_raw.is_symlink() or dst_raw.is_symlink():
        raise ValueError("Refusing migration involving symlinked source or target paths.")
    src = src_raw.resolve()
    dst = dst_raw.resolve()
    if not src.exists() or not src.is_dir():
        raise FileNotFoundError(f"Source data directory does not exist: {src}")
    if _paths_overlap(src, dst):
        raise ValueError("Refusing migration: source_dir and target_dir must not overlap.")
    _assert_no_symlinks(src)

    bkp_target: Optional[Path] = None
    if backup_root is not None:
        bkp_raw = Path(backup_root)
        if bkp_raw.is_symlink():
            raise ValueError("Refusing symlinked backup_root.")
        bkp_target = bkp_raw.resolve()
        if _paths_overlap(bkp_target, src) or _paths_overlap(bkp_target, dst):
            raise ValueError("Refusing migration: backup_root must not overlap source_dir or target_dir.")
    elif dst.exists():
        bkp_target = dst.parent / f"{dst.name}.backup-{int(time.time())}-{uuid.uuid4().hex[:6]}"

    dst.parent.mkdir(parents=True, exist_ok=True)
    staging = dst.parent / f".{dst.name}.staging-{uuid.uuid4().hex[:8]}"
    copied_files: List[str] = []
    copied_dirs: List[str] = []
    repair_names: List[str] = []
    workspaces_reset = 0
    backup_created: Optional[Path] = None

    try:
        staging.mkdir(parents=True, exist_ok=False)

        # 1. Sanitize desk_os.json
        src_desk = src / "desk_os.json"
        if src_desk.exists():
            raw = json.loads(src_desk.read_text(encoding="utf-8"))
            sanitized = sanitize_desk_os_config(raw)
            repair_names = displays_to_repair(raw)
            (staging / "desk_os.json").write_text(json.dumps(sanitized, indent=2), encoding="utf-8")
            copied_files.append("desk_os.json")

        # 2. Sanitize workspaces.json (reset execution trust & strip persisted executable hashes)
        src_ws = src / "workspaces.json"
        if src_ws.exists():
            raw_ws = json.loads(src_ws.read_text(encoding="utf-8"))
            sanitized_ws = sanitize_workspaces_config(raw_ws)
            workspaces_reset = len(sanitized_ws.get("workspaces", []))
            (staging / "workspaces.json").write_text(json.dumps(sanitized_ws, indent=2), encoding="utf-8")
            copied_files.append("workspaces.json")

        # 3. Preserve non-secret user JSON configs
        for fname in PRESERVED_JSON_FILES:
            sp = src / fname
            if sp.exists():
                if sp.is_symlink():
                    raise ValueError(f"Unsafe symlink rejected: {sp}")
                shutil.copy2(sp, staging / fname)
                copied_files.append(fname)

        # 4. Preserve user GIFs & artwork safely without following symlinks
        for dname in PRESERVED_DIRS:
            sd = src / dname
            if sd.is_dir():
                _copy_dir_no_symlinks(sd, staging / dname)
                copied_dirs.append(dname)

        _validate_directory_integrity(staging)

        # 5. Create verified backup of existing target BEFORE swapping
        if dst.exists():
            assert bkp_target is not None
            bkp_staging = bkp_target.parent / f".{bkp_target.name}.staging-{uuid.uuid4().hex[:8]}"
            try:
                _copy_dir_no_symlinks(dst, bkp_staging)
                os.replace(bkp_staging, bkp_target)
                backup_created = bkp_target
            except Exception:
                shutil.rmtree(bkp_staging, ignore_errors=True)
                raise

        # 6. Atomic swap staged directory into target
        _atomic_swap_directory(staging, dst)
    except Exception:
        shutil.rmtree(staging, ignore_errors=True)
        raise

    return {
        "ok": True,
        "source_dir": str(src),
        "target_dir": str(dst),
        "backup_dir": str(backup_created) if backup_created else None,
        "copied_files": copied_files,
        "copied_dirs": copied_dirs,
        "displays_requiring_repairing": len(repair_names),
        "displays_to_pair_again": repair_names,
        "workspaces_requiring_reapproval": workspaces_reset,
    }


def rollback_data_dir(target_dir: Path, backup_dir: Path) -> Dict[str, Any]:
    """Safely validate and stage-swap a backup directory back into target_dir without deleting valid data on failure."""
    dst_raw = Path(target_dir)
    bkp_raw = Path(backup_dir)
    if dst_raw.is_symlink() or bkp_raw.is_symlink():
        raise ValueError("Refusing rollback involving symlinked paths.")
    dst = dst_raw.resolve()
    bkp = bkp_raw.resolve()
    if not bkp.exists() or not bkp.is_dir():
        raise FileNotFoundError(f"Backup directory does not exist: {bkp}")
    if _paths_overlap(dst, bkp):
        raise ValueError("Refusing rollback: target_dir and backup_dir must not overlap.")

    # Validate backup integrity BEFORE touching target_dir
    _validate_directory_integrity(bkp)

    dst.parent.mkdir(parents=True, exist_ok=True)
    staging = dst.parent / f".{dst.name}.rollback-{uuid.uuid4().hex[:8]}"
    try:
        _copy_dir_no_symlinks(bkp, staging)
        _validate_directory_integrity(staging)
        _atomic_swap_directory(staging, dst)
    except Exception:
        shutil.rmtree(staging, ignore_errors=True)
        raise
    return {"ok": True, "restored_to": str(dst), "from_backup": str(bkp)}


def main(argv: Optional[List[str]] = None) -> int:
    """`python -m app.migration --from OLD_DATA_DIR --to NEW_DATA_DIR` (or `--rollback BACKUP --to DIR`)."""
    import argparse

    ap = argparse.ArgumentParser(prog="python -m app.migration", description=main.__doc__)
    ap.add_argument("--from", dest="source", help="Existing LOY Studio data folder (never modified)")
    ap.add_argument("--to", dest="target", required=True, help="Data folder to create or replace (backed up first)")
    ap.add_argument("--backup-root", help="Where to keep the backup of --to (default: next to it)")
    ap.add_argument("--rollback", metavar="BACKUP", help="Restore --to from a backup made by an earlier run")
    args = ap.parse_args(argv)
    if bool(args.source) == bool(args.rollback):
        ap.error("give exactly one of --from or --rollback")
    if args.rollback:
        res = rollback_data_dir(Path(args.target).expanduser(), Path(args.rollback).expanduser())
    else:
        res = migrate_data_dir(
            Path(args.source).expanduser(), Path(args.target).expanduser(),
            backup_root=Path(args.backup_root).expanduser() if args.backup_root else None,
        )
    print(json.dumps(res, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
