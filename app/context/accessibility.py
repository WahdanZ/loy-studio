"""
Public macOS Accessibility API integration (ApplicationServices.framework via ctypes).

Security & privacy invariants:
- Never prompts silently or enables unrestricted UI automation.
- Never executes arbitrary discovered menu items; only curated semantic mappings are allowed.
- Handles denied, revoked, or unavailable Accessibility permission gracefully.
"""
from __future__ import annotations

import ctypes
import sys
from typing import Dict, Optional, Tuple


def check_accessibility_status() -> str:
    """Return 'granted', 'denied', or 'unavailable' using public AXIsProcessTrusted()."""
    if sys.platform != "darwin":
        return "unavailable"
    try:
        app_svc = ctypes.CDLL("/System/Library/Frameworks/ApplicationServices.framework/ApplicationServices")
        app_svc.AXIsProcessTrusted.restype = ctypes.c_bool
        return "granted" if bool(app_svc.AXIsProcessTrusted()) else "denied"
    except Exception:
        return "unavailable"


# Curated, non-destructive semantic menu mappings per bundle ID (never arbitrary UI automation).
# Each entry maps semantic action_id -> (label, icon, menu_path_hint).
CURATED_ACCESSIBILITY_MENUS: Dict[str, Tuple[Tuple[str, str, str, str], ...]] = {
    "com.apple.Safari": (
        ("ax.safari.reload", "Reload Page", "refresh", "View > Reload Page"),
        ("ax.safari.reader", "Reader View", "book", "View > Show Reader"),
    ),
    "com.google.Chrome": (
        ("ax.chrome.reload", "Reload Tab", "refresh", "View > Reload This Page"),
    ),
    "com.apple.finder": (
        ("ax.finder.new_tab", "New Tab", "folder_plus", "File > New Tab"),
    ),
    "com.google.android.studio": (
        ("ax.studio.reformat", "Reformat Code", "code", "Code > Reformat Code"),
    ),
    "com.microsoft.VSCode": (
        ("ax.vscode.command_palette", "Command Palette", "terminal", "View > Command Palette…"),
    ),
}


def get_curated_menu_spec(bundle_id: str, action_id: str) -> Optional[Tuple[str, str, str, str]]:
    for spec in CURATED_ACCESSIBILITY_MENUS.get(bundle_id, ()):
        if spec[0] == action_id:
            return spec
    return None
