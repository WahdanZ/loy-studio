"""
Curated Application Profiles for the PR 2B Adaptive Touch Bar (ADR-003).

Matches applications strictly by canonical macOS bundle identifier (never localized app names).
Clearly distinguishes:
- implemented: verified, non-destructive executable actions
- permission_required: requires explicit user Accessibility permission
- integration_required: requires an app/workspace-specific integration
- future: planned for upcoming PRs (e.g., PR 2C Flutter task runner) — NEVER presented as working controls
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Dict, List, Optional, Tuple

from app.context.models import SemanticAction
from app.security_core.scopes import SCOPE_CONTROL_DECK, SCOPE_CONTROL_SCENE, SCOPE_DEV_TASK_RUN


@dataclass(frozen=True)
class AppProfile:
    id: str
    label: str
    bundles: Tuple[str, ...]
    actions: Tuple[SemanticAction, ...]


PROFILES: Tuple[AppProfile, ...] = (
    AppProfile(
        id="android_studio",
        label="Android Studio / Flutter",
        bundles=(
            "com.google.android.studio",
            "com.jetbrains.intellij",
            "com.jetbrains.intellij.ce",
            "com.jetbrains.intellij.EAP",
        ),
        actions=(
            SemanticAction(
                action_id="scene.coding",
                label="Coding Scene",
                icon="code",
                category="developer",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                applicable_bundles=("com.google.android.studio", "com.jetbrains.intellij", "com.jetbrains.intellij.ce"),
                maturity="implemented",
            ),
            SemanticAction(
                action_id="timer.focus_25",
                label="Focus 25m",
                icon="timer",
                category="developer",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                applicable_bundles=("com.google.android.studio", "com.jetbrains.intellij", "com.jetbrains.intellij.ce"),
                maturity="implemented",
            ),
            SemanticAction(
                action_id="dev.flutter.hot_reload",
                label="Hot Reload",
                icon="bolt",
                category="developer",
                provider="integration",
                available=False,
                disabled_reason="Deferred: requires active Flutter debug session integration",
                required_permission="integration",
                required_scope=SCOPE_DEV_TASK_RUN,
                applicable_bundles=("com.google.android.studio",),
                maturity="integration_required",
            ),
        ),
    ),
    AppProfile(
        id="vscode",
        label="Visual Studio Code",
        bundles=(
            "com.microsoft.VSCode",
            "com.microsoft.VSCodeInsiders",
            "com.todesktop.230313mzl4w4u92",
        ),
        actions=(
            SemanticAction(
                action_id="scene.coding",
                label="Coding Scene",
                icon="code",
                category="developer",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                applicable_bundles=("com.microsoft.VSCode", "com.microsoft.VSCodeInsiders"),
                maturity="implemented",
            ),
            SemanticAction(
                action_id="timer.focus_25",
                label="Focus 25m",
                icon="timer",
                category="developer",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                applicable_bundles=("com.microsoft.VSCode", "com.microsoft.VSCodeInsiders"),
                maturity="implemented",
            ),
            SemanticAction(
                action_id="dev.workspace.tests",
                label="Run Workspace Tests",
                icon="play_test",
                category="developer",
                provider="integration",
                available=False,
                disabled_reason="Requires registered workspace task (PR 2C)",
                required_permission="integration",
                required_scope=SCOPE_DEV_TASK_RUN,
                applicable_bundles=("com.microsoft.VSCode",),
                maturity="future",
            ),
        ),
    ),
    AppProfile(
        id="browser",
        label="Browser",
        bundles=(
            "com.apple.Safari",
            "com.google.Chrome",
            "org.mozilla.firefox",
            "company.thebrowser.Browser",
            "com.brave.Browser",
        ),
        actions=(
            SemanticAction(
                action_id="scene.focus",
                label="Focus Scene",
                icon="focus",
                category="app",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                applicable_bundles=("com.apple.Safari", "com.google.Chrome", "org.mozilla.firefox"),
                maturity="implemented",
            ),
            SemanticAction(
                action_id="media.play_pause",
                label="Play / Pause",
                icon="play_pause",
                category="media",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_DECK,
                maturity="implemented",
            ),
        ),
    ),
    AppProfile(
        id="finder",
        label="Finder",
        bundles=("com.apple.finder",),
        actions=(
            SemanticAction(
                action_id="scene.break",
                label="Break Scene",
                icon="coffee",
                category="app",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                applicable_bundles=("com.apple.finder",),
                maturity="implemented",
            ),
            SemanticAction(
                action_id="led.toggle_power",
                label="LED Power",
                icon="power",
                category="app",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_DECK,
                maturity="implemented",
            ),
        ),
    ),
    AppProfile(
        id="media",
        label="Media",
        bundles=("com.apple.Music", "com.spotify.client", "com.apple.TV"),
        actions=(
            SemanticAction(
                action_id="media.prev",
                label="Previous",
                icon="skip_prev",
                category="media",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_DECK,
                maturity="implemented",
            ),
            SemanticAction(
                action_id="media.play_pause",
                label="Play / Pause",
                icon="play_pause",
                category="media",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_DECK,
                maturity="implemented",
            ),
            SemanticAction(
                action_id="media.next",
                label="Next",
                icon="skip_next",
                category="media",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_DECK,
                maturity="implemented",
            ),
        ),
    ),
    AppProfile(
        id="meeting",
        label="Meeting",
        bundles=("us.zoom.xos", "com.microsoft.teams2", "com.apple.FaceTime", "com.tinyspeck.slackmacgap"),
        actions=(
            SemanticAction(
                action_id="scene.meeting",
                label="On Air / Meeting",
                icon="meeting",
                category="meeting",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                maturity="implemented",
            ),
            SemanticAction(
                action_id="media.mute_audio",
                label="Mute Output",
                icon="volume_mute",
                category="meeting",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_DECK,
                maturity="implemented",
            ),
        ),
    ),
    AppProfile(
        id="generic",
        label="Generic Desk",
        bundles=(),
        actions=(
            SemanticAction(
                action_id="scene.focus",
                label="Focus",
                icon="focus",
                category="app",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                maturity="implemented",
            ),
            SemanticAction(
                action_id="scene.coding",
                label="Coding",
                icon="code",
                category="app",
                provider="app_profile",
                available=True,
                required_scope=SCOPE_CONTROL_SCENE,
                maturity="implemented",
            ),
        ),
    ),
)

PROFILES_BY_ID: Dict[str, AppProfile] = {p.id: p for p in PROFILES}
BUNDLE_TO_PROFILE: Dict[str, str] = {
    b: p.id for p in PROFILES for b in p.bundles
}


def resolve_profile_id(bundle_id: str, manual_override: Optional[str] = None) -> str:
    """Resolve canonical profile ID using manual override first, then bundle ID, then generic fallback."""
    if manual_override and manual_override in PROFILES_BY_ID:
        return manual_override
    return BUNDLE_TO_PROFILE.get(bundle_id, "generic")


def list_profiles() -> List[Dict[str, object]]:
    return [
        {"id": p.id, "label": p.label, "bundles": list(p.bundles)}
        for p in PROFILES
    ]
