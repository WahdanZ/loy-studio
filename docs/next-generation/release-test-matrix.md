# LOY Studio `v5.0.0-rc.1` — Final Release Test Matrix

| Suite / Area | Command / Scope | Result | Notes |
| :--- | :--- | :---: | :--- |
| **Python Full Regression Suite** | `.venv/bin/python -m pytest -q` (P0–P8, security, TLS, events, context, dev, notifications, deck studio, audio, meeting, assistant, pixel, migration, RB-07) | **197 passed, 0 failed** | Covers all P1–P8 modules + legacy DeskOS/BLE/Calendar/Transit tests |
| **Desktop JS Syntax Validation** | `node --check app/static/*.js` (13 files) | **13/13 passed** | Includes `deck_studio.js`, `audio_intelligence.js`, `assistant.js`, `pixel_studio_next.js` |
| **Android `:app` Stable (`prod`)** | `./gradlew :app:testProdDebugUnitTest` | **BUILD SUCCESSFUL** | Includes `AlertRendererTest > framesMatchTheMac` (untouched golden JSON) |
| **Android `:app` Next (`nextgen`)** | `./gradlew :app:testNextgenDebugUnitTest` | **BUILD SUCCESSFUL** | Includes `AlertRendererTest > framesMatchTheMac` (untouched golden JSON) |
| **Android `:desk` Unit Tests** | `./gradlew :desk:testDebugUnitTest` | **BUILD SUCCESSFUL** | Includes `HubClientPairingPolicyTest`, `DisplayRoleAndLayoutTest`, `SyncedDeckLayoutTest` |
| **Android `:intelligence` Unit Tests** | `./gradlew :intelligence:testDebugUnitTest` | **BUILD SUCCESSFUL** | Sherpa-ONNX & VAD tests |
| **Android Nextgen RC APK Build** | `./gradlew :app:assembleNextgenDebug` | **BUILD SUCCESSFUL** | Packaged to `dist/v5.0.0-rc.1/loy-next-5.0.0-rc.1-android-debug.apk` |
| **Cross-Platform Golden Rendering** | `git diff mobile/test/fixtures/alerts_golden.json` + `AlertRendererTest` | **Passed (Unmodified Golden)** | RB-04 resolved across both `prod` and `nextgen` |
| **Migration & Rollback** | `tests/test_p8_release_stabilization.py` | **Passed** | Verified synthetic v4.6 → v5.0 migration, token stripping, in-place refusal, and rollback |
| **Physical Flip5 Core P1–P5 + P6A** | `device-validation.md` (`2026-12-02`) | **Partial Pass** | Core TLS pairing, Deck Studio sync/rollback, Flutter tests, P6A captions verified; cert rotation, revocation, live source-dismiss, P6C overlay/PTT UI remain pending (**RB-03**) |
| **Physical Galaxy A17 (`SM-A175F`)** | Information Display E2E | **Pending (RB-01)** | Device not attached during P8 |
| **Physical 64×64 BLE LED Panel** | Live BLE upload, brightness, reconnect, soak | **Pending (RB-02)** | `BleTransport.scan(timeout=8.0)` found `0` devices |
