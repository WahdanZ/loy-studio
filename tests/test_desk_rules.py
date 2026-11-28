"""Desk OS rules (app/desk_rules.py) and how the hub applies them (app/desk_os.py)."""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import desk_os as D  # noqa: E402
from app import desk_rules as R  # noqa: E402

ON = R.clean_settings({"enabled": True})
QUIET = {"minuteOfDay": 12 * 60, "idleSeconds": 0}


def test_priorities_and_reasons():
    assert R.active_rule(QUIET, ON) is None
    assert R.active_rule({**QUIET, "inCall": True, "idleSeconds": 3600}, ON)[0]["id"] == "call"
    rule, reason = R.active_rule({**QUIET, "inCall": True, "macMeeting": {"title": "Standup", "endsIn": 10}}, ON)
    assert rule["id"] == "meeting" and reason == "Standup in the Mac calendar"
    assert R.active_rule({**QUIET, "phoneMeetings": ["Galaxy A17"]}, ON)[1] == "A meeting in Galaxy A17's calendar"
    assert R.active_rule({**QUIET, "idleSeconds": 11 * 60}, ON)[0]["id"] == "away"
    assert R.active_rule({"minuteOfDay": 23 * 60, "idleSeconds": 0}, ON)[0]["id"] == "night"
    assert R.active_rule({**QUIET, "isCoding": True}, ON) is None  # coding is off by default
    coding_on = R.clean_settings({"enabled": True, "rules": {"coding": True}})
    assert R.active_rule({**QUIET, "isCoding": True, "frontApp": "Xcode"}, coding_on)[1] == "Xcode in front"
    assert R.active_rule({**QUIET, "inCall": True}, R.clean_settings(None)) is None  # master switch off


def test_settings_are_validated():
    s = R.clean_settings({"enabled": True, "rules": {"night": False, "hack": True}, "nightFrom": "25:00",
                          "nightTo": "06:30", "idleMinutes": 9999})
    assert s["rules"]["night"] is False and "hack" not in s["rules"]
    assert s["nightFrom"] == "22:00" and s["nightTo"] == "06:30" and s["idleMinutes"] == 120


def test_claude_alerts_only_for_sessions_that_need_you():
    sessions = [{"project": "desk-panel", "status": "needs_you", "detail": "Bash"},
                {"project": "api", "status": "waiting"}, {"project": "x", "status": "working"}]
    assert R.claude_alerts(sessions, ON) == [
        {"id": "claude:desk-panel", "level": "attention", "text": "Claude Code needs you: desk-panel (Bash)"}]
    assert R.claude_alerts(sessions, R.clean_settings({"enabled": True, "rules": {"claude": False}})) == []


def hub(tmp_path):
    led = []

    async def led_fn(scene, prev):
        led.append(scene)

    desk = D.DeskOS(tmp_path / "d.json", "Mac", led_fn, feed_fn=lambda: {})
    desk.rules_settings = R.clean_settings({"enabled": True})
    return desk, led


def test_rule_starts_then_returns_to_the_scene_before(tmp_path):
    async def go():
        desk, led = hub(tmp_path)
        await desk.set_scene("coding")
        await desk.evaluate({**QUIET, "macMeeting": {"title": "Standup", "endsIn": 15}})
        assert desk.scene == "meeting" and desk.state_msg()["auto"]["reason"] == "Standup in the Mac calendar"
        assert desk.state_msg()["meeting"]["title"] == "Standup"
        await desk.evaluate({**QUIET, "macMeeting": {"title": "Standup", "endsIn": 14}})  # still on: nothing new
        await desk.evaluate(QUIET)
        assert desk.scene == "coding" and desk.state_msg()["auto"] is None and desk.state_msg()["meeting"] is None
        assert led == ["coding", "meeting", "coding"]
    asyncio.run(go())


def test_a_scene_picked_by_hand_sticks_until_the_next_rule_start(tmp_path):
    async def go():
        desk, _ = hub(tmp_path)
        await desk.set_scene("coding")
        await desk.evaluate({**QUIET, "inCall": True})
        assert desk.scene == "meeting"
        await desk.set_scene("focus")  # by hand during the call
        await desk.evaluate({**QUIET, "inCall": True})
        assert desk.scene == "focus"
        await desk.evaluate(QUIET)  # call ends: the hand-picked scene stays
        assert desk.scene == "focus"
        await desk.evaluate({**QUIET, "idleSeconds": 20 * 60})  # a new rule starts
        assert desk.scene == "away"
    asyncio.run(go())


def test_one_rule_hands_over_to_another_and_back_to_the_start(tmp_path):
    async def go():
        desk, _ = hub(tmp_path)
        await desk.set_scene("coding")
        late = {"minuteOfDay": 22 * 60 + 30, "idleSeconds": 0}
        await desk.evaluate({**late, "inCall": True})
        assert desk.scene == "meeting"
        await desk.evaluate(late)  # call ends at night: night takes over
        assert desk.scene == "night"
        await desk.evaluate(QUIET)
        assert desk.scene == "coding"
    asyncio.run(go())


def test_timer_outranks_lower_rules_but_not_meetings(tmp_path):
    async def go():
        desk, _ = hub(tmp_path)
        await desk.set_scene("coding")
        await desk.start_timer()
        await desk.evaluate({**QUIET, "idleSeconds": 20 * 60})
        assert desk.scene == "focus" and desk.timer["phase"] == "focus"
        await desk.evaluate({**QUIET, "inCall": True})
        assert desk.scene == "meeting" and desk.timer["phase"] == "idle"
        await desk.evaluate(QUIET)
        assert desk.scene == "coding"  # back to the scene before the timer
    asyncio.run(go())


def test_phone_meeting_signals_carry_no_title_and_expire(tmp_path):
    now = [1_000_000.0]

    async def go():
        desk, _ = hub(tmp_path)
        desk.clock = lambda: now[0]
        desk.displays.append({"id": "p1", "name": "Galaxy A17", "kind": "android", "tokenHash": "x"})
        await desk.set_scene("coding")
        ends = int(now[0] * 1000) + 30 * 60_000
        await desk.handle_signal(desk.displays[0], {"kind": "meeting", "active": True, "endsAt": ends, "title": "SECRET"})
        assert desk.scene == "meeting"
        assert desk.state_msg()["meeting"] == {"title": "", "endsAt": ends, "source": "phone"}
        now[0] += 31 * 60
        await desk.evaluate(QUIET)
        assert desk.scene == "coding"
    asyncio.run(go())


def test_rules_turn_on_when_the_first_display_joins(tmp_path):
    desk = D.DeskOS(tmp_path / "d.json", "Mac", feed_fn=lambda: {})
    assert desk.rules_settings["enabled"] is False
    j = desk.request_join("Phone", "android")
    desk.answer_join(j["id"], True)
    assert desk.rules_settings["enabled"] is True
    assert D.DeskOS(tmp_path / "d.json", "Mac").rules_settings["enabled"] is True  # saved


def test_a_desk_with_displays_from_before_rules_gets_rules_on(tmp_path):
    import json
    (tmp_path / "d.json").write_text(json.dumps({"displays": [{"id": "a", "name": "P", "kind": "android", "tokenHash": "h"}]}))
    assert D.DeskOS(tmp_path / "d.json", "Mac").rules_settings["enabled"] is True
