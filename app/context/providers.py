"""
Composable Adaptive Action Providers & Resolver (PR 2B / ADR-003).

Providers:
- SystemActionProvider
- ApplicationProfileProvider
- AccessibilityActionProvider
- IntegrationActionProvider
- UserPinnedActionProvider
- OptionalNativeTouchBarProvider (strictly off behind LOY_EXP_TOUCHBAR_MIRROR=0)
"""
from __future__ import annotations

import os
from typing import Any, Callable, Dict, Iterable, List, Optional, Protocol, Sequence, Set, Tuple

from app.context.accessibility import CURATED_ACCESSIBILITY_MENUS
from app.context.models import AppContextSnapshot, ContextActionBundle, ProviderStatus, SemanticAction
from app.context.profiles import PROFILES_BY_ID
from app.security_core.scopes import SCOPE_CONTROL_DECK, SCOPE_CONTROL_SCENE


class ActionProvider(Protocol):
    provider_id: str
    label: str

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus: ...

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]: ...


class SystemActionProvider:
    provider_id = "system"
    label = "System Controls"

    _BASE: Tuple[SemanticAction, ...] = (
        SemanticAction(
            action_id="media.play_pause",
            label="Play / Pause",
            icon="play_pause",
            category="system",
            provider="system",
            available=True,
            required_scope=SCOPE_CONTROL_DECK,
            maturity="implemented",
        ),
        SemanticAction(
            action_id="scene.focus",
            label="Focus",
            icon="focus",
            category="system",
            provider="system",
            available=True,
            required_scope=SCOPE_CONTROL_SCENE,
            maturity="implemented",
        ),
        SemanticAction(
            action_id="scene.meeting",
            label="On Air",
            icon="meeting",
            category="system",
            provider="system",
            available=True,
            required_scope=SCOPE_CONTROL_SCENE,
            maturity="implemented",
        ),
        SemanticAction(
            action_id="scene.break",
            label="Break",
            icon="coffee",
            category="system",
            provider="system",
            available=True,
            required_scope=SCOPE_CONTROL_SCENE,
            maturity="implemented",
        ),
    )

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus:
        return ProviderStatus(self.provider_id, self.label, True, None)

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]:
        return tuple(a.with_revision(ctx.context_revision) for a in self._BASE)


class ApplicationProfileProvider:
    provider_id = "app_profile"
    label = "Application Profiles"

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus:
        return ProviderStatus(self.provider_id, self.label, True, None)

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]:
        prof = PROFILES_BY_ID.get(ctx.profile_id) or PROFILES_BY_ID["generic"]
        return tuple(a.with_revision(ctx.context_revision) for a in prof.actions)


class AccessibilityActionProvider:
    provider_id = "accessibility"
    label = "macOS Accessibility Menus"

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus:
        if ctx.accessibility_status == "granted":
            return ProviderStatus(self.provider_id, self.label, True, None)
        if ctx.accessibility_status == "denied":
            return ProviderStatus(
                self.provider_id,
                self.label,
                False,
                "Grant Accessibility permission in System Settings > Privacy & Security",
            )
        return ProviderStatus(self.provider_id, self.label, False, "Unavailable on this platform")

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]:
        specs = CURATED_ACCESSIBILITY_MENUS.get(ctx.bundle_id, ())
        if not specs:
            return ()
        granted = ctx.accessibility_status == "granted"
        out: List[SemanticAction] = []
        for aid, label, icon, _hint in specs:
            out.append(
                SemanticAction(
                    action_id=aid,
                    label=label,
                    icon=icon,
                    category="accessibility",
                    provider="accessibility",
                    # Distinguish Accessibility permission status from actual supported menu execution:
                    # curated AX menu execution is not yet wired, so never present as a working control.
                    available=False,
                    disabled_reason=(
                        "Curated menu execution adapter not yet enabled"
                        if granted
                        else "Accessibility permission required on Mac"
                    ),
                    required_permission=None if granted else "accessibility",
                    required_scope=SCOPE_CONTROL_DECK,
                    applicable_bundles=(ctx.bundle_id,),
                    context_revision=ctx.context_revision,
                    maturity="integration_required" if granted else "permission_required",
                )
            )
        return out


class IntegrationActionProvider:
    provider_id = "integration"
    label = "Workspace Integrations"

    def __init__(self, workspace_state_fn: Optional[Callable[[], Dict[str, Any]]] = None) -> None:
        self._workspace_state_fn = workspace_state_fn

    def _ws_state(self) -> Dict[str, Any]:
        if self._workspace_state_fn is None:
            return {"enabled": False, "workspace": None, "ambiguous": False, "running": False}
        try:
            return self._workspace_state_fn()
        except Exception:
            return {"enabled": False, "workspace": None, "ambiguous": False, "running": False}

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus:
        st = self._ws_state()
        if not st.get("enabled"):
            return ProviderStatus(self.provider_id, self.label, False, "Developer workspaces disabled (LOY_NEXTGEN_DEV_TASKS=0)")
        ws = st.get("workspace")
        if ws is not None and ws.trusted and ws.valid:
            return ProviderStatus(self.provider_id, self.label, True, f"Trusted: {ws.name}")
        if st.get("ambiguous"):
            return ProviderStatus(self.provider_id, self.label, True, "Select active workspace")
        return ProviderStatus(self.provider_id, self.label, False, "No trusted Flutter workspace registered")

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]:
        if ctx.profile_id != "android_studio":
            return ()
        from app.security_core.scopes import SCOPE_DEV_TASK_RUN

        st = self._ws_state()
        enabled = bool(st.get("enabled"))
        ws = st.get("workspace")
        ambiguous = bool(st.get("ambiguous"))
        running = bool(st.get("running"))

        if not enabled:
            return (
                SemanticAction(
                    action_id="dev.tests.run",
                    label="Run Tests",
                    icon="play_test",
                    category="developer",
                    provider="integration",
                    available=False,
                    disabled_reason="Enable LOY_NEXTGEN_DEV_TASKS=1 on Mac",
                    required_permission="integration",
                    required_scope=SCOPE_DEV_TASK_RUN,
                    applicable_bundles=("com.google.android.studio",),
                    context_revision=ctx.context_revision,
                    maturity="integration_required",
                ),
            )

        out: List[SemanticAction] = []
        if running:
            out.append(
                SemanticAction(
                    action_id="dev.tests.run",
                    label="Running Tests…",
                    icon="play_test",
                    category="developer",
                    provider="integration",
                    available=False,
                    disabled_reason="A test task is already running",
                    required_scope=SCOPE_DEV_TASK_RUN,
                    applicable_bundles=("com.google.android.studio",),
                    context_revision=ctx.context_revision,
                    maturity="implemented",
                )
            )
            out.append(
                SemanticAction(
                    action_id="dev.tests.cancel",
                    label="Cancel Tests",
                    icon="stop",
                    category="developer",
                    provider="integration",
                    available=True,
                    required_scope=SCOPE_DEV_TASK_RUN,
                    applicable_bundles=("com.google.android.studio",),
                    context_revision=ctx.context_revision,
                    maturity="implemented",
                )
            )
            return out

        if ambiguous:
            reason = "Multiple trusted workspaces — select one first"
            avail = False
        elif ws is None:
            reason = "Register & trust a Flutter workspace on Mac"
            avail = False
        elif not ws.trusted:
            reason = f"Workspace '{ws.name}' requires explicit trust approval on Mac"
            avail = False
        elif not ws.valid:
            reason = ws.validation_error or "Workspace or Flutter SDK unavailable"
            avail = False
        else:
            reason = None
            avail = True

        out.append(
            SemanticAction(
                action_id="dev.tests.run",
                label="Run Tests",
                icon="play_test",
                category="developer",
                provider="integration",
                available=avail,
                disabled_reason=reason,
                required_permission=None if avail else "integration",
                required_scope=SCOPE_DEV_TASK_RUN,
                applicable_bundles=("com.google.android.studio",),
                context_revision=ctx.context_revision,
                maturity="implemented" if avail else "integration_required",
            )
        )
        return out


class UserPinnedActionProvider:
    provider_id = "user_pinned"
    label = "Pinned Controls"

    def __init__(self, pinned_ids: Optional[Sequence[str]] = None) -> None:
        self.pinned_ids: List[str] = list(pinned_ids or ("scene.focus", "media.play_pause", "timer.focus_25"))

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus:
        return ProviderStatus(self.provider_id, self.label, True, None)

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]:
        catalog: Dict[str, SemanticAction] = {
            "scene.focus": SemanticAction("scene.focus", "Focus", "focus", "pinned", "user_pinned", True, required_scope=SCOPE_CONTROL_SCENE, pinned=True),
            "scene.coding": SemanticAction("scene.coding", "Coding", "code", "pinned", "user_pinned", True, required_scope=SCOPE_CONTROL_SCENE, pinned=True),
            "scene.meeting": SemanticAction("scene.meeting", "On Air", "meeting", "pinned", "user_pinned", True, required_scope=SCOPE_CONTROL_SCENE, pinned=True),
            "scene.break": SemanticAction("scene.break", "Break", "coffee", "pinned", "user_pinned", True, required_scope=SCOPE_CONTROL_SCENE, pinned=True),
            "media.play_pause": SemanticAction("media.play_pause", "Play / Pause", "play_pause", "pinned", "user_pinned", True, required_scope=SCOPE_CONTROL_DECK, pinned=True),
            "timer.focus_25": SemanticAction("timer.focus_25", "Focus 25m", "timer", "pinned", "user_pinned", True, required_scope=SCOPE_CONTROL_SCENE, pinned=True),
        }
        return [
            catalog[aid].with_revision(ctx.context_revision, pinned=True)
            for aid in self.pinned_ids
            if aid in catalog
        ]


class OptionalNativeTouchBarProvider:
    """Strictly optional research slot (ADR-003). Never loads private frameworks in production."""

    provider_id = "native_touchbar"
    label = "Native Touch Bar Mirror (Experimental)"

    def status(self, ctx: AppContextSnapshot) -> ProviderStatus:
        enabled = os.environ.get("LOY_EXP_TOUCHBAR_MIRROR") == "1"
        if not enabled:
            return ProviderStatus(self.provider_id, self.label, False, "Disabled by default (experimental)")
        return ProviderStatus(
            self.provider_id,
            self.label,
            False,
            "Unavailable on MacBookPro18,3 without private Apple SPIs (see native-touchbar-feasibility.md)",
        )

    def actions_for(self, ctx: AppContextSnapshot) -> Sequence[SemanticAction]:
        return ()


class AdaptiveActionResolver:
    """Composes providers into a deterministic, scope-aware ContextActionBundle."""

    def __init__(self, providers: Optional[Sequence[ActionProvider]] = None) -> None:
        self.providers: List[ActionProvider] = list(
            providers
            if providers is not None
            else (
                ApplicationProfileProvider(),
                AccessibilityActionProvider(),
                IntegrationActionProvider(),
                UserPinnedActionProvider(),
                SystemActionProvider(),
                OptionalNativeTouchBarProvider(),
            )
        )

    def provider_statuses(self, ctx: AppContextSnapshot) -> Tuple[ProviderStatus, ...]:
        return tuple(p.status(ctx) for p in self.providers)

    def resolve(
        self,
        ctx: AppContextSnapshot,
        *,
        allowed_scopes: Optional[Set[str]] = None,
    ) -> ContextActionBundle:
        """
        Resolve actions for `ctx`. Deduplicates within each provider category while keeping
        stable action ordering (app_profile -> accessibility -> user_pinned -> system).
        If `allowed_scopes` is provided, actions requiring missing scopes are marked unavailable
        with `disabled_reason="Scope not granted for this display"` (never presented as working controls).
        """
        actions: List[SemanticAction] = []
        seen_keys: Set[Tuple[str, str]] = set()
        for provider in self.providers:
            for act in provider.actions_for(ctx):
                key = (act.category, act.action_id)
                if key in seen_keys:
                    continue
                seen_keys.add(key)
                if allowed_scopes is not None and act.required_scope not in allowed_scopes:
                    act = SemanticAction(
                        action_id=act.action_id,
                        label=act.label,
                        icon=act.icon,
                        category=act.category,
                        provider=act.provider,
                        available=False,
                        disabled_reason=f"Requires scope {act.required_scope}",
                        required_permission=act.required_scope,
                        required_scope=act.required_scope,
                        applicable_bundles=act.applicable_bundles,
                        requires_confirmation=act.requires_confirmation,
                        context_revision=ctx.context_revision,
                        maturity=act.maturity,
                        pinned=act.pinned,
                    )
                actions.append(act)

        enriched_ctx = AppContextSnapshot(
            bundle_id=ctx.bundle_id,
            app_name=ctx.app_name,
            activated_at=ctx.activated_at,
            context_revision=ctx.context_revision,
            profile_id=ctx.profile_id,
            manual_override_profile=ctx.manual_override_profile,
            workspace_id=ctx.workspace_id,
            scene=ctx.scene,
            accessibility_status=ctx.accessibility_status,
            context_status=ctx.context_status,
            providers=self.provider_statuses(ctx),
            capabilities=ctx.capabilities,
        )
        return ContextActionBundle(context=enriched_ctx, actions=tuple(actions))
