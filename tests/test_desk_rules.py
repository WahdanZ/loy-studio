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
    got = R.claude_alerts(sessions, ON)
    assert [(a["id"], a["text"]) for a in got] == [("claude:desk-panel", "Claude Code needs you: desk-panel (Bash)")]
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


def test_a_scene_picked_by_hand_sticks_until_a_meeting_call_or_night(tmp_path):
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
        await desk.evaluate({**QUIET, "idleSeconds": 20 * 60})  # away does not replace a hand pick
        assert desk.scene == "focus"
        await desk.evaluate({"minuteOfDay": 23 * 60, "idleSeconds": 20 * 60})  # night does
        assert desk.scene == "night"
    asyncio.run(go())


def test_hand_picked_meeting_stays_when_a_coding_app_comes_to_the_front(tmp_path):
    """Regression: Meeting picked by hand flipped to Coding whenever Terminal came to the front."""
    async def go():
        desk, led = hub(tmp_path)
        desk.rules_settings = R.clean_settings({"enabled": True, "rules": {"coding": True}})
        coding = {**QUIET, "isCoding": True, "frontApp": "Terminal"}
        await desk.evaluate(coding)  # with nothing picked, the app rule still works
        assert desk.scene == "coding"
        await desk.set_scene("meeting", by="you")
        for _ in range(3):
            await desk.evaluate(QUIET)
            await desk.evaluate(coding)  # Terminal leaves and comes back
            assert desk.scene == "meeting" and desk.manual
        assert led == ["coding", "meeting"]
        assert desk.rule_now == "coding"  # noted, not applied
        await desk.evaluate({**coding, "inCall": True})  # a call still takes over
        assert desk.scene == "meeting" and not desk.manual
        await desk.set_scene("break")
        await desk.evaluate(coding)  # call over, Terminal in front: the new pick stays
        assert desk.scene == "break"
    asyncio.run(go())


def test_app_rule_applies_again_after_a_rule_restores_the_scene(tmp_path):
    """A scene put back after a rule ends is not a hand pick, so app rules still act on it."""
    async def go():
        desk, _ = hub(tmp_path)
        desk.rules_settings = R.clean_settings({"enabled": True, "rules": {"coding": True}})
        await desk.resume_auto()
        await desk.evaluate({**QUIET, "inCall": True})
        await desk.evaluate(QUIET)  # call ends: scene restored, not picked
        assert not desk.picked
        await desk.evaluate({**QUIET, "isCoding": True, "frontApp": "Xcode"})
        assert desk.scene == "coding"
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


# --- phase 4: alerts --------------------------------------------------------------------------

def test_meeting_soon_from_the_mac_or_a_phone():
    now = 1_000_000_000_000
    mac = R.meeting_soon_alerts({"macNext": {"title": "Standup", "minutesLeft": 4}}, ON, now)
    assert [(a["text"], a["led"]) for a in mac] == [("Standup in 4 min", ["MEETING", "IN 4 MIN"])]
    assert R.meeting_soon_alerts({"macNext": {"title": "Standup", "minutesLeft": 12}}, ON, now) == []
    assert R.meeting_soon_alerts({"macNext": {"title": "Standup", "minutesLeft": 2},
                                  "macMeeting": {"title": "Other"}}, ON, now) == []  # already in a meeting
    phone = R.meeting_soon_alerts({"phoneNext": [now + 3 * 60_000]}, ON, now)
    assert phone[0]["text"] == "A meeting in 3 min"


class WS:
    def __init__(self):
        self.sent = []

    async def send_json(self, m):
        self.sent.append(m)

    async def close(self):
        pass

    def state(self):
        return next(m for m in reversed(self.sent) if m["type"] == "state")


def test_alerts_go_where_they_are_on_flash_once_and_can_be_dismissed(tmp_path):
    flashed = []

    async def go():
        async def led_alert(a):
            flashed.append(a["id"])

        desk = D.DeskOS(tmp_path / "d.json", "Mac", feed_fn=lambda: {}, led_alert=led_alert)
        for name, kind in (("Phone", "android"), ("Tablet", "browser")):
            j = desk.request_join(name, kind)
            desk.answer_join(j["id"], True)
        phone, tablet = desk.displays
        pw, tw = WS(), WS()
        await desk.connect(phone, pw)
        await desk.connect(tablet, tw)
        needs = {**QUIET, "sessions": [{"project": "api", "status": "needs_you", "detail": "Bash"}]}
        await desk.evaluate(needs)
        await asyncio.sleep(0)
        assert [a["text"] for a in pw.state()["alerts"]] == ["Claude Code needs you: api (Bash)"]
        assert pw.state()["buzz"] is True
        assert tw.state()["alerts"] == []  # browsers get no alerts unless turned on
        await desk.evaluate(needs)
        await asyncio.sleep(0)
        assert flashed == ["claude:api"]  # the LED flashes a new alert once

        await desk.set_display_alerts(tablet["id"], True)
        assert len(tw.state()["alerts"]) == 1
        await desk.handle_tap(tablet, {"kind": "alert", "action": "dismiss", "id": "claude:api"})
        assert pw.state()["alerts"] == [] and tw.state()["alerts"] == []
        await desk.evaluate(QUIET)  # the session moved on: the alert ends
        await desk.evaluate(needs)  # and comes back as a new alert
        await asyncio.sleep(0)
        assert len(pw.state()["alerts"]) == 1 and flashed == ["claude:api", "claude:api"]

        desk.rules_settings["alertLed"] = False
        await desk.evaluate(QUIET)
        await desk.evaluate(needs)
        await asyncio.sleep(0)
        assert len(flashed) == 2
    asyncio.run(go())


def test_a_phone_says_a_meeting_is_coming_without_its_title(tmp_path):
    now = [1_000_000.0]

    async def go():
        desk = D.DeskOS(tmp_path / "d.json", "Mac", feed_fn=lambda: {})
        desk.clock = lambda: now[0]
        j = desk.request_join("Phone", "android")
        desk.answer_join(j["id"], True)
        d = desk.displays[0]
        await desk.handle_signal(d, {"kind": "meeting_next", "startsAt": int(now[0] * 1000) + 4 * 60_000, "title": "SECRET"})
        assert [a["text"] for a in desk.alerts] == ["A meeting in 4 min"]
        await desk.handle_signal(d, {"kind": "meeting_next", "startsAt": 0})
        assert desk.alerts == []
    asyncio.run(go())


def test_mac_agenda_reaches_displays_without_ended_meetings(tmp_path):
    async def go():
        desk, _ = hub(tmp_path)
        desk.clock = lambda: 1_000.0  # now = 1_000_000 ms
        sent = []

        async def fake_broadcast():
            sent.append(desk.state_msg()["agenda"])
        desk.broadcast_state = fake_broadcast
        agenda = [
            {"title": "Retro", "startsAt": 1_600_000, "endsAt": 1_900_000},
            {"title": "Standup", "startsAt": 400_000, "endsAt": 900_000},  # ended
            {"title": "Planning", "startsAt": 900_000, "endsAt": 1_200_000},  # running
            {"title": "", "startsAt": 1_000_000, "endsAt": 2_000_000},  # no title
            "junk",
        ]
        await desk.evaluate({**QUIET, "macAgenda": agenda})
        assert [x["title"] for x in desk.state_msg()["agenda"]] == ["Planning", "Retro"]
        assert sent and [x["title"] for x in sent[-1]] == ["Planning", "Retro"]  # a change is sent at once
        n = len(sent)
        await desk.evaluate({**QUIET, "macAgenda": agenda})
        assert len(sent) == n  # nothing new: nothing sent
        await desk.evaluate(QUIET)
        assert desk.state_msg()["agenda"] == []
    asyncio.run(go())


def test_mac_agenda_is_capped_and_titles_trimmed():
    items = [{"title": "x" * 200, "startsAt": i, "endsAt": 10_000 + i} for i in range(40)]
    got = D.mac_agenda(items, 0)
    assert len(got) == D.AGENDA_MAX and len(got[0]["title"]) == 80
    assert D.mac_agenda(None, 0) == [] and D.mac_agenda([{"title": "a", "startsAt": "x", "endsAt": 5}], 0) == []


# --- Mac Context folded into the rules (Automations: one rule list) --------------------------------

def test_fold_mac_context_nothing_to_move():
    assert R.fold_mac_context({"context_enabled": False}, R.clean_settings(None)) is None
    assert R.fold_mac_context({}, R.clean_settings(None)) is None
    assert R.fold_mac_context(None, R.clean_settings(None)) is None  # type: ignore[arg-type]


def test_fold_mac_context_rules_off_turns_on_exactly_what_it_did():
    smart = {"context_enabled": True, "auto_on_air": True, "auto_idle_brb": False, "auto_coding_app": True,
             "idle_minutes": 7, "weather_city": "Berlin"}
    cfg, rules = R.fold_mac_context(smart, R.clean_settings(None))
    assert cfg == {**smart, "context_enabled": False}  # every other key kept
    assert rules["enabled"] is True
    assert rules["rules"] == {"meeting": False, "call": True, "away": False, "night": False, "coding": True,
                              "claude": False, "meeting_soon": False}
    assert rules["idleMinutes"] == 7
    # Night hours and alert delivery keep their saved values.
    assert rules["nightFrom"] == "22:00" and rules["alertLed"] is True


def test_fold_mac_context_idle_clamped_to_rule_minimum():
    _, rules = R.fold_mac_context({"context_enabled": True, "idle_minutes": 1}, R.clean_settings(None))
    assert rules["idleMinutes"] == 2
    _, rules = R.fold_mac_context({"context_enabled": True, "idle_minutes": "x"}, R.clean_settings(None))
    assert rules["idleMinutes"] == 5


def test_fold_mac_context_rules_already_on_only_switches_it_off():
    saved = R.clean_settings({"enabled": True, "rules": {"coding": False, "night": True}, "idleMinutes": 15})
    cfg, rules = R.fold_mac_context({"context_enabled": True, "auto_coding_app": True}, saved)
    assert cfg["context_enabled"] is False
    assert rules == saved  # the user's rules are untouched


def test_fold_mac_context_is_idempotent():
    cfg, rules = R.fold_mac_context({"context_enabled": True}, R.clean_settings(None))
    assert R.fold_mac_context(cfg, rules) is None
