"""
Safe Flutter Developer Task Runner (`dev.tests.run` / `dev.tests.cancel`) for PR 2C (ADR-005).

- Executes ONLY approved, fixed argument-vector commands (`[flutter_bin, "test", "--machine"]`)
  on explicitly trusted, validated local workspaces (`shell=False`, `start_new_session=True`).
- Never accepts arbitrary CLI arguments, shell strings, or paths from remote clients.
- Parses Flutter's machine-readable NDJSON output into privacy-safe structured counts
  (passed / failed / skipped / progress / duration) without exposing raw stdout/stderr.
- Cancellation targets ONLY the exact process group (`pgid`) started by LOY.
"""
from __future__ import annotations

import asyncio
import json
import logging
import os
import signal
import time
import uuid
from collections import deque
from dataclasses import dataclass, field
from typing import Any, Awaitable, Callable, Deque, Dict, List, Optional

from app.actions.workspaces import WorkspaceRecord, WorkspaceRegistry

log = logging.getLogger("loy.dev_runner")

DEFAULT_TASK_TIMEOUT_S = 300.0
TERMINAL_STATUSES = frozenset({"succeeded", "failed", "error", "cancelled", "timed_out"})


@dataclass
class DevTaskSnapshot:
    task_id: str
    correlation_id: str
    action_id: str
    workspace_id: str
    workspace_name: str
    status: str  # queued | running | succeeded | failed | error | cancelled | timed_out
    started_at: int
    updated_at: int
    ended_at: Optional[int] = None
    duration_ms: int = 0
    total_tests: int = 0
    passed: int = 0
    failed: int = 0
    skipped: int = 0
    progress_pct: int = 0
    exit_code: Optional[int] = None
    summary: str = ""
    triggered_by: str = "Display"
    triggered_by_device_id: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        """Privacy-safe structured snapshot (zero raw stdout/stderr or filesystem paths)."""
        return {
            "task_id": self.task_id,
            "correlation_id": self.correlation_id,
            "action_id": self.action_id,
            "workspace_id": self.workspace_id,
            "workspace_name": self.workspace_name,
            "status": self.status,
            "started_at": self.started_at,
            "updated_at": self.updated_at,
            "ended_at": self.ended_at,
            "duration_ms": self.duration_ms,
            "total_tests": self.total_tests,
            "passed": self.passed,
            "failed": self.failed,
            "skipped": self.skipped,
            "progress_pct": self.progress_pct,
            "exit_code": self.exit_code,
            "summary": self.summary,
            "triggered_by": self.triggered_by,
        }


class FlutterMachineParser:
    """Incremental parser for `flutter test --machine` NDJSON events."""

    def __init__(self) -> None:
        self._known_tests: set[int] = set()
        self._hidden_tests: set[int] = set()
        self.passed: int = 0
        self.failed: int = 0
        self.skipped: int = 0
        self.done_success: Optional[bool] = None

    @property
    def total_tests(self) -> int:
        return len(self._known_tests)

    @property
    def completed_tests(self) -> int:
        return self.passed + self.failed + self.skipped

    @property
    def progress_pct(self) -> int:
        if self.done_success is not None:
            return 100
        tot = self.total_tests
        if tot <= 0:
            return 0
        return min(99, int((self.completed_tests * 100) / tot))

    def feed_line(self, line: str) -> bool:
        """Parse one stdout line; return True if test counts meaningfully changed."""
        s = line.strip()
        if not s or not s.startswith("{"):
            return False
        try:
            ev = json.loads(s)
        except ValueError:
            return False
        if not isinstance(ev, dict):
            return False
        etype = ev.get("type")
        if etype == "testStart":
            t = ev.get("test") or {}
            tid = t.get("id")
            name = str(t.get("name") or "")
            if isinstance(tid, int):
                if name.startswith("loading ") or t.get("metadata", {}).get("skip") is True:
                    self._hidden_tests.add(tid)
                else:
                    self._known_tests.add(tid)
                    return True
        elif etype == "testDone":
            tid = ev.get("testID")
            if ev.get("hidden") or (isinstance(tid, int) and tid in self._hidden_tests):
                return False
            if ev.get("skipped"):
                self.skipped += 1
            elif ev.get("result") == "success":
                self.passed += 1
            else:
                self.failed += 1
            return True
        elif etype == "done":
            self.done_success = bool(ev.get("success"))
            return True
        return False


def _scrubbed_env() -> Dict[str, str]:
    keep = ("PATH", "HOME", "USER", "LOGNAME", "LANG", "LC_ALL", "TMPDIR", "PUB_CACHE", "FLUTTER_ROOT")
    return {k: v for k, v in os.environ.items() if k in keep}


class DeveloperTaskRunner:
    """Single-flight async Flutter test runner with progress callbacks, timeout, and safe cancellation."""

    def __init__(
        self,
        workspaces: WorkspaceRegistry,
        *,
        timeout_s: float = DEFAULT_TASK_TIMEOUT_S,
        on_update: Optional[Callable[[DevTaskSnapshot], Awaitable[None]]] = None,
        clock_ms: Optional[Callable[[], int]] = None,
    ) -> None:
        self.workspaces = workspaces
        self.timeout_s = max(0.1, float(timeout_s))
        self._on_update = on_update
        self._clock_ms = clock_ms or (lambda: int(time.time() * 1000))
        self._active_task: Optional[DevTaskSnapshot] = None
        self._active_proc: Optional[asyncio.subprocess.Process] = None
        self._active_runner: Optional[asyncio.Task] = None
        self._cancel_requested: bool = False
        self._history: Deque[DevTaskSnapshot] = deque(maxlen=20)
        self._last_progress_emit_ms: int = 0

    @property
    def is_running(self) -> bool:
        return self._active_task is not None and self._active_task.status in ("queued", "running")

    def current_snapshot(self) -> Optional[DevTaskSnapshot]:
        return self._active_task

    def history(self) -> List[Dict[str, Any]]:
        return [t.to_dict() for t in self._history]

    def state_dict(self) -> Dict[str, Any]:
        return {
            "active": self._active_task.to_dict() if self._active_task else None,
            "running": self.is_running,
            "history": self.history()[:10],
        }

    async def _emit(self, snap: DevTaskSnapshot) -> None:
        if self._on_update is not None:
            try:
                await self._on_update(snap)
            except Exception:
                log.exception("DevTaskRunner on_update callback failed")

    async def start_tests(
        self,
        *,
        workspace_id: Optional[str] = None,
        correlation_id: str,
        triggered_by: str = "Display",
        triggered_by_device_id: Optional[str] = None,
        extra_args: Optional[Dict[str, Any]] = None,
    ) -> DevTaskSnapshot:
        """
        Start `dev.tests.run` on a registered, explicitly trusted Flutter workspace.
        Rejects untrusted/invalid workspaces, arbitrary CLI args, and concurrent runs.
        """
        # Reject any attempt by remote clients to inject CLI flags, executables, or paths.
        if extra_args:
            forbidden = set(extra_args.keys()) - {"workspace_id"}
            if forbidden:
                raise ValueError(f"Arbitrary arguments are not permitted: {sorted(forbidden)}")

        if self.is_running:
            raise RuntimeError("task_already_running")

        ws: Optional[WorkspaceRecord]
        if workspace_id:
            ws = self.workspaces.get(str(workspace_id))
            if ws is None:
                raise ValueError("workspace_not_found")
        else:
            ws, ambiguous = self.workspaces.resolve_active()
            if ambiguous:
                raise ValueError("workspace_ambiguous")
            if ws is None:
                raise ValueError("workspace_not_found")

        if not ws.trusted:
            raise PermissionError("workspace_not_trusted")
        if not ws.valid or not ws.flutter_bin:
            raise ValueError(ws.validation_error or "workspace_invalid")

        now = self._clock_ms()
        snap = DevTaskSnapshot(
            task_id=f"task_{uuid.uuid4().hex[:10]}",
            correlation_id=str(correlation_id or uuid.uuid4().hex)[:96],
            action_id="dev.tests.run",
            workspace_id=ws.workspace_id,
            workspace_name=ws.name,
            status="queued",
            started_at=now,
            updated_at=now,
            summary=f"Queued Flutter tests for {ws.name}",
            triggered_by=str(triggered_by or "Display")[:48],
            triggered_by_device_id=str(triggered_by_device_id)[:64] if triggered_by_device_id else None,
        )
        self._active_task = snap
        self._cancel_requested = False
        await self._emit(snap)

        self._active_runner = asyncio.create_task(self._execute_flutter_tests(ws, snap))
        return snap

    async def cancel_active(self) -> Optional[DevTaskSnapshot]:
        """Cancel ONLY the process group started by LOY."""
        if not self.is_running or self._active_task is None:
            return None
        self._cancel_requested = True
        proc = self._active_proc
        if proc is not None and proc.returncode is None:
            self._terminate_process_group(proc)
        if self._active_runner is not None:
            try:
                await asyncio.wait_for(asyncio.shield(self._active_runner), timeout=5.0)
            except Exception:
                pass
        return self._active_task

    def _terminate_process_group(self, proc: asyncio.subprocess.Process) -> None:
        if proc.returncode is not None:
            return
        try:
            pgid = os.getpgid(proc.pid)
            os.killpg(pgid, signal.SIGTERM)
        except ProcessLookupError:
            return
        except Exception:
            try:
                proc.terminate()
            except Exception:
                pass

    async def _force_kill_process_group(self, proc: asyncio.subprocess.Process) -> None:
        if proc.returncode is not None:
            return
        try:
            pgid = os.getpgid(proc.pid)
            os.killpg(pgid, signal.SIGKILL)
        except ProcessLookupError:
            return
        except Exception:
            try:
                proc.kill()
            except Exception:
                pass

    async def _execute_flutter_tests(self, ws: WorkspaceRecord, snap: DevTaskSnapshot) -> None:
        parser = FlutterMachineParser()
        t_start = time.monotonic()
        try:
            # Strict argument vector, shell=False, isolated process group for safe cancellation.
            argv = [str(ws.flutter_bin), "test", "--machine"]
            proc = await asyncio.create_subprocess_exec(
                *argv,
                cwd=ws.root_path,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.DEVNULL,
                env=_scrubbed_env(),
                start_new_session=True,
                limit=256 * 1024,
            )
            self._active_proc = proc
            snap.status = "running"
            snap.updated_at = self._clock_ms()
            snap.summary = f"Running Flutter tests in {ws.name}…"
            await self._emit(snap)

            async def _read_stdout() -> None:
                assert proc.stdout is not None
                lines_seen = 0
                while True:
                    try:
                        raw = await proc.stdout.readline()
                    except (asyncio.LimitOverrunError, ValueError):
                        # Drain oversized line safely without crashing the task runner.
                        await proc.stdout.read(65536)
                        continue
                    if not raw:
                        break
                    lines_seen += 1
                    if lines_seen > 50_000:
                        continue
                    line = raw.decode("utf-8", errors="replace")
                    if parser.feed_line(line):
                        now = self._clock_ms()
                        snap.total_tests = parser.total_tests
                        snap.passed = parser.passed
                        snap.failed = parser.failed
                        snap.skipped = parser.skipped
                        snap.progress_pct = parser.progress_pct
                        snap.duration_ms = int((time.monotonic() - t_start) * 1000)
                        snap.updated_at = now
                        snap.summary = f"{snap.passed} passed, {snap.failed} failed ({snap.progress_pct}%)"
                        if now - self._last_progress_emit_ms >= 200:
                            self._last_progress_emit_ms = now
                            await self._emit(snap)

            timed_out = False
            try:
                await asyncio.wait_for(asyncio.gather(_read_stdout(), proc.wait()), timeout=self.timeout_s)
            except asyncio.TimeoutError:
                timed_out = True
                self._terminate_process_group(proc)
                try:
                    await asyncio.wait_for(proc.wait(), timeout=2.0)
                except asyncio.TimeoutError:
                    await self._force_kill_process_group(proc)
                    await proc.wait()

            now = self._clock_ms()
            snap.ended_at = now
            snap.updated_at = now
            snap.duration_ms = int((time.monotonic() - t_start) * 1000)
            snap.exit_code = proc.returncode
            snap.total_tests = parser.total_tests
            snap.passed = parser.passed
            snap.failed = parser.failed
            snap.skipped = parser.skipped

            if self._cancel_requested:
                snap.status = "cancelled"
                snap.summary = f"Cancelled ({snap.passed} passed, {snap.failed} failed)"
            elif timed_out:
                snap.status = "timed_out"
                snap.summary = f"Timed out after {int(self.timeout_s)}s"
            elif proc.returncode == 0 and snap.failed == 0:
                snap.status = "succeeded"
                snap.progress_pct = 100
                snap.summary = f"All {snap.passed} tests passed in {snap.duration_ms / 1000:.1f}s"
            elif snap.failed > 0 or parser.done_success is False:
                snap.status = "failed"
                snap.progress_pct = 100
                snap.summary = f"{snap.failed} failed, {snap.passed} passed in {snap.duration_ms / 1000:.1f}s"
            else:
                snap.status = "error"
                snap.summary = f"Test runner exited with code {proc.returncode}"
        except Exception as exc:
            now = self._clock_ms()
            snap.status = "error"
            snap.ended_at = now
            snap.updated_at = now
            snap.duration_ms = int((time.monotonic() - t_start) * 1000)
            snap.summary = f"Execution error: {type(exc).__name__}"
        finally:
            self._active_proc = None
            self._history.appendleft(snap)
            await self._emit(snap)

    async def shutdown(self) -> None:
        if self.is_running:
            await self.cancel_active()
