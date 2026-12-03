# LOY Studio — Local Audio Intelligence & Benchmark Report (P6A)

- **Date:** 2026-12-02
- **Engine Reuse:** Android reuses existing **Sherpa-ONNX v2.0.3 + Silero VAD v5** (`mobile/android/intelligence/`); Mac uses locally installed **whisper.cpp v1.9.5** (`/opt/homebrew/bin/whisper-cli`, Apple Silicon Metal GPU + Silero VAD v5.1.2). Zero cloud fallback.

---

## 1. Controlled Benchmark Results

### A. MacBook Pro 14" (M1 Pro, `MacBookPro18,3`, macOS 26.0) — Measured During P6A
Controlled synthetic 16 kHz mono PCM16 WAV fixtures generated via macOS TTS (`Samantha` EN `7.53s`, `Anna` DE `5.62s`, `Majed` AR `5.43s`) using `ggml-small.bin` (`465 MB`, MIT, SHA-256 `1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b`) and `ggml-silero-v5.1.2.bin` (MIT, SHA-256 `29940d98d42b91fbd05ce489f3ecf7c72f0a42f027e4875919a28fb4c04ea2cf`).

> [!NOTE]
> Short synthetic TTS accuracy is a controlled regression baseline only — it is **not** representative of natural conversational speech, overlapping speakers, accents, or noisy rooms.

#### Sustained 15-Minute Controlled Session (900.0 s, 225 × 4 s chunks, `whisper-small` Metal GPU + Silero VAD)
- **Wall-clock time:** `124.50 s` → **Overall RTF `0.138`** (`7.2×` faster than real time)
- **Chunk latency:** `mean = 774 ms`, `p50 = 747 ms`, `p95 = 974 ms`, `max = 1257 ms` (per-chunk RTF `mean = 0.197`, `max = 0.664`)
- **Dropped chunks / backlog:** `0` dropped, `0` max backlog (`160` speech segments emitted & pushed; Silero VAD filtered silent inter-phrase chunks)
- **Host Python RSS memory growth:** `28.4 MB → 29.0 MB` (**`+0.6 MB`** over 15 minutes; `whisper-cli` transient RSS `~858 MB` released after each chunk)

| Engine / Mode | Lang | Audio Dur | Total Latency | RTF | Peak RSS | Normalized WER | Notes |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **whisper-small (Metal GPU + Silero VAD)** | EN | 7.53 s | **0.95 s** | **0.126** (7.9× RT) | 858 MB | **0.0%** | Exact transcript |
| **whisper-small (Metal GPU + Silero VAD)** | DE | 5.62 s | **0.87 s** | **0.155** (6.5× RT) | 858 MB | 26.7%* | *Semantic accuracy 93.3% (`schützt`/`Gespräche` umlauts exact; proper noun `LOY Studio` → `Leustudio`) |
| **whisper-small (Metal GPU + Silero VAD)** | AR | 5.43 s | **0.88 s** | **0.163** (6.1× RT) | 861 MB | 22.2%* | *Exact Arabic phrase (`استوديولوي` spacing) |
| **whisper-small (Metal GPU, no VAD)** | EN / DE / AR | 5.4–7.5 s | 0.81–1.44 s | 0.144–0.192 | 806–855 MB | 0.0–26.7% | Slightly slower on EN than Metal+VAD |
| **whisper-small (CPU-only `-ng`)** | EN / DE / AR | 5.4–7.5 s | 5.77–8.14 s | **0.766–1.499** | 767–857 MB | 0.0–26.7% | Too slow for real-time DE/AR on CPU alone (6–9× slower than Metal) |

### B. Samsung Galaxy Z Flip5 (ARM64 8 GB RAM, Sherpa-ONNX v2.0.3, 4 CPU Threads) — Previously Measured Baseline
The table below comes from the **previous** `OnDeviceBenchmarkTest` run (`docs/intelligence/02-mobile-feasibility-and-benchmarks.md`), NOT re-measured during P6A (reused as the existing Android baseline; short synthetic fixtures are not representative of natural conversation):

| Model | License | Disk Size | Load Time | Avg RTF | EN WER | DE WER | AR WER | Peak PSS |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **NVIDIA Parakeet TDT 0.6B v3 (INT8)** | CC-BY-4.0 | 639 MB | ~9.8 s | **0.265** (3.8× RT) | **0.0%** | **13.3%** | N/A (EU only) | ~880 MB |
| **Meta Omnilingual 300M CTC (INT8)** | Apache-2.0 | 349 MB | ~4.2 s | **0.582** (1.7× RT) | 35.3% | **13.3%** | **30.8%** | ~560 MB |
| **Whisper Base (INT8)** | MIT | 160 MB | ~1.7 s | **0.280** (3.6× RT) | Low | Moderate | High | ~445 MB |
| **Whisper Tiny (INT8)** | MIT | 103 MB | ~1.5 s | **0.140** (7.1× RT) | Moderate | Basic | High | ~315 MB |

### C. Samsung Galaxy A17 (`SM-A175F`)
- **Status:** Hardware not connected during this pass (tracked in `release-blockers.md`). Planned default: `Whisper Tiny/Base (INT8)` (`103–160 MB`, `~315–445 MB` PSS) pending physical measurement.

---

## 2. Evidence-Based Device Defaults & Offload Evaluation
- **MacBook Pro M1 Pro Default:** `whisper-small` (`whisper.cpp` Metal GPU + Silero VAD, MIT) — **RTF `0.126–0.163`**, full EN/DE/AR coverage, zero extra download needed.
- **Galaxy Z Flip5 Defaults:**
  - **EN / DE:** `parakeet-tdt-v3` (RTF `0.265`, 0.0% EN / 13.3% DE WER, native punctuation).
  - **Arabic / Multilingual:** `omnilingual-300m` (RTF `0.582`, EN/DE/AR).
  - **Battery-Saver:** `whisper-base` (RTF `0.28`, ~445 MB PSS).
- **Flip5 Offload Assessment:** Because M1 Pro Metal GPU runs `whisper-small` at **RTF `0.126–0.163`** (2×–4× faster than Flip5 CPU with zero phone battery/thermal drain), **Mac (`mac_metal`)** is the default processor for Mac audio/files, while **Flip5 (`android_local`)** remains selectable as an independent on-device processor with zero raw audio transmitted over LAN.

---

## 3. Audio Sources, Transcription Modes, & OS-Restriction Boundaries

- **Mac transcription architecture (`LocalAudioIntelligenceEngine`):** **Chunk-based** (`4.0 s` PCM16 segments decoded via `whisper-cli` Metal GPU + Silero VAD), NOT continuous token-by-token streaming.
- **Android transcription architecture (`LiveTranscriptionController`):** **Continuous VAD-segmented streaming** (`AudioRecord` → `AudioRingBuffer` → `Silero VAD v5` → `Sherpa-ONNX` live partials + finals).

| Source | Implementation Status | Consent & OS Boundary |
| :--- | :---: | :--- |
| **Mac Microphone (`mac_mic`)** | **Implemented (Chunk-Based, 4s)** | AVFoundation via `ffmpeg`; requires macOS Mic permission + explicit `consent=true`. |
| **Imported Local Audio File (`local_file`)** | **Implemented (Chunk-Based, 4s)** | Local WAV/MP3/M4A/FLAC/OGG decoded in ephemeral temp dir; unlinked immediately after decode. |
| **Mac System Audio (`mac_system_audio`)** | **Unsupported / OS-Restricted** | Not implemented in P6A. Requires explicit macOS Screen & System Audio Recording permission (ScreenCaptureKit) or user-installed virtual loopback; never bypassed. |
| **Android Microphone (`android_mic`)** | **Implemented (On-Device Streaming)** | Captured & transcribed locally on Android via Sherpa-ONNX. Phone-call audio is OS-restricted on Android and never bypassed. |
