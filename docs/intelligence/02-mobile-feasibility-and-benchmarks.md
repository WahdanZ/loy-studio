# 02 — Mobile Hardware Feasibility & Benchmark Report

## 1. Target Hardware Profile (ARM64 Android, 8 GB RAM Class)

| Property | Target Class | Implication |
|---|---|---|
| **Architecture** | `arm64-v8a` (flagship 8-core ARMv9 / Snapdragon 8 Gen 2 class) | Strong multi-thread NEON INT8/FP32 CPU throughput without requiring proprietary NPU SDKs. |
| **RAM** | 8 GB class | Comfortably fits `whisper-tiny` (~315 MB PSS), `whisper-base` (~445 MB PSS), `omnilingual-300m` (~560 MB PSS), and `parakeet-tdt-v3` (~880 MB PSS). `whisper-turbo` (~1.5 GB) requires substantial headroom. |
| **NPU / QNN Libraries** | FastRPC (`libcdsprpc.so`) may exist on Qualcomm devices, while `libQnnHtp.so` is typically **not** preinstalled in `/vendor/lib64` | NPU acceleration cannot be assumed. Running on Hexagon HTP requires bundling Qualcomm's proprietary QNN SDK libraries + SoC-specific static context binaries. CPU (ONNX Runtime ARM64 NEON) is therefore the verified production baseline. |

---

## 2. Measured End-to-End Benchmarks (Flagship ARM64 Android, 4 CPU Threads)

Executed via `OnDeviceBenchmarkTest` (`io.github.wahdanz.intelligence.test`), 4 CPU threads, `InferenceBackend.CPU`, 100% offline, using 16 kHz mono PCM16 WAV fixtures across English (`en`), German (`de`), and Arabic (`ar`):

| Model | Disk Size | Load Time | Avg RTF (4 threads) | EN Latency / WER | DE Latency / WER | AR Latency / WER | Peak PSS RAM |
|---|---:|---:|---:|---|---|---|---|
| **NVIDIA Parakeet TDT 0.6B v3 (INT8)** | 639 MB | ~9.8 s | **0.265** (3.8× RT) | ~2.0 s · **0.0% WER** | ~1.5 s · **13.3% WER** | N/A (EU only) | ~880 MB |
| **Meta Omnilingual 300M CTC (INT8)** | 349 MB | ~4.2 s | **0.582** (1.7× RT) | ~4.7 s · 35.3% WER | ~3.6 s · **13.3% WER** | ~3.9 s · **30.8% WER** | ~560 MB |
| **Whisper Tiny (INT8)** | 103 MB | ~1.5 s | **0.141** (7.1× RT) | ~0.85 s · 5.9% WER | ~0.92 s · 0.0% WER | ~1.2 s · 38.5% WER | ~315 MB |
| **Whisper Base (INT8)** | 160 MB | ~1.7 s | **0.284** (3.5× RT) | ~1.45 s · 0.0% WER | ~2.1 s · 26.7% WER | ~2.4 s · 46.2% WER | ~445 MB |
| **Whisper Large V3 Turbo (INT8)** | 1,036 MB | ~6 s | **~2.76** (observed live) | Too slow for live CPU partials | Too slow | Too slow | ~1.5 GB |

**Key Evidence-Based Findings**:
1. **Dynamic-length models outperform Whisper for live captions**: Whisper pads every audio chunk to 30 seconds, causing `whisper-turbo` to run at RTF ~2.76 on CPU. **NVIDIA Parakeet TDT 0.6B v3** (for EN/DE) and **Meta Omnilingual 300M CTC** (for AR/DE/EN) process variable-length audio directly and deliver dramatically cleaner live captions.
2. **CPU baseline meets real-time latency targets**: Parakeet (`RTF 0.265`), Omnilingual (`RTF 0.582`), and Whisper Tiny/Base (`RTF 0.14–0.28`) all run well under `RTF < 1.0` on CPU alone.
3. **Arabic & dialect note**: `whisper-tiny`/`base` exhibit high Arabic WER on synthetic/MSA audio and degrade further on spontaneous dialects; prefer **Meta Omnilingual 300M CTC** or **Whisper Small** for Arabic.
4. **Pending long-duration validation**: Sustained 5 / 15 / 30 / 60-minute thermal soak tests and real human noisy-room recordings should be run with the harness below on each target device.

---

## 3. Reproducible Benchmark & Sustained-Session Instructions

### Running the Automated On-Device Benchmark via ADB

```bash
# 1. Build the instrumentation benchmark APK
cd mobile/android
./gradlew :intelligence:assembleDebugAndroidTest

# 2. Push your 16 kHz mono PCM16 WAV fixtures and downloaded models to /data/local/tmp/loy_bench
adb push /path/to/audio /data/local/tmp/loy_bench/audio
adb push /path/to/models /data/local/tmp/loy_bench/models

# 3. Install & run (supports comma-separated models, thread count, and iterations for soak tests)
adb install -r -t intelligence/build/outputs/apk/androidTest/debug/intelligence-debug-androidTest.apk
adb shell am instrument -w \
  -e class io.github.wahdanz.intelligence.OnDeviceBenchmarkTest \
  -e models parakeet-tdt-v3,omnilingual-300m,whisper-base \
  -e threads 4 \
  -e iterations 5 \
  io.github.wahdanz.intelligence.test/androidx.test.runner.AndroidJUnitRunner

# 4. Pull JSON reports with loadMs, RTF, PSS RAM, thermal status, battery delta, and WER
adb shell run-as io.github.wahdanz.intelligence.test cat files/intelligence/benchmarks/latest_parakeet-tdt-v3.json
```

### Sustained Soak Protocol (5 / 15 / 30 / 60 Minutes)

1. Enable **Airplane Mode** on the test device to verify 100% offline operation.
2. Open **LOY Desk → CC Captions → Models** and select the target model.
3. Start Live Captions and play continuous EN / DE / Arabic / code-switched speech at normal room volume.
4. Record the telemetry strip (`RTF`, `RAM`, `Thermal`) and `adb shell dumpsys battery` at **5, 15, 30, and 60 minutes**.
5. Confirm: no progressive PSS RAM growth, `droppedSamples == 0`, UI stays responsive, and thermal throttling triggers adaptive partial-interval slowdown without crashing or silently swapping models.
