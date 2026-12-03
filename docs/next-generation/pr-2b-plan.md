# PR 2B Plan — Intelligent Context Engine & Adaptive Touch Bar Foundation

- **Branch:** `feat/nextgen-p2-context-engine` (stacked on PR 2A `66a2af4`, **uncommitted**, awaiting review)
- **Feature Flag:** `LOY_NEXTGEN_CONTEXT=0` (**OFF by default**; Native Touch Bar experiment `LOY_EXP_TOUCHBAR_MIRROR=0` **OFF by default**)
- **Primary ADR:** [ADR-003-touchbar-semantic-first.md](adrs/ADR-003-touchbar-semantic-first.md)

---

## 1. Scope Implemented

1. **Event-Driven macOS Context Engine (`app/context/engine.py`):**
   - Uses PyObjC `NSWorkspaceDidActivateApplicationNotification` (with `frontmostApplication()` seed/fallback) and deterministic debouncing (`debounce_ms = 120` default).
   - Tracks ONLY canonical `bundle_id`, `app_name`, `activated_at`, `context_revision`, optional registered `workspace_id`, `scene`, `accessibility_status`, `context_status`, and provider status — zero window titles, document contents, or full filesystem paths.
   - Keeps active app context, resolved profile, and desk scene strictly separate (e.g., Android Studio active while Focus scene stays enabled).
2. **Composable Adaptive Action Providers (`app/context/providers.py`):**
   - `SystemActionProvider`, `ApplicationProfileProvider`, `AccessibilityActionProvider`, `IntegrationActionProvider`, `UserPinnedActionProvider`, and `OptionalNativeTouchBarProvider` (off by default, zero private SPI usage).
   - Every action carries `action_id`, `label`, `icon`, `category`, `provider`, `available`, `disabled_reason`, `required_permission`, `required_scope`, `applicable_bundles`, `requires_confirmation`, `context_revision`, `maturity`, `pinned`.
3. **Curated Application Profiles (`app/context/profiles.py`):**
   - Bundle-ID-driven profiles for Android Studio / IntelliJ (with Flutter developer profile prepared; PR 2C actions explicitly marked `maturity="future"`, `available=False`), VS Code, Safari/Chrome/Firefox/Arc/Brave, Finder, Music/Spotify/TV, Zoom/Teams/FaceTime/Slack, and Generic Desk fallback.
4. **Public macOS Accessibility Integration (`app/context/accessibility.py`):**
   - Public `ApplicationServices.framework` `AXIsProcessTrusted()` check via stdlib `ctypes`.
   - Curated semantic menu mappings only (zero unrestricted UI automation); degrades gracefully when denied/revoked.
5. **Native Touch Bar Feasibility Study (`research/native-touchbar-feasibility.md`):**
   - Empirically tested on `MacBookPro18,3` (`macOS 26.0`, `Xcode 26.3`, SIP enabled). Verdict: negative for production pixel mirroring (`TouchBarServer` not running, `DFRFoundation` private-only); Semantic-First Adaptive Touch Bar confirmed.
6. **Android Adaptive Touch Bar UI & Event Sync (`mobile/android/desk/`):**
   - Reuses single `HubClient` WebSocket (no second connection manager).
   - Added `AdaptiveContext.kt` (`AdaptiveContextState`, `SemanticActionItem`, `AdaptiveTouchGuard`, `EventTimelineState` with `Prefs.eventsCursor` / `eventsEpoch` reconnect recovery) and native Track 01 Compose `AdaptiveTouchBarView.kt` integrated into `StandByScreen.kt` / `DeskPanelApp.kt`.
7. **Desktop & Menu Bar Integration:**
   - Added Adaptive Context card (active app, bundle ID, profile, Automatic/Manual selector, Accessibility status, providers, connected displays) to `app/static/automations.js` and profile status suffix to `desktop_app.py`.
