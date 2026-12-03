"""Typed intent catalog, risk categories, and models for P6C Contextual Desk Assistant."""
from __future__ import annotations

from dataclasses import asdict, dataclass, field
from typing import Any, Dict, List, Optional

from app.security_core.scopes import (
    SCOPE_CONTROL_DECK,
    SCOPE_CONTROL_SCENE,
    SCOPE_DEV_TASK_RUN,
    SCOPE_MEETING_SUMMARY_VIEW,
    SCOPE_READ_PERSONAL,
    SCOPE_READ_ROOM_SAFE,
)


@dataclass(frozen=True)
class IntentCatalogSpec:
    intent_id: str
    action_id: Optional[str]  # Maps to ActionRegistry when mutating; None for read-only / meeting.ask
    label: str
    category: str  # developer | focus_scene | media_system | information | display_control
    risk_level: str  # read_only | low_mutating | medium_mutating
    required_scopes: tuple[str, ...]
    requires_confirmation: bool
    personal_only: bool = False
    description: str = ""

    def to_dict(self) -> Dict[str, Any]:
        return {
            "intent_id": self.intent_id,
            "action_id": self.action_id,
            "label": self.label,
            "category": self.category,
            "risk_level": self.risk_level,
            "required_scopes": list(self.required_scopes),
            "requires_confirmation": self.requires_confirmation,
            "personal_only": self.personal_only,
            "description": self.description,
        }


ASSISTANT_CATALOG: Dict[str, IntentCatalogSpec] = {
    # Developer
    "dev.tests.run": IntentCatalogSpec(
        "dev.tests.run", "dev.tests.run", "Run Flutter Tests", "developer", "medium_mutating",
        (SCOPE_DEV_TASK_RUN,), True, True, "Run flutter test in the active trusted developer workspace.",
    ),
    "dev.tests.cancel": IntentCatalogSpec(
        "dev.tests.cancel", "dev.tests.cancel", "Cancel Running Tests", "developer", "low_mutating",
        (SCOPE_DEV_TASK_RUN,), True, True, "Cancel the currently running developer test task.",
    ),
    "info.dev_latest": IntentCatalogSpec(
        "info.dev_latest", None, "Show Latest Test Results", "developer", "read_only",
        (SCOPE_READ_PERSONAL,), False, True, "Read the latest developer test run summary and status.",
    ),
    "info.dev_workspace": IntentCatalogSpec(
        "info.dev_workspace", None, "Show Active Workspace", "developer", "read_only",
        (SCOPE_READ_PERSONAL,), False, True, "Show the active trusted developer workspace.",
    ),
    # Focus & Scenes
    "timer.focus_25": IntentCatalogSpec(
        "timer.focus_25", "timer.focus_25", "Start 25m Focus Session", "focus_scene", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Start a 25-minute Focus timer and switch to Focus scene.",
    ),
    "timer.focus_stop": IntentCatalogSpec(
        "timer.focus_stop", "timer.focus_stop", "Stop Focus Session", "focus_scene", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Stop or clear the active Focus timer.",
    ),
    "scene.coding": IntentCatalogSpec(
        "scene.coding", "scene.coding", "Switch to Coding Scene", "focus_scene", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Switch desk displays to Coding scene.",
    ),
    "scene.focus": IntentCatalogSpec(
        "scene.focus", "scene.focus", "Switch to Focus Scene", "focus_scene", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Switch desk displays to Focus scene.",
    ),
    "scene.meeting": IntentCatalogSpec(
        "scene.meeting", "scene.meeting", "Switch to Meeting Scene", "focus_scene", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Switch desk displays to On Air / Meeting scene.",
    ),
    "scene.break": IntentCatalogSpec(
        "scene.break", "scene.break", "Switch to Break Scene", "focus_scene", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Switch desk displays to Break scene.",
    ),
    "info.desk_status": IntentCatalogSpec(
        "info.desk_status", None, "Show Desk Status", "focus_scene", "read_only",
        (SCOPE_READ_ROOM_SAFE,), False, False, "Show current active scene, focus state, and connected displays.",
    ),
    # Media & System
    "media.play_pause": IntentCatalogSpec(
        "media.play_pause", "media.play_pause", "Play / Pause Media", "media_system", "low_mutating",
        (SCOPE_CONTROL_DECK,), True, False, "Toggle macOS media playback.",
    ),
    "media.next": IntentCatalogSpec(
        "media.next", "media.next", "Next Track", "media_system", "low_mutating",
        (SCOPE_CONTROL_DECK,), True, False, "Skip to the next media track.",
    ),
    "media.prev": IntentCatalogSpec(
        "media.prev", "media.prev", "Previous Track", "media_system", "low_mutating",
        (SCOPE_CONTROL_DECK,), True, False, "Go back to the previous media track.",
    ),
    "media.mute_audio": IntentCatalogSpec(
        "media.mute_audio", "media.mute_audio", "Mute / Unmute Audio", "media_system", "low_mutating",
        (SCOPE_CONTROL_DECK,), True, False, "Toggle Mac output audio mute.",
    ),
    "media.volume_up": IntentCatalogSpec(
        "media.volume_up", "media.volume_up", "Volume Up", "media_system", "low_mutating",
        (SCOPE_CONTROL_DECK,), True, False, "Increase Mac output volume by one step.",
    ),
    "media.volume_down": IntentCatalogSpec(
        "media.volume_down", "media.volume_down", "Volume Down", "media_system", "low_mutating",
        (SCOPE_CONTROL_DECK,), True, False, "Decrease Mac output volume by one step.",
    ),
    # Information (Read-only)
    "info.next_meeting": IntentCatalogSpec(
        "info.next_meeting", None, "Next Calendar Event", "information", "read_only",
        (SCOPE_READ_PERSONAL,), False, True, "Show the next upcoming calendar meeting.",
    ),
    "info.app_context": IntentCatalogSpec(
        "info.app_context", None, "Current Application Context", "information", "read_only",
        (SCOPE_READ_PERSONAL,), False, True, "Show active Mac foreground app and Adaptive Touch Bar profile.",
    ),
    "info.notifications_overview": IntentCatalogSpec(
        "info.notifications_overview", None, "Notification Overview", "information", "read_only",
        (SCOPE_READ_PERSONAL,), False, True, "Show authorized unread notification count and top titles.",
    ),
    "info.displays_status": IntentCatalogSpec(
        "info.displays_status", None, "Display Connection Status", "display_control", "read_only",
        (SCOPE_READ_ROOM_SAFE,), False, False, "Show paired displays and online connection status.",
    ),
    "meeting.ask": IntentCatalogSpec(
        "meeting.ask", None, "Ask Selected Saved Meeting", "information", "read_only",
        (SCOPE_READ_PERSONAL, SCOPE_MEETING_SUMMARY_VIEW), False, True,
        "Ask an evidence-grounded question about an explicitly selected saved meeting session.",
    ),
    # Display Controls
    "context.profile_set": IntentCatalogSpec(
        "context.profile_set", "context.profile_set", "Select App Profile", "display_control", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Manually override the active Adaptive Touch Bar profile.",
    ),
    "context.profile_auto": IntentCatalogSpec(
        "context.profile_auto", "context.profile_auto", "Restore Auto Profile", "display_control", "low_mutating",
        (SCOPE_CONTROL_SCENE,), True, False, "Restore automatic NSWorkspace application profile detection.",
    ),
}


@dataclass
class ResolvedIntent:
    intent_id: str
    action_id: Optional[str]
    label: str
    category: str
    risk_level: str
    params: Dict[str, Any] = field(default_factory=dict)
    context_revision: int = 1
    required_scopes: List[str] = field(default_factory=list)
    requires_confirmation: bool = False
    ambiguous: bool = False
    supported: bool = True
    clarification: Optional[str] = None
    resolution_path: str = "deterministic"  # deterministic | llm | policy_blocked
    latency_ms: int = 0
    request_id: str = ""
    explanation: str = ""
    confirmation_token: Optional[str] = None
    confirmation_expires_at: Optional[int] = None

    def to_dict(self) -> Dict[str, Any]:
        return asdict(self)


@dataclass
class ContextualSuggestion:
    suggestion_id: str
    rule_id: str
    title: str
    reason: str
    intent_id: str
    params: Dict[str, Any] = field(default_factory=dict)
    requires_confirmation: bool = True
    priority: int = 50
    personal_only: bool = True

    def to_dict(self) -> Dict[str, Any]:
        return asdict(self)
