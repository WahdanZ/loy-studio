"""
P8 Coherent Release Configuration & Feature-Flag Policy (`v5.0.0-rc.1`).

Replaces ad-hoc toggling of 13 internal LOY_NEXTGEN_* flags with explicit release profiles while
preserving strict backward compatibility (default profile remains 'legacy' with all flags OFF
until final Go approval). Experimental capabilities (Native Touch Bar, Device Schedule) are
NEVER enabled automatically by any release profile.
"""
from __future__ import annotations

import os
from typing import Dict, Tuple

RELEASE_VERSION = "5.0.0-rc.1"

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


def resolve_release_flags(
    profile: str = "legacy",
    *,
    enable_local_intelligence: bool = False,
    env: Dict[str, str] | None = None,
) -> Dict[str, str]:
    """
    Compute effective feature flags for a named release profile without ever enabling experimental flags:
      - 'legacy' (default): all LOY_NEXTGEN_* remain '0' unless explicitly overridden in env.
      - 'nextgen_rc': enables STANDARD_RELEASE_FLAGS; optionally enables OPTIONAL_INTELLIGENCE_FLAGS
        only when enable_local_intelligence=True; EXPERIMENTAL_FLAGS remain strictly '0'.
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
        # Experimental flags NEVER auto-enable via release profile
        for flag in EXPERIMENTAL_FLAGS:
            if base_env.get(flag) != "1":
                out[flag] = "0"
    elif profile != "legacy":
        raise ValueError(f"Unknown release profile: {profile!r}")
    return out
