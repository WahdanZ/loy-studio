"""
Native macOS Notification Helper for LOY-Generated Events (P3B / ADR-004).

- Only posts notifications for LOY's own events (e.g., Flutter test failures, attention alerts).
- Never scrapes, reads, or intercepts other macOS applications' Notification Center databases.
- Uses argument-vector `osascript` (`shell=False`) with strict string sanitization.
- Disabled by default (`LOY_NEXTGEN_MAC_NOTIFICATIONS=0`) so unit tests never pop OS banners.
"""
from __future__ import annotations

import asyncio
import os
import sys


def _clean_applescript_str(text: str, max_len: int = 120) -> str:
    cleaned = "".join(ch for ch in str(text or "")[:max_len] if ch >= " ")
    return cleaned.replace("\\", "\\\\").replace('"', '\\"')


async def post_macos_loy_notification(title: str, subtitle: str = "") -> bool:
    """Post a native macOS banner for a LOY-generated event when explicitly enabled."""
    if sys.platform != "darwin":
        return False
    if os.environ.get("LOY_NEXTGEN_MAC_NOTIFICATIONS") != "1":
        return False
    t = _clean_applescript_str(title or "LOY Studio", 80)
    s = _clean_applescript_str(subtitle or "", 140)
    script = f'display notification "{s}" with title "LOY Studio" subtitle "{t}"'
    try:
        proc = await asyncio.create_subprocess_exec(
            "osascript",
            "-e",
            script,
            stdout=asyncio.subprocess.DEVNULL,
            stderr=asyncio.subprocess.DEVNULL,
        )
        await asyncio.wait_for(proc.wait(), timeout=3.0)
        return proc.returncode == 0
    except Exception:
        return False
