# Visual Deck Studio Specification (`app/desk_deck_studio.py` + `app/static/deck_studio.js`)

## 1. Three-Pane Editing Model

1. **Left Pane — Semantic Action Library:**
   - Populated dynamically from the live `ActionRegistry` + `ContextEngine` (`GET /api/desk/admin/deck-studio/state`).
   - Grouped into categories: `System`, `Application`, `Developer`, `Media`, `Focus`, `Scenes`, `Notifications`, `Display`, `User-Defined`.
   - Searchable by name, ID, or category. Each item shows availability, required permission/scope, and implementation maturity (`implemented` vs `planned`/`unavailable`). Unsupported actions are clearly badged and cannot be executed as live controls.
2. **Center Pane — Device Layout Canvas:**
   - Switchable **Portrait / Landscape** preview and **Touch Bar / Stream Deck / Expanded** layout modes.
   - Multi-page tabs, user-pinned strip, and empty slots.
   - Supports HTML5 drag-and-drop AND full keyboard alternatives (Move Up/Down, Left/Right, Add to Slot, Remove, `⌘Z` / `⇧⌘Z` Undo/Redo).
3. **Right Pane — Selected Action & Profile Inspector:**
   - Safe presentation properties (custom label, icon badge, slot span) without altering underlying server authorization or required scopes.
   - Profile controls: bundle-ID matching, priority, fallback toggle, duplicate, rename, reset to defaults, and live preview without mutating the active desk context.

## 2. Versioned Publishing, Acknowledgment & Rollback

- **Draft vs Published:** Edits save to `draft_revision` (`POST /api/desk/admin/deck-studio/draft`) with optimistic concurrency check (`base_revision`).
- **Validation Gate:** Publishing validates every slot against the live allowlisted Action Registry, rejects forbidden/shell actions, checks slot bounds, and verifies device assignment.
- **Reliable WSS Sync (`deck.layout.sync` → `deck.layout.ack`):**
  - On publish, the hub increments `published_revision`, stores the previous published state as `last_known_good`, and pushes `deck.layout.sync` to the target authorized device(s).
  - Sync state remains `pending_ack` (or `offline_queued` if the device is disconnected) until the device replies with `deck.layout.ack {revision, status: "applied"}`.
  - On reconnect, queued revisions are automatically re-sent and acknowledged.
- **Rollback:** `POST /api/desk/admin/deck-studio/rollback` restores `last_known_good` as a new monotonic revision and pushes it to the device.
