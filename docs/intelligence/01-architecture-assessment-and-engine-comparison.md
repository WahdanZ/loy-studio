# 01 — Existing Architecture Assessment & AI Engine Evaluation

## 1. Existing LOY Studio Architecture Audit

Verified directly against the repository at commit `9a96cf9` (`v4.6.0`):

| Layer | Implementation | Integration Point for LOY Intelligence |
|---|---|---|
| **Mac Hub / Backend** | Python 3.12 + `aiohttp` (`app/server.py`, `app/desk_os.py`, `app/desk_rules.py`, `app/desk_layout.py`, `app/desk_hub.py`). Port `18420`, Bonjour `_loystudio._tcp`, PBKDF2/token auth. | Extended `DeskOS` + `handle_desk_ws` with `ai.transcription` fan-out, sequence deduplication, and loopback-only admin route `POST /api/desk/admin/displays/{id}/captions` (default `False`). |
| **Android App Shell (`:app`)** | Capacitor 7.6.11 (`io.github.wahdanz.loystudio`), `MainActivity` + `LoyDisplayPlugin` + `DisplayHub` / `DisplayService` (foreground `connectedDevice` BLE service for the 64×64 LED panel). | Added `implementation project(':intelligence')`; preserves all BLE `swnd=1` and Slot 1↔2/3 invariants untouched. |
| **Android LOY Desk (`:desk`)** | Kotlin 1.9.25 + Jetpack Compose library module (`io.github.wahdanz.deskpanel`): `DeskController`, `DeskActivity`, `StandByScreen` (Track 01 Dark/Light/Red Night palettes), `HubClient`, `HostDesk` + `HostServer` (NanoHTTPD/NanoWSD phone-hosted Desk OS), `MeetingTranscriber` (legacy Android `SpeechRecognizer` wrapper). | Consumes `:intelligence` via `DeskController.intelligence`, adds `LiveCaptionsScreen` (Portrait + Landscape/StandBy + Model Manager), and mirrors `ai.transcription` in `HostDesk` / `HostServer` / `HubClient`. |
| **Browser / TV Display** | Vanilla JS/CSS (`app/static/display.html`, `display.js`, `display.css`), copied into `:desk/src/main/assets/display/` at build time by `copyDisplayAssets`. | Added live subtitle overlay (`#captionsOverlay`) with Bottom / Top / Full-screen modes, S/M/L/XL font sizing, and automatic RTL for Arabic. |
| **CI & Testing** | `.github/workflows/build-portable.yml`: `pytest tests/`, `node --check`, `node --test mobile/test/`, `./gradlew :desk:testDebugUnitTest :app:assembleDebug`. | Extended CI to run `:intelligence:testDebugUnitTest` alongside `:desk:testDebugUnitTest` and `:app:assembleDebug`. |

**Architectural Placement Decision**: Do **not** create a separate Android application. Introduce a dedicated Gradle library module **`:intelligence`** (`mobile/android/intelligence/`) alongside `:desk` inside `mobile/android/`. This keeps native AI inference decoupled from UI and networking while remaining shareable by both `:desk` (Compose UI & HostDesk) and `:app` (future Capacitor plugin if web views need it).

---

## 2. AI Engine Comparison (Verified December 2026)

| Engine | Version / Status | License | Android Integration | Backends on ARM64 Android | Streaming vs Chunked | Verdict |
|---|---|---|---|---|---|---|
| **Sherpa-ONNX** (`k2-fsa/sherpa-onnx`) | **v2.0.3** (Nov 22, 2026, very active) | **Apache-2.0** | Prebuilt official AAR (`sherpa-onnx-2.0.3.aar`, 52 MB, all 4 ABIs, Kotlin API + JNI + ORT bundled) | **CPU (ARM64 NEON INT8/FP32)** verified; NNAPI experimental; `QnnConfig` API ready for external QNN SDK | Both: true streaming (Zipformer) & VAD-chunked (Whisper, Qwen3-ASR, Parakeet) | **RECOMMENDED (MVP + Extensible Core)** |
| **Whisper.cpp** (`ggml-org/whisper.cpp`) | Active (GGML) | MIT | Requires custom NDK/CMake + JNI ring-buffer wrapper | CPU NEON, Vulkan (`ggml-vulkan`), OpenCL Adreno (header quirks on some NDKs) | Chunk/windowed (no built-in Silero VAD) | Strong runner-up; higher NDK/JNI maintenance and Whisper-only (no Silero VAD/diarization/TTS in one runtime). |
| **ONNX Runtime Android + QNN EP** | Active | MIT (ORT) + **Proprietary** (QNN SDK) | `onnxruntime-android-qnn` + manual mel-spectrogram, tokenizer, KV-cache, and beam/greedy loop | CPU + Hexagon HTP (only with static shapes, QDQ quantized graphs, and bundled Qualcomm HTP `.so` libs) | Manual | Re-implements what Sherpa-ONNX already wraps in C++. |
| **Qualcomm AI Hub** | Active | MIT weights / Qualcomm terms for QNN binaries | Separate static-shape Encoder & Decoder QNN context binaries per SoC | Hexagon HTP (NPU): published Galaxy S23 (SD8G2) component latency ~4.17 ms/token (Whisper-Base-En Decoder QNN) vs ~38.9 ms (TFLite NPU); *component-level only, excludes audio prep/VAD/end-to-end overhead* | Fixed 30s encoder window | High NPU efficiency for Phase 4+, but proprietary QNN runtime bundling + per-SoC compilation + EN-only prebuilt variants make it unsuitable for EN/DE/AR MVP. |
| **Transformers.js** | Active | Apache-2.0 | WebView WASM / WebGPU | WASM CPU (slow) or WebGPU (inconsistent in Android WebView; cannot run in background foreground service) | Chunked | **Rejected** for primary Android node. |
| **Silero VAD** (`snakers4/silero-vad`) | v5 (`silero_vad.onnx`, 644 KB) | **MIT** | Built directly into Sherpa-ONNX C++ (`com.k2fsa.sherpa.onnx.Vad`) | CPU (< 1 ms per 32 ms frame) | True 32 ms (512-sample @ 16 kHz) streaming | **REQUIRED** paired with Whisper to segment speech and eliminate silence hallucinations. |

---

## 3. Multilingual Model Comparison (EN / DE / AR)

| Model | Download Size (INT8 ONNX) | Est. Peak RAM | EN | DE | AR (MSA / Egyptian) | Code-Switching | Streaming | License | Role in LOY Intelligence |
|---|---|---|---|---|---|---|---|---|---|
| **Whisper Tiny** | **103 MB** | ~316 MB (measured) | Good | Good | Fair (weak on dialect) | Limited | VAD-chunked | MIT | **Efficiency profile** (battery-first) |
| **Whisper Base** | **160 MB** | ~444 MB (measured) | Very Good | Good | Fair–Good (MSA OK; dialect moderate) | Moderate | VAD-chunked | MIT | **Balanced profile (MVP Default)** |
| **Whisper Small** | **375 MB** | ~720 MB | Excellent | Very Good (~6.9% FLEURS) | Good (major jump over Base) | Good | VAD-chunked | MIT | **Quality profile** (recommended for DE + AR) |
| **Whisper Large V3 Turbo** | **1,036 MB** | ~1.5 GB | Near-SOTA | Near-SOTA (~2.7% FLEURS) | Strong (4-layer fast decoder; ~14–15% Egyptian AR reported) | Strong | VAD-chunked | MIT | **Max Quality (Plugged-in / Optional)** |
| **NVIDIA Parakeet TDT 0.6B v3** | ~650 MB | ~1.1 GB | Excellent | Excellent | **NOT SUPPORTED** (25 European languages only) | EU only | Chunked/TDT | CC-BY-4.0 | Rejected as primary (no Arabic). |
| **Zipformer Streaming** | 50–120 MB | ~180 MB | Excellent (EN-only) | Separate model | No unified EN/DE/AR checkpoint | None | True streaming | Apache-2.0 | Future optional ultra-low-latency EN-only mode. |
| **Qwen3-ASR (0.6B / 1.7B)** | >600 MB–1.8 GB | >1.5 GB | Excellent | Excellent | Strong (52 languages & dialects) | Strong | Supported in Sherpa-ONNX v2.0.3 (`OfflineQwen3AsrModelConfig`) | Apache-2.0 | High-potential Phase 4+ upgrade path already supported by our Sherpa-ONNX runtime! |

### Recommendation

Start with **Sherpa-ONNX v2.0.3 + Silero VAD v5 + Whisper INT8** (`whisper-base` as Balanced default, `whisper-tiny` for Efficiency, `whisper-small` and `whisper-turbo` downloadable on-demand via Model Manager). This single Apache-2.0 / MIT stack satisfies EN + DE + AR offline on day one, avoids bundling large weights in the APK, and leaves clean upgrade paths to Qwen3-ASR, speaker diarization, and Qualcomm QNN without changing the UI or Desk OS sync protocol.
