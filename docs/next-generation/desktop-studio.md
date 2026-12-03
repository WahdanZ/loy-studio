# LOY Desktop Studio Architecture (`P5`)

## 1. Information Architecture (7 Sections)

| Section | Route | Primary Responsibility |
| :--- | :--- | :--- |
| **Home** | `#home` | Desk Overview: active scene, active Mac app, connected displays, running dev task, attention/alerts, upcoming event, integration health, quick scenes, recent activity |
| **Screens** | `#screens` | Capability-driven device management, Display Roles, physical desk arrangement, legacy card layout builder (`builder.js`), and **Visual Deck Studio** (`deck_studio.js`) |
| **Timeline** | `#timeline` | Unified Planned (Calendar) vs Observed (Dev, Automations, Scenes) timeline view |
| **Automations** | `#automations` | Automation Studio (rules, priority, safe simulation, history), Unified Notification Center, Context & Developer Workspace controls |
| **Library** | `#library` | Preserved pixel art, GIF pack, clocks, and gallery |
| **Studio** | `#studio` | Preserved Pixel Studio & creative editor |
| **Settings** | `#settings` | BLE / Pairing / TLS Security, **Integration Center**, Local Intelligence settings |

## 2. Security & Feature-Flag Boundaries

- **Flagged:** `LOY_NEXTGEN_DECK_STUDIO=0` by default.
- **No Privilege Escalation:** Changing a device's visual `display_role` (e.g. `information` → `interactive_control`) **never** grants security scopes (`control.deck`, `developer.task.run`, etc.). Scopes remain strictly governed by `app/security_core/scopes.py`.
- **No Arbitrary Execution:** Visual Deck Studio only permits allowlisted `action_id` entries from `app/actions/registry.py` and `app/context/providers.py`. Raw shell commands, scripts, or arbitrary paths are rejected at validation time.
- **Secret-Free Export:** Exported profiles strip any tokens, keys, certificates, or local filesystem secrets before serialization.
