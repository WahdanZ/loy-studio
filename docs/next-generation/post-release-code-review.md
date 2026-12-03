# LOY Studio — Independent Post-Release Code Review & `v5.0.0-rc.2` Plan

- **Baseline Reviewed:** `bde25dd` / `main @ 195e200` (after RC1 `v5.0.0-rc.1` @ `006de37`)
- **Published RC1 Tag/Assets:** Preserved completely untouched (zero silent tag/asset mutation).
- **Root `README.md`:** Left untouched in these PRs to avoid conflicting with open PR #9 (`docs: remove root README`).

---

## 1. Focused Corrective PRs Delivered

| PR | Branch | Scope |
| :-: | :--- | :--- |
| **#10** *(merged `195e200`)* | `fix/ci-all-green` | Fixed Android flavor APK paths in CI (`app-prod-debug.apk`, `app-nextgen-debug.apk`) and Linux nanosecond TTL race (`expires_at - issued_at > 15.0s`) in P2C/P5 tests. |
| **#11** | `fix/ci-flavor-app-tests` | Explicitly runs `:app:testProdDebugUnitTest` and `:app:testNextgenDebugUnitTest` (covering `AlertRendererTest > framesMatchTheMac` in both variants) and explicit `assembleProdDebug` + `assembleNextgenDebug` in GitHub Actions CI. |
| **#12** | `fix/safe-migration-rollback` | Hardens `app/migration.py`: resets migrated workspace execution trust (`trusted=False`, `requiresReapproval=True`), strips persisted executable hashes, rejects overlapping/nested paths and symlinks, stages atomic swaps before replacing target data, validates backup integrity, and adds regression tests for interrupted copies & corrupted backups. |
| **#13** | `feat/release-config-and-versioning` | Adds canonical root `VERSION` (`5.0.0-rc.2`) read by Python (`app/release_config.py`, `app/server.py`) and Android (`mobile/android/app/build.gradle`); integrates `apply_release_profile_to_env()` into `desktop_app.py` and `app/server.py` startup with fail-closed security/TLS dependency enforcement; replaces 12 duplicated flag exports in `scripts/loy-next.sh`. |
| **#14** | `fix/pixel-orchestrator-state-machine` | Hardens `PixelDisplayOrchestrator`: explicitly separates `desired_state`, `rendered_state`, and `confirmed_hardware_state`; serializes concurrent BLE uploads with `asyncio.Lock`; computes canonical pre-render keys to skip redundant GIF encoding; ensures failed uploads never advance confirmed hardware state. |

---

## 2. 147 MB (`140 MiB`) Android APK Size Analysis

Direct inspection of `dist/v5.0.0-rc.1/loy-next-5.0.0-rc.1-android-debug.apk`:

| Component | Compressed / Raw Size | % of APK | Notes |
| :--- | ---: | ---: | :--- |
| `lib/x86/` (`libonnxruntime.so` + `libsherpa-onnx-*`) | **38.73 MB** | 26.3% | 32-bit x86 emulator only (unused on physical phones) |
| `lib/x86_64/` (`libonnxruntime.so` + `libsherpa-onnx-*`) | **37.40 MB** | 25.4% | 64-bit x86 emulator only (unused on physical phones) |
| `lib/arm64-v8a/` (`libonnxruntime.so` + `libsherpa-onnx-*`) | **32.98 MB** | 22.4% | **Actual Galaxy Z Flip5 & Galaxy A17 ABI** |
| `lib/armeabi-v7a/` (`libonnxruntime.so` + `libsherpa-onnx-*`) | **23.13 MB** | 15.7% | Legacy 32-bit ARM |
| `classes*.dex` + `assets/public` + `resources.arsc` | **~12.5 MB** | 8.5% | Kotlin/Compose/Capacitor bytecode & web bundle |

### Recommended Size Reduction Without Breaking Local Transcription
1. **ABI-Specific Packaging (`splits.abi` for direct APK / Android App Bundle `.aab` for Play):**
   - Producing an `arm64-v8a`-only APK immediately drops size from **`147 MB` → `~45 MB`** (**~69% reduction**) while preserving 100% of Sherpa-ONNX local transcription on Flip5 and A17.
2. **R8 & Resource Shrinking (`minifyEnabled true`, `shrinkResources true` on `release` buildType):**
   - Expected additional `~4–6 MB` reduction on DEX/resources.
   - Mandatory ProGuard/R8 keep rules for local transcription:
     ```proguard
     -keep class com.k2fsa.sherpa.onnx.** { *; }
     -keep class ai.onnxruntime.** { *; }
     ```
   - Verify with an instrumented/device Sherpa-ONNX smoke test before enabling R8 on release builds.

---

## 3. Incremental Responsibility Extraction Plan (`app/server.py` & `app/desk_os.py`)

Both files have grown large (`server.py` ~6,200 lines; `desk_os.py` ~2,500 lines). Rather than a risky full rewrite, extract cohesive, independently testable modules incrementally after RC2:
1. **`app/routes/admin_intelligence.py` & `app/routes/admin_pixel.py`:** Move the `/api/desk/admin/audio/*`, `/api/desk/admin/assistant/*`, and `/api/desk/admin/pixel/*` HTTP handlers out of `app/server.py` into dedicated `web.RouteTableDef` modules registered in `create_app()`.
2. **`app/routes/admin_deck_dev.py`:** Move `/api/desk/admin/deck-studio/*`, `/api/desk/admin/dev/*`, and `/api/desk/admin/notifications/*` handlers into a separate route module.
3. **`app/lifecycle.py`:** Extract background task startup/shutdown (`reconnect_task`, `scheduler_task`, `smart_task`, `native_touchbar`, `dev_runner`, `audio_engine`) into a single `AppLifecycleManager` using typed `web.AppKey` keys (eliminating the 3 `NotAppKeyWarning` deprecation warnings and unifying shutdown cleanup).
4. **`app/desk/ws_handlers.py`:** Extract WebSocket message dispatch from `DeskOS` (`handle_assistant_*`, `handle_touchbar_*`, `handle_deck_layout_ack`, `handle_notification_*`) into a typed handler registry bound to `DeskOS` state.

---

## 4. Dependency Locking, Reproducibility & Signing Improvements

1. **Python Lockfile:** Generate a hash-pinned `requirements.lock` (`pip-compile --generate-hashes` or `uv pip compile`) and install with `pip install --require-hashes -r requirements.lock` in CI (`build-portable.yml`).
2. **Android Reproducibility:** Enable Gradle dependency verification (`gradle/verification-metadata.xml`) and build release artifacts from clean tag checkouts with deterministic timestamps (`SOURCE_DATE_EPOCH`).
3. **Signing & Checksums:** Add CI `SHA256SUMS.txt` generation + `shasum -a 256 -c SHA256SUMS.txt` verification step to `build-portable.yml`, and wire Apple Developer ID notarization + Android release keystore secrets strictly via GitHub Environments before stable `v5.0.0`.

---

## 5. Public README Recommendation (Non-Conflicting with PR #9)

Once PR #9 is resolved, maintain a concise, product-first root `README.md` (~120–160 lines) containing:
- Short product value proposition & 4–6 real hardware/desktop screenshots + P7 animated GIF strip.
- Supported hardware table (honestly distinguishing verified vs pending physical devices).
- Direct GitHub Releases download links + 5-line quick start (`./scripts/loy-next.sh` & `adb install`).
- Local-first privacy & security summary (TLS/WSS, zero cloud, backup exclusions).
- Clear "Experimental & Known Limitations" section (opt-in Native Touch Bar, open RB-01/RB-02/RB-03).
- Links into `docs/next-generation/` for all architecture, ADRs, benchmarks, migration, and security audits.

---

## 6. Proposed `v5.0.0-rc.2` Release Scope

After PRs #11, #12, #13, #14, and this PR merge with green CI:
- Tag `v5.0.0-rc.2` from `main` (preserving `v5.0.0-rc.1` and `v4.6.0` untouched).
- Include `arm64-v8a` split APK alongside universal debug APK (demonstrating the ~69% size reduction), macOS unsigned `.app` zip, source archive, and verified `SHA256SUMS.txt`.
- Remaining blockers before stable `v5.0.0`: physical Galaxy A17 (**RB-01**), physical 64×64 BLE LED P7 soak (**RB-02**), remaining Flip5 physical acceptance items (**RB-03**), Camera QR pairing scanner (**RB-06**), and production macOS notarization / Android release signing.
