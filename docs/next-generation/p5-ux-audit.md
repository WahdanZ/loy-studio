# P5 Desktop Studio — Before-and-After UX Audit

- **Baseline Inspected:** `feat/nextgen-p4-premium-display-experience` @ `2028911`
- **Before Screenshots:**
  - `docs/next-generation/evidence/p5-before/desktop-home-before.png`
  - `docs/next-generation/evidence/p5-before/desktop-screens-before.png`
- **Files Audited:** `app/static/index.html`, `home.js`, `screens.js`, `builder.js`, `automations.js`, `app/desk_layout.py`, `desktop_app.py`

---

## 1. Current Desktop Studio Diagnosis ("Before")

| Area | Current State | Gap | P5 Target ("After") |
| :--- | :--- | :--- | :--- |
| **Navigation IA** | Sidebar has 6 items (`Home`, `Screens`, `Automations`, `Library`, `Studio`, `Settings`); Timeline is nested inside Automations. | Users looking for Timeline or Deck Studio must hunt through sub-panels. | Clean 7-section sidebar (`Home`, `Screens`, `Timeline`, `Automations`, `Library`, `Studio`, `Settings`) with Deck Studio integrated directly inside **Screens** and Integrations accessible inside **Settings / Home**. |
| **Home Dashboard** | Shows BLE LED preview + scene buttons + basic device list. | Missing active Mac app, running developer task, unread notification count, upcoming calendar event, integration health, and recent activity. | Single-glance Desk Overview surfacing scene, active app, connected displays, dev task, attention indicators, next event, integration health, quick scenes, and recent activity. |
| **Screens & Device Management** | Master/detail list with basic card layout builder (`builder.js`) and flat text Control Deck (`screens.js:71-120`). | No visual Display Role assignment (`Information`, `Control`, `Hybrid`, `Shared Room`, `Ambient`), no physical desk arrangement map, no trust/sync revision status. | Capability-driven device cards with visual role selector (never implicitly granting security scopes), physical desk arrangement preview, connection/trust/sync revision badges, and direct launch into Deck Studio. |
| **Control Deck Editing** | Flat row of `<input>` fields (`emoji`, `label`, `kind`, `value`) shared globally across all screens (`screens.js:84-99`). | No contextual app profiles, no Action Registry browser, no drag-and-drop or keyboard-accessible slot canvas, no portrait/landscape or Touch Bar/Stream Deck preview, no draft/publish/ack/rollback. | **3-Pane Visual Deck Studio** (Searchable Action Library | Interactive Device Canvas with Portrait/Landscape & Touch Bar/Stream Deck/Expanded preview | Action Properties Inspector), undo/redo, draft/publish with WSS device ack, rollback, and secret-free export/import. |
| **Integration Management** | Scattered across Automations and Settings. | No single truthful view of macOS Context, Accessibility, Flutter/FVM, Workspaces, Android Notifications, Calendar, Media, Claude Code, BLE LED, and Local Intelligence. | Centralized **Integration Center** reporting real status, permissions, setup steps, and honest unsupported/planned labels. |
| **Automation Studio** | Basic rule list without trigger→condition→action clarity or safe simulation. | Users can't see why a rule fired or test rules without mutating live desk state. | Clear trigger/condition/action descriptions, priority explanation, safe simulation tester, execution history, and pause toggle. |
| **macOS Menu Bar** | Shows BLE status + context/unread suffix; lacks quick pause toggles or connected device / dev task summary. | Requires opening full window to pause automations or notifications. | Lightweight menu bar companion with Scene, Active Profile, Connected Displays, Priority Alerts, Focus, Running Dev Task, Pause Automation, and Pause Notifications. |
