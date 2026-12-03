# P4 UX & Product Audit — Before-and-After Analysis

- **Baseline Inspected:** `feat/nextgen-p3-notification-experience` @ `02104f0`
- **Before Screenshot:** `docs/next-generation/evidence/p4-before/emulator-current-desk.png`
- **Files Audited:** `AndroidManifest.xml`, `DeskActivity.kt`, `DeskPanelApp.kt`, `StandByScreen.kt`, `AdaptiveTouchBarView.kt`, `UnifiedInboxView.kt`, `Theme.kt`, `Prefs.kt`

---

## 1. Honest Diagnosis of the Current Product ("Before")

| Dimension | Current State (Actual Codebase) | Root Issue | P4 Target ("After") |
| :--- | :--- | :--- | :--- |
| **Orientation Handling** | `AndroidManifest.xml:36` hardcodes `android:screenOrientation="sensorLandscape"`; `StandByPolicy` requires `landscape == true`. | Portrait mode on Galaxy A17, Flip5, and phones is completely blocked. | Unlock manifest to `fullUser` / role-controlled orientation (`auto`, `landscape`, `portrait`); `StandByPolicy` supports portrait when enabled. |
| **Information Hierarchy** | `StandByTodayPage` buries Hub Timeline & Developer inside invisible nested `VerticalPager`s; `Clock` has no weather/countdown or editorial styles. | Users cannot see what is interactive vs glanceable; hidden vertical pages have zero discoverability. | Single clear focal point per page; dedicated **Timeline** and **Notifications** pages; explicit page navigation bar. |
| **Typography & Distance Readability** | `StandByClockPage` hardcodes `136.sp` (clips on narrow screens); `AdaptiveTouchBarView` uses `11.sp`–`13.sp` labels. | Unreadable from 60–90 cm desk viewing distance; clips in portrait. | Responsive viewport-scaled typography (`56–112.sp` clock, `20–28.sp` titles, `13–15.sp` controls, `tnum` tabular numerals everywhere). |
| **Touch Targets** | `AdaptiveTouchBarView` ActionTiles use `padding(horizontal=12.dp, vertical=9.dp)` (~36dp height); `StandByMusicPage` buttons ~40dp; page dots 6–8dp non-interactive. | Below Android 48dp accessibility minimum; prone to mis-taps on Flip5 desk mount. | Enforce `defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)` on all primary interactive controls and Stream Deck keys. |
| **Adaptive Touch Bar Stability** | Uses `FlowRow` where buttons reflow whenever an app switches or label changes; displays raw engineering string `"PR 2C"` for future actions (`AdaptiveTouchBarView.kt:383`). | Muscle memory breaks when buttons jump; engineering jargon leaks into UI. | Fixed-column Stream Deck grid / horizontal Touch Bar rail with stable slot placement, 6 distinct zones, and user-facing disabled reasons (`"Not available for this app"` / `"Needs macOS Accessibility"`). |
| **Planned vs Observed Timeline** | Calendar slots (`WorkdayTimelineBar`) and observed hub events (`eventTimeline.completed`) are split across separate hidden pager cards. | No unified Timeline page separating Planned schedule from Observed developer/automation activity. | Dedicated **Timeline** page with explicit **Planned (Calendar)** and **Observed (Activity & Dev)** lanes + category filter chips. |
| **Developer & Media Surfaces** | `StandByDeveloperPage` lacks a live progress bar, active app/workspace header, and AI attention indicator; `StandByMusicPage` lacks artwork frame and progress bar. | Feels like raw telemetry cards rather than a cohesive desk instrument. | Purpose-built **Developer** cockpit (workspace, live progress bar, pass/fail pills, AI attention, Mac CPU/RAM) and **Media** player (album art frame, progress, 48dp transport controls). |
| **Navigation** | Horizontal swipe only + tiny 6dp bottom dots; no page labels or tap-to-jump; no persistent Inbox entry on non-Today pages. | Hard to know which page you're on or jump directly to Developer / Inbox. | Low-contrast OLED-safe bottom navigation pill bar with active page label, unread badge, and tap-to-jump (auto-dimmed for burn-in safety). |
| **OLED Burn-In & Thermal** | Subtle ±4px minute drift exists (`DeskPanelApp.kt:248`), Red Night exists, but `SimpleDateFormat` / `Calendar` allocate every tick and `StandByUiModel` lacks `@Immutable`. | Unnecessary allocations and Compose recompositions on 1Hz ticks. | Preserve pixel drift + Red Night + true OLED black `#050507`; annotate `@Immutable` models; memoize formatters and scope 1Hz ticks tightly. |
| **Offline & Loading States** | Offline banner exists on Touch Bar, but StandBy Clock/Today/Developer/Timeline show silent blanks or stale data without connection indicator. | Ambiguous whether Mac is disconnected or idle. | Unified subtle status pill (`Connected` / `Reconnecting` / `Offline · local mode`) using icon + text + semantic color; local clock, Focus timer, and cached schedule keep working offline. |

---

## 2. Product Benchmark Principles Applied to LOY

- **Apple StandBy:** Distance-first typography, pure OLED black canvas (no card chrome around the Clock), automatic Night/Red-Night preservation, and glanceable 2-pane landscape compositions.
- **Apple Touch Bar:** Context-aware action strip that follows the foreground Mac app while keeping a persistent right-aligned System/Notification zone — improved in LOY with **explicit manual profile lock**, **anti-accidental-tap Touch Guard**, and **honest capability availability**.
- **Elgato Stream Deck:** Fixed-slot tactile grid keys (≥48dp, consistent row/column coordinates) so muscle memory never breaks, paired with immediate pending/confirmed/error visual feedback.
- **LOY Differentiator:** Multi-display role coordination — Galaxy A17 (Information Display) shows Clock / Today / Timeline / Developer status while Galaxy Z Flip5 (Interactive Control Display) focuses on Adaptive Touch Bar 2.0 / Pinned Controls / Inbox, without duplicating the same widgets on both screens.
