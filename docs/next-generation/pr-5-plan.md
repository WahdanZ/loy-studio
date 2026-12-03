# PR 5 Implementation Plan — Desktop Studio & Visual Deck Studio

- **Branch:** `feat/nextgen-p5-desktop-studio` (stacked on P4 `2028911`)
- **Feature Flag:** `LOY_NEXTGEN_DECK_STUDIO=0` (OFF by default; requires `LOY_NEXTGEN_SECURITY=1`, `LOY_NEXTGEN_TLS=1`, `LOY_NEXTGEN_ACTIONS=1`, `LOY_NEXTGEN_CONTEXT=1`). Existing `desk_layout.py`, `builder.js`, `screens.js`, `home.js`, `automations.js`, Library, Pixel Studio, clocks, GIFs, and BLE LED remain completely preserved.
- **Architecture Rule:** Zero new frameworks, zero second layout builders, zero second action registries, and zero second context/rule engines.

---

## 1. File Change Map

| Layer | Files | Responsibility |
| :--- | :--- | :--- |
| **Deck Studio Backend & Sync** | `app/desk_deck_studio.py` (NEW), `app/desk_os.py`, `app/server.py` | Versioned contextual Deck Studio profiles (bundle-ID matching, priority, fallback, pinned controls), draft vs published revisions, strict ActionRegistry validation (no arbitrary shell/commands), per-device assignment, reliable WSS `deck.layout.sync` + `deck.layout.ack` tracking, offline pending queue, conflict check (`base_revision`), rollback to last-known-good, secret-free JSON export/import, Integration Center health snapshot, Automation safe simulation |
| **Android Sync Ack** | `mobile/android/desk/.../hub/HubClient.kt` | Handle `deck.layout.sync` from hub and emit authenticated `deck.layout.ack` with applied `revision`, `profile_id`, and `status` |
| **Desktop Studio UI** | `app/static/index.html`, `app/static/home.js`, `app/static/screens.js`, `app/static/deck_studio.js` (NEW), `app/static/automations.js` | Preserve 7-section nav (`Home`, `Screens`, `Timeline`, `Automations`, `Library`, `Studio`, `Settings`); upgraded **Home** desk overview; **Screens** visual device roles + physical desk arrangement + embedded **3-Pane Visual Deck Studio** (Action Library, Device Layout Canvas with Portrait/Landscape & Touch Bar/Stream Deck/Expanded preview, Properties Inspector, drag-and-drop + keyboard reorder, Undo/Redo, Draft/Publish/Rollback, Export/Import); **Integration Center** & **Automation Studio** simulator |
| **Native macOS Menu Bar** | `desktop_app.py` | Quick access to current scene, active app profile, connected devices count, unread notification count, Focus state, running dev task, Open LOY Studio, Pause Automation, Pause Notification Routing |
| **Tests & Live Demo** | `tests/test_p5_deck_studio.py` (NEW), `mobile/android/desk/src/test/...` | Unit + live TLS/WSS 15-step E2E workflow test (draft → publish → Android ack → app switch → auto-profile → `dev.tests.run` → dev progress on info display → rollback), conflict/offline/reconnect/export-import/migration/permission/flag tests |
| **Docs & Evidence** | `pr-5-plan.md`, `p5-ux-audit.md`, `desktop-studio.md`, `deck-studio.md`, `prototypes/p5-desktop-studio-prototype.html`, `reviews/pr-5-review.md`, `evidence/p5-{before,after}/` | Audit, prototype, docs, before/after browser screenshots, P6 Local Intelligence proposal |
