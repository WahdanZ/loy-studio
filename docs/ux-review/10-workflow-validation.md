# 10 · Workflow Validation

[← Index](README.md)

**Method.** *Current* counts come from walking each path in the running app at commit `36ae1bb` (mock transport), or from source where a path needs hardware or macOS. *Proposed* counts come from the prototype where the flow is built (marked **P**). Otherwise they're estimated from the specified design (marked **E**). "Clicks" counts user actions on the Mac (or the named device). "Nav" counts changes of workspace. No usability testing with participants was performed. These are expert walkthroughs, not user data.

| # | Scenario | Current: steps / clicks / nav | Current pitfalls | Proposed: steps / clicks / nav | Proposed notes | Basis |
|---|---|---|---|---|---|---|
| 1 | Connect a new LED display | Sidebar **Scan** → pick from results: 2 / 2 / 0–1 | Scan also lives in Device and the top pill. Simulator sits next to Scan. | First-run card **Scan** → pick: 2 / 2 / 0 | Later: Screens › Add screen › LED panel | E |
| 2 | Add an old Android phone as a desk display | Phone: install, open, pick Display. Mac: notice a 2.6 s toast → Displays → **Allow**: 2 / 2 / 1 | Toast is easy to miss. The request is visible only inside Displays. | Mac: Home banner **Allow** (or menu bar, or Screens badge): 1 / 1 / 0 | Code shown in banner for verification | P |
| 3 | Pair a browser display | Find the muted footnote URL on Displays → type it on the device → Allow: 3 / 2 / 1 | URL buried; no QR | **Add screen** sheet → "Any browser" tab (URL + QR) → Allow: 3 / 2 / 0 | | P (sheet), E (QR) |
| 4 | Switch all displays to Coding | Displays → **Coding**: 2 / 2 / 1 | **Trap:** Home's "Coding Mode" tile and menu bar "Coding" change the LED only (UX-01) | Home strip **Coding**: 1 / 1 / 0 (menu bar: 2; ⌘K: 3 keys) | Every path sets the scene | P |
| 5 | Change only one device | LED: Displays → toggle "LED independent" → chip: 3 / 3 / 1. Toggle resets on reload. Phone: not possible without editing its layout. | Hidden mode; no indication on Home | LED: Home pin, or Library → **Show**: 1–2 / 1–2 / 0–1. An override chip appears with ✕. | Phone-only override = phase 4 (show a card fullscreen) | P |
| 6 | Start a 25-minute focus session | Displays → **▶ Focus 25m**: 2 / 2 / 1. Or Auto Routines → Tools → Pomodoro **Start**: 3 / 3 / 1 (LED only) | Two timers | Home **Start**: 1 / 1 / 0 (menu bar 2, ⌘⇧F) | | P |
| 7 | Configure automatic meeting mode | Displays → Rules → check "Meeting in a calendar" (+ calendar permission) **and/or** Auto Routines → "Auto ON AIR" + calendar picker: 3–6 / 3–6 / 1–2 | Two engines, both on by default; unclear which one acts | Automations → rule "Calendar event starts → Meeting until it ends" (on by default) → toggle or edit: 2 / 2 / 1 | Calendar source in Settings › Integrations | P |
| 8 | Understand why an automation changed the scene | Open Displays and read the header "Automatic: …" (current only, no history). LED-only schedule changes appear only as "Schedule Active". | No history. 24h Schedule changes aren't explained on Displays. | Home "why" line: 0 / 0 / 0. History: **All activity**: 1 / 1 / 1 | Needs SM-3 | P |
| 9 | Create a custom scene | **Not supported** (built-in scenes only) | — | Automations › Scenes › New → name, color, LED content, base layouts → Save: ~6 / ~6 / 1 | Phase 4; prototype shows editing only | E |
| 10 | Customize a phone's layout for that scene | Displays → Layouts → pick display → pick scene → N edit clicks (each saves live): 4+N / 4+N / 1 | No undo; experiments go live | Screens → phone → scene thumbnail → N edits → **Save**: 3+N+1 / 3+N+1 / 1 | Draft + Undo + Cancel; overflow warning | P |
| 11 | Change LED brightness | Home slider: 1 / 1 / 0 (if on Home) | Duplicate slider on Displays | Home tile ☀ → slider: 2 / 2 / 0. Screens › Desk Panel slider: 1 / 1 / 1. Menu bar presets: 2. | +1 click on Home, traded for a calmer Home. Watch this in testing. | P |
| 12 | Create and send pixel artwork | Create → draw → **Send Artwork** (or top **Send Canvas**): 2+draw / 2 / 1 | Two send buttons; global one visible everywhere | Studio → draw → **Show on Desk Panel**: 2+draw / 2 / 1 | Save to Library offered in the toast | P |
| 13 | Import and display a GIF | Create → Photo / Video → choose file → convert → send: ~5 / ~5 / 1 | Import is split from the Library | Studio › Import → choose file → **Show** (auto-saved to My creations): ~4 / ~4 / 1 | | E |
| 14 | Pause an automation | Three switches in three places: Schedule "Auto" (via top badge), Displays › Rules "Run rules", Auto Routines "Zero-Touch". Pausing everything: ~8 / ~8 / 3. | No timed pause; easy to forget one engine | Automations › **Pause ▾** → "For 1 hour": 3 / 3 / 1. One rule: its switch: 2 / 2 / 1. | "Paused until …" badge also shown on Home | P |
| 15 | Recover from a disconnected device | Notice "Disconnected" in the sidebar → Scan → pick: 3 / 3 / 0–1 | No reason or time shown. Phones: "Offline", nothing else. | Home callout **Reconnect**: 1 / 1 / 0. Phones: offline callout with last seen + checklist. | `?state=leddown` in prototype | P |
| 16 | Manage remote-control permissions | Displays → **Remote** checkbox → native confirm: 2 / 2 / 1 | `confirm()` text doesn't list what's withheld | Screens → phone → **Remote control** → dialog listing rights and limits → Allow: 3 / 3 / 1 | +1 click for informed consent; deliberate | P |
| 17 | Return to the previous scene after a temporary alert | Alerts auto-restore (Slot 3): 0 clicks. A manually picked scene never returns on its own. | No "until" for manual choices | Alerts unchanged. Manual scenes take an "until"; **Resume automatic** is 1 click; a meeting rule returns to the previous scene and logs it. | `Simulate meeting` → **End meeting** in prototype | P |
| 18 | Understand state when the host is unavailable | Red banner "Mac gateway server unavailable…"; all controls stay clickable and fail one by one | Stale UI looks live | Full-shell state: last-known snapshot dimmed, checklist, retry countdown; sidebar shows "Mac host unreachable" | `?state=hostdown` | P |

**Totals (scenarios 1–8, 10–18, comparable paths):** navigation transitions drop from **~16 to ~8**. The biggest wins are in daily tasks #2, #4, #6, #8, #15 (all reach 0 navigations). **Regressions:** #11 (+1 click on Home) and #16 (+1 click, deliberately). Both are flagged for testing.

**Potential user mistakes removed:** LED-only sends that desync phones (#4, #5), the wrong focus timer (#6), editing the wrong automation engine (#7, #14), live layout experiments (#10), Esc or arrow keys sending game commands (UX-03), flashing an experimental offline schedule (UX-04).

## User journeys

### J1 · Daily (P1 Desk Developer): current vs proposed

```mermaid
flowchart LR
  subgraph Current
    a1[Open app: Now Playing] --> a2{Want scene on all screens?}
    a2 -->|taps Coding Mode tile| a3[LED changes, phones don't]:::bad
    a2 -->|knows to go to Displays| a4[Displays → Coding]
    a4 --> a5[Meeting starts: which engine acts?]:::bad
    a5 --> a6[Panel goes dark at 22:00/22:30; why?]:::bad
  end
  subgraph Proposed
    b1[Glance menu bar or Home: Coding · Automatic] --> b2[Meeting rule → Meeting, toast + activity]
    b2 --> b3[Meeting ends → back to Coding]
    b3 --> b4[Tap Focus → 25 min on every screen]
    b4 --> b5[Need a break early → tap Break ▾ for 1 hour]
    b5 --> b6[Night at 22:00, explained: Rule · It's night]
  end
  classDef bad fill:#7f1d1d,color:#fff
```

### J2 · Add a phone as a desk screen

```mermaid
sequenceDiagram
  actor U as User
  participant P as Old phone (LOY Desk)
  participant M as Mac (LOY Studio)
  U->>P: Install LOY Desk, pick "Display"
  P->>M: POST /api/desk/join (name, kind)
  M-->>U: Home banner + Screens badge + menu bar item ("Galaxy Z Flip 5 · 482 913")
  U->>M: Compare code, Allow
  M->>P: Token; phone shows current scene's default layout
  M-->>U: Toast "joined" + [Customize] → Screens › phone
  U->>M: Pick scene thumbnail → Layout Builder → Save
  M->>P: Layout pushed (existing layout API)
```

### J3 · Why did my desk change?

```mermaid
flowchart TD
  c1[Panel suddenly shows ON AIR] --> c2[Home: Meeting · Automatic · Calendar: Sprint planning until 15:30]
  c2 -->|Why?| c3[Automations › Rules: rule #1 highlighted, last ran 15:00]
  c2 -->|All activity| c4[15:00 Meeting · Rule · Calendar event started]
  c3 --> c5{Not wanted?}
  c5 -->|now| c6[Tap Coding ▾ → Until the next automatic change]
  c5 -->|always| c7[Toggle the rule off, or Pause ▾ 1 hour]
```

## How to measure it properly

1. **Unmoderated task test** (5 users × P1, 5 × P2), current build vs prototype, tasks 2, 4, 5, 6, 8, 10, 11, 14, 15, 17. Measure success, time and errors. One comprehension question after #8: "Why did the desk switch to Meeting?"
2. **Instrumented build (local only, opt-in, no telemetry off-device):** count manual overrides that are reverted within 2 minutes (a proxy for "the automation did the wrong thing") before and after the change. The local-first promise rules out remote analytics, so collect a local log the user can choose to export.
3. **Accessibility pass** with VoiceOver on macOS and keyboard-only navigation over the scenarios ([12](12-accessibility-regression-checklist.md)).
