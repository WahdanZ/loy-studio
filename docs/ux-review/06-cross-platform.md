# 06 · Cross-Platform Experience Strategy

[← Index](README.md)

**Principle:** one vocabulary (Desk, Scene, Screen, Rule, Override, Library, Studio) everywhere, and a **different job per surface**. Don't shrink the desktop. Give each surface the subset its context needs.

## Surface roles

| Surface | Type | Job | Must have | Must not have | Today (verified) | Change |
|---|---|---|---|---|---|---|
| **Mac app** (pywebview) | Configuration + control + creative | Everything | Full IA (Option B) | — | 5-tab UI + hidden routes | Full redesign ([05](05-screen-redesigns.md)) |
| **Windows app** (`.exe`) | Same as Mac, minus macOS integrations | Control, library, studio | Capability-gated: no Mac context rules, calendar via ICS only, no menu bar (system tray later) | Mac-only rules shown as available | Same UI, Mac-only features fail at runtime | Server `capabilities` hides EventKit, NSStatusBar and Mac stats features (BE-1) |
| **Menu bar** | Control surface | Fastest daily changes | Scenes (✓ current), Resume automatic, Focus start/stop with time left, LED power + brightness, join requests, Open | GIF lists, 22 work modes, clocks submenu (→ Library) | Two implementations of LED-only menus (`desktop_app.py`, `macos/menubar_app.py`) | One implementation in the frozen app. Scene-based. The rumps app becomes a thin wrapper or is retired. |
| **Phone PWA over LAN** (`app/static` on iPhone/Android) | Remote control | Change the desk from the couch or desk | Home (scene strip, screens, focus), Screens (status, power, brightness, override), Library (show on panel), Studio light (draw, send) | Rule editing, layouts, deck, LAN/updates settings (Mac-only today; keep it that way) | Same desktop UI with a dock. Displays hidden on phones. | Tab bar: Home · Screens · Auto (read-only + pause) · Library · Settings. Studio is reachable from Library. |
| **Capacitor phone app** (direct BLE, no Mac) | Standalone LED controller | Use the panel without a Mac | LED controls, Library, Studio, hardware clocks | Anything returning 501 | Shows weather, calendar, schedule, automations, image, video, LAN and updater, which all fail (UX-13) | `capabilities` from `mobile/localapi` hides them. Home shows "No desk host: LED-only mode" with one screen. |
| **Android LOY Desk: Display role** | Always-on passive display | Glanceable desk state | Big clock, scene banner, next meeting, focus, LED mirror; burn-in drift, night dimming | Configuration UI on the display itself (beyond Settings) | Compose app with Pixel look, pages, volume-key paging | Keep. Align card names with the catalog ("Scene buttons", "LED mirror"). Make the scene banner use the same color tokens. |
| **LOY Desk: Remote role** | Remote control (touch) | Scenes, joins, layouts, rules from a phone | Same IA subset as the PWA remote | Deck command editing, granting roles (already refused server-side) | `RemoteScreen.kt`: Now, Join requests, Displays, Layout, Rules | Rename to match: Home, Screens, Automations. Use the same "until" menu on scene tap. |
| **LOY Desk: Host role** | Host device | Run the desk with no Mac | Host status + the Remote IA | Mac-only cards and rules (already hidden) | `HostScreen.kt`, `HostServer` | Label clearly: "This phone is the host". Same host-status component as the Mac sidebar footer. |
| **Browser `/display`** | Always-on passive display | Same as Display role on any device | Fullscreen (Fullscreen API), wake lock, burn-in drift, reconnect state | Settings beyond "Leave desk" | `display.html/js/css` | Add wake lock + "Reconnecting…" overlay. Reuse tokens. |
| **Physical LED panel** | Passive display | Scene content, alerts | Scene GIF/clock, alert flash on Slot 3, off at Night | — | Driven by two models (UX-01) | One model: scene content + explicit override |
| **Google Home (Matter)** | Voice/tile control | Power, brightness, scenes | Switches mapped to Desk scenes | LED-only "modes" that desync | LED modes | Map to `/api/desk/admin/scene` (BE-4) |

## Interaction guidance per surface

| Concern | Desktop | Phone remote | Always-on display (phone/browser) |
|---|---|---|---|
| Targets | 28px controls, 24px small | ≥44px (`--touch-target`); `pointer: coarse` raises small buttons to 36px+ | Tap anywhere → controls for 5 s |
| Gestures | Drag in Layout Builder, Studio | Swipe between screens in detail; long-press scene = "until" menu | Swipe pages; volume keys (Android, existing) |
| Orientation | n/a | Portrait primary. Landscape: scene strip 6-across, screens 4-across. **Known gap:** phones in landscape ≥780px wide get the compact desktop rail, not the tab bar. Add `(pointer: coarse) and (max-height: 500px)` to the tab-bar breakpoint. | Both. Browser display defaults to landscape layouts (4×3 grid). |
| Glanceability | Scene name 28px | Scene name 22px | Clock and scene readable at 2 m: scene banner uses color fill + label |
| Burn-in | n/a | n/a | Keep the existing pixel drift + night dim (Android). Add the same drift to `/display`. Avoid static bright UI chrome. |
| Fullscreen | n/a | n/a | Browser: Fullscreen + Screen Wake Lock APIs. Android: existing immersive mode. |
| Offline / host lost | Full-shell state (prototype `?state=hostdown`) | Same, read-only snapshot | "Reconnecting to desk…" small banner. Keep showing the last state, dimmed, with the clock still live. |

## Shared terminology (enforced across Kotlin strings, JS labels, menu bar)

See [09 › Product vocabulary](09-design-system.md#product-vocabulary). Android strings to align (examples): "Displays" → "Screens", "Mode" → "Scene", "ON AIR" stays as the *LED content name* of the Meeting scene, never as a scene name.
