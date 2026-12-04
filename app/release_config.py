"""
Release configuration: the version and the one feature set every LOY Studio build starts with.

- `RELEASE_VERSION` comes from the repository `VERSION` file.
- The desktop app and the headless server start with the SAME features (`standard` profile):
  security, TLS, actions, events, context, developer tasks, notifications, Deck Studio and the
  Pixel Display. Any `LOY_NEXTGEN_*` variable set in the environment still wins (`0` turns a
  feature off).
- Opt-in only: local intelligence (`LOY_ENABLE_LOCAL_INTELLIGENCE=1`: audio, meeting, assistant,
  macOS banners) and the experimental flags (`LOY_EXPERIMENTAL_NATIVE_TOUCHBAR`,
  `LOY_EXPERIMENTAL_DEVICE_SCHEDULE`), which no profile ever turns on.
- `LOY_RELEASE_PROFILE=legacy` starts with everything off (troubleshooting); `nextgen_rc` is an
  old name for `standard`.
- `Features` is the one object the app reads features from (`Features.from_env()`), with the
  fail-closed dependencies applied in one place.
"""
from __future__ import annotations

import logging
import os
import sys
from dataclasses import dataclass, fields, replace
from pathlib import Path
from typing import Dict, Mapping, MutableMapping, Optional, Tuple

log = logging.getLogger("loy.release")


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
    return "5.1.0"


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

DEFAULT_PROFILE = "standard"
PROFILE_ALIASES: Dict[str, str] = {"standard": "standard", "nextgen_rc": "standard", "legacy": "legacy"}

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
    profile: str = DEFAULT_PROFILE,
    *,
    enable_local_intelligence: bool = False,
    env: Optional[Mapping[str, str]] = None,
) -> Dict[str, str]:
    """
    Effective feature flags for a profile, as "1"/"0":
      - 'standard' (default; 'nextgen_rc' is an alias): STANDARD_RELEASE_FLAGS on unless the env sets
        them; OPTIONAL_INTELLIGENCE_FLAGS on only with enable_local_intelligence; experimental only
        when the env sets them to "1".
      - 'legacy': everything off unless the env sets it to "1".
      - Fail closed: without LOY_NEXTGEN_SECURITY=1 and LOY_NEXTGEN_TLS=1 every dependent flag is "0".
    """
    canonical = PROFILE_ALIASES.get(profile)
    if canonical is None:
        raise ValueError(f"Unknown release profile: {profile!r}")
    base_env = os.environ if env is None else env
    out: Dict[str, str] = {}
    for flag in STANDARD_RELEASE_FLAGS + OPTIONAL_INTELLIGENCE_FLAGS + EXPERIMENTAL_FLAGS:
        out[flag] = "1" if base_env.get(flag) == "1" else "0"

    if canonical == "standard":
        for flag in STANDARD_RELEASE_FLAGS:
            if flag not in base_env:
                out[flag] = "1"
        if enable_local_intelligence:
            for flag in OPTIONAL_INTELLIGENCE_FLAGS:
                if flag not in base_env:
                    out[flag] = "1"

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
    """Resolve LOY_RELEASE_PROFILE (default 'standard') and LOY_ENABLE_LOCAL_INTELLIGENCE into the env at startup.
    Both the desktop app and the headless server call this, so they start with the same features."""
    target = os.environ if env is None else env
    requested = (target.get("LOY_RELEASE_PROFILE") or DEFAULT_PROFILE).strip().lower()
    profile = PROFILE_ALIASES.get(requested)
    if profile is None:
        log.warning("Unknown LOY_RELEASE_PROFILE %r; using %r", requested, DEFAULT_PROFILE)
        profile = DEFAULT_PROFILE
    target["LOY_RELEASE_PROFILE"] = profile
    enable_ai = target.get("LOY_ENABLE_LOCAL_INTELLIGENCE") == "1"
    resolved = resolve_release_flags(profile, enable_local_intelligence=enable_ai, env=dict(target))
    for k, v in resolved.items():
        target[k] = v
    return resolved


# Features field -> environment variable.
_FEATURE_ENV: Dict[str, str] = {
    "security": "LOY_NEXTGEN_SECURITY",
    "tls": "LOY_NEXTGEN_TLS",
    "actions": "LOY_NEXTGEN_ACTIONS",
    "events": "LOY_NEXTGEN_EVENTS",
    "context": "LOY_NEXTGEN_CONTEXT",
    "dev_tasks": "LOY_NEXTGEN_DEV_TASKS",
    "notifications": "LOY_NEXTGEN_NOTIFICATIONS",
    "deck_studio": "LOY_NEXTGEN_DECK_STUDIO",
    "pixel_display": "LOY_NEXTGEN_PIXEL_DISPLAY",
    "audio_intelligence": "LOY_NEXTGEN_AUDIO_INTELLIGENCE",
    "meeting_intelligence": "LOY_NEXTGEN_MEETING_INTELLIGENCE",
    "assistant": "LOY_NEXTGEN_ASSISTANT",
    "mac_notifications": "LOY_NEXTGEN_MAC_NOTIFICATIONS",
    "native_touchbar": "LOY_EXPERIMENTAL_NATIVE_TOUCHBAR",
    "device_schedule": "LOY_EXPERIMENTAL_DEVICE_SCHEDULE",
}

# Feature -> features it cannot run without (fail closed). Applied by `Features.normalized()`.
_FEATURE_REQUIRES: Dict[str, Tuple[str, ...]] = {
    "actions": ("security", "tls"),
    "dev_tasks": ("security", "tls", "actions"),
    "notifications": ("events",),
    "deck_studio": ("security", "tls", "actions", "context"),
    "audio_intelligence": ("security",),
    "meeting_intelligence": ("audio_intelligence",),
    "assistant": ("security", "actions"),
    "native_touchbar": ("security",),
}


@dataclass(frozen=True)
class Features:
    """The features this process runs with. All off by default; build it with `from_env()`."""

    security: bool = False
    tls: bool = False
    actions: bool = False
    events: bool = False
    context: bool = False
    dev_tasks: bool = False
    notifications: bool = False
    deck_studio: bool = False
    pixel_display: bool = False
    audio_intelligence: bool = False
    meeting_intelligence: bool = False
    assistant: bool = False
    mac_notifications: bool = False
    native_touchbar: bool = False
    device_schedule: bool = False

    @classmethod
    def from_env(cls, env: Optional[Mapping[str, str]] = None, **overrides: bool) -> "Features":
        """Read the `LOY_*` flags (after `apply_release_profile_to_env()` at startup), then apply the dependencies."""
        source = os.environ if env is None else env
        values = {name: source.get(var) == "1" for name, var in _FEATURE_ENV.items()}
        values.update(overrides)
        return cls(**values).normalized()

    def normalized(self) -> "Features":
        """Turn off every feature whose requirements are off (repeats until stable), logging each one."""
        current = self
        changed = True
        while changed:
            changed = False
            for name, needs in _FEATURE_REQUIRES.items():
                if getattr(current, name) and not all(getattr(current, n) for n in needs):
                    log.error("Feature %s requires %s; disabling it.", _FEATURE_ENV[name],
                              ", ".join(_FEATURE_ENV[n] + "=1" for n in needs))
                    current = replace(current, **{name: False})
                    changed = True
        return current

    def to_dict(self) -> Dict[str, bool]:
        return {f.name: getattr(self, f.name) for f in fields(self)}
