# LOY Studio Next-Generation — Revised Roadmap

- **Updated:** 2026-12-03
- **Policy:** Keep all `LOY_NEXTGEN_*` feature flags **OFF** by default in production until **P8 Release Stabilization** resolves all release-blocking gates. Do **NOT** begin P9 (TV) or P10 (E-Ink) before releasing LOY Next.

## Revised Development Sequence

| Order | Phase | Status | Branch / Commit |
| :-: | :--- | :---: | :--- |
| **1** | **P1–P5 Foundation, Notifications, Premium Multi-Display & Desktop Studio** | **Committed Locally** | `168241b` .. `aa38961` |
| **2** | **Hardware Integration Checkpoint (`LOY Next` on Flip5 + Mac)** | **Committed Locally** | `feat/nextgen-hw-validation` @ `e2d1411` |
| **3** | **P6A — Local Audio Intelligence** | **Committed Locally** | `feat/nextgen-p6-audio-intelligence` @ `623922c` |
| **4** | **P6B — Local Meeting Intelligence** | **Committed Locally** | `feat/nextgen-p6-meeting-intelligence` @ `77953c5` |
| **5** | **P6C — Contextual Desk Assistant** | **Committed Locally (AI Frozen)** | `feat/nextgen-p6-contextual-assistant` @ `85d7af3` |
| **6** | **P7 — Premium 64×64 Pixel Display Experience** | **Committed Locally** | `feat/nextgen-p7-premium-pixel-display` @ `eca35c6` |
| **7** | **P8 — Release Stabilization (`v5.0.0-rc.1`)** | **RC Built (Uncommitted, Awaiting Approval)** | `feat/nextgen-p8-release-stabilization` |
| **8** | **Release LOY Next (`v5.0.0`)** | **NO-GO until RB-01, RB-02, RB-03 & Signing Clear** | Post-hardware sign-off |
| **9** | **P9 — Dedicated TV Experience** | **Deferred (Post-Release)** | Not started |
| **10** | **P10 — E-Ink Experience** | **Deferred (Post-Release)** | Not started |
