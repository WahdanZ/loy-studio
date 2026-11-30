# ADR 001: LOY Studio UX Redesign — Desk Hub & Studio Architecture

- **Date:** 2026-11-29
- **Status:** Accepted
- **Baseline:** `main` @ `36ae1bb` (`v4.4.11`)
- **Reference:** [`docs/ux-review/README.md`](ux-review/README.md)

## Context

LOY Studio evolved from a 64×64 LED matrix remote into a pixel editor, Mac automation controller, and multi-screen Desk OS hub. Because each capability was added as its own workspace and state layer, the UI can contradict itself (for example, Desk OS reporting *Night*, the LED card reporting *On Air*, and Home reporting *Coding* simultaneously), three automation engines overlap with conflicting thresholds, and 42 usability/accessibility issues accumulated across desktop and mobile surfaces.

## Decisions

1. **Product Model — Single Truth with Explicit Overrides**
   - One active **scene** drives every connected **screen** (LED panel, phones, browser displays, menu bar).
   - LED-only actions (Gallery/Library sends, clocks, canvas sends, menu bar, Matter) set an explicit `led.override` that clears on the next scene change.
   - Manual scene changes support an explicit `until` (`next`, timestamp, or `keep`).

2. **Information Architecture — Option B**
   - Top-level navigation consolidates into six workspaces: **Home · Screens · Automations · Library · Studio · Settings**.
   - Every one of the 49 existing features is preserved and mapped in [`docs/ux-review/04-information-architecture.md`](ux-review/04-information-architecture.md#feature-migration-matrix).
   - Legacy `data-ws` / `data-jump` targets redirect cleanly to hash routes (`#home`, `#screens/{id}`, `#automations/{tab}`, `#library/{tab}`, `#studio/{mode}`, `#settings/{group}`).

3. **Visual Direction & Design System — Direction B**
   - Calm, token-based, dark-first UI (`app/static/tokens.css`) with optional light theme via `[data-theme="light"]`, giving pixel previews primary visual weight.
   - Plain CSS custom properties and vanilla JS (`app/static/ui.js`) with zero new runtime dependencies or build steps.
   - WCAG AA contrast (≥ 4.5:1 for text and controls), visible `:focus-visible` rings, and Night scene hue updated from `#334155` to `#6366F1`.

4. **Additive State Model Changes Only**
   - **SM-1:** `led.override = {content, label, until, by}` in Desk OS state.
   - **SM-2:** `manual_until` on manual scene changes.
   - **SM-3:** `activity` ring buffer (last 200 entries) explaining *what changed and why*.
   - **SM-4:** `lastSeen` timestamp per display.
   - **SM-5 / BE-1:** `capabilities` object in `GET /api/status` (and Capacitor `mobile/localapi/server.js`) so surfaces hide unsupported features instead of returning `501`.

5. **Non-Negotiable Invariants**
   - No changes to BLE protocol framing, `swnd = 1`, `LIVE_SLOTS` (`1 ↔ 2`), `ALERT_SLOT` (`3`), `SCHEDULE_SLOTS` (`4..8`), `present_program()`, OTA blocking, or pairing/LAN auth security.

## Deferred Items

- **BE-2 (Unified backend rule engine):** Deferred until after Phase 4 ships the UI merge (Automations › Rules) with a fixed policy (desk rules outrank time rules) and `/api/work_schedule*` remains intact.
- **P4-06 (Custom user-defined scenes):** Deferred to P2 after built-in scenes and Library-to-scene binding are in place.
- **P5-05 (Matter bridge → desk scenes):** Deferred to Phase 5 (P2).

## Rollout Plan

Delivered incrementally across Phases 0–6 per [`docs/ux-review/11-roadmap-and-backlog.md`](ux-review/11-roadmap-and-backlog.md), pausing for review after each phase.
