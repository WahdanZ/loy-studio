"""
P8 Coherent Release Configuration, Centralized Versioning & Feature-Flag Policy.

Single source of truth for:
  - Canonical application version (loaded from repository root `VERSION` file)
  - Named release profiles (`legacy` default, `nextgen_rc` with optional local intelligence)
  - Fail-closed secure feature-dependency enforcement at desktop & headless startup
  - Guarantee that experimental flags are NEVER auto-enabled by any release profile
"""
from __future__ import annotations

import os
import sys
from pathlib import Path
from typing import Dict, MutableMapping, Optional, Tuple


def _load_version() -> str:
    candidates = [Path(__file__).resolve().parent.parent / "VERSION"]
    meipass = getattr(sys, "_MEIPASS", None)
    if meipass:
        candidates.insert(0, Path(meipass) / "VERSION")
    for vfile in candidates:
        try:
            v = vfile.read_text(encoding="utf-8").strip()
            if v:
                return v
        except OSError:
            pass
    return "5.0.0-rc.2"


RELEASE_VERSION: str = _load_version()

STANDARD_RELEASE_FLAGS: Tuple[str, ...] = (
    "LOY_NEXTGEN_SECURITY",
    "LOY_NEXTGEN_TLS",
    "LOY_NEXTGEN_ACTIONS",
    "LOY_NEXTGEN_EVENTS",
    "LOY_NEXTGEN_CONTEXT",
    "LOY_NEXTGEN_DEV_TASKS",
    "LOY_NEXTGEN_NOTIFICATIONS",
    "LOY_NEXTGEN_DECK_STUDIO",
    "LOY_NEXTGEN_PIXEL_DISPLAY",
)

OPTIONAL_INTELLIGENCE_FLAGS: Tuple[str, ...] = (
    "LOY_NEXTGEN_AUDIO_INTELLIGENCE",
    "LOY_NEXTGEN_MEETING_INTELLIGENCE",
    "LOY_NEXTGEN_ASSISTANT",
    "LOY_NEXTGEN_MAC_NOTIFICATIONS",
)

EXPERIMENTAL_FLAGS: Tuple[str, ...] = (
    "LOY_EXPERIMENTAL_NATIVE_TOUCHBAR",
    "LOY_EXPERIMENTAL_DEVICE_SCHEDULE",
)

# Flags that strictly require BOTH LOY_NEXTGEN_SECURITY=1 and LOY_NEXTGEN_TLS=1 (fail-closed)
_SECURITY_AND_TLS_DEPENDENT: Tuple[str, ...] = (
    "LOY_NEXTGEN_ACTIONS",
    "LOY_NEXTGEN_DEV_TASKS",
    "LOY_NEXTGEN_NOTIFICATIONS",
    "LOY_NEXTGEN_DECK_STUDIO",
    "LOY_NEXTGEN_AUDIO_INTELLIGENCE",
    "LOY_NEXTGEN_MEETING_INTELLIGENCE",
    "LOY_NEXTGEN_ASSISTANT",
)


def resolve_release_flags(
    profile: str = "legacy",
    *,
    enable_local_intelligence: bool = False,
    env: Optional[Dict[str, str]] = None,
) -> Dict[str, str]:
    """
    Compute effective feature flags for a named release profile with fail-closed security dependency checks:
      - 'legacy' (default): all LOY_NEXTGEN_* remain '0' unless explicitly overridden in env.
      - 'nextgen_rc': enables STANDARD_RELEASE_FLAGS; enables OPTIONAL_INTELLIGENCE_FLAGS only when
        enable_local_intelligence=True; EXPERIMENTAL_FLAGS remain strictly '0'.
      - Security dependency invariant: if LOY_NEXTGEN_SECURITY != '1' or LOY_NEXTGEN_TLS != '1',
        all security/TLS-dependent flags are forced to '0' (fail-closed).
    """
    base_env = os.environ if env is None else env
    out: Dict[str, str] = {}
    for flag in STANDARD_RELEASE_FLAGS + OPTIONAL_INTELLIGENCE_FLAGS + EXPERIMENTAL_FLAGS:
        out[flag] = "1" if base_env.get(flag) == "1" else "0"

    if profile == "nextgen_rc":
        for flag in STANDARD_RELEASE_FLAGS:
            if flag not in base_env:
                out[flag] = "1"
        if enable_local_intelligence:
            for flag in OPTIONAL_INTELLIGENCE_FLAGS:
                if flag not in base_env:
                    out[flag] = "1"
        for flag in EXPERIMENTAL_FLAGS:
            if base_env.get(flag) != "1":
                out[flag] = "0"
    elif profile != "legacy":
        raise ValueError(f"Unknown release profile: {profile!r}")

    # Enforce secure feature dependencies (fail-closed)
    if out.get("LOY_NEXTGEN_SECURITY") != "1" or out.get("LOY_NEXTGEN_TLS") != "1":
        for dep in _SECURITY_AND_TLS_DEPENDENT:
            out[dep] = "0"
    if out.get("LOY_NEXTGEN_AUDIO_INTELLIGENCE") != "1":
        out["LOY_NEXTGEN_MEETING_INTELLIGENCE"] = "0"
    if out.get("LOY_NEXTGEN_ACTIONS") != "1":
        out["LOY_NEXTGEN_ASSISTANT"] = "0"
        out["LOY_NEXTGEN_DEV_TASKS"] = "0"

    return out


def apply_release_profile_to_env(env: Optional[MutableMapping[str, str]] = None) -> Dict[str, str]:
    """Read LOY_RELEASE_PROFILE & LOY_ENABLE_LOCAL_INTELLIGENCE and apply resolved flags into env at startup."""
    target = os.environ if env is None else env
    profile = (target.get("LOY_RELEASE_PROFILE") or "legacy").strip().lower()
    if profile not in ("legacy", "nextgen_rc"):
        profile = "legacy"
    enable_ai = target.get("LOY_ENABLE_LOCAL_INTELLIGENCE") == "1"
    resolved = resolve_release_flags(profile, enable_local_intelligence=enable_ai, env=dict(target))
    for k, v in resolved.items():
        target[k] = v
    return resolved
