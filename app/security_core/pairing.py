"""
Per-IP pairing rate limiting and secret redaction for logs/diagnostics.
"""
from __future__ import annotations

import re
import time
from collections import deque
from typing import Deque, Dict

_TOKEN_PATTERNS = (
    re.compile(r'("token"\s*:\s*")[^"]+(")', re.IGNORECASE),
    re.compile(r'(token=)[^&\s]+', re.IGNORECASE),
    re.compile(r'(Bearer\s+)[A-Za-z0-9._~+/-]+=*', re.IGNORECASE),
)


def redact_secrets(text: str) -> str:
    """Strip bearer tokens, JSON token values, and query tokens from diagnostic strings."""
    out = str(text or "")
    for pat in _TOKEN_PATTERNS:
        out = pat.sub(r"\1[REDACTED]\2" if pat.groups == 2 else r"\1[REDACTED]", out)
    return out


class PairingRateLimiter:
    """Sliding-window per-IP rate limiter for `/api/desk/join` to prevent pairing spam/brute force."""

    MAX_TRACKED_IPS = 512

    def __init__(self, max_attempts: int = 5, window_s: float = 60.0, clock=time.monotonic) -> None:
        self.max_attempts = max(1, int(max_attempts))
        self.window_s = max(1.0, float(window_s))
        self.clock = clock
        self._hits: Dict[str, Deque[float]] = {}

    def _prune_stale(self, now: float) -> None:
        cutoff = now - self.window_s
        for k in list(self._hits):
            q = self._hits[k]
            while q and q[0] <= cutoff:
                q.popleft()
            if not q:
                del self._hits[k]
        while len(self._hits) >= self.MAX_TRACKED_IPS:
            oldest_key = next(iter(self._hits))
            del self._hits[oldest_key]

    def allow(self, ip: str) -> bool:
        key = str(ip or "unknown")
        now = self.clock()
        if key not in self._hits and len(self._hits) >= self.MAX_TRACKED_IPS:
            self._prune_stale(now)
        q = self._hits.setdefault(key, deque())
        cutoff = now - self.window_s
        while q and q[0] <= cutoff:
            q.popleft()
        if len(q) >= self.max_attempts:
            return False
        q.append(now)
        return True

    def retry_after(self, ip: str) -> float:
        key = str(ip or "unknown")
        q = self._hits.get(key)
        if not q or len(q) < self.max_attempts:
            return 0.0
        now = self.clock()
        return max(0.0, (q[0] + self.window_s) - now)
