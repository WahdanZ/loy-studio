"""
Typed allowlisted ActionRegistry, SQLite-backed IdempotencyLedger, and CommandRouter.

Security invariants (docs/next-generation/threat-model.md & ADR-001/ADR-005):
- Hub authorizes every command independently of UI using server-derived device scopes.
- No arbitrary shell execution, raw keystroke injection, unrestricted filesystem access,
  or remote AI agent approval actions may ever be registered.
- v1 commands require authenticated TLS (`is_tls=True`) and `protocol_version >= 1`.
- Durable idempotency keyed by `(device_id, request_id)` with `payload_hash` conflict rejection
  and crash-recovery transition of in-flight commands to `unknown` (never auto-replayed).
"""
from __future__ import annotations

import datetime as dt
import hashlib
import json
import os
import re
import sqlite3
import time
import uuid
from collections import deque
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Awaitable, Callable, Deque, Dict, Optional, Tuple

from app.security_core.scopes import ALL_SCOPES, device_has_scope

MAX_COMMAND_TTL_S = 15.0
MAX_CLOCK_SKEW_S = 5.0
MAX_REQUEST_ID_LEN = 64
_ACTION_ID_RE = re.compile(r"^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*){1,4}$")

_FORBIDDEN_ACTION_TOKENS = (
    "shell",
    "bash",
    "sh",
    "exec",
    "eval",
    "raw_key",
    "keystroke",
    "ax_raw",
    "agent.approve",
    "agent.auto_approve",
)

ActionHandler = Callable[[Dict[str, Any], Dict[str, Any]], Awaitable[Dict[str, Any]]]
ArgsValidator = Callable[[Dict[str, Any]], Dict[str, Any]]


def payload_hash(action_id: str, args: Dict[str, Any]) -> str:
    canonical = json.dumps({"action_id": action_id, "args": args}, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def _parse_ts(val: Any) -> Optional[float]:
    if isinstance(val, (int, float)) and not isinstance(val, bool):
        return float(val)
    if isinstance(val, str) and val.strip():
        s = val.strip()
        if s.endswith("Z"):
            s = s[:-1] + "+00:00"
        try:
            return dt.datetime.fromisoformat(s).timestamp()
        except ValueError:
            return None
    return None


@dataclass(frozen=True)
class ActionSpec:
    action_id: str
    label: str
    required_scope: str
    risk: str
    handler: ActionHandler
    validator: Optional[ArgsValidator] = None
    require_context_revision: bool = True
    requires_confirmation: bool = False


class ActionRegistry:
    """Allowlist-only registry of semantic actions."""

    def __init__(self) -> None:
        self._actions: Dict[str, ActionSpec] = {}

    def register(self, spec: ActionSpec) -> None:
        aid = str(spec.action_id or "").strip()
        if not _ACTION_ID_RE.match(aid):
            raise ValueError(f"Invalid semantic action_id: {aid!r}")
        lowered = aid.lower()
        for bad in _FORBIDDEN_ACTION_TOKENS:
            if bad == lowered or f".{bad}" in lowered or f"{bad}." in lowered or lowered.startswith(bad):
                raise ValueError(f"Forbidden action_id rejected by security policy: {aid!r}")
        if spec.required_scope not in ALL_SCOPES:
            raise ValueError(f"Unknown required_scope: {spec.required_scope!r}")
        self._actions[aid] = spec

    def get(self, action_id: str) -> Optional[ActionSpec]:
        return self._actions.get(str(action_id or ""))

    def list_specs(self) -> list[ActionSpec]:
        return list(self._actions.values())

    def list_for_device(self, device: Optional[Dict[str, Any]]) -> list[Dict[str, Any]]:
        out = []
        for spec in self._actions.values():
            if device_has_scope(device, spec.required_scope):
                out.append({
                    "id": spec.action_id,
                    "label": spec.label,
                    "scope": spec.required_scope,
                    "risk": spec.risk,
                    "requires_confirmation": spec.requires_confirmation,
                })
        return out


class IdempotencyLedger:
    """
    Bounded SQLite-backed idempotency ledger keyed by `(device_id, request_id)`.
    Survives restarts and marks any previously in-flight (`accepted`/`running`) records as `unknown`.
    """

    def __init__(self, db_path: Optional[Path] = None, *, max_entries: int = 1000) -> None:
        self.db_path = Path(db_path) if db_path is not None else None
        self.max_entries = max(50, int(max_entries))
        if self.db_path is not None:
            self.db_path.parent.mkdir(parents=True, exist_ok=True)
            self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
            if self.db_path.exists():
                os.chmod(self.db_path, 0o600)
        else:
            self._conn = sqlite3.connect(":memory:", check_same_thread=False)
        self._conn.execute("PRAGMA journal_mode=WAL")
        self._conn.execute(
            """
            CREATE TABLE IF NOT EXISTS command_idempotency (
                device_id TEXT NOT NULL,
                request_id TEXT NOT NULL,
                payload_hash TEXT NOT NULL,
                status TEXT NOT NULL,
                result_json TEXT NOT NULL,
                updated_at REAL NOT NULL,
                PRIMARY KEY (device_id, request_id)
            )
            """
        )
        self._conn.commit()
        self.recover_in_flight()

    def close(self) -> None:
        self._conn.close()

    def recover_in_flight(self) -> int:
        """Mark any interrupted accepted/running commands as `unknown` so they are never auto-replayed."""
        cur = self._conn.execute(
            "SELECT device_id, request_id, result_json FROM command_idempotency WHERE status IN ('accepted', 'running')"
        )
        rows = cur.fetchall()
        now = time.time()
        for dev_id, req_id, raw_json in rows:
            try:
                res = json.loads(raw_json)
            except Exception:
                res = {"type": "command.result", "v": 1, "request_id": req_id}
            res["status"] = "unknown"
            res["summary"] = "Host restarted while command was in flight; outcome unknown (not replayed)"
            res["revision"] = int(res.get("revision") or 1) + 1
            self._conn.execute(
                "UPDATE command_idempotency SET status='unknown', result_json=?, updated_at=? WHERE device_id=? AND request_id=?",
                (json.dumps(res), now, dev_id, req_id),
            )
        self._conn.commit()
        return len(rows)

    def lookup(self, device_id: str, request_id: str) -> Optional[Tuple[str, str, Dict[str, Any]]]:
        row = self._conn.execute(
            "SELECT payload_hash, status, result_json FROM command_idempotency WHERE device_id=? AND request_id=?",
            (device_id, request_id),
        ).fetchone()
        if not row:
            return None
        return row[0], row[1], json.loads(row[2])

    def upsert(self, device_id: str, request_id: str, p_hash: str, status: str, result: Dict[str, Any]) -> None:
        now = time.time()
        self._conn.execute(
            """
            INSERT INTO command_idempotency (device_id, request_id, payload_hash, status, result_json, updated_at)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(device_id, request_id) DO UPDATE SET
                status=excluded.status,
                result_json=excluded.result_json,
                updated_at=excluded.updated_at
            """,
            (device_id, request_id, p_hash, status, json.dumps(result), now),
        )
        # Keep bounded size
        self._conn.execute(
            """
            DELETE FROM command_idempotency
            WHERE rowid NOT IN (
                SELECT rowid FROM command_idempotency ORDER BY updated_at DESC LIMIT ?
            )
            """,
            (self.max_entries,),
        )
        self._conn.commit()


class CommandRouter:
    """Validates and executes v1 `command.request` envelopes with fail-closed security gates."""

    def __init__(
        self,
        registry: ActionRegistry,
        ledger: Optional[IdempotencyLedger] = None,
        *,
        require_tls: bool = True,
        max_cmds_per_min: int = 30,
        clock: Callable[[], float] = time.time,
        context_revision_fn: Optional[Callable[[], int]] = None,
    ) -> None:
        self.registry = registry
        self.ledger = ledger or IdempotencyLedger()
        self.require_tls = require_tls
        self.max_cmds_per_min = max(1, int(max_cmds_per_min))
        self.clock = clock
        self.context_revision_fn = context_revision_fn
        self._rate_hits: Dict[str, Deque[float]] = {}

    def _reject(self, request_id: str, error: str, summary: str) -> Dict[str, Any]:
        return {
            "type": "command.result",
            "v": 1,
            "request_id": request_id,
            "status": "rejected",
            "error": error,
            "summary": summary,
            "revision": 1,
        }

    def _allow_rate(self, device_id: str, now: float) -> bool:
        q = self._rate_hits.setdefault(device_id, deque())
        cutoff = now - 60.0
        while q and q[0] <= cutoff:
            q.popleft()
        if len(q) >= self.max_cmds_per_min:
            return False
        q.append(now)
        return True

    async def dispatch(
        self,
        device: Dict[str, Any],
        msg: Dict[str, Any],
        *,
        is_tls: bool,
        protocol_version: int = 1,
    ) -> Dict[str, Any]:
        req_id = str(msg.get("request_id") or "").strip()[:MAX_REQUEST_ID_LEN]
        if not req_id:
            return self._reject("", "invalid_request_id", "request_id is required")

        # 1. Downgrade & plaintext protection (never allow v1 commands over plaintext or v0)
        if protocol_version < 1:
            return self._reject(req_id, "downgrade_rejected", "Protocol v1 required for typed commands")
        if self.require_tls and not is_tls:
            return self._reject(req_id, "tls_required", "Authenticated TLS (wss://) is required for remote commands")

        device_id = str(device.get("id") or "")
        if not device_id:
            return self._reject(req_id, "unauthenticated", "Authenticated device identity required")

        now = self.clock()
        if not self._allow_rate(device_id, now):
            return self._reject(req_id, "rate_limited", "Too many commands; slow down")

        # 2. Expiry & replay window check
        issued_at = _parse_ts(msg.get("issued_at"))
        expires_at = _parse_ts(msg.get("expires_at"))
        if expires_at is None:
            return self._reject(req_id, "invalid_expiry", "expires_at is required")
        if expires_at < now:
            return self._reject(req_id, "command_expired", "Command has expired")
        if issued_at is not None:
            if issued_at > now + MAX_CLOCK_SKEW_S:
                return self._reject(req_id, "invalid_issued_at", "issued_at is too far in the future")
            if (expires_at - issued_at) > MAX_COMMAND_TTL_S:
                return self._reject(req_id, "ttl_too_long", f"Command TTL exceeds {int(MAX_COMMAND_TTL_S)}s")
        elif (expires_at - now) > MAX_COMMAND_TTL_S + MAX_CLOCK_SKEW_S:
            return self._reject(req_id, "ttl_too_long", f"Command TTL exceeds {int(MAX_COMMAND_TTL_S)}s")

        # 3. Allowlist lookup & server-derived scope enforcement
        action_id = str(msg.get("action_id") or "").strip()
        spec = self.registry.get(action_id)
        if spec is None:
            return self._reject(req_id, "unknown_action", f"Action '{action_id}' is not registered")
        if not device_has_scope(device, spec.required_scope):
            return self._reject(req_id, "scope_denied", f"Device lacks required scope '{spec.required_scope}'")

        # 4. Typed argument validation
        raw_args = msg.get("args")
        if raw_args is None:
            raw_args = {}
        if not isinstance(raw_args, dict):
            return self._reject(req_id, "invalid_args", "args must be an object")
        try:
            clean_args = spec.validator(raw_args) if spec.validator else dict(raw_args)
        except ValueError as exc:
            return self._reject(req_id, "invalid_args", str(exc))

        # 5. Idempotency check (BEFORE context check so retries after completion return cached result)
        p_hash = payload_hash(action_id, clean_args)
        existing = self.ledger.lookup(device_id, req_id)
        if existing is not None:
            prev_hash, _prev_status, prev_result = existing
            if prev_hash != p_hash:
                return self._reject(
                    req_id,
                    "idempotency_conflict",
                    "request_id was already used with different action or arguments",
                )
            return prev_result

        # 6. Stale context revision check (fail closed if required but provider missing)
        if spec.require_context_revision:
            if self.context_revision_fn is None:
                return self._reject(req_id, "context_unavailable", "Context revision provider is unavailable")
            current_rev = int(self.context_revision_fn())
            try:
                req_rev = int(msg.get("context_revision"))
            except (TypeError, ValueError):
                return self._reject(req_id, "stale_context", "context_revision is required")
            if req_rev != current_rev:
                return self._reject(
                    req_id,
                    "stale_context",
                    f"Context changed (client rev {req_rev} != hub rev {current_rev})",
                )

        # 7. Persist accepted state and execute
        corr_id = f"cmd-{uuid.uuid4().hex[:12]}"
        accepted = {
            "type": "command.result",
            "v": 1,
            "request_id": req_id,
            "correlation_id": corr_id,
            "status": "accepted",
            "summary": f"{spec.label} accepted",
            "revision": 1,
        }
        self.ledger.upsert(device_id, req_id, p_hash, "accepted", accepted)

        try:
            outcome = await spec.handler(device, clean_args)
            status = str(outcome.get("status") or "succeeded")
            if status not in ("succeeded", "failed", "cancelled", "unknown"):
                status = "succeeded"
            result = {
                "type": "command.result",
                "v": 1,
                "request_id": req_id,
                "correlation_id": corr_id,
                "status": status,
                "exit_code": outcome.get("exit_code"),
                "summary": str(outcome.get("summary") or f"{spec.label} {status}")[:200],
                "revision": 2,
            }
        except Exception as exc:
            result = {
                "type": "command.result",
                "v": 1,
                "request_id": req_id,
                "correlation_id": corr_id,
                "status": "failed",
                "error": "execution_error",
                "summary": str(exc)[:200] or "Command failed",
                "revision": 2,
            }

        self.ledger.upsert(device_id, req_id, p_hash, result["status"], result)
        return result
