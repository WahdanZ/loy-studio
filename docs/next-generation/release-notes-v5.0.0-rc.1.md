# LOY Studio `v5.0.0-rc.1` — Release Notes (Release Candidate)

> **Status:** Internal Release Candidate (`v5.0.0-rc.1`). Not yet approved for public general release pending physical Galaxy A17, Galaxy Z Flip5 final acceptance, and 64×64 BLE LED hardware validation (**RB-01, RB-02, RB-03**).

## Highlights (P1–P7)
- **Security Core & Pinned TLS/WSS (P1):** SPKI-bound TLS SAS pairing (zero silent HTTP downgrade), per-device least-privilege capability scopes, command idempotency with replay protection, hardened loopback desktop WebView listener, and Android Keystore vault with backup exclusions (**RB-07 resolved**).
- **Unified Event Timeline, Context Engine & Developer Workspace (P2):** SQLite durable timeline, native macOS `NSWorkspace` foreground tracking, Adaptive Touch Bar 2.0, and trusted local Flutter test execution (`flutter test --machine`).
- **Unified Notification Center (P3):** Privacy-safe Android notification bridging with distinct `Ack`, `Dismiss in LOY`, and confirmed `Dismiss on Phone` lifecycles, quiet hours, and `room_safe` isolation.
- **Premium Multi-Display Experience & Visual Deck Studio (P4–P5):** Unlocked portrait/landscape StandBy layouts, 3-pane desktop Visual Deck Studio with draft/publish/rollback and authenticated `deck.layout.ack`.
- **Private Local Intelligence (P6A–P6C):** Offline `whisper.cpp` Metal transcription + cross-device captions, local loopback Ollama evidence-grounded meeting notes & Q&A, and authorized local Contextual Desk Assistant with single-use server-verifiable confirmation tokens and isolated ephemeral Android PTT.
- **Premium 64×64 Pixel Display Experience (P7):** 37 native 64×64 modes (Clocks, Developer, AI Agent, Privacy-Safe Notifications, Focus/Meeting, Media/Weather, Ambient), anti-flicker `PixelDisplayOrchestrator`, Desktop 64×64 Studio preview/simulation, and Android/Mac Track 01 golden parity fix (**RB-04 resolved**).

## Known Limitations & Open Release Blockers
- Physical Galaxy A17 validation (**RB-01**), physical 64×64 BLE LED panel validation (**RB-02**), remaining Flip5 physical acceptance matrix items (**RB-03**), and Camera QR scanner UI (**RB-06**) remain open before general release.
- Native macOS Touch Bar pixel mirroring remains strictly experimental and opt-in (`--native-touchbar`, **RB-05**).
- TV (P9) and E-Ink (P10) experiences are deferred post-release.
