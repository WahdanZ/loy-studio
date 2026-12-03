# PR 6A Review — Local Audio Intelligence

- **Branch:** `feat/nextgen-p6-audio-intelligence` (stacked on `e2d1411`, committed locally after final approval gate)
- **Feature Flag:** `LOY_NEXTGEN_AUDIO_INTELLIGENCE=0` by default (enabled only in isolated `scripts/loy-next.sh`).

## 1. Automated, Sustained, & Live Verification Evidence
- **Python Full Regression Suite (`pytest -q`):** **175 passed, 0 failed**, including 5 comprehensive tests in [test_p6a_audio_intelligence.py](file://$HOME/loy-studio/tests/test_p6a_audio_intelligence.py) covering:
  - Privacy defaults (`raw_audio_retention=False`, `auto_save_transcripts=False`, `share_captions_to_personal_displays=False`), separate retention windows, search/export/delete + WAL truncate/VACUUM.
  - Explicit consent enforcement & transparent refusal of unsupported OS-restricted `mac_system_audio`.
  - Late-result guard (`expected_sid` + `state == "recording"` check): late `whisper-cli` outputs cannot mutate stopped, paused, cancelled, or replaced sessions.
  - Graceful error handling when `whisper-cli`, `ffmpeg`, or GGML models are missing.
  - Caption sharing opt-in, personal-only `audio.captions.view` scoping (shared TV/browser displays blocked), and immediate `ai.transcription.revoked` clearing.
- **Android Unit Tests (`:desk:testDebugUnitTest`, `:intelligence:testDebugUnitTest`):** **BUILD SUCCESSFUL**; isolated `LOY Next` (`io.github.wahdanz.loystudio.next`) built and installed on physical Galaxy Z Flip5 (`<lan-adb-device>`).
- **MacBook Pro M1 Pro Benchmarks (Measured During P6A):**
  - Short controlled EN/DE/AR fixtures (`whisper-small` Metal GPU + Silero VAD): EN **RTF `0.126`** (`0.0%` synthetic WER), DE **RTF `0.155`**, AR **RTF `0.163`** (6×–9× faster than CPU-only `-ng`). Note: short synthetic TTS WER is a controlled regression baseline, not natural conversational accuracy.
  - **15-Minute Sustained Controlled Session (`900.0 s`, `225 × 4 s` chunks):** Completed in **`124.50 s`** (**overall RTF `0.138`**, `7.2×` RT); chunk latency `mean=774 ms`, `p50=747 ms`, `p95=974 ms`, `max=1257 ms`; `0` dropped chunks, `0` max backlog; host Python RSS `28.4 MB → 29.0 MB` (`+0.6 MB` delta).
  - **Model Checksums & Licenses:** `ggml-small.bin` (MIT, SHA-256 `1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b`), `ggml-silero-v5.1.2.bin` (MIT, SHA-256 `29940d98d42b91fbd05ce489f3ecf7c72f0a42f027e4875919a28fb4c04ea2cf`).
  - **Flip5 Benchmarks:** Clearly labeled as **previous** `OnDeviceBenchmarkTest` measurements (`docs/intelligence/02-mobile-feasibility-and-benchmarks.md`), not re-run during P6A.
  - **Architecture Distinction:** Mac uses **chunk-based 4 s** `ffmpeg` + `whisper-cli` transcription (`mac_mic` and `local_file` implemented; `mac_system_audio` unsupported/OS-restricted); Android uses **continuous VAD-segmented streaming** (`Sherpa-ONNX`).
- **Live 10-Step E2E Demo (`LOY Next (Mac)` + physical Flip5):**
  1. Selected local `whisper-small` (`465 MB`, MIT).
  2. Started controlled synthetic session `aud_9a46b6027f` with `consent=True`.
  3. Produced real live chunks (`RTF=0.435` first chunk, 4 finalized segments).
  4. Streamed authorized captions over pinned TLS/WSS to Flip5 (`audio.captions.view`).
  5. Added bookmark (`"Privacy invariant verified"`).
  6. Explicitly saved transcript (`segs=4, bms=1, raw_audio=False`).
  7. Verified full-text search (`?q=Apple`) and Markdown export (`572 bytes`).
  8. Revoked `audio.captions.view` → sent `ai.transcription.revoked` to Flip5.
  9. Deleted session cleanly and verified absence from `audio_sessions.db`.
  10. Verified zero ephemeral/raw audio files remained on disk.
- **Screenshots:** [mac-desktop-p6a-settings.png](file://$HOME/loy-studio/docs/next-generation/evidence/p6a/mac-desktop-p6a-settings.png). (Note: Flip5 was PIN-locked during the final screencap attempt; lock screen was respected and not bypassed.)

## 2. Preserved Outstanding Release Blockers
All 7 previously tracked release blockers remain explicitly **Open** in [release-blockers.md](file://$HOME/loy-studio/docs/next-generation/release-blockers.md):
1. Physical Galaxy A17 validation
2. Physical 64×64 BLE LED validation
3. Flip5 certificate rotation & live mid-session revocation
4. Android `NotificationListenerService` live source-dismissal confirmation
5. Multi-device concurrent synchronization
6. Pre-existing `:app` `AlertRendererTest > framesMatchTheMac` mismatch
7. Android backup exclusions for isolated `LOY Next` preferences & vault (`desk_panel_next`, `desk_panel_secrets_next`)

---

## 3. Concise Proposals for Next Sub-Phases (Do Not Start Without Approval)

### P6B — Local Session Summarization & Daily Digest
- **Goal:** Strictly user-triggered, 100% local summarization of explicitly saved P6A transcript sessions (key points, action items, open questions) and optional local daily digest of observed developer runs + focus blocks.
- **Guardrails:** Uses local LLM runtime (e.g. `llama.cpp` / Apple MLX on M1 Pro, zero cloud upload), never runs automatically on unsaved/ephemeral transcripts, stores summaries separately with the same deletion cascade and retention policy as P6A.

### P6C — Non-Autonomous Smart Suggestions & Controlled Voice Actions
- **Goal:** Suggest Deck Studio pinned actions/profiles from local usage patterns and allow explicitly confirmed voice-triggered safe actions (e.g. "start 25m focus timer", "switch to Coding scene").
- **Guardrails:** Always requires explicit user confirmation before executing or mutating layouts; zero automatic replies, zero automatic meeting recording, zero unrestricted shell/voice execution.
