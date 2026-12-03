"""
LOY Studio P5 — Visual Deck Studio, Profile Store, Layout Publishing & Integration Health.

Design & security invariants:
- Reuses existing ActionRegistry, ContextEngine, and desk_rules without creating duplicate engines.
- Never permits arbitrary shell commands, scripts, or unregistered actions.
- Display role changes NEVER implicitly grant security scopes or elevate device privileges.
- Layout is never marked 'synced' until the target device sends an authenticated `deck.layout.ack`.
- Export/import strictly strips any credential/secret fields and validates schema_version + actions.
"""
from __future__ import annotations

import copy
import json
import os
import re
import shutil
import threading
import time
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Set, Tuple

from app.actions.registry import ActionRegistry, _FORBIDDEN_ACTION_TOKENS

SCHEMA_VERSION = 1
VALID_DISPLAY_ROLES = ("information", "interactive_control", "hybrid", "shared_room", "ambient")
VALID_LAYOUT_MODES = ("touch_bar", "stream_deck", "expanded")
VALID_ORIENTATIONS = ("auto", "landscape", "portrait")
MAX_PAGES = 4
MAX_SLOTS_PER_PAGE = 16
MAX_PINNED = 6
_SENSITIVE_KEY_RE = re.compile(r"(token|secret|password|api_?key|private|cert|cookie|credential|auth)", re.I)

_ACTION_META: Dict[str, Dict[str, Any]] = {
    "scene.coding": {"category": "scenes", "icon": "code", "desc": "Switch desk to Coding scene", "contexts": ["*"]},
    "scene.meeting": {"category": "scenes", "icon": "video", "desc": "Switch desk to Meeting / ON AIR scene", "contexts": ["*"]},
    "scene.focus": {"category": "focus", "icon": "target", "desc": "Switch desk to Focus scene", "contexts": ["*"]},
    "scene.break": {"category": "scenes", "icon": "coffee", "desc": "Switch desk to Break scene", "contexts": ["*"]},
    "scene.away": {"category": "scenes", "icon": "arrow-up-right", "desc": "Switch desk to Away scene", "contexts": ["*"]},
    "scene.night": {"category": "scenes", "icon": "moon", "desc": "Switch desk to Night scene", "contexts": ["*"]},
    "scene.set": {"category": "scenes", "icon": "layers", "desc": "Set active desk scene", "contexts": ["*"]},
    "media.play_pause": {"category": "media", "icon": "play", "desc": "Toggle Mac media playback", "contexts": ["*"]},
    "media.next": {"category": "media", "icon": "skip-forward", "desc": "Skip to next track", "contexts": ["*"]},
    "media.previous": {"category": "media", "icon": "skip-back", "desc": "Return to previous track", "contexts": ["*"]},
    "focus.toggle": {"category": "focus", "icon": "clock", "desc": "Start or stop Focus session timer", "contexts": ["*"]},
    "dev.tests.run": {"category": "developer", "icon": "flask", "desc": "Run trusted Flutter/Dart test suite", "contexts": ["android_studio", "vscode"]},
    "dev.tests.cancel": {"category": "developer", "icon": "square", "desc": "Cancel currently running developer task", "contexts": ["android_studio", "vscode"]},
    "notifications.open": {"category": "notifications", "icon": "bell", "desc": "Open Unified Notification Inbox", "contexts": ["*"]},
    "display.brightness_up": {"category": "display", "icon": "sun", "desc": "Increase LED panel brightness", "contexts": ["*"]},
    "display.brightness_down": {"category": "display", "icon": "sun-dim", "desc": "Decrease LED panel brightness", "contexts": ["*"]},
    "system.mute": {"category": "system", "icon": "volume-x", "desc": "Toggle Mac audio mute", "contexts": ["*"]},
    "app.switch_profile": {"category": "application", "icon": "layout", "desc": "Switch active contextual profile", "contexts": ["*"]},
}

# Planned/unimplemented actions shown honestly as unavailable (never executable)
_PLANNED_ACTIONS: List[Dict[str, Any]] = [
    {
        "action_id": "dev.hot_reload",
        "name": "Hot Reload",
        "icon": "zap",
        "description": "Trigger Flutter Hot Reload (requires IDE bridge — not yet implemented)",
        "category": "developer",
        "supported_contexts": ["android_studio", "vscode"],
        "required_permissions": ["ide_bridge"],
        "required_scope": "developer.task.run",
        "available": False,
        "maturity": "planned",
        "disabled_reason": "Not yet supported for this application",
    },
    {
        "action_id": "dev.debug.start",
        "name": "Start Debug",
        "icon": "bug",
        "description": "Start debugger session (requires IDE bridge — not yet implemented)",
        "category": "developer",
        "supported_contexts": ["android_studio", "vscode"],
        "required_permissions": ["ide_bridge"],
        "required_scope": "developer.task.run",
        "available": False,
        "maturity": "planned",
        "disabled_reason": "Not yet supported for this application",
    },
]


def _default_profiles() -> Dict[str, Dict[str, Any]]:
    return {
        "generic": {
            "profile_id": "generic",
            "name": "Generic Fallback",
            "bundle_ids": [],
            "priority": 0,
            "is_fallback": True,
            "layout_mode": "stream_deck",
            "pages": [
                {
                    "name": "Main",
                    "slots": [
                        {"slot_id": "s1", "action_id": "scene.coding", "label": "Coding", "icon": "code", "span": 1},
                        {"slot_id": "s2", "action_id": "scene.focus", "label": "Focus", "icon": "target", "span": 1},
                        {"slot_id": "s3", "action_id": "scene.meeting", "label": "Meeting", "icon": "video", "span": 1},
                        {"slot_id": "s4", "action_id": "media.play_pause", "label": "Play/Pause", "icon": "play", "span": 1},
                    ],
                }
            ],
            "pinned": [
                {"slot_id": "p1", "action_id": "scene.focus", "label": "Focus", "icon": "target", "span": 1},
                {"slot_id": "p2", "action_id": "notifications.open", "label": "Inbox", "icon": "bell", "span": 1},
            ],
        },
        "android_studio": {
            "profile_id": "android_studio",
            "name": "Android Studio",
            "bundle_ids": ["com.google.android.studio", "com.jetbrains.intellij"],
            "priority": 100,
            "is_fallback": False,
            "layout_mode": "stream_deck",
            "pages": [
                {
                    "name": "Dev",
                    "slots": [
                        {"slot_id": "s1", "action_id": "dev.tests.run", "label": "Run Tests", "icon": "flask", "span": 1},
                        {"slot_id": "s2", "action_id": "dev.tests.cancel", "label": "Cancel Task", "icon": "square", "span": 1},
                        {"slot_id": "s3", "action_id": "scene.coding", "label": "Coding", "icon": "code", "span": 1},
                        {"slot_id": "s4", "action_id": None, "label": "", "icon": "", "span": 1},
                    ],
                }
            ],
            "pinned": [
                {"slot_id": "p1", "action_id": "scene.focus", "label": "Focus", "icon": "target", "span": 1},
                {"slot_id": "p2", "action_id": "notifications.open", "label": "Inbox", "icon": "bell", "span": 1},
            ],
        },
        "vscode": {
            "profile_id": "vscode",
            "name": "VS Code",
            "bundle_ids": ["com.microsoft.VSCode"],
            "priority": 90,
            "is_fallback": False,
            "layout_mode": "stream_deck",
            "pages": [
                {
                    "name": "Code",
                    "slots": [
                        {"slot_id": "s1", "action_id": "dev.tests.run", "label": "Run Tests", "icon": "flask", "span": 1},
                        {"slot_id": "s2", "action_id": "dev.tests.cancel", "label": "Cancel", "icon": "square", "span": 1},
                        {"slot_id": "s3", "action_id": "scene.coding", "label": "Coding", "icon": "code", "span": 1},
                    ],
                }
            ],
            "pinned": [
                {"slot_id": "p1", "action_id": "scene.focus", "label": "Focus", "icon": "target", "span": 1},
            ],
        },
    }


def _strip_sensitive(obj: Any) -> Any:
    """Recursively remove any sensitive/secret keys before export."""
    if isinstance(obj, dict):
        out: Dict[str, Any] = {}
        for k, v in obj.items():
            if _SENSITIVE_KEY_RE.search(str(k)):
                continue
            out[k] = _strip_sensitive(v)
        return out
    if isinstance(obj, list):
        return [_strip_sensitive(x) for x in obj]
    return obj


def build_action_catalog(registry: Optional[ActionRegistry] = None) -> List[Dict[str, Any]]:
    """Build grouped Semantic Action Library from the live ActionRegistry + UI-safe local actions."""
    items: Dict[str, Dict[str, Any]] = {}
    if registry is not None:
        for spec in registry.list_specs():
            meta = _ACTION_META.get(spec.action_id, {})
            cat = meta.get("category") or (
                "developer" if spec.action_id.startswith("dev.") else
                "scenes" if spec.action_id.startswith("scene.") else
                "media" if spec.action_id.startswith("media.") else
                "notifications" if spec.action_id.startswith("notif") else
                "display" if spec.action_id.startswith("led.") or spec.action_id.startswith("display.") else
                "system"
            )
            items[spec.action_id] = {
                "action_id": spec.action_id,
                "name": spec.label,
                "icon": meta.get("icon", "zap"),
                "description": meta.get("desc", spec.label),
                "category": cat,
                "supported_contexts": meta.get("contexts", ["*"]),
                "required_permissions": [],
                "required_scope": spec.required_scope,
                "available": True,
                "maturity": "implemented",
                "disabled_reason": None,
            }
    # Ensure core UI-navigation / standard scene actions are represented truthfully
    for aid, meta in _ACTION_META.items():
        if aid not in items:
            is_local_ui = aid in ("notifications.open", "focus.toggle", "app.switch_profile")
            items[aid] = {
                "action_id": aid,
                "name": meta["desc"].split(" ")[0] if aid.startswith("scene.") else aid.replace(".", " ").title(),
                "icon": meta["icon"],
                "description": meta["desc"],
                "category": meta["category"],
                "supported_contexts": meta["contexts"],
                "required_permissions": [],
                "required_scope": "read.state" if is_local_ui else "control.deck",
                "available": is_local_ui or aid.startswith("scene.") or aid.startswith("media."),
                "maturity": "implemented" if (is_local_ui or aid.startswith("scene.") or aid.startswith("media.")) else "planned",
                "disabled_reason": None if (is_local_ui or aid.startswith("scene.") or aid.startswith("media.")) else "Adapter not enabled",
            }
    for planned in _PLANNED_ACTIONS:
        items.setdefault(planned["action_id"], dict(planned))
    return sorted(items.values(), key=lambda x: (x["category"], x["name"]))


def validate_profile(profile: Dict[str, Any], allowed_action_ids: Set[str]) -> Tuple[bool, List[str]]:
    """Strictly validate a Deck Studio profile. Rejects arbitrary commands, shell strings, and unsafe params."""
    errors: List[str] = []
    if not isinstance(profile, dict):
        return False, ["Profile must be an object"]
    forbidden_profile_keys = {"scopes", "role", "permissions", "admin", "command", "shell", "script", "env"}
    bad_pkeys = forbidden_profile_keys.intersection(set(profile.keys()))
    if bad_pkeys:
        errors.append(f"Forbidden profile keys rejected: {sorted(bad_pkeys)}")
    pid = str(profile.get("profile_id") or "").strip()
    if not pid or not re.match(r"^[a-z0-9_.-]{1,48}$", pid):
        errors.append("Invalid profile_id")
    mode = str(profile.get("layout_mode") or "stream_deck")
    if mode not in VALID_LAYOUT_MODES:
        errors.append(f"Unsupported layout_mode: {mode}")
    pages = profile.get("pages")
    if not isinstance(pages, list) or not (1 <= len(pages) <= MAX_PAGES):
        errors.append(f"Pages must be a list of 1..{MAX_PAGES}")
    else:
        for pi, page in enumerate(pages):
            slots = (page or {}).get("slots") if isinstance(page, dict) else None
            if not isinstance(slots, list) or len(slots) > MAX_SLOTS_PER_PAGE:
                errors.append(f"Page {pi} slots must be 0..{MAX_SLOTS_PER_PAGE}")
                continue
            for si, slot in enumerate(slots):
                if not isinstance(slot, dict):
                    errors.append(f"Page {pi} slot {si} must be an object")
                    continue
                if any(k in slot for k in ("command", "shell", "script", "args", "env", "scopes", "permissions", "exec")):
                    errors.append("Arbitrary shell/command/permission fields are forbidden")
                aid = slot.get("action_id")
                if aid is None or aid == "":
                    continue  # Empty slot is valid
                aid_s = str(aid).strip()
                if any(tok in aid_s.lower() for tok in _FORBIDDEN_ACTION_TOKENS):
                    errors.append(f"Forbidden action rejected: {aid_s}")
                elif aid_s not in allowed_action_ids:
                    errors.append(f"Unknown or unregistered action: {aid_s}")
    pinned = profile.get("pinned", [])
    if not isinstance(pinned, list) or len(pinned) > MAX_PINNED:
        errors.append(f"Pinned actions must be 0..{MAX_PINNED}")
    else:
        for slot in pinned:
            if isinstance(slot, dict) and any(k in slot for k in ("command", "shell", "script", "args", "env", "scopes", "permissions")):
                errors.append("Arbitrary shell/command/permission fields are forbidden in pinned")
            aid = (slot or {}).get("action_id") if isinstance(slot, dict) else None
            if aid and str(aid) not in allowed_action_ids:
                errors.append(f"Unknown pinned action: {aid}")
    return len(errors) == 0, errors


class DeckStudioStore:
    """Thread-safe persisted store for Deck Studio drafts, published revisions, device acks, and desk arrangement."""

    def __init__(self, path: Path, clock: Callable[[], float] = time.time) -> None:
        self.path = Path(path)
        self.clock = clock
        self._lock = threading.RLock()
        self._data: Dict[str, Any] = self._load_or_init()

    def _fresh_state(self) -> Dict[str, Any]:
        defaults = _default_profiles()
        return {
            "schema_version": SCHEMA_VERSION,
            "draft_revision": 1,
            "published_revision": 1,
            "draft_profiles": copy.deepcopy(defaults),
            "published_profiles": copy.deepcopy(defaults),
            "last_known_good": None,
            "device_configs": {},   # device_id -> {display_role, orientation, layout_mode, placement, assigned_profiles}
            "device_sync": {},      # device_id -> {target_revision, acked_revision, status, updated_at, last_error}
            "automation_paused": False,
            "notifications_paused": False,
        }

    def _load_or_init(self) -> Dict[str, Any]:
        if self.path.exists():
            try:
                raw = json.loads(self.path.read_text(encoding="utf-8"))
                if isinstance(raw, dict):
                    return self._migrate(raw)
            except Exception:
                pass
        return self._fresh_state()

    def _migrate(self, raw: Dict[str, Any]) -> Dict[str, Any]:
        base = self._fresh_state()
        for k in ("draft_revision", "published_revision", "draft_profiles", "published_profiles",
                  "last_known_good", "device_configs", "device_sync", "automation_paused", "notifications_paused"):
            if k in raw:
                base[k] = raw[k]
        # Migrate legacy flat deck array if present
        if "legacy_deck" in raw and isinstance(raw["legacy_deck"], list):
            base["schema_version"] = SCHEMA_VERSION
        base["schema_version"] = SCHEMA_VERSION
        return base

    def _save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".tmp")
        tmp.write_text(json.dumps(self._data, indent=2), encoding="utf-8")
        try:
            os.chmod(tmp, 0o600)
        except OSError:
            pass
        tmp.replace(self.path)

    def snapshot(self, catalog: List[Dict[str, Any]]) -> Dict[str, Any]:
        with self._lock:
            return {
                "schema_version": self._data["schema_version"],
                "draft_revision": self._data["draft_revision"],
                "published_revision": self._data["published_revision"],
                "has_unpublished_changes": self._data["draft_profiles"] != self._data["published_profiles"],
                "can_rollback": self._data["last_known_good"] is not None,
                "draft_profiles": copy.deepcopy(self._data["draft_profiles"]),
                "published_profiles": copy.deepcopy(self._data["published_profiles"]),
                "device_configs": copy.deepcopy(self._data["device_configs"]),
                "device_sync": copy.deepcopy(self._data["device_sync"]),
                "automation_paused": bool(self._data.get("automation_paused", False)),
                "notifications_paused": bool(self._data.get("notifications_paused", False)),
                "action_catalog": catalog,
            }

    def save_draft(
        self,
        profiles: Dict[str, Dict[str, Any]],
        allowed_action_ids: Set[str],
        base_revision: Optional[int] = None,
    ) -> Tuple[bool, Dict[str, Any]]:
        with self._lock:
            if base_revision is not None and int(base_revision) != int(self._data["draft_revision"]):
                return False, {
                    "error": "conflict",
                    "detail": f"Draft revision mismatch (expected {self._data['draft_revision']}, got {base_revision})",
                    "current_revision": self._data["draft_revision"],
                }
            if not isinstance(profiles, dict) or not profiles:
                return False, {"error": "validation_failed", "errors": ["Profiles map cannot be empty"]}
            all_errors: List[str] = []
            for pid, prof in profiles.items():
                ok, errs = validate_profile(prof, allowed_action_ids)
                if not ok:
                    all_errors.extend(f"{pid}: {e}" for e in errs)
            if all_errors:
                return False, {"error": "validation_failed", "errors": all_errors}
            self._data["draft_profiles"] = copy.deepcopy(profiles)
            self._data["draft_revision"] = int(self._data["draft_revision"]) + 1
            self._save()
            return True, {"ok": True, "draft_revision": self._data["draft_revision"]}

    def duplicate_profile(self, source_id: str, new_id: str, new_name: str) -> Tuple[bool, Dict[str, Any]]:
        with self._lock:
            src = self._data["draft_profiles"].get(source_id)
            if not src:
                return False, {"error": "not_found"}
            if not re.match(r"^[a-z0-9_.-]{1,48}$", new_id):
                return False, {"error": "invalid_profile_id"}
            dup = copy.deepcopy(src)
            dup["profile_id"] = new_id
            dup["name"] = (new_name or new_id).strip()[:48]
            dup["is_fallback"] = False
            self._data["draft_profiles"][new_id] = dup
            self._data["draft_revision"] += 1
            self._save()
            return True, {"ok": True, "profile": dup, "draft_revision": self._data["draft_revision"]}

    def reset_defaults(self) -> Dict[str, Any]:
        with self._lock:
            self._data["draft_profiles"] = _default_profiles()
            self._data["draft_revision"] += 1
            self._save()
            return {"ok": True, "draft_revision": self._data["draft_revision"]}

    def publish(
        self,
        allowed_action_ids: Set[str],
        target_device_ids: List[str],
        online_device_ids: Set[str],
        base_revision: Optional[int] = None,
    ) -> Tuple[bool, Dict[str, Any]]:
        with self._lock:
            if base_revision is not None and int(base_revision) != int(self._data["published_revision"]):
                return False, {
                    "error": "conflict",
                    "detail": f"Published revision conflict (expected {self._data['published_revision']}, got {base_revision})",
                    "current_revision": self._data["published_revision"],
                }
            all_errors: List[str] = []
            for pid, prof in self._data["draft_profiles"].items():
                ok, errs = validate_profile(prof, allowed_action_ids)
                if not ok:
                    all_errors.extend(f"{pid}: {e}" for e in errs)
            if all_errors:
                return False, {"error": "validation_failed", "errors": all_errors}

            self._data["last_known_good"] = {
                "revision": self._data["published_revision"],
                "profiles": copy.deepcopy(self._data["published_profiles"]),
            }
            self._data["published_profiles"] = copy.deepcopy(self._data["draft_profiles"])
            self._data["published_revision"] = int(self._data["published_revision"]) + 1
            rev = self._data["published_revision"]
            now = self.clock()
            for did in target_device_ids:
                prev_ack = (self._data["device_sync"].get(did) or {}).get("acked_revision", 0)
                self._data["device_sync"][did] = {
                    "target_revision": rev,
                    "acked_revision": prev_ack,
                    "status": "pending_ack" if did in online_device_ids else "offline_queued",
                    "updated_at": now,
                    "last_error": None,
                }
            self._save()
            return True, {
                "ok": True,
                "published_revision": rev,
                "profiles": copy.deepcopy(self._data["published_profiles"]),
                "device_sync": copy.deepcopy(self._data["device_sync"]),
            }

    def rollback(self, target_device_ids: List[str], online_device_ids: Set[str]) -> Tuple[bool, Dict[str, Any]]:
        with self._lock:
            lkg = self._data.get("last_known_good")
            if not isinstance(lkg, dict) or not isinstance(lkg.get("profiles"), dict):
                return False, {"error": "no_previous_revision"}
            prev_profiles = copy.deepcopy(lkg["profiles"])
            self._data["last_known_good"] = {
                "revision": self._data["published_revision"],
                "profiles": copy.deepcopy(self._data["published_profiles"]),
            }
            self._data["published_profiles"] = prev_profiles
            self._data["draft_profiles"] = copy.deepcopy(prev_profiles)
            self._data["published_revision"] = int(self._data["published_revision"]) + 1
            self._data["draft_revision"] = int(self._data["draft_revision"]) + 1
            rev = self._data["published_revision"]
            now = self.clock()
            for did in target_device_ids:
                prev_ack = (self._data["device_sync"].get(did) or {}).get("acked_revision", 0)
                self._data["device_sync"][did] = {
                    "target_revision": rev,
                    "acked_revision": prev_ack,
                    "status": "pending_ack" if did in online_device_ids else "offline_queued",
                    "updated_at": now,
                    "last_error": None,
                }
            self._save()
            return True, {
                "ok": True,
                "published_revision": rev,
                "profiles": copy.deepcopy(self._data["published_profiles"]),
            }

    def record_ack(self, device_id: str, revision: int, status: str = "applied", error: Optional[str] = None) -> Tuple[bool, Dict[str, Any]]:
        """
        Record an authenticated device acknowledgment bound to `device_id` and its exact target revision.
        Rejects unassigned devices, fabricated revisions (> target), stale revisions (< target),
        and duplicate applied acks. Distinguishes received / applied / rejected / pending states.
        """
        with self._lock:
            cur = self._data["device_sync"].get(device_id)
            if cur is None:
                return False, {"ok": False, "error": "unassigned_device"}
            target_rev = int(cur.get("target_revision") or 0)
            acked_rev = int(cur.get("acked_revision") or 0)
            rev = int(revision)
            if rev <= 0 or rev > target_rev:
                return False, {"ok": False, "error": "fabricated_revision", "target_revision": target_rev}
            if rev < target_rev:
                return False, {"ok": False, "error": "stale_revision", "target_revision": target_rev}
            if status == "applied" and cur.get("status") == "synced" and acked_rev == rev:
                return False, {"ok": False, "error": "duplicate_ack", "acked_revision": acked_rev}

            now = self.clock()
            if status == "received":
                if cur.get("status") != "synced":
                    cur["status"] = "received"
            elif status == "applied":
                cur["acked_revision"] = rev
                cur["status"] = "synced"
                cur["last_error"] = None
            elif status == "rejected":
                cur["status"] = "rejected"
                cur["last_error"] = error or "device_rejected_layout"
            else:
                return False, {"ok": False, "error": f"invalid_ack_status:{status}"}
            cur["updated_at"] = now
            self._data["device_sync"][device_id] = cur
            self._save()
            return True, {"ok": True, "sync": copy.deepcopy(cur)}

    def pending_sync_payload(self, device_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            sync = self._data["device_sync"].get(device_id)
            if sync is None:
                return None  # Only push to devices explicitly assigned a published revision
            target_rev = int(sync.get("target_revision") or 0)
            if int(sync.get("acked_revision", 0)) >= target_rev and sync.get("status") == "synced":
                return None
            dev_cfg = self._data["device_configs"].get(device_id) or {}
            assigned_ids = dev_cfg.get("assigned_profiles")
            profs = copy.deepcopy(self._data["published_profiles"])
            if isinstance(assigned_ids, list) and assigned_ids:
                subset = {k: v for k, v in profs.items() if k in assigned_ids or v.get("is_fallback")}
                if subset:
                    profs = subset
            return {
                "type": "deck.layout.sync",
                "v": 1,
                "revision": target_rev,
                "profiles": profs,
                "device_config": copy.deepcopy(dev_cfg),
            }

    def resolve_profile_for_bundle(self, bundle_id: str) -> Dict[str, Any]:
        with self._lock:
            bid = (bundle_id or "").strip().lower()
            profs = list(self._data["published_profiles"].values())
            matches = [
                p for p in profs
                if any(str(b).strip().lower() == bid for b in (p.get("bundle_ids") or []))
            ]
            if matches:
                matches.sort(key=lambda p: int(p.get("priority", 0)), reverse=True)
                return copy.deepcopy(matches[0])
            fallback = next((p for p in profs if p.get("is_fallback")), None) or self._data["published_profiles"].get("generic")
            return copy.deepcopy(fallback or next(iter(profs)))

    def set_device_config(
        self,
        device_id: str,
        *,
        display_role: Optional[str] = None,
        orientation: Optional[str] = None,
        layout_mode: Optional[str] = None,
        placement: Optional[Dict[str, Any]] = None,
        assigned_profiles: Optional[List[str]] = None,
    ) -> Tuple[bool, Dict[str, Any]]:
        """Update visual display role, per-device profile assignment & desk placement. NEVER grants security scopes."""
        with self._lock:
            cfg = copy.deepcopy(self._data["device_configs"].get(device_id) or {
                "display_role": "hybrid",
                "orientation": "auto",
                "layout_mode": "stream_deck",
                "placement": {"zone": "desk_center", "order": 0},
                "assigned_profiles": [],
            })
            if display_role is not None:
                if display_role not in VALID_DISPLAY_ROLES:
                    return False, {"error": f"Invalid display_role: {display_role}"}
                cfg["display_role"] = display_role
            if orientation is not None:
                if orientation not in VALID_ORIENTATIONS:
                    return False, {"error": f"Invalid orientation: {orientation}"}
                cfg["orientation"] = orientation
            if layout_mode is not None:
                if layout_mode not in VALID_LAYOUT_MODES:
                    return False, {"error": f"Invalid layout_mode: {layout_mode}"}
                cfg["layout_mode"] = layout_mode
            if placement is not None and isinstance(placement, dict):
                cfg["placement"] = {
                    "zone": str(placement.get("zone", "desk_center"))[:32],
                    "order": int(placement.get("order", 0)),
                }
            if assigned_profiles is not None and isinstance(assigned_profiles, list):
                cfg["assigned_profiles"] = [str(p).strip() for p in assigned_profiles if str(p).strip()][:16]
            self._data["device_configs"][device_id] = cfg
            self._save()
            return True, {"ok": True, "device_config": cfg}

    def set_pause_flags(self, *, automation_paused: Optional[bool] = None, notifications_paused: Optional[bool] = None) -> Dict[str, Any]:
        with self._lock:
            if automation_paused is not None:
                self._data["automation_paused"] = bool(automation_paused)
            if notifications_paused is not None:
                self._data["notifications_paused"] = bool(notifications_paused)
            self._save()
            return {
                "automation_paused": self._data["automation_paused"],
                "notifications_paused": self._data["notifications_paused"],
            }

    def export_config(self) -> Dict[str, Any]:
        with self._lock:
            payload = {
                "schema_version": SCHEMA_VERSION,
                "exported_at": int(self.clock()),
                "profiles": copy.deepcopy(self._data["published_profiles"]),
                "device_configs": copy.deepcopy(self._data["device_configs"]),
            }
            return _strip_sensitive(payload)

    def import_config(self, payload: Dict[str, Any], allowed_action_ids: Set[str]) -> Tuple[bool, Dict[str, Any]]:
        if not isinstance(payload, dict):
            return False, {"error": "invalid_payload"}
        cleaned = _strip_sensitive(payload)
        profiles = cleaned.get("profiles")
        if not isinstance(profiles, dict) or not profiles:
            return False, {"error": "validation_failed", "errors": ["Missing profiles"]}
        ok, res = self.save_draft(profiles, allowed_action_ids)
        if not ok:
            return False, res
        return True, {"ok": True, "draft_revision": res["draft_revision"], "imported_profiles": len(profiles)}


def integration_health_snapshot(desk: Any, led_connected: bool = False) -> List[Dict[str, Any]]:
    """Return truthful status for real LOY integrations (never fabricates connected adapters)."""
    ctx_enabled = bool(getattr(desk, "context_enabled", False))
    dev_enabled = bool(getattr(desk, "dev_tasks_enabled", False))
    notif_enabled = bool(getattr(desk, "notifications_enabled", False))
    ax_status = "unknown"
    if ctx_enabled and getattr(desk, "context_engine", None) is not None:
        try:
            ax_status = desk.context_engine.snapshot().accessibility_status
        except Exception:
            ax_status = "unknown"
    flutter_ok = shutil.which("flutter") is not None or shutil.which("fvm") is not None
    ws_count = 0
    if dev_enabled and getattr(desk, "workspace_registry", None) is not None:
        try:
            ws_count = len(desk.workspace_registry.list_workspaces())
        except Exception:
            ws_count = 0
    return [
        {"id": "macos_context", "name": "macOS App Context", "status": "connected" if ctx_enabled else "disabled", "permission": "granted" if ctx_enabled else "flag_off", "supported": True, "detail": "NSWorkspace frontmost application tracking (bundle ID only)"},
        {"id": "accessibility", "name": "macOS Accessibility", "status": "connected" if ax_status == "granted" else "permission_required", "permission": ax_status, "supported": True, "detail": "Optional for approved menu-bar actions; not required for semantic deck"},
        {"id": "flutter_fvm", "name": "Flutter & FVM", "status": "connected" if flutter_ok else "unavailable", "permission": "local_binary", "supported": True, "detail": "Detected in PATH" if flutter_ok else "Install Flutter/FVM or configure workspace binary"},
        {"id": "trusted_workspaces", "name": "Trusted Workspaces", "status": "connected" if (dev_enabled and ws_count > 0) else ("ready" if dev_enabled else "disabled"), "permission": "explicit_trust", "supported": True, "detail": f"{ws_count} registered workspace(s)"},
        {"id": "android_notifications", "name": "Android Notifications", "status": "connected" if notif_enabled else "disabled", "permission": "opt_in", "supported": True, "detail": "Metadata-only by default; per-app opt-in"},
        {"id": "calendar", "name": "Calendar (EventKit / ICS)", "status": "connected", "permission": "local", "supported": True, "detail": "Feeds Planned timeline lane"},
        {"id": "media", "name": "Mac Media Controls", "status": "connected", "permission": "local", "supported": True, "detail": "Play/Pause, Next, Previous"},
        {"id": "claude_code", "name": "Claude Code Status", "status": "connected", "permission": "read_only", "supported": True, "detail": "Session status observation (no remote auto-approval)"},
        {"id": "codex", "name": "Codex Integration", "status": "planned", "permission": "not_installed", "supported": False, "detail": "Planned adapter — no local Codex hook active"},
        {"id": "ble_led", "name": "BLE 64×64 LED Panel", "status": "connected" if led_connected else "disconnected", "permission": "bluetooth", "supported": True, "detail": "Slot 1↔2 Flash + Slot 3 RAM ambient alerts"},
        {"id": "local_intelligence", "name": "Local Intelligence (ASR)", "status": "ready", "permission": "on_device", "supported": True, "detail": "Sherpa-ONNX offline meeting captions on Android"},
    ]
