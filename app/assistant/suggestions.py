"""
Deterministic Contextual Suggestions Engine (P6C).

Uses real existing LOY state (developer tasks, calendar meetings, focus timer, completed P6A sessions)
with zero continuous LLM inference, explicit explanations, dismiss/snooze/disable controls,
and strict respect for quiet hours, manual overrides, and room_safe privacy boundaries.
"""
from __future__ import annotations

import time
from typing import Any, Dict, List, Optional

from app.assistant.models import ContextualSuggestion


class ContextualSuggestionEngine:
    def __init__(self) -> None:
        self.enabled: bool = True
        self._dismissed: set[str] = set()
        self._snoozed_until_ms: Dict[str, int] = {}

    def dismiss(self, suggestion_id: str) -> None:
        self._dismissed.add(str(suggestion_id))

    def snooze(self, suggestion_id: str, minutes: int = 30, *, now_ms: Optional[int] = None) -> None:
        now = int(now_ms if now_ms is not None else time.time() * 1000)
        self._snoozed_until_ms[str(suggestion_id)] = now + max(1, min(480, int(minutes))) * 60_000

    def set_enabled(self, enabled: bool) -> None:
        self.enabled = bool(enabled)

    def reset_dismissals(self) -> None:
        self._dismissed.clear()
        self._snoozed_until_ms.clear()

    def compute(
        self,
        *,
        dev_task: Optional[Dict[str, Any]] = None,
        next_meeting: Optional[Dict[str, Any]] = None,
        focus_running: bool = False,
        scene: Optional[str] = None,
        manual_override_profile: Optional[str] = None,
        unsummarized_session: Optional[Dict[str, Any]] = None,
        quiet_hours: bool = False,
        is_personal: bool = True,
        now_ms: Optional[int] = None,
    ) -> List[ContextualSuggestion]:
        if not self.enabled or quiet_hours or not is_personal:
            return []
        now = int(now_ms if now_ms is not None else time.time() * 1000)
        out: List[ContextualSuggestion] = []

        def _eligible(sid: str) -> bool:
            if sid in self._dismissed:
                return False
            until = self._snoozed_until_ms.get(sid, 0)
            if until > now:
                return False
            return True

        # 1. Failed Flutter / developer test run -> suggest inspecting results
        if isinstance(dev_task, dict) and dev_task.get("status") in ("failed", "error", "timed_out"):
            sid = f"sug_dev_fail_{dev_task.get('task_id', 'last')}"
            if _eligible(sid):
                out.append(ContextualSuggestion(
                    suggestion_id=sid,
                    rule_id="dev_test_failed",
                    title="View Failed Flutter Test Results",
                    reason=f"Latest test run ended with status '{dev_task.get('status')}' ({dev_task.get('failed', 0)} failed).",
                    intent_id="info.dev_latest",
                    requires_confirmation=False,
                    priority=90,
                    personal_only=True,
                ))

        # 2. Meeting approaching within 10 minutes (respect manual profile override)
        if isinstance(next_meeting, dict) and not manual_override_profile:
            starts_at = int(next_meeting.get("startsAt") or 0)
            mins = (starts_at - now) / 60_000.0
            if 0 <= mins <= 10.0:
                sid = f"sug_meeting_soon_{starts_at}"
                if _eligible(sid):
                    out.append(ContextualSuggestion(
                        suggestion_id=sid,
                        rule_id="meeting_approaching",
                        title="Switch to Meeting Profile",
                        reason=f"Upcoming meeting starts in {max(1, int(round(mins)))} min.",
                        intent_id="context.profile_set",
                        params={"profile": "meeting"},
                        requires_confirmation=True,
                        priority=80,
                        personal_only=True,
                    ))

        # 3. Active focus session not yet in Focus scene
        if focus_running and scene != "focus":
            sid = "sug_focus_minimize"
            if _eligible(sid):
                out.append(ContextualSuggestion(
                    suggestion_id=sid,
                    rule_id="focus_active",
                    title="Switch Desk to Focus Scene",
                    reason="A Focus timer is running while the desk is still in another scene.",
                    intent_id="scene.focus",
                    requires_confirmation=True,
                    priority=70,
                    personal_only=True,
                ))

        # 4. Completed saved transcription session without meeting notes yet
        if isinstance(unsummarized_session, dict) and unsummarized_session.get("session_id"):
            msid = unsummarized_session["session_id"]
            sid = f"sug_summarize_{msid}"
            if _eligible(sid):
                out.append(ContextualSuggestion(
                    suggestion_id=sid,
                    rule_id="transcript_unsummarized",
                    title=f"Generate Meeting Notes for '{unsummarized_session.get('title', 'Session')}'",
                    reason="A saved local transcript has no meeting summary artifact yet.",
                    intent_id="meeting.ask",
                    params={"session_id": msid},
                    requires_confirmation=True,
                    priority=60,
                    personal_only=True,
                ))

        out.sort(key=lambda s: -s.priority)
        return out
