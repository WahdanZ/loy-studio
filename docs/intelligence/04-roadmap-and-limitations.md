# 04 — Implementation Plan, Known Limitations & Future Roadmap

## 1. Implementation Phase Status

| Phase | Scope | Status | Verification Evidence |
|---|---|---|---|
| **Phase 0 — Discovery & Feasibility** | Repo audit, engine/model evaluation, ARM64 hardware probe, ADRs, benchmark design | **Complete** | `docs/intelligence/01..03` |
| **Phase 1 — Local AI Proof of Concept** | `:intelligence` module, `AudioRecord`, `AudioRingBuffer`, `SileroVad`, `SherpaWhisperEngine`, offline EN/DE/AR decode | **Complete** | On-device benchmarks: Parakeet RTF `0.265`, Omnilingual RTF `0.582`, Whisper Tiny/Base RTF `0.14–0.28` |
| **Phase 2 — LOY Intelligence Integration** | `ModelManager` (progress, SHA-256, resume, delete, `StatFs`), `LiveCaptionsForegroundService`, `AIResourceMonitor`, `DeviceCapabilityDetector`, unit tests | **Complete** | `:intelligence:testDebugUnitTest` passing |
| **Phase 3 — Live Captions Display Mode & Sync** | `LiveCaptionsScreen` (Portrait + Landscape/StandBy + Model Manager), `ai.transcription` over Desk OS (Mac `DeskOS` + Phone `HostDesk` + `HubClient` + TV `display.js`) | **Complete** | `pytest tests/test_desk_captions.py`, `HostCaptionsTest`, `:app:assembleDebug` |
| **Phase 4 — Performance Optimization** | Benchmark additional models, evaluate QNN HTP SDK & Qwen3-ASR, tune VAD/partial overlap | **Planned** | Harness ready (`OnDeviceBenchmarkTest`) |
| **Phase 5 — Sustained Physical Validation** | 5 / 15 / 30 / 60-minute thermal/battery soak on target hardware, real Egyptian Arabic & noisy-room WER, Airplane Mode + interruption recovery | **Ready for Field Testing** | Exact checklist in `02-mobile-feasibility-and-benchmarks.md` |

---

## 2. Known Limitations (Honest Assessment)

1. **Whisper is chunk/utterance-based, not true token-streaming**: Partial captions update every ~1.0–1.5 s by re-decoding the active VAD speech buffer. This adds ~0.9–1.5 s latency to first partial text compared to a native streaming RNN-T/Zipformer, in exchange for unified EN + DE + AR support in a single model.
2. **Arabic dialect accuracy on smaller models**: `whisper-tiny` and `whisper-base` are fast (RTF 0.14–0.28) but struggle with Egyptian Arabic and proper nouns. Users needing high Arabic accuracy should download `whisper-small` (375 MB) or `whisper-turbo` (1.04 GB).
3. **Code-switching within a single short utterance**: Whisper detects one primary language per audio window; rapid mid-sentence Arabic↔English switching works noticeably better on `whisper-small` / `whisper-turbo` than on `tiny` / `base`.
4. **No Qualcomm Hexagon NPU acceleration in v1**: `libQnnHtp.so` is not preinstalled on standard Android devices and requires bundling proprietary Qualcomm QNN SDK binaries + SoC-specific static context binaries. CPU NEON via ONNX Runtime already runs 3.5×–7.1× faster than real time for `parakeet-tdt-v3`, `whisper-base`, and `whisper-tiny`.
5. **Android 14+ foreground service restriction**: Starting Live Captions requires the app to be in the foreground when tapping Start (`FOREGROUND_SERVICE_MICROPHONE` while-in-use policy); once started, it can continue while backgrounded or with the screen off.
6. **Capacitor WebView bridge not yet exposed**: Live Captions is built directly into the native Kotlin/Compose `:desk` module (which is the primary Android Desk experience). If the Capacitor web UI (`mobile/www`) later needs direct access, a thin `LoyIntelligencePlugin` in `:app` can wrap `LiveTranscriptionController` in <100 lines.

---

## 3. Future Extensibility Roadmap (Built on `:intelligence`)

Because `LocalAIEngine`, `SpeechRecognitionEngine`, `ModelManager`, and the `ai.transcription` protocol are decoupled:

- **Offline Live Translation**: Add a `TranslationEngine` (e.g., NLLB/Marian ONNX or local small LLM) downstream of finalized `TranscriptionEvent`s to emit translated subtitle tracks for TV displays.
- **Voice Commands for LOY Studio**: Lightweight keyword spotter (`KeywordSpotter` is already in Sherpa-ONNX v2.0.3!) to trigger scenes (`"LOY, Focus mode"`), timers, or LED brightness hands-free.
- **Speaker Diarization**: Sherpa-ONNX v2.0.3 already ships `OfflineSpeakerDiarization` (Pyannote segmentation + speaker embeddings) for speaker labels in Meeting Mode & TV subtitles.
- **Local LLM Summarization**: Replace or augment `MeetingSummarizer`'s extractive offline fallback with an on-device 1B–3B quantized LLM (Gemma / Qwen / Llama via llama.cpp or ONNX Runtime GenAI).
- **Multi-Node AI Ecosystem**: Any paired Android phone running LOY Intelligence can publish `ai.transcription` events to Desk OS, turning a docked Android phone into a dedicated room AI node for all connected displays.
