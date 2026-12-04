"""P6A Local Audio Intelligence — privacy, consent, store, search/export/delete, scope isolation & revocation tests."""
from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any, Dict, List

import pytest

from app.release_config import Features
from app.audio_intelligence import AudioPrivacyPrefs, AudioSessionStore, LocalAudioIntelligenceEngine
from app.desk_os import DeskOS
from app.security_core.scopes import (
    PRIVACY_PERSONAL,
    PRIVACY_ROOM_SAFE,
    SCOPE_AUDIO_CAPTIONS_VIEW,
    SCOPE_CONTROL_DECK,
    SCOPE_READ_PERSONAL,
    SCOPE_READ_ROOM_SAFE,
)


class _FakeWs:
    def __init__(self) -> None:
        self.sent: List[Dict[str, Any]] = []

    async def send_json(self, obj: Dict[str, Any]) -> None:
        self.sent.append(obj)

    async def close(self) -> None:
        pass


def test_audio_session_store_privacy_defaults_search_export_retention_and_delete(tmp_path):
    store = AudioSessionStore(tmp_path / "audio_sessions.db")
    prefs = store.get_privacy_prefs()
    assert prefs.raw_audio_retention is False
    assert prefs.auto_save_transcripts is False
    assert prefs.share_captions_to_personal_displays is False
    assert prefs.transcript_retention_days == 30
    assert prefs.metadata_retention_days == 90

    saved = store.save_session(
        session_id="aud_test01",
        title="Sprint Sync Demo",
        source="local_file",
        processor_id="mac_metal",
        model_id="whisper-small",
        language="en",
        started_at_ms=1_700_000_000_000,
        ended_at_ms=1_700_000_010_000,
        duration_ms=10_000,
        segments=[
            {"seq": 1, "start_ms": 0, "end_ms": 4000, "text": "LOY Studio runs offline on Apple Silicon.", "language": "en"},
            {"seq": 2, "start_ms": 4000, "end_ms": 8000, "text": "Zero cloud upload and zero raw audio saved.", "language": "en"},
        ],
        bookmarks=[{"offset_ms": 4200, "label": "Privacy invariant"}],
        raw_audio_retained=False,
    )
    assert saved["session_id"] == "aud_test01"
    assert saved["raw_audio_retained"] is False
    assert saved["segment_count"] == 2
    assert saved["bookmark_count"] == 1

    # Search by transcript content & bookmark
    assert len(store.list_sessions(query="Apple Silicon")) == 1
    assert len(store.list_sessions(query="Privacy invariant")) == 1
    assert len(store.list_sessions(query="nonexistent_token_xyz")) == 0

    # Export in Markdown, JSON, and TXT
    ctype_md, body_md = store.export_session("aud_test01", "md")
    assert "text/markdown" in ctype_md
    assert "Apple Silicon" in body_md and "Privacy invariant" in body_md

    ctype_json, body_json = store.export_session("aud_test01", "json")
    assert "application/json" in ctype_json
    assert "aud_test01" in body_json

    ctype_txt, body_txt = store.export_session("aud_test01", "txt")
    assert "text/plain" in ctype_txt
    assert "[00:00]" in body_txt

    # Separate retention windows: purge transcript segments older than 30d while keeping metadata < 90d
    purged = store.purge_expired(now_ms=1_700_000_010_000 + 40 * 86_400_000)
    assert purged["purged_segments"] == 2
    assert purged["purged_sessions"] == 0

    # Hard delete removes session completely
    assert store.delete_session("aud_test01") is True
    assert store.get_session("aud_test01") is None


def test_audio_engine_requires_explicit_consent_and_blocks_os_restricted_system_audio(tmp_path):
    async def _run():
        eng = LocalAudioIntelligenceEngine(tmp_path)
        with pytest.raises(ValueError, match="Explicit user consent"):
            await eng.start_session(consent=False, source="mac_mic")
        with pytest.raises(ValueError, match="Screen & System Audio Recording"):
            await eng.start_session(consent=True, source="mac_system_audio")
        with pytest.raises(ValueError, match="directly on the phone"):
            await eng.start_session(consent=True, source="android_mic")
        await eng.shutdown()

    asyncio.run(_run())


def test_private_captions_never_sent_to_shared_displays_and_revoked_immediately(tmp_path):
    async def _run():
        async def _noop_led(*_a, **_kw):
            return None

        desk = DeskOS(
            tmp_path / "desk_os.json",
            "Test Mac",
            _noop_led,
            features=Features(security=True),
            tls_spki="sha256/TESTPIN",
        )
        shared_tv = {
            "id": "tv_1", "name": "Living Room TV", "kind": "browser", "role": "display",
            "scopes": [SCOPE_READ_ROOM_SAFE, SCOPE_AUDIO_CAPTIONS_VIEW], "privacyClass": PRIVACY_ROOM_SAFE,
        }
        personal_no_scope = {
            "id": "phone_no_cc", "name": "Phone", "kind": "android", "role": "display",
            "scopes": [SCOPE_READ_PERSONAL, SCOPE_CONTROL_DECK], "privacyClass": PRIVACY_PERSONAL,
        }
        personal_ok = {
            "id": "flip5_cc", "name": "Flip5", "kind": "android", "role": "display",
            "scopes": [SCOPE_READ_PERSONAL, SCOPE_AUDIO_CAPTIONS_VIEW], "privacyClass": PRIVACY_PERSONAL,
        }
        desk.displays = [shared_tv, personal_no_scope, personal_ok]
        ws_tv, ws_no_cc, ws_ok = _FakeWs(), _FakeWs(), _FakeWs()

        await desk.connect(shared_tv, ws_tv, is_tls=True)
        await desk.connect(personal_no_scope, ws_no_cc, is_tls=True)
        await desk.connect(personal_ok, ws_ok, is_tls=True)

        sent_count = await desk.broadcast_local_caption({
            "type": "ai.transcription",
            "sessionId": "aud_live",
            "sequence": 1,
            "text": "Private transcript line",
            "language": "en",
            "isFinal": True,
            "state": "listening",
        })
        assert sent_count == 1
        assert not any(m.get("type") == "ai.transcription" for m in ws_tv.sent), "Shared TV received private caption!"
        assert not any(m.get("type") == "ai.transcription" for m in ws_no_cc.sent), "Unscoped phone received caption!"
        assert any(m.get("type") == "ai.transcription" and m.get("text") == "Private transcript line" for m in ws_ok.sent)

        # Revoking audio.captions.view immediately sends ai.transcription.revoked
        await desk.set_display_scopes("flip5_cc", [SCOPE_READ_PERSONAL])
        assert any(m.get("type") == "ai.transcription.revoked" for m in ws_ok.sent)

        await desk.stop()

    asyncio.run(_run())


def test_late_transcription_result_cannot_mutate_stopped_or_replaced_session(tmp_path, monkeypatch):
    async def _run():
        eng = LocalAudioIntelligenceEngine(tmp_path)
        eng.whisper_bin = "/usr/bin/true"
        eng.ffmpeg_bin = "/usr/bin/true"

        class _SlowProc:
            def __init__(self):
                self.returncode = 0

            async def communicate(self):
                await asyncio.sleep(0.15)
                return b"Late ghost transcript line\n", b""

        async def _fake_exec(*_args, **_kwargs):
            return _SlowProc()

        monkeypatch.setattr(asyncio, "create_subprocess_exec", _fake_exec)
        eng._active = {
            "session_id": "aud_old",
            "title": "Old",
            "state": "recording",
            "source": "mac_mic",
            "processor_id": "mac_metal",
            "model_id": "whisper-small",
            "model_path": "/tmp/fake.bin",
            "language": "en",
            "started_at_ms": 1,
            "resumed_at_ms": 1,
            "accumulated_ms": 0,
            "partial_text": "",
            "segments": [],
            "bookmarks": [],
            "saved": False,
        }
        t = asyncio.create_task(eng._transcribe_chunk(tmp_path / "c.wav", 0, 4000, 4.0))
        await asyncio.sleep(0.03)
        # Stop session while whisper-cli is still in flight
        eng._active["state"] = "stopped"
        await t
        assert eng._active["segments"] == [], "Late whisper result mutated stopped session!"

        # Also test session replacement while in flight
        eng._active["state"] = "recording"
        t2 = asyncio.create_task(eng._transcribe_chunk(tmp_path / "c.wav", 0, 4000, 4.0))
        await asyncio.sleep(0.03)
        eng._active["session_id"] = "aud_new"
        await t2
        assert eng._active["segments"] == [], "Late whisper result mutated replaced session!"
        await eng.shutdown()

    asyncio.run(_run())


def test_unsaved_transcript_not_persisted_and_delete_vacuums_sqlite_and_missing_deps_graceful(tmp_path):
    async def _run():
        eng = LocalAudioIntelligenceEngine(tmp_path)
        # Missing whisper-cli / ffmpeg / models must fail gracefully
        eng.whisper_bin = None
        with pytest.raises(ValueError, match="whisper-cli or ffmpeg"):
            await eng.start_session(consent=True, source="mac_mic")

        eng.whisper_bin = "/usr/bin/true"
        eng.ffmpeg_bin = "/usr/bin/true"
        eng._model_search_dirs = lambda: [tmp_path / "empty_models"]
        with pytest.raises(ValueError, match="No local whisper.cpp GGML model"):
            await eng.start_session(consent=True, source="mac_mic")

        # Unsaved session leaves zero rows in audio_sessions.db
        assert eng.store.list_sessions() == []

        # Saved then deleted session is removed from SQLite + WAL vacuumed
        secret_phrase = "UNIQUE_EPHEMERAL_SENTINEL_994411"
        eng.store.save_session(
            session_id="aud_del_check",
            title="Delete Check",
            source="local_file",
            processor_id="mac_metal",
            model_id="whisper-small",
            language="en",
            started_at_ms=1000,
            ended_at_ms=5000,
            duration_ms=4000,
            segments=[{"seq": 1, "start_ms": 0, "end_ms": 4000, "text": secret_phrase, "language": "en"}],
            bookmarks=[],
        )
        assert secret_phrase.encode() in (tmp_path / "audio_sessions.db").read_bytes()
        assert eng.store.delete_session("aud_del_check") is True
        assert secret_phrase.encode() not in (tmp_path / "audio_sessions.db").read_bytes()

        # Opt-in caption sharing OFF blocks _emit_caption even when on_caption is attached
        emitted: List[Dict[str, Any]] = []
        async def _cap(p): emitted.append(p)
        eng._on_caption = _cap
        eng._active = {"session_id": "aud_optin", "language": "en", "model_id": "whisper-small", "processor_id": "mac_metal"}
        await eng._emit_caption(text="Should not share when opt-in is false", is_final=True, state="recording")
        assert emitted == []
        await eng.shutdown()

    asyncio.run(_run())


def test_recording_active_means_live_microphone_capture_only(tmp_path):
    """The LED recording indicator follows live mic capture, never file transcription or a paused session."""
    from app.audio_intelligence import LocalAudioIntelligenceEngine

    eng = LocalAudioIntelligenceEngine(tmp_path)
    assert not eng.recording_active
    eng._active = {"source": "mac_mic", "state": "recording"}
    assert eng.recording_active
    eng._active = {"source": "mac_mic", "state": "paused"}
    assert not eng.recording_active
    eng._active = {"source": "local_file", "state": "recording"}
    assert not eng.recording_active


def test_recording_change_follows_pause_resume_stop_and_mic_error(tmp_path):
    """The LED REC indicator listener hears every start/end of live mic capture, once per change."""
    from app.audio_intelligence import LocalAudioIntelligenceEngine

    calls: List[bool] = []
    eng = LocalAudioIntelligenceEngine(tmp_path, on_recording_change=calls.append)

    async def _run():
        eng._active = {"source": "mac_mic", "state": "recording", "resumed_at_ms": 1, "accumulated_ms": 0,
                       "partial_text": "", "segments": [], "session_id": "s", "language": "en",
                       "model_id": "m", "processor_id": "mac_metal", "title": "T", "started_at_ms": 1,
                       "bookmarks": [], "saved": False, "error": None}
        eng._report_recording()
        eng._report_recording()  # no change, no second call
        assert calls == [True]
        await eng.pause_session()
        assert calls == [True, False]
        await eng.resume_session()
        assert calls == [True, False, True]
        await eng.stop_session()
        assert calls == [True, False, True, False]
        # Mic error inside the capture worker: state becomes "error" and the indicator turns off.
        eng._active["state"] = "recording"
        eng._report_recording()
        eng._temp_dir = tmp_path / "t"
        eng._temp_dir.mkdir()
        eng.ffmpeg_bin = "/usr/bin/false"
        eng._cancel_flag = False
        eng._pause_evt.set()
        await eng._run_mic_session()
        assert eng._active["state"] == "error"
        assert calls[-2:] == [True, False]
        # Cancel after a fresh start also turns it off.
        eng._active["state"] = "recording"
        eng._report_recording()
        await eng.cancel_session()
        assert calls[-1] is False and eng._active is None

    asyncio.run(_run())


def test_recording_change_listener_errors_never_break_the_session(tmp_path):
    from app.audio_intelligence import LocalAudioIntelligenceEngine

    def boom(_on: bool) -> None:
        raise RuntimeError("indicator down")
    eng = LocalAudioIntelligenceEngine(tmp_path, on_recording_change=boom)
    eng._active = {"source": "mac_mic", "state": "recording"}
    eng._report_recording()  # must not raise
    assert eng.recording_active
