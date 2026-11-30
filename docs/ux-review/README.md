# LOY Studio — Product Design & UX Review

**Reviewed:** `main` @ `36ae1bb` (tag `v4.4.11`, 2026-11-29), run on MockTransport with two simulated desk displays.
**Status:** proposal for review. Nothing in production code was changed. Everything here lives under `docs/ux-review/`.

| Open first | |
|---|---|
| ▶ **Interactive prototype** | [`prototype/index.html`](prototype/index.html). Open the file directly; no server or network needed. The **Prototype** button (bottom right) switches states: first run, LED disconnected, host unavailable, simulate meeting, simulate join, light/dark. Deep links: `#screens/pixel`, `#builder/pixel`, `#automations/rules`, `#library/hw_synthwave_sun`, `?state=hostdown`, `?theme=light`. |
| ⇄ **Before / after** | [`compare.html`](compare.html): 11 side-by-side pairs with issue notes |
| 🎨 **Visual directions** | [`prototype/directions.html`](prototype/directions.html) |

## Executive assessment

**LOY Studio's engineering is ahead of its product model.** The protocol layer, slot double-buffering, pairing security and Desk OS hub are solid and well documented. The UI, though, is a record of how the product grew: an LED remote (Now Playing, Gallery), then a pixel editor (Create), then Mac automations (Auto Routines, 24h Schedule), then a multi-screen desk OS (Displays). Each layer kept its own idea of "what's happening now".

The verified consequence: **the app can contradict itself.** During this review the Desk Night rule fired at 22:00. The desk state said *Night* (panel should be off), the LED card said *On Air / Screen off*, and Home said *Now: Coding*, all at once. That's because LED-only actions (Quick Moods, menu bar, Matter, 24h Schedule) bypass the desk. **Three automation engines** (24h Schedule, Mac Context Auto-Mode, Desk Rules) overlap, with conflicting night hours (22:00, 22:30) and idle thresholds (5 min, 10 min) and no visible priority between them. The menu bar, the fastest surface, can't switch scenes at all.

On top of that sit usability debts: two of seven workspaces are missing from navigation; LED controls are duplicated on two screens; phone cards carry 13 toggle chips each; layout edits save live with no undo; a primary "Flash to Display Memory" button calls a feature the server disables by default; arrow keys and Esc on the Gallery send commands to the panel; the Night status badge renders at 1.79:1 contrast; and there's essentially no ARIA (1 attribute in `index.html`).

**Recommendation:** reposition LOY Studio as **a desk hub with a studio attached**. One current state (the **scene**) drives every **screen**. Anything that differs is an explicit **override** with an "until". All automation lives in one **Automations** list that explains itself ("why did it change"). Navigation becomes *Home · Screens · Automations · Library · Studio · Settings* (IA Option B). The visual language is calm, token-based and dark-first (Direction B), which gives the pixel previews the visual weight. **No feature is removed**: the [migration matrix](04-information-architecture.md#feature-migration-matrix) gives each one of the 49 inventoried features a destination.

The redesign is implementable in the current stack (aiohttp + vanilla JS/CSS + pywebview). It needs only **five small additive state-model fields** (LED override, scene "until", activity log, display last-seen, capability flags). The [roadmap](11-roadmap-and-backlog.md) delivers it in 38 small tasks across 7 phases. Phase 1 alone removes all five Critical findings without touching navigation.

**What should stay as it is:** the live pixel preview, the join-code pairing model, scene colors, the Desk OS priority rules, plain-language rule descriptions, the Android Pixel look and burn-in care, and every BLE/slot safety constraint.

## Deliverables

| # | Deliverable | Where |
|---|---|---|
| 1 | Executive product assessment | above |
| 2 | Feature inventory (49 features + 6 surfaces, verified vs inferred) | [01](01-discovery-and-inventory.md#feature-inventory) |
| 3 | Current information architecture map | [01](01-discovery-and-inventory.md#current-information-architecture) |
| 4 | Screen-by-screen UX audit | [03](03-ux-audit.md) |
| 5 | Prioritized usability findings (42; 5 Critical, 14 High) | [03 › Summary](03-ux-audit.md#summary) |
| 6 | Three alternative navigation architectures | [04](04-information-architecture.md) |
| 7 | Recommended product structure | [02](02-product-identity.md), [04 › Decision](04-information-architecture.md#decision) |
| 8 | User journey diagrams | [10 › User journeys](10-workflow-validation.md#user-journeys) |
| 9 | Before-and-after screen comparisons | [compare.html](compare.html), [05](05-screen-redesigns.md) |
| 10 | Three visual design directions | [08](08-visual-directions.md) |
| 11 | Recommended design system | [09](09-design-system.md), [`prototype/tokens.css`](prototype/tokens.css) |
| 12 | High-fidelity screen mockups | [`screenshots/proposed/`](screenshots/proposed/) (rendered from the prototype at 1280, 1440, 1920, mobile portrait and landscape) |
| 13 | Interactive HTML prototype | [`prototype/`](prototype/index.html) |
| 14 | Feature migration matrix | [04 › Migration](04-information-architecture.md#feature-migration-matrix) |
| 15 | Cross-platform experience strategy | [06](06-cross-platform.md) |
| 16 | Incremental implementation roadmap | [11](11-roadmap-and-backlog.md) |
| 17 | Engineering-ready backlog | [11](11-roadmap-and-backlog.md) (problem, solution, files, deps, effort, priority, risks, acceptance, testing per task) |
| 18 | Accessibility & regression checklist | [12](12-accessibility-regression-checklist.md) |
| — | Competitive benchmark | [07](07-benchmark.md) |

## Directory

```
docs/ux-review/
├── README.md                     ← you are here
├── 01-discovery-and-inventory.md
├── 02-product-identity.md
├── 03-ux-audit.md
├── 04-information-architecture.md
├── 05-screen-redesigns.md
├── 06-cross-platform.md
├── 07-benchmark.md
├── 08-visual-directions.md
├── 09-design-system.md
├── 10-workflow-validation.md
├── 11-roadmap-and-backlog.md
├── 12-accessibility-regression-checklist.md
├── compare.html                  ← before/after viewer
├── prototype/                    ← index.html, proto.js, proto.css, tokens.css, data.js, assets.js, directions.html
├── screenshots/
│   ├── current/                  ← v4.4.11 with 2 displays joined (32 shots)
│   ├── current-empty/            ← v4.4.11, no displays (incl. join-pending)
│   └── proposed/                 ← prototype renders
└── tools/                        ← capture_current.py, capture_prototype.py (Playwright)
```

## Answers to "what problem, why this, how do we verify?"

| Recommendation | User problem | Why this solution | Verification |
|---|---|---|---|
| Scene = single truth; LED-only = explicit override (SM-1) | "Phones say Coding, the panel says ON AIR" | Matches Desk OS's own architecture; one sentence of microcopy explains it | Scenario #4/#5 error rate; zero contradictory states in a scripted state-matrix test |
| One Automations list + Activity (UX-02) | "Why did my desk change? Which switch do I flip?" | Home Assistant–style traceability, Hue-style timeline | Comprehension question after #8 ≥80% correct |
| Home = desk overview | Home doesn't show the desk | Answers all six "what is happening" questions in one view | 5-second test |
| Screens list → capability-filtered detail | Chip overload, irrelevant controls | Apple Home / Stream Deck device-detail pattern | #5, #11, #15, #16 with no navigation outside Screens |
| Layout Builder with draft | Live, unrecoverable edits | Figma/Stream Deck editor conventions | #10 success without "oops" reverts; undo usage |
| Tokens + ≤1 primary per view | Visual noise, inconsistent controls, failing contrast | Linear/Things restraint; computed AA ratios | Contrast audit; inline-style budget in CI |

## Limitations

- No real hardware, macOS, Windows or Android device was used. pywebview, menu bars, Android LOY Desk, the Capacitor shell and the Matter bridge were reviewed from source and README screenshots only. Findings about them are marked *Inferred*.
- The two simulated displays never opened a WebSocket, so they appear **Offline**. Live phone rendering wasn't observed in this review.
- No usability testing with participants was performed. Workflow counts are expert walkthroughs ([10](10-workflow-validation.md)), with a test protocol to confirm them.
- Competitive references are described, not pictured (the review environment couldn't fetch external sites).
- The prototype demonstrates structure and interaction with mock data. Studio's Import, Text & QR and Generate modes, scene creation, and rule editing persistence are shown as placeholders.
- Known prototype gap: phones in landscape wider than 780px get the compact desktop rail rather than the tab bar ([06](06-cross-platform.md)).
