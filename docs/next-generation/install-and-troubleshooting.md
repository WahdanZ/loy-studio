# LOY Studio `v5.0.0-rc.1` — Installation, Signing & Troubleshooting Guide

## 1. Isolated Side-by-Side Installation (Preserves Stable `v4.6.0`)
- **macOS Host (`LOY Next`):**
  ```bash
  ./scripts/loy-next.sh             # Desktop window + HTTPS LAN hub on :18429
  ./scripts/loy-next.sh --headless  # Headless HTTPS LAN hub only
  ./scripts/loy-next.sh status      # Check daemon status
  ./scripts/loy-next.sh stop        # Clean shutdown (including optional helpers)
  ```
- **Android Companion (`io.github.wahdanz.loystudio.next`):**
  ```bash
  adb install -r dist/v5.0.0-rc.1/loy-next-5.0.0-rc.1-android-debug.apk
  ```
  Coexists side-by-side with stable `io.github.wahdanz.loystudio` using isolated preferences and Android Keystore alias (`loy_next_vault_aes256_v1`).

## 2. Production Signing & Notarization Requirements (Not Yet Executed for RC)
- **macOS Public Release:** Requires an Apple Developer ID Application certificate (`codesign --deep --options runtime`), hardened runtime entitlements, and Apple notarization (`xcrun notarytool submit` + `stapler staple`).
- **Android Public Release:** Requires a production release keystore (`signingConfigs.release`), Play App Signing / APK Signature Scheme v2/v3, and `assembleNextgenRelease` / `bundleNextgenRelease`.

## 3. Dependency & License Inventory (Key Runtime Components)
- **Python Hub:** `aiohttp` (Apache-2.0), `bleak` (MIT), `Pillow` (HPND/MIT-CMU), `cryptography` (Apache-2.0/BSD), `pywebview` (BSD-3-Clause), `zeroconf` (LGPL-2.1).
- **Optional Local AI:** `whisper.cpp` (MIT) + `ggml-small.bin` (MIT) + `silero-vad` (MIT); `Ollama` (MIT) + `llama3.2:latest` (Llama 3.2 Community License).
- **Android App:** Jetpack Compose / AndroidX (Apache-2.0), OkHttp (Apache-2.0), Sherpa-ONNX (Apache-2.0).

## 4. Troubleshooting
- **64×64 BLE Panel Not Found:** Power on the LED panel, disconnect any other phone/app holding a BLE GATT connection (the panel only advertises while disconnected), and verify macOS Bluetooth is ON.
- **Ollama Offline:** Contextual Assistant automatically degrades to `<1 ms` deterministic commands; start `ollama serve` on `127.0.0.1:11434` to re-enable local natural-language fallback and meeting notes.
- **TLS Pairing Failure:** LOY Next never silently downgrades HTTPS/WSS to HTTP; verify the Mac hub URL (`https://<LAN-IP>:18429`) and approve the SAS code on the Mac host.
