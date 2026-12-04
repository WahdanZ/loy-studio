"""
P6A Local Audio Intelligence Engine (Mac host).

Uses locally installed `whisper-cli` (whisper.cpp with Apple Silicon Metal GPU + Silero VAD)
and `ffmpeg` for 100% offline transcription. Zero cloud fallback, zero automatic recording,
zero raw-audio retention by default.
"""
from __future__ import annotations

import asyncio
import logging
import os
import re
import shutil
import subprocess
import tempfile
import time
import uuid
import wave
from pathlib import Path
from typing import Any, Awaitable, Callable, Dict, List, Optional

from app.audio_intelligence.store import AudioPrivacyPrefs, AudioSessionStore

log = logging.getLogger("loy.audio_intelligence")

CaptionCallback = Callable[[Dict[str, Any]], Awaitable[None]]

_ALLOWED_LANGUAGES = {"auto", "en", "de", "ar"}
_ALLOWED_AUDIO_EXTS = {".wav", ".mp3", ".m4a", ".flac", ".ogg", ".aiff", ".aif"}


def _find_bin(name: str, extra: tuple[str, ...] = ()) -> Optional[str]:
    found = shutil.which(name)
    if found:
        return found
    for p in extra:
        if Path(p).is_file() and os.access(p, os.X_OK):
            return p
    return None


class LocalAudioIntelligenceEngine:
    """Manages local Mac transcription sessions, models, sources, and privacy invariants."""

    MAX_PENDING_CHUNKS = 3
    CHUNK_SECONDS = 4.0

    def __init__(
        self,
        data_dir: Path,
        *,
        on_caption: Optional[CaptionCallback] = None,
        on_state: Optional[CaptionCallback] = None,
        on_recording_change: Optional[Callable[[bool], None]] = None,
    ) -> None:
        self.data_dir = Path(data_dir)
        self.store = AudioSessionStore(self.data_dir / "audio_sessions.db")
        self._on_caption = on_caption
        self._on_state = on_state
        # Called with True/False whenever live mic capture starts or ends (pause, stop, cancel, mic error),
        # so the LED REC indicator never outlives the capture. Assignable after construction.
        self.on_recording_change = on_recording_change
        self._recording_reported = False

        self.whisper_bin = _find_bin("whisper-cli", ("/opt/homebrew/bin/whisper-cli", "/usr/local/bin/whisper-cli"))
        self.ffmpeg_bin = _find_bin("ffmpeg", ("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg"))

        self._active: Optional[Dict[str, Any]] = None
        self._worker_task: Optional[asyncio.Task] = None
        self._capture_proc: Optional[asyncio.subprocess.Process] = None
        self._pause_evt = asyncio.Event()
        self._pause_evt.set()
        self._cancel_flag = False
        self._temp_dir: Optional[Path] = None
        self._seq = 0

    @property
    def recording_active(self) -> bool:
        return bool(self._active and self._active["source"] == "mac_mic" and self._active["state"] == "recording")

    def _report_recording(self) -> None:
        """Tell the listener when recording_active changed since the last report (edge-triggered)."""
        now = self.recording_active
        if now == self._recording_reported:
            return
        self._recording_reported = now
        if self.on_recording_change is not None:
            try:
                self.on_recording_change(now)
            except Exception:  # an indicator must never break the session
                pass

    # --- Discovery (models, sources, processors) ----------------------------------------------

    def _model_search_dirs(self) -> List[Path]:
        return [
            self.data_dir / "audio_models",
            Path.home() / ".cache" / "video-understanding" / "models",
            Path("/opt/homebrew/share/whisper-cpp"),
            Path.home() / ".cache" / "whisper",
        ]

    def list_models(self) -> List[Dict[str, Any]]:
        seen: Dict[str, Dict[str, Any]] = {}
        vad_path = self._find_vad_model()
        for d in self._model_search_dirs():
            if not d.is_dir():
                continue
            for f in sorted(d.glob("ggml-*.bin")):
                if "silero" in f.name.lower() or "vad" in f.name.lower():
                    continue
                mid = f.stem.replace("ggml-", "whisper-")
                if mid in seen:
                    continue
                size_mb = round(f.stat().st_size / (1024 * 1024), 1)
                seen[mid] = {
                    "id": mid,
                    "name": f"Whisper {f.stem.replace('ggml-', '').title()} (whisper.cpp Metal)",
                    "engine": "whisper.cpp",
                    "path": str(f),
                    "size_mb": size_mb,
                    "license": "MIT",
                    "languages": ["auto", "en", "de", "ar"],
                    "vad_available": vad_path is not None,
                    "installed": True,
                    "recommended_for": "mac_metal" if "small" in mid else "mac_fast",
                }
        return list(seen.values())

    def _find_vad_model(self) -> Optional[Path]:
        for d in self._model_search_dirs():
            if not d.is_dir():
                continue
            for f in sorted(d.glob("*silero*.bin")):
                return f
        return None

    def list_sources(self) -> List[Dict[str, Any]]:
        sources: List[Dict[str, Any]] = [
            {
                "id": "mac_mic",
                "label": "Mac Microphone",
                "platform": "macos",
                "supported": bool(self.ffmpeg_bin),
                "os_restricted": False,
                "consent_required": True,
                "notes": "Captures default macOS microphone via AVFoundation after explicit user start.",
            },
            {
                "id": "local_file",
                "label": "Imported Local Audio File",
                "platform": "macos",
                "supported": bool(self.ffmpeg_bin),
                "os_restricted": False,
                "consent_required": True,
                "notes": "Transcribes a local WAV/MP3/M4A/FLAC/OGG file offline; ephemeral chunks deleted immediately.",
            },
            {
                "id": "mac_system_audio",
                "label": "Mac System Audio (Authorized Loopback / ScreenCaptureKit)",
                "platform": "macos",
                "supported": False,
                "os_restricted": True,
                "consent_required": True,
                "notes": (
                    "OS-restricted: requires explicit macOS Screen & System Audio Recording permission "
                    "(ScreenCaptureKit) or a user-installed virtual loopback device. Never bypassed automatically."
                ),
            },
            {
                "id": "android_mic",
                "label": "Android Microphone (On-Device Sherpa-ONNX)",
                "platform": "android",
                "supported": True,
                "os_restricted": False,
                "consent_required": True,
                "notes": (
                    "Captured and transcribed locally on Flip5/Android via Sherpa-ONNX. "
                    "Phone-call audio is OS-restricted on Android and never bypassed."
                ),
            },
        ]
        return sources

    def list_processors(self, connected_displays: Optional[List[Dict[str, Any]]] = None) -> List[Dict[str, Any]]:
        procs: List[Dict[str, Any]] = [
            {
                "id": "mac_metal",
                "label": "MacBook Pro (Apple Silicon Metal GPU)",
                "engine": "whisper.cpp",
                "available": bool(self.whisper_bin and self.list_models()),
                "default": True,
                "notes": "Measured RTF 0.126–0.163 on M1 Pro (EN/DE/AR) with Silero VAD.",
            },
            {
                "id": "mac_cpu",
                "label": "Mac CPU (Fallback)",
                "engine": "whisper.cpp",
                "available": bool(self.whisper_bin and self.list_models()),
                "default": False,
                "notes": "CPU-only fallback (-ng); higher latency than Metal GPU.",
            },
        ]
        for d in connected_displays or []:
            if d.get("kind") == "android" and d.get("online"):
                procs.append(
                    {
                        "id": f"android:{d['id']}",
                        "label": f"{d.get('name', 'Android')} (On-Device Sherpa-ONNX)",
                        "engine": "sherpa-onnx",
                        "available": True,
                        "default": False,
                        "notes": "Runs locally on Android when started from the phone; zero raw audio sent over LAN.",
                    }
                )
        return procs

    def state_snapshot(self, connected_displays: Optional[List[Dict[str, Any]]] = None) -> Dict[str, Any]:
        prefs = self.store.get_privacy_prefs()
        active_view = None
        if self._active is not None:
            now_ms = int(time.time() * 1000)
            elapsed = self._active["accumulated_ms"]
            if self._active["state"] == "recording" and self._active.get("resumed_at_ms"):
                elapsed += max(0, now_ms - self._active["resumed_at_ms"])
            active_view = {
                "session_id": self._active["session_id"],
                "title": self._active["title"],
                "state": self._active["state"],
                "source": self._active["source"],
                "processor_id": self._active["processor_id"],
                "model_id": self._active["model_id"],
                "language": self._active["language"],
                "started_at_ms": self._active["started_at_ms"],
                "duration_ms": elapsed,
                "partial_text": self._active["partial_text"],
                "segments": list(self._active["segments"]),
                "bookmarks": list(self._active["bookmarks"]),
                "last_rtf": self._active.get("last_rtf", 0.0),
                "last_latency_ms": self._active.get("last_latency_ms", 0),
                "saved": self._active.get("saved", False),
                "raw_audio_retained": False,
                "error": self._active.get("error"),
            }
        return {
            "enabled": True,
            "whisper_available": bool(self.whisper_bin),
            "ffmpeg_available": bool(self.ffmpeg_bin),
            "models": self.list_models(),
            "sources": self.list_sources(),
            "processors": self.list_processors(connected_displays),
            "privacy": prefs.to_dict(),
            "active_session": active_view,
            "sessions": self.store.list_sessions(limit=50),
        }

    # --- Session Lifecycle --------------------------------------------------------------------

    async def start_session(
        self,
        *,
        consent: bool,
        source: str = "mac_mic",
        model_id: Optional[str] = None,
        language: str = "auto",
        processor_id: str = "mac_metal",
        file_path: Optional[str] = None,
        title: Optional[str] = None,
    ) -> Dict[str, Any]:
        if not consent:
            raise ValueError("Explicit user consent is required to start local audio transcription.")
        if self._active is not None and self._active["state"] in ("loading", "recording", "paused"):
            raise ValueError("An audio transcription session is already active.")
        if source not in ("mac_mic", "local_file"):
            if source == "mac_system_audio":
                raise ValueError(
                    "macOS system audio capture requires explicit Screen & System Audio Recording permission "
                    "and is not enabled automatically."
                )
            if source == "android_mic":
                raise ValueError("Start Android microphone sessions directly on the phone for local consent.")
            raise ValueError(f"Unsupported audio source: {source}")
        if not self.whisper_bin or not self.ffmpeg_bin:
            raise ValueError("Local whisper-cli or ffmpeg is not installed on this Mac.")

        lang = (language or "auto").strip().lower()
        if lang not in _ALLOWED_LANGUAGES:
            raise ValueError(f"Unsupported language: {lang}")

        models = self.list_models()
        if not models:
            raise ValueError("No local whisper.cpp GGML model installed.")
        chosen_model = next((m for m in models if m["id"] == model_id), None) if model_id else models[0]
        if chosen_model is None:
            raise ValueError(f"Model not installed: {model_id}")

        validated_file: Optional[Path] = None
        if source == "local_file":
            if not file_path:
                raise ValueError("file_path is required for local_file source.")
            fp = Path(file_path).expanduser().resolve()
            if not fp.is_file() or fp.suffix.lower() not in _ALLOWED_AUDIO_EXTS:
                raise ValueError("Selected audio file does not exist or has an unsupported extension.")
            validated_file = fp

        now_ms = int(time.time() * 1000)
        sid = f"aud_{uuid.uuid4().hex[:10]}"
        default_title = title.strip()[:120] if title and title.strip() else (
            f"File: {validated_file.name}" if validated_file else f"Session {time.strftime('%H:%M')}"
        )
        self._cancel_flag = False
        self._pause_evt.set()
        self._seq = 0
        self._cleanup_temp()
        self._temp_dir = Path(tempfile.mkdtemp(prefix="loy_p6a_ephemeral_"))

        self._active = {
            "session_id": sid,
            "title": default_title,
            "state": "recording",
            "source": source,
            "processor_id": processor_id if processor_id in ("mac_metal", "mac_cpu") else "mac_metal",
            "model_id": chosen_model["id"],
            "model_path": chosen_model["path"],
            "language": lang,
            "started_at_ms": now_ms,
            "resumed_at_ms": now_ms,
            "accumulated_ms": 0,
            "partial_text": "",
            "segments": [],
            "bookmarks": [],
            "last_rtf": 0.0,
            "last_latency_ms": 0,
            "saved": False,
            "error": None,
        }
        await self._emit_caption(text="", is_final=False, state="listening")
        if source == "local_file" and validated_file is not None:
            self._worker_task = asyncio.create_task(self._run_file_session(validated_file))
        else:
            self._worker_task = asyncio.create_task(self._run_mic_session())
        self._report_recording()
        return self.state_snapshot()["active_session"]

    async def pause_session(self) -> Dict[str, Any]:
        if not self._active or self._active["state"] != "recording":
            raise ValueError("No recording session to pause.")
        now_ms = int(time.time() * 1000)
        if self._active.get("resumed_at_ms"):
            self._active["accumulated_ms"] += max(0, now_ms - self._active["resumed_at_ms"])
            self._active["resumed_at_ms"] = None
        self._active["state"] = "paused"
        self._pause_evt.clear()
        self._report_recording()
        await self._emit_caption(text="", is_final=False, state="paused")
        return self.state_snapshot()["active_session"]

    async def resume_session(self) -> Dict[str, Any]:
        if not self._active or self._active["state"] != "paused":
            raise ValueError("No paused session to resume.")
        self._active["state"] = "recording"
        self._active["resumed_at_ms"] = int(time.time() * 1000)
        self._pause_evt.set()
        self._report_recording()
        await self._emit_caption(text="", is_final=False, state="listening")
        return self.state_snapshot()["active_session"]

    async def add_bookmark(self, label: str = "Bookmark") -> Dict[str, Any]:
        if not self._active:
            raise ValueError("No active session for bookmark.")
        now_ms = int(time.time() * 1000)
        offset = self._active["accumulated_ms"]
        if self._active["state"] == "recording" and self._active.get("resumed_at_ms"):
            offset += max(0, now_ms - self._active["resumed_at_ms"])
        bm = {
            "offset_ms": int(offset),
            "label": (label or "Bookmark").strip()[:120] or "Bookmark",
            "created_at_ms": now_ms,
        }
        self._active["bookmarks"].append(bm)
        return bm

    async def stop_session(self) -> Dict[str, Any]:
        if not self._active:
            raise ValueError("No active session to stop.")
        self._cancel_flag = True
        self._pause_evt.set()
        await self._terminate_capture()
        if self._worker_task and not self._worker_task.done():
            try:
                await asyncio.wait_for(self._worker_task, timeout=4.0)
            except (asyncio.TimeoutError, asyncio.CancelledError):
                self._worker_task.cancel()
        now_ms = int(time.time() * 1000)
        if self._active["state"] == "recording" and self._active.get("resumed_at_ms"):
            self._active["accumulated_ms"] += max(0, now_ms - self._active["resumed_at_ms"])
            self._active["resumed_at_ms"] = None
        self._active["state"] = "stopped"
        self._active["partial_text"] = ""
        self._report_recording()
        self._cleanup_temp()
        await self._emit_caption(text="", is_final=True, state="stopped")
        # Respect privacy preference: only auto-save if user explicitly opted in
        prefs = self.store.get_privacy_prefs()
        if prefs.auto_save_transcripts and self._active["segments"]:
            await self.save_active_session(self._active["title"])
        return self.state_snapshot()["active_session"]

    async def cancel_session(self) -> None:
        if self._active is not None:
            self._cancel_flag = True
            self._pause_evt.set()
            await self._terminate_capture()
            if self._worker_task and not self._worker_task.done():
                self._worker_task.cancel()
                try:
                    await self._worker_task
                except (asyncio.CancelledError, Exception):
                    pass
            await self._emit_caption(text="", is_final=True, state="stopped")
        self._active = None
        self._report_recording()
        self._cleanup_temp()

    async def save_active_session(self, title: Optional[str] = None) -> Dict[str, Any]:
        if not self._active:
            raise ValueError("No session available to save.")
        if self._active["state"] in ("recording", "paused"):
            await self.stop_session()
        if title and title.strip():
            self._active["title"] = title.strip()[:120]
        now_ms = int(time.time() * 1000)
        saved = self.store.save_session(
            session_id=self._active["session_id"],
            title=self._active["title"],
            source=self._active["source"],
            processor_id=self._active["processor_id"],
            model_id=self._active["model_id"],
            language=self._active["language"],
            started_at_ms=self._active["started_at_ms"],
            ended_at_ms=now_ms,
            duration_ms=self._active["accumulated_ms"],
            segments=self._active["segments"],
            bookmarks=self._active["bookmarks"],
            raw_audio_retained=False,
        )
        self._active["saved"] = True
        self._cleanup_temp()
        return saved

    async def discard_active_session(self) -> None:
        await self.cancel_session()

    async def shutdown(self) -> None:
        await self.cancel_session()

    # --- Internal Capture & Transcription Workers ---------------------------------------------

    async def _run_file_session(self, src_file: Path) -> None:
        """Convert imported file to ephemeral 16kHz mono WAV, transcribe in chunks, then delete immediately."""
        assert self._active is not None and self._temp_dir is not None
        norm_wav = self._temp_dir / "ephemeral_input.wav"
        try:
            proc = await asyncio.create_subprocess_exec(
                self.ffmpeg_bin, "-y", "-i", str(src_file),
                "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", str(norm_wav),
                stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.DEVNULL,
            )
            rc = await proc.wait()
            if rc != 0 or not norm_wav.exists():
                self._active["state"] = "error"
                self._active["error"] = "Failed to decode audio file with ffmpeg."
                return

            with wave.open(str(norm_wav), "rb") as wf:
                sr = wf.getframerate()
                total_frames = wf.getnframes()
                total_dur = total_frames / float(sr) if sr else 0.0
                chunk_frames = int(sr * self.CHUNK_SECONDS)
                offset_frames = 0
                idx = 0
                while offset_frames < total_frames and not self._cancel_flag:
                    await self._pause_evt.wait()
                    if self._cancel_flag:
                        break
                    wf.setpos(offset_frames)
                    raw = wf.readframes(chunk_frames)
                    if not raw:
                        break
                    chunk_dur = (len(raw) // 2) / float(sr)
                    chunk_path = self._temp_dir / f"chunk_{idx}.wav"
                    with wave.open(str(chunk_path), "wb") as cw:
                        cw.setnchannels(1)
                        cw.setsampwidth(2)
                        cw.setframerate(sr)
                        cw.writeframes(raw)
                    start_ms = int((offset_frames / float(sr)) * 1000)
                    end_ms = int(((offset_frames + (len(raw) // 2)) / float(sr)) * 1000)
                    try:
                        await self._transcribe_chunk(chunk_path, start_ms, end_ms, chunk_dur)
                    finally:
                        chunk_path.unlink(missing_ok=True)
                    offset_frames += chunk_frames
                    idx += 1
                self._active["accumulated_ms"] = max(self._active["accumulated_ms"], int(total_dur * 1000))
            if not self._cancel_flag and self._active is not None:
                self._active["state"] = "stopped"
                self._active["resumed_at_ms"] = None
                self._active["partial_text"] = ""
                await self._emit_caption(text="", is_final=True, state="stopped")
        except asyncio.CancelledError:
            pass
        except Exception as exc:
            if self._active is not None:
                self._active["state"] = "error"
                self._active["error"] = str(exc)
        finally:
            norm_wav.unlink(missing_ok=True)
            self._cleanup_temp()

    async def _run_mic_session(self) -> None:
        """Capture 4s ephemeral microphone chunks via AVFoundation, transcribe, and immediately unlink."""
        assert self._active is not None and self._temp_dir is not None
        idx = 0
        try:
            while not self._cancel_flag:
                await self._pause_evt.wait()
                if self._cancel_flag:
                    break
                chunk_path = self._temp_dir / f"mic_{idx}.wav"
                start_ms = self._active["accumulated_ms"]
                if self._active.get("resumed_at_ms"):
                    start_ms += max(0, int(time.time() * 1000) - self._active["resumed_at_ms"])
                self._capture_proc = await asyncio.create_subprocess_exec(
                    self.ffmpeg_bin, "-y", "-f", "avfoundation", "-i", ":default",
                    "-t", str(int(self.CHUNK_SECONDS)),
                    "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", str(chunk_path),
                    stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.PIPE,
                )
                _, err_b = await self._capture_proc.communicate()
                rc = self._capture_proc.returncode
                self._capture_proc = None
                if self._cancel_flag:
                    chunk_path.unlink(missing_ok=True)
                    break
                if rc != 0 or not chunk_path.exists():
                    err_txt = (err_b or b"").decode("utf-8", errors="ignore").strip()
                    self._active["state"] = "error"
                    self._active["error"] = (
                        "Microphone capture unavailable or permission denied."
                        if "Permission" in err_txt or "Input/output" in err_txt or rc != 0
                        else err_txt[:160]
                    )
                    chunk_path.unlink(missing_ok=True)
                    break
                end_ms = start_ms + int(self.CHUNK_SECONDS * 1000)
                try:
                    await self._transcribe_chunk(chunk_path, start_ms, end_ms, self.CHUNK_SECONDS)
                finally:
                    chunk_path.unlink(missing_ok=True)
                idx += 1
        except asyncio.CancelledError:
            pass
        except Exception as exc:  # capture/transcription crash: end the session visibly, not silently
            if self._active is not None and self._active.get("state") == "recording":
                self._active["state"] = "error"
                self._active["error"] = str(exc)[:160] or "Microphone capture failed."
        finally:
            await self._terminate_capture()
            self._report_recording()  # a mic error or crash ends capture: the REC indicator goes off
            self._cleanup_temp()

    async def _transcribe_chunk(self, chunk_path: Path, start_ms: int, end_ms: int, dur_s: float) -> None:
        if not self._active or self._cancel_flag or self._active.get("state") != "recording":
            return
        expected_sid = self._active["session_id"]
        model_path = self._active["model_path"]
        language = self._active["language"]
        processor_id = self._active["processor_id"]
        cmd = [
            self.whisper_bin,
            "-m", model_path,
            "-l", language,
            "-nt", "-np",
        ]
        if processor_id == "mac_cpu":
            cmd.append("-ng")
        vad = self._find_vad_model()
        if vad is not None:
            cmd.extend(["--vad", "--vad-model", str(vad)])
        cmd.append(str(chunk_path))

        t0 = time.perf_counter()
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.DEVNULL,
        )
        out_b, _ = await proc.communicate()
        dt = time.perf_counter() - t0
        # Late-result guard: never mutate a stopped, paused, cancelled, discarded, or replaced session.
        if (
            self._cancel_flag
            or self._active is None
            or self._active.get("session_id") != expected_sid
            or self._active.get("state") != "recording"
        ):
            return
        text = " ".join((out_b or b"").decode("utf-8", errors="ignore").strip().split())
        # Filter Whisper silence hallucinations like [BLANK_AUDIO] or (music)
        text = re.sub(r"\[(?:BLANK_AUDIO|Silence|Music)\]", "", text, flags=re.IGNORECASE).strip()
        self._active["last_latency_ms"] = int(dt * 1000)
        self._active["last_rtf"] = round(dt / max(dur_s, 0.1), 3)
        if not text:
            return
        self._seq += 1
        seg = {
            "seq": self._seq,
            "start_ms": start_ms,
            "end_ms": end_ms,
            "text": text,
            "language": language,
        }
        self._active["segments"].append(seg)
        self._active["partial_text"] = ""
        await self._emit_caption(text=text, is_final=True, state=self._active["state"])

    async def _emit_caption(self, *, text: str, is_final: bool, state: str) -> None:
        if not self._on_caption or not self._active:
            return
        self._seq += 1
        prefs = self.store.get_privacy_prefs()
        if not prefs.share_captions_to_personal_displays:
            return
        payload = {
            "type": "ai.transcription",
            "sessionId": self._active["session_id"],
            "sequence": self._seq,
            "text": text[:2000],
            "language": self._active["language"],
            "isFinal": is_final,
            "timestamp": int(time.time() * 1000),
            "state": "listening" if state == "recording" else state,
            "source": "LOY Next (Mac)",
            "modelId": self._active["model_id"],
            "backend": self._active["processor_id"],
        }
        try:
            await self._on_caption(payload)
        except Exception:
            pass

    async def _terminate_capture(self) -> None:
        proc = self._capture_proc
        self._capture_proc = None
        if proc is not None and proc.returncode is None:
            try:
                proc.terminate()
                await asyncio.wait_for(proc.wait(), timeout=1.5)
            except Exception:
                try:
                    proc.kill()
                except Exception:
                    pass

    def _cleanup_temp(self) -> None:
        td = self._temp_dir
        self._temp_dir = None
        if td is not None and td.exists():
            shutil.rmtree(td, ignore_errors=True)
