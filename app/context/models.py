"""
Typed data models for the PR 2B Intelligent Context Engine & Adaptive Touch Bar (ADR-003).

Privacy & separation invariants:
- Tracks only bundle_id, app_name, activated_at, context_revision, optional registered
  workspace_id, current desk scene, provider availability, and permission status.
- Never collects window titles, document contents, or full filesystem paths.
- Keeps active application context, desk scene, and application profile strictly separate.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Tuple

CONTEXT_SCHEMA_VERSION = 1


@dataclass(frozen=True)
class ProviderStatus:
    id: str
    label: str
    available: bool
    reason: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        return {
            "id": self.id,
            "label": self.label,
            "available": self.available,
            "reason": self.reason,
        }


@dataclass(frozen=True)
class AppContextSnapshot:
    bundle_id: str
    app_name: str
    activated_at: int
    context_revision: int
    profile_id: str
    manual_override_profile: Optional[str] = None
    workspace_id: Optional[str] = None
    scene: Optional[str] = None
    accessibility_status: str = "denied"  # granted | denied | unavailable
    context_status: str = "live"  # live | fallback | unavailable
    providers: Tuple[ProviderStatus, ...] = ()
    capabilities: Tuple[str, ...] = ()

    def to_dict(self) -> Dict[str, Any]:
        return {
            "v": CONTEXT_SCHEMA_VERSION,
            "bundle_id": self.bundle_id,
            "app_name": self.app_name,
            "activated_at": self.activated_at,
            "context_revision": self.context_revision,
            "profile_id": self.profile_id,
            "manual_override_profile": self.manual_override_profile,
            "workspace_id": self.workspace_id,
            "scene": self.scene,
            "accessibility_status": self.accessibility_status,
            "context_status": self.context_status,
            "providers": [p.to_dict() for p in self.providers],
            "capabilities": list(self.capabilities),
        }


@dataclass(frozen=True)
class SemanticAction:
    action_id: str
    label: str
    icon: str
    category: str  # system | app | developer | media | meeting | pinned | accessibility
    provider: str  # system | app_profile | accessibility | integration | user_pinned | native_touchbar
    available: bool
    disabled_reason: Optional[str] = None
    required_permission: Optional[str] = None  # None | accessibility | integration | scope
    required_scope: str = "control.deck"
    applicable_bundles: Tuple[str, ...] = ()
    requires_confirmation: bool = False
    context_revision: int = 1
    maturity: str = "implemented"  # implemented | permission_required | integration_required | future
    pinned: bool = False

    def with_revision(self, rev: int, *, pinned: Optional[bool] = None) -> "SemanticAction":
        return SemanticAction(
            action_id=self.action_id,
            label=self.label,
            icon=self.icon,
            category=self.category,
            provider=self.provider,
            available=self.available,
            disabled_reason=self.disabled_reason,
            required_permission=self.required_permission,
            required_scope=self.required_scope,
            applicable_bundles=self.applicable_bundles,
            requires_confirmation=self.requires_confirmation,
            context_revision=rev,
            maturity=self.maturity,
            pinned=self.pinned if pinned is None else pinned,
        )

    def to_dict(self) -> Dict[str, Any]:
        return {
            "action_id": self.action_id,
            "label": self.label,
            "icon": self.icon,
            "category": self.category,
            "provider": self.provider,
            "available": self.available,
            "disabled_reason": self.disabled_reason,
            "required_permission": self.required_permission,
            "required_scope": self.required_scope,
            "applicable_bundles": list(self.applicable_bundles),
            "requires_confirmation": self.requires_confirmation,
            "context_revision": self.context_revision,
            "maturity": self.maturity,
            "pinned": self.pinned,
        }


@dataclass(frozen=True)
class ContextActionBundle:
    """Atomic pair of active context + synchronized semantic actions at the same revision."""

    context: AppContextSnapshot
    actions: Tuple[SemanticAction, ...] = field(default_factory=tuple)

    def to_ws_payload(self, msg_type: str = "context.snapshot") -> Dict[str, Any]:
        return {
            "type": msg_type,
            "v": CONTEXT_SCHEMA_VERSION,
            "context": self.context.to_dict(),
            "actions": [a.to_dict() for a in self.actions],
        }
