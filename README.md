# LOY Studio — Your desk. Reimagined.

Turn your Mac, Android phones, and a 64×64 LED pixel display into a unified, local-first intelligent desk — no cloud account, no subscription, and no telemetry.

<p align="center">
  <img src="docs/screenshots/desktop_home.png" alt="LOY Studio Mac Desktop" width="820" />
</p>

<p align="center">
  <a href="https://github.com/WahdanZ/loy-studio/releases"><strong>Download Latest Release</strong></a> ·
  <a href="https://github.com/WahdanZ/loy-studio/releases/tag/v5.0.0-rc.2"><strong>v5.0.0 RC2 Pre-Release</strong></a> ·
  <a href="docs/"><strong>Documentation</strong></a>
</p>

---

## One Desk, Four Surfaces

### Mac Desktop Studio
A local-first desktop app and menu-bar companion that coordinates your desk. Switch desk scenes automatically based on your active app or calendar, manage your 64×64 LED display, monitor developer workflows, and pair mobile surfaces over encrypted local Wi-Fi.

### Android Smart StandBy
Repurpose a charging Android phone into an always-on ambient desk clock and status display. Shows live time, focus modes, active build progress, calendar countdowns, and curated notifications with automatic dimming and night colors.

### Adaptive Control Deck
Turn a secondary phone into a tactile, app-aware control deck and adaptive touch bar. Surfaces context-relevant actions, scene switches, media controls, and workspace shortcuts — all authorized locally by your Mac.

### Premium 64×64 Pixel Display
Drive compatible 64×64 Bluetooth LE pixel frames with a curated collection of clocks, ambient animations, focus badges, build indicators, and custom pixel art. Transient notifications and build alerts automatically restore your selected display mode when done.

<p align="center">
  <img src="gifs/09_mode_deep_focus.gif" alt="Deep Focus" width="88" />
  <img src="gifs/10_mode_coding.gif" alt="Coding" width="88" />
  <img src="gifs/11_mode_on_air_meeting.gif" alt="On Air" width="88" />
  <img src="gifs/27_mode_ship_it.gif" alt="Ship It" width="88" />
  <img src="gifs/42_synthwave_highway.gif" alt="Synthwave" width="88" />
  <img src="gifs/46_northern_lights.gif" alt="Northern Lights" width="88" />
</p>

### Developer Workspace
Connect your local repositories and build tools with explicit workspace approval. Track live build status, test runs, and command execution on your desk surfaces without exposing shell access to untrusted devices.

### Optional Local Intelligence
Opt-in local audio transcription, meeting notes, and a contextual desk assistant powered by on-device speech models and local Ollama models. Disabled by default and never sent to external cloud APIs.

---

## Privacy-First Architecture

- **Local network only:** Devices pair over your local Wi-Fi using mutual TLS and short-lived device certificates.
- **No cloud accounts or telemetry:** Your desk state, notifications, and optional transcripts stay on your devices.
- **Explicit authorization:** Sensitive actions, workspace commands, and device pairing require explicit local approval and can be revoked per device at any time.

---

## Quick Start

### 1. macOS Desktop App
1. Download `LOY-Studio-macOS-arm64.zip` from [GitHub Releases](https://github.com/WahdanZ/loy-studio/releases).
2. Unzip and move **LOY Studio.app** to `/Applications`.
3. Because release candidates are currently ad-hoc signed, right-click **LOY Studio.app** → **Open** on first launch (or remove quarantine via `xattr -cr "/Applications/LOY Studio.app"`).
4. Grant Bluetooth and Local Network permissions when prompted.

### 2. Android Companion (LOY Next)
1. Download **`LOY-Next-Android-arm64-v8a-debug.apk`** (recommended for modern 64-bit phones, ~45 MB) or **`LOY-Next-Android-universal-debug.apk`** (compatibility build) from [GitHub Releases](https://github.com/WahdanZ/loy-studio/releases).
2. Install the APK on your Android device (enable *Install unknown apps* if prompted).
3. Open **LOY Next**, scan the pairing QR code shown on your Mac, and approve the device on your Mac.

### 3. Run from Source (Optional)
```bash
git clone https://github.com/WahdanZ/loy-studio.git
cd loy-studio
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
./scripts/loy-next.sh
```

---

## Supported Hardware

| Surface | Support Status |
| :--- | :--- |
| **macOS (Apple Silicon)** | Primary desktop host (`LOY Studio.app` & source) |
| **Android 8.0+ (ARM64)** | Primary mobile companion (Smart StandBy, Control Deck, optional on-device transcription) |
| **64×64 BLE LED Display** | Supported for compatible LOY / iPixel-class 64×64 Bluetooth LE panels |
| **Windows (x64)** | Portable desktop build provided via CI; macOS-only integrations (Menu Bar, Apple Calendar, Active App) are not active on Windows |

---

## Experimental Features & Known Limitations

- **Pre-release signing:** Release candidate builds are unsigned/ad-hoc signed on macOS and debug-signed on Android. Signed/notarized builds are planned for the stable v5.0.0 release.
- **Optional local intelligence:** Local transcription, meeting intelligence, and the contextual desk assistant are opt-in and require local model setup (Sherpa-ONNX / local Ollama).
- **Hardware validation in progress:** Final physical-hardware verification on a secondary dedicated StandBy phone and a powered physical 64×64 LED panel is ongoing before promoting v5.0.0 to stable.
- **Planned future surfaces:** Dedicated TV and E-Ink display modes are not included in v5.0.0.

---

## Documentation

Detailed architecture notes, setup guides, and technical references live in [`docs/`](docs/):

- [Desk OS Overview](docs/desk-os.md)
- [Release Readiness & Review Notes](docs/next-generation/post-release-code-review.md)
- [UX & Design Notes](docs/adr-001-ux-redesign.md)
