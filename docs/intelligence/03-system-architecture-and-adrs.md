# 03 — System Architecture, ADRs, Audio Restrictions & Multi-Display UX

## 1. End-to-End Processing & Sync Pipeline

```mermaid
flowchart TD
    MIC["Android AudioRecord (16 kHz Mono PCM16)<br/>VOICE_RECOGNITION / BT SCO & BLE Audio"]
    RB["AudioRingBuffer<br/>(Thread-Safe Float32, Dropped-Frame Counter)"]
    VAD["Silero VAD v5 (Sherpa-ONNX C++)<br/>512-Sample / 32 ms Frames"]
    WIN["Hybrid Streaming Window<br/>Partial (1.0–1.5s) + Final (VAD Endpoint)"]
    ASR["SherpaWhisperEngine<br/>(ONNX Runtime C++ / ARM64 NEON)"]
    POST["TranscriptPostProcessor<br/>(Hallucination Filter, Dedup, RTL Detect)"]
    CTL["LiveTranscriptionController<br/>+ LiveCaptionsForegroundService"]
    LOCAL["Mobile Portrait &<br/>Landscape / StandBy UI"]
    SYNC["Desk OS WebSocket (/api/desk/ws)<br/>type: ai.transcription (Opt-In Only)"]
    TV["Browser / TV Display<br/>(#captionsOverlay, S/M/L/XL, RTL)"]
    LED["64x64 LED Matrix<br/>(Listening / Status Indicator Only)"]

    MIC --> RB --> VAD --> WIN --> ASR --> POST --> CTL
    CTL --> LOCAL
    CTL -. "Only when user enables LAN Sync" .-> SYNC
    SYNC -. "Only to authorized displays" .-> TV
    CTL -. "Optional compact status" .-> LED
```

---

## 2. Architecture Decision Records (ADRs)

| ID | Decision | Rationale & Consequences |
|---|---|---|
| **ADR-001** | **Dedicated `:intelligence` Gradle library module** (`io.github.wahdanz.intelligence`) inside `mobile/android/` | Avoids creating a second app while decoupling native AI inference from `:desk` Compose UI and `:app` Capacitor shell. Both modules can depend on `:intelligence`. |
| **ADR-002** | **Sherpa-ONNX v2.0.3 as unified native runtime** (fetched at build time with SHA-256 verification, never committed to Git) | Bundles ONNX Runtime C++ + JNI + Silero VAD + Whisper + future Qwen3-ASR / speaker diarization in one Apache-2.0 AAR. Zero custom NDK glue to maintain for MVP. |
| **ADR-003** | **On-demand model downloads with SHA-256 verification** (never bundled in APK) | Keeps the LOY Studio APK small. Users pick `whisper-tiny` (103 MB), `whisper-base` (160 MB), `whisper-small` (375 MB), or `whisper-turbo` (1.04 GB) based on storage/accuracy needs. Resumable `.part` downloads + `StatFs` space pre-check. |
| **ADR-004** | **VAD-driven Hybrid Streaming over Whisper** | Whisper is non-streaming by design; Silero VAD eliminates silence hallucinations and segments utterances cleanly, while periodic snapshots of in-progress speech produce partial captions every ~1.0–1.5 s. |
| **ADR-005** | **CPU (ARM64 NEON) baseline; NPU/QNN deferred behind `InferenceBackend` interface** | Device probes confirmed `libQnnHtp.so` is not preinstalled in `/vendor/lib64`, while CPU already achieves RTF 0.14–0.28. QNN can be added in Phase 4 without touching UI or sync. |
| **ADR-006** | **Privacy-first opt-in LAN sync (`ai.transcription`)** | Local sharing is **OFF by default** on the phone (`aiShareToNetwork = false`), and remote displays require explicit per-display authorization (`captions = true` on Mac/HostDesk). Text-only over authenticated WebSocket; zero raw audio retained; zero transcript text in Logcat. |

---

## 3. Android Audio Source Support & Platform Restrictions

| Audio Source | Priority | Status | Android Platform Restrictions & Implementation Notes |
|---|---|---|---|
| **Built-in microphone** | **P0** | **Implemented** | Uses `AudioRecord` with `MediaRecorder.AudioSource.VOICE_RECOGNITION` (16 kHz mono PCM16). Requires runtime `RECORD_AUDIO` permission and `FOREGROUND_SERVICE_MICROPHONE` (Android 14+ requires starting the foreground service while the app is in the foreground / while-in-use). |
| **External Bluetooth microphone** | **P1** | **Implemented** | Uses `AudioManager.setCommunicationDevice()` + `AudioRecord.preferredDevice` on API 31+ (`TYPE_BLUETOOTH_SCO` / `TYPE_BLE_HEADSET`), with `startBluetoothSco()` fallback on API 26–30. SCO bandwidth is typically 8–16 kHz (mSBC/CVSD); BLE Audio supports 16 kHz+. |
| **Audio generated within LOY Studio** | **P1** | **Architectural hook** | Internal audio buffers can be fed directly into `AudioRingBuffer.write()` without opening `AudioRecord` or requesting `MediaProjection`. |
| **Android internal media playback capture** | **P2** | **Documented / Phase 3+** | Requires Android 10+ (API 29) `AudioPlaybackCaptureConfiguration` + user-consented `MediaProjection` dialog every session + `FOREGROUND_SERVICE_MEDIA_PROJECTION`. Only captures `USAGE_MEDIA`, `USAGE_GAME`, `USAGE_UNKNOWN`; apps targeting API 29+ can opt out via `android:allowAudioPlaybackCapture="false"` (DRM/streaming apps commonly block it). |
| **TV audio via phone microphone** | **P2** | **Works via P0** | Captured acoustically through built-in mic; best results with `whisper-small` and moderate distance. |
| **Phone & third-party VoIP calls** | **Research only** | **Not implemented (OS restricted)** | Android blocks third-party call audio capture: `VOICE_CALL` / `VOICE_DOWNLINK` require the privileged `CAPTURE_AUDIO_OUTPUT` system permission (not grantable to regular apps). Android 10+ concurrent capture policy silences background apps when a VoIP/phone call holds the microphone. LOY Intelligence **will never bypass OS security restrictions**. |

---

## 4. Multi-Display Live Captions UX

All views follow LOY Studio's **Track 01** design tokens (`#050507` OLED dark, warm paper light, `#070000` Red Night, semantic hues `#57D7A1` ok / `#66B9F1` accent / `#FA574F` live/danger / `#EFB066` warn):

1. **Mobile Portrait (`LiveCaptionsScreen` — Portrait)**:
   - Explicit top privacy status pill (`On-Device · Mic Active · Whisper Base`).
   - Quick language chips (`Auto`, `English`, `Deutsch`, `العربية`), `LAN Sync` toggle, optional `BT Mic` toggle.
   - Scrollable conversation history with auto-scroll, italicized live partial caption, automatic RTL alignment for Arabic, audio activity bar, live telemetry strip (`Backend · Load · RTF · RAM · Thermal`), and Start / Pause / Stop / Clear controls.
2. **Mobile Landscape / Desk Standby (`LiveCaptionsScreen` — Landscape)**:
   - OLED-friendly dark canvas with large 32sp current sentence focus, dimmed 20sp previous 2 sentences, minimal floating controls, and automatic RTL alignment.
3. **TV / Large Browser Display (`app/static/display.js` + `display.css`)**:
   - Glassmorphic `#captionsOverlay` supporting **Bottom**, **Top**, and **Full-screen** modes + **S / M / L / XL** font sizes (persisted in `localStorage`) + automatic RTL for Arabic. Automatically available on both Mac-hosted and Phone-hosted Desk OS.
4. **64×64 LED Matrix (Constraint-Respecting Design)**:
   - Never renders full sentences on 64×64 pixels. Reserved for compact ambient status only (e.g., listening pulse icon, short 1–2 word status such as `LIVE` / `MIC ON`, or recording duration via existing Slot 3 alert mechanism when explicitly enabled).

---

## 5. Privacy & Security Controls

- **Local-first default**: Zero cloud calls during transcription; works in Airplane Mode once a model is downloaded.
- **Explicit microphone consent**: Runtime `RECORD_AUDIO` prompt + visible ongoing foreground notification with one-tap **Stop** action.
- **No raw audio retention**: PCM frames exist strictly in the 20-second volatile `AudioRingBuffer` and are overwritten immediately.
- **No transcript leakage in logs**: `LiveTranscriptionController`, `DeskOS.handle_transcription`, and `HostDesk.handleTranscription` never log transcript text.
- **Authenticated & authorized LAN sync**: Reuses Desk OS 32-byte display tokens (stored as SHA-256 hashes on the hub) plus dual opt-in (phone `aiShareToNetwork` toggle + per-display `captions` authorization on the hub).
