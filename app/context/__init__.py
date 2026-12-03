"""
LOY Studio Next-Generation Intelligent Context Engine & Adaptive Touch Bar (PR 2B / ADR-003).

On in the standard release profile (`LOY_NEXTGEN_CONTEXT`; see app/release_config.py).
"""
from __future__ import annotations

from app.context.accessibility import CURATED_ACCESSIBILITY_MENUS, check_accessibility_status
from app.context.engine import ContextEngine, query_frontmost_mac_app
from app.context.models import (
    CONTEXT_SCHEMA_VERSION,
    AppContextSnapshot,
    ContextActionBundle,
    ProviderStatus,
    SemanticAction,
)
from app.context.profiles import (
    BUNDLE_TO_PROFILE,
    PROFILES,
    PROFILES_BY_ID,
    AppProfile,
    list_profiles,
    resolve_profile_id,
)
from app.context.providers import (
    AccessibilityActionProvider,
    AdaptiveActionResolver,
    ApplicationProfileProvider,
    IntegrationActionProvider,
    OptionalNativeTouchBarProvider,
    SystemActionProvider,
    UserPinnedActionProvider,
)

__all__ = [
    "AccessibilityActionProvider",
    "AdaptiveActionResolver",
    "AppContextSnapshot",
    "AppProfile",
    "ApplicationProfileProvider",
    "BUNDLE_TO_PROFILE",
    "CONTEXT_SCHEMA_VERSION",
    "CURATED_ACCESSIBILITY_MENUS",
    "ContextActionBundle",
    "ContextEngine",
    "IntegrationActionProvider",
    "OptionalNativeTouchBarProvider",
    "PROFILES",
    "PROFILES_BY_ID",
    "ProviderStatus",
    "SemanticAction",
    "SystemActionProvider",
    "UserPinnedActionProvider",
    "check_accessibility_status",
    "list_profiles",
    "query_frontmost_mac_app",
    "resolve_profile_id",
]
