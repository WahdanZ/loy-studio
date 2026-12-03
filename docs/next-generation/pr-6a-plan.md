# PR 6A Plan — Local Audio Intelligence

- **Branch:** `feat/nextgen-p6-audio-intelligence` (stacked on `e2d1411`)
- **Feature Flag:** `LOY_NEXTGEN_AUDIO_INTELLIGENCE=1` (strictly **OFF** by default; enabled only in isolated `./scripts/loy-next.sh`)
- **Scope Boundary:** Offline local audio transcription, session management, privacy/retention controls, Desktop Intelligence workspace, and authorized personal-display live captions. **Out of scope for P6A:** meeting summarization (P6B), automatic meeting recording, automatic replies, or unrestricted AI voice commands (P6C).

## 1. Architecture & Reuse
- **Android (`mobile/android/intelligence/`):** Reused existing Sherpa-ONNX v2.0.3 (`SherpaWhisperEngine`, `ModelCatalog`, `Silero VAD v5`, `LiveTranscriptionController`, `LiveCaptionsScreen`) without duplicating engines. Extended `HubClient` (`RemoteCaptionState`, immediate `ai.transcription.revoked` clearing) and `StandByScreen` (optional personal-only `LIVE CC` banner widget + `CC` top-bar shortcut).
- **Mac Host (`app/audio_intelligence/`):**
  - `store.py` (`AudioSessionStore`): Isolated `audio_sessions.db` completely separate from `EventStore`. Default `raw_audio_retention=False`, `auto_save_transcripts=False`, separate `transcript_retention_days=30` and `metadata_retention_days=90`, full-text search, Markdown/JSON/TXT export, and hard delete.
  - `engine.py` (`LocalAudioIntelligenceEngine`): Uses locally installed Apple Silicon Metal-accelerated `whisper-cli` (`whisper.cpp v1.9.5`) + `ggml-silero-v5.1.2.bin` + `ffmpeg`. Requires explicit `consent=True`, distinguishes supported sources (`mac_mic`, `local_file`, `android_mic`) from OS-restricted `mac_system_audio` (ScreenCaptureKit / loopback), and immediately deletes ephemeral temp audio chunks.
- **Security & Scopes (`app/security_core/scopes.py`, `app/desk_os.py`, `app/server.py`):**
  - Added least-privilege `audio.captions.view` scope (OFF by default).
  - Private captions stream **only** to `PRIVACY_PERSONAL` displays over TLS with `audio.captions.view` (never TV, browser, `room_safe`, or 64×64 LED).
  - All `/api/desk/admin/audio/*` endpoints are loopback-only (`LOOPBACK_ONLY_PREFIXES` + `WEBVIEW_LOOPBACK_KEY`); no unrestricted remote recording commands.
- **Desktop UI (`app/static/audio_intelligence.js`):** Mounted cleanly inside existing `#wsDevice` (`Settings`) within the 7-section IA with zero new frameworks.

## 2. Verification Plan
- Controlled synthetic EN/DE/AR benchmarks on MacBook Pro M1 Pro (`whisper.cpp` Metal GPU vs Metal+VAD vs CPU) + existing Flip5 Sherpa-ONNX benchmarks.
- Python unit/security tests (`tests/test_p6a_audio_intelligence.py`) + full regression suite (`pytest -q`).
- Android unit tests (`:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest`) + isolated `LOY Next` APK install on Flip5.
- Real 10-step end-to-end live session on `LOY Next (Mac)` + physical Flip5 using synthetic audio.
