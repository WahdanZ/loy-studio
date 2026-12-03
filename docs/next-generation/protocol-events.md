# Unified Event Engine — Protocol & Data Contracts (PR 2A)

- **Protocol Version:** WebSocket `v1` (`versions: [1]` in `hello`), Event Schema `v1`
- **Feature Flag:** `LOY_NEXTGEN_EVENTS=1` (OFF by default; `v0` clients receive zero `events.*` messages)

---

## 1. Event Envelope (`schema_version = 1`)

```json
{
  "seq": 42,
  "event_id": "9f8c2a1d4e7b4a2b8c3d1e5f6a7b8c9d",
  "schema_version": 1,
  "event_type": "scene.changed",
  "source": "desk_os",
  "source_event_id": "scene:1700000000000:coding:you",
  "occurred_at": 1700000000000,
  "observed_at": 1700000000000,
  "ends_at": null,
  "correlation_id": null,
  "causation_id": null,
  "device_id": null,
  "workspace_id": null,
  "privacy": "room_safe",
  "kind": "observed",
  "category": "scene",
  "status": "completed",
  "title": "Coding",
  "subtitle": "By you · all screens · until next automatic change",
  "payload": {"by": "you", "manual": true, "previous_scene": "focus", "scene": "coding"}
}
```

### Privacy & Storage Redaction Rules
- **Storage Sanitization (`sanitize_payload`):** Keys including `body`, `raw_body`, `text_body`, `token`, `secret`, `password`, `authorization`, `cookie`, `private_key`, `api_key`, `raw_audio`, `audio_pcm`, `stdout_raw`, `stderr_raw`, `env` are stripped recursively before SQLite insertion.
- **`room_safe` Projection:** `personal` and `sensitive` events are completely omitted from `events.snapshot`, `events.delta`, and live broadcasts (zero metadata/ID leakage). `personal` calendar items are projected only as generic `"Busy"` with empty subtitle/payload.

---

## 2. WebSocket v1 Sync Messages (`/api/desk/ws`)

### Client `hello` (with initial snapshot or cursor resume)
```json
{
  "type": "hello",
  "versions": [1],
  "token": "<device_token>",
  "subscribe_events": true,
  "events_cursor": 40
}
```

### Server `hello.ack`
```json
{
  "type": "hello.ack",
  "v": 1,
  "device_id": "a1b2c3d4e5f6",
  "scopes": ["read.personal", "control.scene"],
  "privacy_class": "personal",
  "tls": true,
  "events_enabled": true,
  "events_seq": 42
}
```

### Server `events.snapshot` (initial sync or post-resync)
```json
{
  "type": "events.snapshot",
  "v": 1,
  "seq": 42,
  "min_seq": 1,
  "privacy_class": "personal",
  "timeline": {
    "upcoming": [],
    "current": [],
    "completed": []
  },
  "notifications": []
}
```

### Server `events.delta` (reconnect catch-up or live fan-out)
```json
{
  "type": "events.delta",
  "v": 1,
  "seq": 42,
  "events": [ /* monotonic seq > cursor, privacy-filtered */ ]
}
```

### Server `events.resync_required` (retention gap, cursor ahead, or backpressure overflow)
```json
{
  "type": "events.resync_required",
  "v": 1,
  "reason": "retention_gap",
  "min_seq": 21,
  "seq": 42
}
```
Followed immediately by a fresh `events.snapshot`.

### Server `events.error` (unauthorized subscription)
```json
{
  "type": "events.error",
  "v": 1,
  "error": "scope_denied"
}
```

---

## 3. Loopback Admin HTTP Endpoints

- `GET /api/desk/admin/events/timeline?category=&limit=100` — returns `{enabled, v, seq, min_seq, privacy_class, upcoming, current, completed, notifications}` (loopback-only via `local_auth_middleware`).
- `POST /api/desk/admin/events/notifications/{id}` with `{"action": "acknowledged" | "dismissed_loy" | "dismissed_source"}` — records the explicit notification lifecycle transition without conflating LOY acknowledgement with source dismissal.

---

## 4. Context Engine WebSocket v1 & Admin Contracts (PR 2B, `LOY_NEXTGEN_CONTEXT=1`)

### Server `context.snapshot` / `context.update`
```json
{
  "type": "context.update",
  "v": 1,
  "context": {
    "v": 1,
    "bundle_id": "com.google.android.studio",
    "app_name": "Android Studio",
    "activated_at": 1700000000000,
    "context_revision": 4,
    "profile_id": "android_studio",
    "manual_override_profile": null,
    "workspace_id": null,
    "scene": "focus",
    "accessibility_status": "denied",
    "context_status": "live",
    "providers": [{"id": "app_profile", "label": "Application Profiles", "available": true, "reason": null}],
    "capabilities": ["profiles", "system_actions", "nsworkspace"]
  },
  "actions": [
    {
      "action_id": "scene.coding",
      "label": "Coding Scene",
      "icon": "code",
      "category": "developer",
      "provider": "app_profile",
      "available": true,
      "disabled_reason": null,
      "required_permission": null,
      "required_scope": "control.scene",
      "applicable_bundles": ["com.google.android.studio"],
      "requires_confirmation": false,
      "context_revision": 4,
      "maturity": "implemented",
      "pinned": false
    }
  ]
}
```

### Client `context.override`
```json
{"type": "context.override", "v": 1, "profile": "meeting"}
```
Pass `"profile": null` to return to automatic foreground tracking. Requires `control.deck` or `control.scene` scope.

### Loopback Context Admin Endpoints
- `GET /api/desk/admin/context`
- `POST /api/desk/admin/context/override` (`{"profile": "android_studio" | null}`)
- `POST /api/desk/admin/context/app` (`{"bundle_id": "...", "app_name": "..."}`)

---

## 5. Developer Workspace & Task Sync Contracts (PR 2C, `LOY_NEXTGEN_DEV_TASKS=1`)

### Server `dev.task.snapshot` / `dev.task.update`
```json
{
  "type": "dev.task.update",
  "v": 1,
  "privacy_class": "personal",
  "active_workspace_id": "ws_1a2b3c4d",
  "ambiguous": false,
  "workspaces": [
    {"workspace_id": "ws_1a2b3c4d", "name": "DemoFlutter", "kind": "flutter", "trusted": true, "fvm_version": "3.24.0", "tasks": ["dev.tests.run", "dev.tests.cancel"], "valid": true, "validation_error": null}
  ],
  "task": {
    "task_id": "task_9f8e7d6c5b",
    "correlation_id": "e2e-dev-run-1",
    "action_id": "dev.tests.run",
    "workspace_id": "ws_1a2b3c4d",
    "workspace_name": "DemoFlutter",
    "status": "succeeded",
    "total_tests": 3,
    "passed": 3,
    "failed": 0,
    "skipped": 0,
    "progress_pct": 100,
    "duration_ms": 7501,
    "exit_code": 0,
    "summary": "All 3 tests passed in 7.5s"
  }
}
```
For `room_safe` displays, `workspaces` is `[]`, `active_workspace_id` is `null`, and `task` contains only `{task_id, status, progress_pct, duration_ms}` (zero workspace names or paths).

### Client `dev.workspace.select`
```json
{"type": "dev.workspace.select", "v": 1, "workspace_id": "ws_1a2b3c4d"}
```
Requires `developer.task.run` scope and TLS.

### Loopback Developer Admin Endpoints (Mac Only)
- `GET /api/desk/admin/dev/state`
- `POST /api/desk/admin/dev/workspaces`
- `POST /api/desk/admin/dev/workspaces/{id}/trust`
- `POST /api/desk/admin/dev/workspaces/{id}/select`
- `DELETE /api/desk/admin/dev/workspaces/{id}`
- `POST /api/desk/admin/dev/tasks/cancel`

---

## 6. Unified Notification Sync Contracts (P3A & P3B, `LOY_NEXTGEN_NOTIFICATIONS=1`)

### Client → Server `notification.ingest` (TLS + `notifications.publish` required)
```json
{
  "type": "notification.ingest",
  "v": 1,
  "action": "posted",
  "package": "com.slack",
  "app_name": "Slack",
  "source_key": "0|com.slack|42|null|10234",
  "group_key": "grp-eng",
  "category": "msg",
  "priority": "normal",
  "posted_at": 1700000000000
}
```
Source device ownership is always bound to the authenticated WebSocket `display["id"]`. Sensitive content (OTP/passwords/cards) is redacted on-device and on the hub.

### Client → Server `notification.reconcile` (TLS + `notifications.publish` required)
Sent on reconnect with the list of currently active `source_keys` on the Android device so stale items are reconciled non-destructively without losing history.

### Client → Server `notification.action` (TLS + `notifications.ack` required)
```json
{"type": "notification.action", "v": 1, "notification_id": "android:...", "action": "acknowledged"}
```
Supported actions: `acknowledged`, `dismissed_loy`.

### Confirmed Source Dismissal (`notifications.dismiss_source` + `allow_source_dismiss=true`)
1. **Client → Server** (or loopback `POST /api/desk/admin/notifications/{id}/dismiss-source`):
```json
{"type": "notification.source_dismiss_request", "v": 1, "notification_id": "android:..."}
```
2. **Server → Owning Source Device**: forwards `notification.source_dismiss_request` with `source_key` and sets `dismiss_source_pending: true` on the item.
3. **Owning Source Device → Server**:
```json
{"type": "notification.source_dismiss_result", "v": 1, "notification_id": "android:...", "source_key": "0|com.slack|42|null|10234", "ok": true, "reason": null}
```
Only when `ok: true` (or `onNotificationRemoved` arrives) does the hub transition the item to `dismissed_source`. On `ok: false` or offline source, `dismiss_source_pending` is cleared and the item remains active.

### Server → Client `notifications.snapshot`
```json
{
  "type": "notifications.snapshot",
  "v": 1,
  "privacy_class": "personal",
  "unread_count": 1,
  "total_active": 1,
  "loy_focus_active": false,
  "os_focus_status": "unknown",
  "highest_priority": {"notification_id": "android:...", "title": "Slack", "priority": "high"},
  "items": [
    {
      "notification_id": "android:...",
      "source": "android:com.slack",
      "title": "Slack",
      "subtitle": "New msg notification",
      "category": "msg",
      "priority": "high",
      "state": "received",
      "acknowledged": false,
      "source_unavailable": false,
      "dismiss_source_pending": false,
      "can_dismiss_source": false,
      "routing_mode": "redacted"
    }
  ],
  "history": []
}
```
For `room_safe` displays, `items` and `history` are `[]` and `highest_priority` is `null` (zero personal notification leakage).

### Loopback Notification Admin Endpoints
- `GET /api/desk/admin/notifications?include_history=1`
- `POST /api/desk/admin/notifications/config`
- `POST /api/desk/admin/notifications/{id}/dismiss-source`

---

## 7. Visual Deck Studio & Layout Sync Contracts (P5, `LOY_NEXTGEN_DECK_STUDIO=1`)

### Server → Client `deck.layout.sync`
```json
{
  "type": "deck.layout.sync",
  "v": 1,
  "revision": 4,
  "profiles": {"android_studio": {"profile_id": "android_studio", "layout_mode": "stream_deck", "pages": [], "pinned": []}},
  "device_config": {"display_role": "interactive_control", "orientation": "auto"}
}
```
Sent on publish, rollback, and automatically on reconnect for `offline_queued` devices.

### Client → Server `deck.layout.ack` (TLS required)
```json
{"type": "deck.layout.ack", "v": 1, "revision": 4, "status": "applied"}
```
A device's layout sync state remains `pending_ack` or `offline_queued` until this authenticated acknowledgment is received.

### Loopback Deck Studio, Integration & Automation Admin Endpoints
- `GET /api/desk/admin/deck-studio/state`
- `POST /api/desk/admin/deck-studio/draft`
- `POST /api/desk/admin/deck-studio/duplicate`
- `POST /api/desk/admin/deck-studio/reset`
- `POST /api/desk/admin/deck-studio/publish`
- `POST /api/desk/admin/deck-studio/rollback`
- `POST /api/desk/admin/deck-studio/device/{id}`
- `GET /api/desk/admin/deck-studio/export`
- `POST /api/desk/admin/deck-studio/import`
- `GET /api/desk/admin/integrations`
- `POST /api/desk/admin/automations/simulate`
- `POST /api/desk/admin/pause`

---

## 8. Contextual Desk Assistant Contracts (P6C, `LOY_NEXTGEN_ASSISTANT=1`)

All remote assistant WebSocket messages require TLS (`is_tls=True`) and `PRIVACY_PERSONAL` (`room_safe` / shared displays are rejected with `personal_privacy_required`).

### Client → Server `assistant.query`
```json
{
  "type": "assistant.query",
  "v": 1,
  "utterance": "Run my Flutter tests",
  "selected_meeting_id": null
}
```

### Server → Client `assistant.intent`
```json
{
  "type": "assistant.intent",
  "v": 1,
  "supported": true,
  "intent": {
    "intent_id": "dev.tests.run",
    "title": "Run Flutter Tests",
    "category": "developer",
    "params": {},
    "context_revision": 4,
    "required_scope": "dev.run_tests",
    "requires_confirmation": true,
    "risk_level": "medium",
    "ambiguous": false,
    "resolution_path": "deterministic",
    "latency_ms": 0
  }
}
```

### Client → Server `assistant.execute`
```json
{
  "type": "assistant.execute",
  "v": 1,
  "intent_id": "dev.tests.run",
  "params": {},
  "context_revision": 4,
  "confirmed": true,
  "request_id": "req_1796256113"
}
```
Independently revalidates catalog allowlist, `request_id` deduplication, `context_revision` freshness, explicit confirmation, `PRIVACY_PERSONAL`, TLS, and device `required_scope`, then dispatches mutating actions through P1 `CommandRouter.dispatch()`.

### Server → Client `assistant.result`
```json
{
  "type": "assistant.result",
  "v": 1,
  "ok": true,
  "status": "succeeded",
  "summary": "Started Flutter tests in LOY Next Demo Flutter",
  "request_id": "req_1796256113",
  "duplicate": false
}
```

### Client → Server `assistant.suggestions` & Server → Client `assistant.suggestions.list`
```json
{"type": "assistant.suggestions", "v": 1, "op": "snooze", "suggestion_id": "sug_focus_minimize", "minutes": 30}
```
Server responds with `{"type": "assistant.suggestions.list", "v": 1, "suggestions": [...]}` (always `[]` for `room_safe` displays or during quiet hours).

### Loopback Assistant Admin Endpoints
- `GET /api/desk/admin/assistant/state`
- `POST /api/desk/admin/assistant/resolve`
- `POST /api/desk/admin/assistant/execute`
- `POST /api/desk/admin/assistant/suggestions`
