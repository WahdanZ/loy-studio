# LOY Intelligence — On-Device Local AI & Live Captions

**LOY Intelligence** (`mobile/android/intelligence/`, namespace `io.github.wahdanz.intelligence`) is a reusable, privacy-first local AI subsystem integrated directly into the LOY Studio Android application (`io.github.wahdanz.loystudio`).

Its first production capability is **Live Captions**: continuous, 100% offline speech-to-text transcription in **English, German, and Arabic** running natively on ARM64 Android hardware with optional, explicitly authorized real-time synchronization across connected LOY displays over Desk OS (`/api/desk/ws`).

## Documentation Index

| Document | Scope |
|---|---|
| [01-architecture-assessment-and-engine-comparison.md](./01-architecture-assessment-and-engine-comparison.md) | Existing LOY Studio architecture audit, AI engine & model matrix, licensing, and evidence-based selection of **Sherpa-ONNX v2.0.3 + Silero VAD** (Whisper, Parakeet TDT v3, Omnilingual CTC). |
| [02-mobile-feasibility-and-benchmarks.md](./02-mobile-feasibility-and-benchmarks.md) | Hardware feasibility on flagship ARM64 Android (8 GB RAM class), measured on-device benchmarks, and reproducible ADB & sustained-session test instructions. |
| [03-system-architecture-and-adrs.md](./03-system-architecture-and-adrs.md) | End-to-end architecture diagrams, ADRs (001–006), Android audio source restrictions matrix, privacy/security guarantees, and Live Captions multi-display UX (Portrait, Landscape/StandBy, TV/Browser, 64×64 LED). |
| [04-roadmap-and-limitations.md](./04-roadmap-and-limitations.md) | Implementation phase status (Phase 0–5), verified limitations, and future local AI roadmap (translation, voice commands, diarization, local LLM). |

## Quick Verification Summary (ARM64 Android, 8 GB RAM Class)

- **Engine**: Sherpa-ONNX v2.0.3 (`Apache-2.0`, native C++ ONNX Runtime via JNI, 4 CPU threads, 100% offline).
- **NVIDIA Parakeet TDT 0.6B v3 (INT8, 639 MB)**: Avg RTF **`0.265`** (3.8× faster than real time), peak PSS **`~880 MB`** — best accuracy & native punctuation for English/German.
- **Meta Omnilingual 300M CTC (INT8, 349 MB)**: Avg RTF **`0.582`** (1.7× faster than real time), peak PSS **`~560 MB`** — fast all-in-one for Arabic, German, and English.
- **Whisper Tiny / Base (INT8, 103–160 MB)**: Load `~1.5–1.7 s`, avg RTF **`0.14–0.28`**, peak PSS **`~315–445 MB`**.
