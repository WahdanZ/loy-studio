"""
Event-driven macOS Intelligent Context Engine (PR 2B / ADR-003).

- Uses NSWorkspaceDidActivateApplicationNotification (PyObjC AppKit) where available,
  with safe fallback to frontmostApplication() and deterministic debouncing.
- Strictly separates foreground application context, application profile, and desk scene.
- Never collects window titles, document contents, or full filesystem paths.
"""
from __future__ import annotations

import logging
import sys
import threading
import time
from typing import Any, Callable, Dict, List, Optional, Tuple

from app.context.accessibility import check_accessibility_status
from app.context.models import AppContextSnapshot, ContextActionBundle
from app.context.profiles import PROFILES_BY_ID, resolve_profile_id
from app.context.providers import AdaptiveActionResolver

log = logging.getLogger("loy.context")


def query_frontmost_mac_app() -> Optional[Tuple[str, str]]:
    """Read (bundle_id, app_name) of the active macOS foreground app without window titles."""
    if sys.platform != "darwin":
        return None
    try:
        from AppKit import NSWorkspace  # type: ignore

        app = NSWorkspace.sharedWorkspace().frontmostApplication()
        if app is None:
            return None
        bid = str(app.bundleIdentifier() or "").strip()
        name = str(app.localizedName() or bid or "Desktop").strip()
        if not bid:
            return None
        return bid, name
    except Exception:
        return None


class ContextEngine:
    """
    Tracks active foreground macOS application, resolves adaptive profile,
    manages manual override & deterministic debouncing, and increments `context_revision`.
    """

    def __init__(
        self,
        *,
        resolver: Optional[AdaptiveActionResolver] = None,
        accessibility_fn: Callable[[], str] = check_accessibility_status,
        frontmost_fn: Callable[[], Optional[Tuple[str, str]]] = query_frontmost_mac_app,
        clock_ms: Optional[Callable[[], int]] = None,
        debounce_ms: int = 120,
        on_change: Optional[Callable[[AppContextSnapshot], None]] = None,
    ) -> None:
        self.resolver = resolver or AdaptiveActionResolver()
        self._accessibility_fn = accessibility_fn
        self._frontmost_fn = frontmost_fn
        self._clock_ms = clock_ms or (lambda: int(time.time() * 1000))
        self.debounce_ms = max(0, int(debounce_ms))
        self._on_change = on_change
        self._lock = threading.RLock()

        self._bundle_id: str = "com.apple.finder"
        self._app_name: str = "Desktop"
        self._activated_at: int = self._clock_ms()
        self._context_revision: int = 1
        self._manual_override: Optional[str] = None
        self._scene: Optional[str] = None
        self._workspaces: Dict[str, str] = {}  # bundle_id -> registered workspace_id
        self._context_status: str = "fallback"
        self._pending_timer: Optional[threading.Timer] = None
        self._pending_app: Optional[Tuple[str, str]] = None
        self._ns_observer: Any = None
        self._running: bool = False

        # Initial seed from frontmost app if available
        initial = self._frontmost_fn()
        if initial is not None:
            self._bundle_id, self._app_name = initial
            self._context_status = "live"

    @property
    def context_revision(self) -> int:
        with self._lock:
            return self._context_revision

    def snapshot(self) -> AppContextSnapshot:
        with self._lock:
            ax = self._accessibility_fn()
            prof = resolve_profile_id(self._bundle_id, self._manual_override)
            caps: List[str] = ["profiles", "system_actions"]
            if self._context_status == "live":
                caps.append("nsworkspace")
            if ax == "granted":
                caps.append("accessibility")
            ws_id = self._workspaces.get(self._bundle_id)
            if ws_id:
                caps.append("workspace")
            raw = AppContextSnapshot(
                bundle_id=self._bundle_id,
                app_name=self._app_name,
                activated_at=self._activated_at,
                context_revision=self._context_revision,
                profile_id=prof,
                manual_override_profile=self._manual_override,
                workspace_id=ws_id,
                scene=self._scene,
                accessibility_status=ax,
                context_status=self._context_status,
                capabilities=tuple(caps),
            )
            return AppContextSnapshot(
                bundle_id=raw.bundle_id,
                app_name=raw.app_name,
                activated_at=raw.activated_at,
                context_revision=raw.context_revision,
                profile_id=raw.profile_id,
                manual_override_profile=raw.manual_override_profile,
                workspace_id=raw.workspace_id,
                scene=raw.scene,
                accessibility_status=raw.accessibility_status,
                context_status=raw.context_status,
                providers=self.resolver.provider_statuses(raw),
                capabilities=raw.capabilities,
            )

    def resolve_bundle(self, *, allowed_scopes: Optional[set] = None) -> ContextActionBundle:
        return self.resolver.resolve(self.snapshot(), allowed_scopes=allowed_scopes)

    def register_workspace(self, bundle_id: str, workspace_id: Optional[str]) -> AppContextSnapshot:
        with self._lock:
            if workspace_id:
                self._workspaces[bundle_id] = str(workspace_id)[:64]
            else:
                self._workspaces.pop(bundle_id, None)
            self._context_revision += 1
            snap = self.snapshot()
        self._notify(snap)
        return snap

    def update_scene(self, scene: Optional[str]) -> AppContextSnapshot:
        """Update current desk scene WITHOUT changing active app or profile."""
        with self._lock:
            if self._scene == scene:
                return self.snapshot()
            self._scene = scene
            snap = self.snapshot()
        self._notify(snap)
        return snap

    def set_manual_override(self, profile_id: Optional[str]) -> AppContextSnapshot:
        """Set or clear a manual adaptive profile override (None = automatic)."""
        if profile_id is not None and profile_id not in PROFILES_BY_ID:
            raise ValueError(f"Unknown profile: {profile_id}")
        with self._lock:
            if self._manual_override == profile_id:
                return self.snapshot()
            self._manual_override = profile_id
            self._context_revision += 1
            snap = self.snapshot()
        self._notify(snap)
        return snap

    def report_foreground_app(self, bundle_id: str, app_name: str, *, immediate: bool = False) -> Optional[AppContextSnapshot]:
        """
        Handle a foreground application activation event.
        Applies deterministic debouncing unless `immediate=True` or `debounce_ms == 0`.
        """
        bid = str(bundle_id or "").strip()
        name = str(app_name or bid or "Desktop").strip()[:80]
        if not bid:
            return None
        with self._lock:
            if bid == self._bundle_id and name == self._app_name and self._context_status == "live":
                return None
            if immediate or self.debounce_ms <= 0:
                if self._pending_timer is not None:
                    self._pending_timer.cancel()
                    self._pending_timer = None
                return self._commit_app_locked(bid, name)

            self._pending_app = (bid, name)
            if self._pending_timer is not None:
                self._pending_timer.cancel()
            t = threading.Timer(self.debounce_ms / 1000.0, self._flush_debounced)
            t.daemon = True
            self._pending_timer = t
            t.start()
            return None

    def _flush_debounced(self) -> None:
        snap: Optional[AppContextSnapshot] = None
        with self._lock:
            pending = self._pending_app
            self._pending_app = None
            self._pending_timer = None
            if pending is not None:
                bid, name = pending
                if bid != self._bundle_id or name != self._app_name or self._context_status != "live":
                    snap = self._commit_app_locked(bid, name)
        if snap is not None:
            self._notify(snap)

    def _commit_app_locked(self, bundle_id: str, app_name: str) -> AppContextSnapshot:
        self._bundle_id = bundle_id
        self._app_name = app_name
        self._activated_at = self._clock_ms()
        self._context_status = "live"
        self._context_revision += 1
        snap = self.snapshot()
        return snap

    def _notify(self, snap: AppContextSnapshot) -> None:
        if self._on_change is not None:
            try:
                self._on_change(snap)
            except Exception:
                log.exception("Context change listener failed")

    def validate_execution_context(
        self,
        *,
        expected_revision: int,
        applicable_bundles: Tuple[str, ...] = (),
    ) -> Optional[str]:
        """
        Validate context_revision and active bundle_id immediately before executing an action.
        Returns None if valid, or a machine-readable error code if stale/mismatched.
        """
        with self._lock:
            if int(expected_revision) != self._context_revision:
                return "stale_context"
            if applicable_bundles and self._bundle_id not in applicable_bundles and self._manual_override is None:
                return "app_context_mismatch"
            return None

    def start_macos_observer(self) -> bool:
        """Start event-driven NSWorkspaceDidActivateApplicationNotification listener when on macOS."""
        if sys.platform != "darwin":
            return False
        with self._lock:
            if self._running:
                return True
            self._running = True
        try:
            from AppKit import NSWorkspace, NSWorkspaceDidActivateApplicationNotification  # type: ignore

            ws = NSWorkspace.sharedWorkspace()
            nc = ws.notificationCenter()

            def _handle_notif(notif: Any) -> None:
                try:
                    info = notif.userInfo() or {}
                    app = info.get("NSWorkspaceApplicationKey")
                    if app is None:
                        return
                    bid = str(app.bundleIdentifier() or "").strip()
                    name = str(app.localizedName() or bid).strip()
                    if bid:
                        snap = self.report_foreground_app(bid, name)
                        if snap is not None:
                            self._notify(snap)
                except Exception:
                    log.exception("NSWorkspace activation callback error")

            self._ns_observer = nc.addObserverForName_object_queue_usingBlock_(
                NSWorkspaceDidActivateApplicationNotification,
                None,
                None,
                _handle_notif,
            )
            return True
        except Exception:
            log.info("NSWorkspace observer unavailable; using fallback context mode")
            return False

    def stop(self) -> None:
        with self._lock:
            self._running = False
            if self._pending_timer is not None:
                self._pending_timer.cancel()
                self._pending_timer = None
            obs = self._ns_observer
            self._ns_observer = None
        if obs is not None and sys.platform == "darwin":
            try:
                from AppKit import NSWorkspace  # type: ignore

                NSWorkspace.sharedWorkspace().notificationCenter().removeObserver_(obs)
            except Exception:
                pass
