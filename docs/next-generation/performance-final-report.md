# LOY Studio `v5.0.0-rc.1` — Consolidated Performance & Reliability Report

All measurements below distinguish **measured local Mac/hardware telemetry** from **estimated or pending physical-device telemetry**.

## 1. Measured MacBook M1 Pro (16 GB RAM) Performance

| Subsystem | Measured Metric | Source / Evidence |
| :--- | :--- | :--- |
| **P3A Notification Ingest → WSS** | `1.257 ms` mean / `2.111 ms` p95 | `reviews/pr-3a-review.md` |
| **P2C Real `flutter test --machine`** | `3.92 ms` dispatch, `2.6–2.8 s` total (`All 2 tests passed`) | `evidence/p6c/p6c_live_demo_and_benchmarks.json` |
| **P6A Sustained 15-Min Transcription (`whisper-cli` v1.9.5 Metal, `ggml-small.bin`)** | `RTF 0.138`, `0` dropped segments, `+0.6 MB` RSS growth | `reviews/pr-6a-review.md` |
| **P6B Local Ollama (`llama3.2:latest`, 2.0 GB, 100% Metal GPU)** | `~40 tok/s`, `2.3 GB` VRAM, bounded `asyncio.Semaphore(1)` shared with P6C | `local-model-benchmarks.md` |
| **P6C Deterministic Intent Resolution (EN/DE/AR-EG)** | `0–1 ms` engine (`1.58–7.22 ms` loopback HTTPS RTT) | `evidence/p6c/p6c_live_demo_and_benchmarks.json` |
| **P6C Local LLM Intent Resolution (`llama3.2:latest`)** | `691–991 ms` warm (`5,444 ms` cold model load), `15 s` timeout guard | `evidence/p6c/p6c_live_demo_and_benchmarks.json` |
| **Experimental Native Touch Bar Helper (`loy_touchbar_bridge`)** | `0.5%` CPU, `16.4 MB` RSS (`0.1%` RAM), `0 KB/s` idle | `device-validation.md` |
| **P7 64×64 Pixel Display GIF Payloads (37 Modes)** | Avg `1,088 B`, Max `4,611 B` (estimated `~0.57–2.43 s` at 1.9 KB/s BLE — **not yet measured on physical panel**) | `evidence/p7/gallery_manifest.json` |

## 2. Recovery & Fault Tolerance Verified
- **Host Restart & Cold Android Restart:** Verified on physical Flip5 (`reconnected_after_cold_restart: true`, persisted Deck Studio layout restored).
- **Interrupted BLE Transfers & Reconnect:** `PixelDisplayOrchestrator` preserves failed retry eligibility (no dedup-hash poisoning) and immediately restores desired mode on `on_hardware_reconnected()`.
- **Missing Local Models / Offline Ollama:** P6A/P6B/P6C degrade gracefully (deterministic-only assistant, explicit unavailable status, zero cloud fallback).
- **LLM Contention Across P6B & P6C:** Both pipelines share a single `asyncio.Semaphore(1)` so concurrent meeting summarization and assistant queries never oversubscribe Apple Silicon RAM/GPU.

## 3. Pending Physical Hardware Performance Measurements (Open Blockers)
- **Physical 64×64 BLE Throughput, Reconnect & Soak:** Pending physical LED panel (**RB-02**).
- **Physical Galaxy A17 & Flip5 Long-Running Battery/Thermal/Frame-Timing Soak:** Pending physical devices (**RB-01**, **RB-03**). Debug emulator measurements are explicitly NOT claimed as production hardware performance.
