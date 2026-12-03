# Native Apple Touch Bar Mirroring — Feasibility Study (`MacBookPro18,3` / `macOS 26.0`)

- **Date:** 2026-12-02
- **Target Hardware:** `MacBookPro18,3` (14-inch MacBook Pro, Apple M1 Pro — no physical Touch Bar)
- **OS & Toolchain:** `macOS 26.0` (`Build 25A354`), `Xcode 26.3` (`Build 17C529`), **SIP Enabled** (`System Integrity Protection status: enabled`)
- **Related ADR:** [ADR-003-touchbar-semantic-first.md](../adrs/ADR-003-touchbar-semantic-first.md)

---

## 1. Exact Commands & Observed Results

```bash
sysctl -n hw.model && sw_vers && xcodebuild -version && csrutil status
# MacBookPro18,3
# ProductName:    macOS / ProductVersion: 26.0 / BuildVersion: 25A354
# Xcode 26.3 / Build version 17C529
# System Integrity Protection status: enabled.

ls -la /System/Library/PrivateFrameworks/DFRFoundation.framework
# Present (private Apple framework)

pgrep -lf "TouchBar|ControlStrip|DFR"
# '' (empty — neither TouchBarServer nor ControlStrip is running on MacBookPro18,3)

.venv/bin/python -c '
import ctypes
dfr = ctypes.CDLL("/System/Library/PrivateFrameworks/DFRFoundation.framework/DFRFoundation")
for s in ("DFRDisplayStreamCreate", "DFRGetScreenSize", "DFRSetStatus", "DFRElementSetControlStripPresenceForIdentifier"):
    print(s, hasattr(dfr, s))
'
# DFRDisplayStreamCreate: True
# DFRGetScreenSize: True
# DFRSetStatus: True
# DFRElementSetControlStripPresenceForIdentifier: True
```

---

## 2. Feasibility Analysis

| Dimension | Observation & Evidence | Impact |
| :--- | :--- | :--- |
| **Virtual Touch Bar Availability** | On `MacBookPro18,3` (no physical Touch Bar), `TouchBarServer` and `ControlStrip` are not running by default. No public macOS API exists to activate a virtual Touch Bar stream or mirror another app's `NSTouchBar`. | Cannot render cross-app native Touch Bar pixels via public APIs. |
| **Private Framework (`DFRFoundation`)** | Symbols (`DFRDisplayStreamCreate`, `DFRSetStatus`, `DFRGetScreenSize`) exist only in `/System/Library/PrivateFrameworks/DFRFoundation.framework`. Calling them requires private SPIs, undocumented struct layouts, and private entitlements/Mach services (`TouchBarServer`). | Violates LOY Studio security invariants (no private Apple frameworks in production, no SIP disabling, breaks notarization & Hardened Runtime). |
| **App Ecosystem Adoption** | Apple discontinued Touch Bar Macs; many modern macOS 26 apps (including Electron/VS Code, web browsers, and newer SwiftUI apps) expose minimal or zero `NSTouchBar` items. | Even if mirroring worked, high-value developer workflows (Android Studio / Flutter, VS Code, meetings) would remain sparse. |
| **Existing OSS Projects** | `sindresorhus/touch-bar-simulator` (MIT, archived/discontinued) and `bikkelNL/TouchBarServer` relied on `DFRFoundation` private SPIs and synthetic touch injection (`DFRDisplayStreamCreate` + `IOHIDEvent`), which are unmaintained and fragile across macOS major releases. | High maintenance burden, brittle across OS updates, incompatible with SIP/Hardened Runtime guarantees. |

---

## 3. Conclusion & Architectural Decision

- **Verdict:** **Negative for production native pixel mirroring.** Do **not** integrate `DFRFoundation.framework` or any private Apple SPI into production LOY Studio, and do **not** disable SIP or install unsupported system modifications.
- **Production Architecture:** Proceed with the **Semantic-First Adaptive Touch Bar** (ADR-003):
  - Event-driven `NSWorkspace` foreground bundle observation (verified available via PyObjC `AppKit.NSWorkspaceDidActivateApplicationNotification`).
  - Public `ApplicationServices.framework` Accessibility permission check (`AXIsProcessTrusted` verified via stdlib `ctypes`, cleanly returning `False` when ungranted).
  - Curated application profiles, composable semantic action providers, strict `context_revision` stale-command rejection, and native Track 01 Kotlin Compose UI on Android.
- **Optional Experiment Slot:** Keep `OptionalNativeTouchBarProvider` strictly isolated behind `LOY_EXP_TOUCHBAR_MIRROR=0` (reporting `available: False`, reason `"Not supported on non-Touch-Bar Macs without private SPIs"`), completely independent of the semantic Adaptive Touch Bar.
