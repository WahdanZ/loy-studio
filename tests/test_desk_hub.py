"""
Desk OS helpers (app/desk_hub.py): deck validation and Claude Code session states.
"""
from __future__ import annotations

import json
import os
import sys
import time
from pathlib import Path
from typing import Any, Dict, List

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))


from app import desk_hub as H  # noqa: E402


def test_deck_validation_rejects_unsafe_buttons():
    assert H.clean_deck([{"label": "Slack", "kind": "app", "value": "Slack", "emoji": "💬"}]) == [
        {"id": "b1", "label": "Slack", "emoji": "💬", "kind": "app", "value": "Slack"}]
    for bad in (
        [{"kind": "shell", "value": "rm -rf /"}],
        [{"kind": "url", "value": "file:///etc/passwd"}],
        [{"kind": "app", "value": "-a"}],
        [{"kind": "media", "value": "louder"}],
    ):
        with pytest.raises(ValueError):
            H.clean_deck(bad)


def _session_file(root: Path, folder: str, name: str, records: List[Dict[str, Any]], age_s: float) -> None:
    d = root / ".claude" / "projects" / folder
    d.mkdir(parents=True, exist_ok=True)
    f = d / f"{name}.jsonl"
    f.write_text("\n".join(json.dumps(r) for r in records) + "\n")
    t = time.time() - age_s
    os.utime(f, (t, t))


def test_claude_sessions_share_state_not_content(tmp_path):
    tool = {"type": "assistant", "cwd": "/w/desk-panel", "gitBranch": "feat/x",
            "message": {"content": [{"type": "text", "text": "SECRET"}, {"type": "tool_use", "name": "Bash"}]}}
    done = {"type": "assistant", "cwd": "/w/api", "gitBranch": "HEAD", "message": {"content": [{"type": "text", "text": "SECRET"}]}}
    old = {"type": "user", "cwd": "/w/old", "message": {"content": "SECRET"}}
    _session_file(tmp_path, "a", "1", [tool, {"type": "last-prompt"}], age_s=10)
    _session_file(tmp_path, "b", "2", [done], age_s=300)
    _session_file(tmp_path, "c", "3", [old], age_s=3 * 3600)  # too old
    stuck = {"type": "assistant", "cwd": "/w/infra", "message": {"content": [{"type": "tool_use", "name": "Edit"}]}}
    _session_file(tmp_path, "d", "4", [stuck], age_s=400)  # a tool call waiting: likely a permission prompt
    got = H.claude_sessions(home=tmp_path)
    assert got == [
        {"project": "desk-panel", "branch": "feat/x", "status": "working", "detail": "Bash", "minutesAgo": 0},
        {"project": "api", "branch": None, "status": "waiting", "detail": None, "minutesAgo": 5},
        {"project": "infra", "branch": None, "status": "needs_you", "detail": "Edit", "minutesAgo": 6},
    ]
    assert "SECRET" not in json.dumps(got)
