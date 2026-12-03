"""
Generic Locally Registered Trusted Workspace Registry (PR 2C / ADR-005).

Security & trust boundary:
- Stored locally on the Mac (`DATA_DIR/workspaces.json`, `0o600`), editable ONLY via
  loopback Mac admin endpoints (remote clients can NEVER register directories, modify
  task definitions, or supply arbitrary executables/flags).
- Executing `dev.tests.run` runs trusted local project code — it is NOT a sandbox.
  Explicit user trust approval (`trusted=True`) is required before execution.
- Local filesystem paths (`root_path`, `flutter_bin`) are NEVER exposed to remote
  clients or persisted into the unified event store.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import threading
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple


def _file_sha256(path: Optional[str]) -> Optional[str]:
    if not path:
        return None
    try:
        p = Path(path).resolve()
        if not p.is_file():
            return None
        h = hashlib.sha256()
        with p.open("rb") as f:
            for chunk in iter(lambda: f.read(65536), b""):
                h.update(chunk)
        return h.hexdigest()
    except OSError:
        return None

ALLOWED_TASKS: Tuple[str, ...] = ("dev.tests.run", "dev.tests.cancel")
_WS_ID_RE = re.compile(r"^[a-zA-Z0-9_-]{3,48}$")


def discover_fvm_version(project_root: Path) -> Optional[str]:
    """Read pinned Flutter version from `.fvmrc` or `.fvm/fvm_config.json` if present."""
    for rel in (".fvmrc", ".fvm/fvm_config.json"):
        p = project_root / rel
        if p.is_file():
            try:
                data = json.loads(p.read_text("utf-8"))
                ver = data.get("flutter") or data.get("flutterSdkVersion")
                if isinstance(ver, str) and ver.strip():
                    return ver.strip()[:48]
            except Exception:
                pass
    return None


def discover_flutter_binary(project_root: Path, explicit_bin: Optional[str] = None) -> Optional[str]:
    """Discover a valid executable Flutter binary for `project_root` (FVM-aware)."""
    candidates: List[Path] = []
    if explicit_bin:
        candidates.append(Path(explicit_bin).expanduser())
    # 1. Project-local FVM symlink
    candidates.append(project_root / ".fvm" / "flutter_sdk" / "bin" / "flutter")
    # 2. PATH lookup
    which_flutter = shutil.which("flutter")
    if which_flutter:
        candidates.append(Path(which_flutter))
    # 3. Common FVM default SDK location
    candidates.append(Path.home() / "fvm" / "default" / "bin" / "flutter")

    for cand in candidates:
        try:
            resolved = cand.resolve()
            if resolved.is_file() and os.access(resolved, os.X_OK):
                return str(resolved)
        except OSError:
            continue
    return None


def validate_flutter_workspace(project_root: Path, explicit_bin: Optional[str] = None) -> Tuple[bool, Optional[str], Optional[str], Optional[str]]:
    """
    Validate a local Flutter project directory.
    Returns `(valid, validation_error, flutter_bin, fvm_version)`.
    """
    try:
        canonical = project_root.expanduser().resolve()
    except OSError as exc:
        return False, f"Cannot resolve directory: {exc}", None, None
    if not canonical.is_dir():
        return False, "Project directory does not exist", None, None
    if not (canonical / "pubspec.yaml").is_file():
        return False, "Missing pubspec.yaml (not a Flutter/Dart workspace)", None, None
    fvm_ver = discover_fvm_version(canonical)
    flutter_bin = discover_flutter_binary(canonical, explicit_bin=explicit_bin)
    if not flutter_bin:
        return False, "Flutter SDK binary not found (install Flutter or FVM)", None, fvm_ver
    return True, None, flutter_bin, fvm_ver


@dataclass(frozen=True)
class WorkspaceRecord:
    workspace_id: str
    name: str
    root_path: str
    kind: str = "flutter"
    trusted: bool = False
    fvm_version: Optional[str] = None
    flutter_bin: Optional[str] = None
    trusted_bin_sha256: Optional[str] = None
    tasks: Tuple[str, ...] = ALLOWED_TASKS
    valid: bool = False
    validation_error: Optional[str] = None

    def to_local_dict(self) -> Dict[str, Any]:
        """Full representation for Mac loopback admin UI only."""
        return {
            "workspace_id": self.workspace_id,
            "name": self.name,
            "root_path": self.root_path,
            "kind": self.kind,
            "trusted": self.trusted,
            "fvm_version": self.fvm_version,
            "flutter_bin": self.flutter_bin,
            "tasks": list(self.tasks),
            "valid": self.valid,
            "validation_error": self.validation_error,
        }

    def to_remote_dict(self) -> Dict[str, Any]:
        """Privacy-safe representation for Android / remote clients (zero local filesystem paths)."""
        return {
            "workspace_id": self.workspace_id,
            "name": self.name,
            "kind": self.kind,
            "trusted": self.trusted,
            "fvm_version": self.fvm_version,
            "tasks": list(self.tasks),
            "valid": self.valid,
            "validation_error": self.validation_error,
        }


class WorkspaceRegistry:
    """Thread-safe local trusted workspace registry persisted to `workspaces.json` (0o600)."""

    def __init__(self, store_path: Path) -> None:
        self.store_path = Path(store_path)
        self._lock = threading.RLock()
        self._items: Dict[str, WorkspaceRecord] = {}
        self._active_id: Optional[str] = None
        self.load()

    def load(self) -> None:
        with self._lock:
            self._items.clear()
            self._active_id = None
            if not self.store_path.is_file():
                return
            try:
                raw = json.loads(self.store_path.read_text("utf-8"))
            except Exception:
                return
            if not isinstance(raw, dict):
                return
            for entry in raw.get("workspaces", []):
                if not isinstance(entry, dict):
                    continue
                wid = str(entry.get("workspace_id") or "").strip()
                root = str(entry.get("root_path") or "").strip()
                if not wid or not root:
                    continue
                rec = self._build_record(
                    workspace_id=wid,
                    name=str(entry.get("name") or Path(root).name),
                    root_path=root,
                    trusted=bool(entry.get("trusted", False)),
                    explicit_bin=entry.get("explicit_flutter_bin"),
                    trusted_bin_sha256=entry.get("trusted_bin_sha256"),
                )
                self._items[wid] = rec
            act = raw.get("active_workspace_id")
            if isinstance(act, str) and act in self._items:
                self._active_id = act

    def save(self) -> None:
        with self._lock:
            self.store_path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.store_path.with_suffix(".tmp")
            payload = {
                "v": 1,
                "active_workspace_id": self._active_id,
                "workspaces": [
                    {
                        "workspace_id": w.workspace_id,
                        "name": w.name,
                        "root_path": w.root_path,
                        "kind": w.kind,
                        "trusted": w.trusted,
                        "explicit_flutter_bin": w.flutter_bin,
                        "trusted_bin_sha256": w.trusted_bin_sha256,
                    }
                    for w in self._items.values()
                ],
            }
            tmp.write_text(json.dumps(payload, indent=2), "utf-8")
            os.chmod(tmp, 0o600)
            tmp.replace(self.store_path)

    def _build_record(
        self,
        *,
        workspace_id: str,
        name: str,
        root_path: str,
        trusted: bool,
        explicit_bin: Optional[str] = None,
        trusted_bin_sha256: Optional[str] = None,
    ) -> WorkspaceRecord:
        p = Path(root_path).expanduser()
        try:
            canonical = str(p.resolve())
        except OSError:
            canonical = str(p)
        valid, err, flutter_bin, fvm_ver = validate_flutter_workspace(p, explicit_bin=explicit_bin)
        cur_sha = _file_sha256(flutter_bin)
        # Detect executable substitution after trust approval: fail closed if SHA-256 changed.
        if trusted and trusted_bin_sha256 and cur_sha and cur_sha != trusted_bin_sha256:
            valid = False
            err = "executable_changed: Flutter binary modified after trust approval; re-approve on Mac"
        eff_sha = trusted_bin_sha256 if (trusted and trusted_bin_sha256) else (cur_sha if trusted else None)
        return WorkspaceRecord(
            workspace_id=workspace_id,
            name=str(name or Path(canonical).name).strip()[:64] or "Workspace",
            root_path=canonical,
            kind="flutter",
            trusted=bool(trusted),
            fvm_version=fvm_ver,
            flutter_bin=flutter_bin,
            trusted_bin_sha256=eff_sha,
            tasks=ALLOWED_TASKS,
            valid=valid,
            validation_error=err,
        )

    def register(
        self,
        root_path: str,
        *,
        name: Optional[str] = None,
        workspace_id: Optional[str] = None,
        trusted: bool = False,
        flutter_bin: Optional[str] = None,
    ) -> WorkspaceRecord:
        p = Path(str(root_path or "").strip()).expanduser()
        valid, err, discovered_bin, _ = validate_flutter_workspace(p, explicit_bin=flutter_bin)
        if not valid:
            raise ValueError(err or "Invalid Flutter workspace")
        canonical = str(p.resolve())
        wid = str(workspace_id or f"ws_{uuid.uuid4().hex[:8]}").strip()
        if not _WS_ID_RE.match(wid):
            raise ValueError("Invalid workspace_id format")
        with self._lock:
            rec = self._build_record(
                workspace_id=wid,
                name=name or p.resolve().name,
                root_path=canonical,
                trusted=trusted,
                explicit_bin=discovered_bin,
            )
            self._items[wid] = rec
            if self._active_id is None and rec.trusted:
                self._active_id = wid
            self.save()
            return rec

    def set_trusted(self, workspace_id: str, trusted: bool) -> WorkspaceRecord:
        with self._lock:
            existing = self._items.get(workspace_id)
            if existing is None:
                raise KeyError(workspace_id)
            rec = self._build_record(
                workspace_id=existing.workspace_id,
                name=existing.name,
                root_path=existing.root_path,
                trusted=bool(trusted),
                explicit_bin=existing.flutter_bin,
            )
            self._items[workspace_id] = rec
            if trusted and self._active_id is None:
                self._active_id = workspace_id
            elif not trusted and self._active_id == workspace_id:
                self._active_id = None
            self.save()
            return rec

    def select_active(self, workspace_id: Optional[str]) -> Optional[WorkspaceRecord]:
        with self._lock:
            if workspace_id is None or workspace_id == "":
                self._active_id = None
                self.save()
                return None
            rec = self._items.get(workspace_id)
            if rec is None:
                raise KeyError(workspace_id)
            self._active_id = workspace_id
            self.save()
            return rec

    def remove(self, workspace_id: str) -> bool:
        with self._lock:
            removed = self._items.pop(workspace_id, None) is not None
            if self._active_id == workspace_id:
                self._active_id = None
            if removed:
                self.save()
            return removed

    def get(self, workspace_id: str) -> Optional[WorkspaceRecord]:
        with self._lock:
            existing = self._items.get(workspace_id)
            if existing is None:
                return None
            # Re-validate live availability on fetch
            refreshed = self._build_record(
                workspace_id=existing.workspace_id,
                name=existing.name,
                root_path=existing.root_path,
                trusted=existing.trusted,
                explicit_bin=existing.flutter_bin,
                trusted_bin_sha256=existing.trusted_bin_sha256,
            )
            self._items[workspace_id] = refreshed
            return refreshed

    def resolve_active(self) -> Tuple[Optional[WorkspaceRecord], bool]:
        """
        Return `(active_workspace, ambiguous)`.
        - If user explicitly selected an active workspace, returns `(rec, False)`.
        - If exactly ONE trusted & valid workspace is registered, returns `(rec, False)`.
        - If multiple trusted workspaces exist with no explicit selection, returns `(None, True)`
          so the UI prompts the user with a workspace selector rather than guessing.
        """
        with self._lock:
            if self._active_id and self._active_id in self._items:
                rec = self.get(self._active_id)
                if rec is not None and rec.trusted:
                    return rec, False
            trusted_list = [w for w in self._items.values() if w.trusted]
            if len(trusted_list) == 1:
                return self.get(trusted_list[0].workspace_id), False
            if len(trusted_list) > 1:
                return None, True
            return None, False

    def list_local(self) -> List[Dict[str, Any]]:
        with self._lock:
            return [self.get(wid).to_local_dict() for wid in list(self._items)]

    def list_remote(self) -> List[Dict[str, Any]]:
        with self._lock:
            return [self.get(wid).to_remote_dict() for wid in list(self._items)]
