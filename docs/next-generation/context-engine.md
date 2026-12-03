# Intelligent Context Engine Architecture (`app/context/`)

## 1. Separation of Concerns

| Concept | Owner | Example |
| :--- | :--- | :--- |
| **Active Application Context** | `ContextEngine` (`NSWorkspace` bundle ID) | `com.google.android.studio` (`Android Studio`) |
| **Adaptive Profile** | `resolve_profile_id(bundle_id, manual_override)` | `android_studio` (or manual override `meeting`) |
| **Desk Scene** | `DeskOS.scene` (rules, manual, or timer) | `focus` (unchanged when switching between Safari and Android Studio) |

## 2. Composable Provider Pipeline (`AdaptiveActionResolver`)

1. `ApplicationProfileProvider` → curated actions for `profile_id`
2. `AccessibilityActionProvider` → curated menu-mapped actions (marked `available=False`, `required_permission="accessibility"` unless `AXIsProcessTrusted() == True`)
3. `IntegrationActionProvider` → workspace-scoped integration actions (prepared for PR 2C)
4. `UserPinnedActionProvider` → persistent user-pinned controls
5. `SystemActionProvider` → always-available media/scene controls
6. `OptionalNativeTouchBarProvider` → strictly off behind `LOY_EXP_TOUCHBAR_MIRROR=0` (never calls private Apple SPIs)

Every resolved `ContextActionBundle` binds `context` and `actions` to the same monotonic `context_revision` and annotates actions requiring missing device scopes as `available=False` (`Requires scope <scope>`).

## 3. Stale-Context & Accidental-Tap Protection

- **Client-side (`AdaptiveTouchGuard` in `AdaptiveContext.kt`):** Refuses context-action taps within `350 ms` of a foreground app switch (`CONTEXT_SETTLE_MS`) or when `action.contextRevision != context.contextRevision`.
- **Server-side (`CommandRouter` + `ContextEngine.validate_execution_context`):** Rejects any `command.request` whose `context_revision != desk.current_context_revision()` with `status: "rejected", error: "stale_context"`.
