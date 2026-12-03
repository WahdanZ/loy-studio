# P4 Display Roles, Coordination & Responsive Layouts

---

## 1. Capability-Driven Display Roles (`DisplayRole.kt`)

Display roles are **user-configured** in Settings (`DeskSettings.displayRole`), never hardcoded to specific device model strings.

| Role ID | Label | Typical Device Example | Default StandBy Pages | Primary Job |
| :--- | :--- | :--- | :--- | :--- |
| `information` | **Information Display** | Galaxy A17 (desk glance) | `Clock`, `Today`, `Timeline`, `Developer`, `Notifications`, `Focus`, `Media` | Glanceable time, schedule, timeline, build status, and privacy-safe unread indicator |
| `interactive_control` | **Interactive Control** | Galaxy Z Flip5 (unfolded below monitor) | `Control Deck (Touch Bar 2.0)`, `Notifications`, `Developer`, `Media`, `Clock` | Contextual Mac controls, pinned actions, task triggers, and quick inbox triage |
| `hybrid` | **Hybrid Display** | Single phone / Tablet | `Today`, `Control Deck`, `Timeline`, `Developer`, `Notifications`, `Focus`, `Media`, `Clock` | Balanced glance + control on one screen |
| `shared_room` | **Shared Room Display** | TV / `/display` / guest tablet | `Clock`, `Focus`, `Pixel` | `room_safe` public ambient view — zero personal notifications, titles, or privileged controls |
| `ambient` | **Ambient Display** | Bedside / secondary OLED / 64×64 LED | `Clock`, `Pixel`, `Focus` | Minimal distraction, clock-only and ambient scene status |

### Multi-Display Coordination Rules
- When an `information` display and an `interactive_control` display connect to the same Mac hub:
  - Both share the **same Context Engine revision and active Scene**, so switching to `Coding` automatically surfaces Developer status on the Information display and Developer actions on the Control display.
  - Low-priority notifications **never** auto-interrupt either display; they update the quiet unread badge.
  - Manual user overrides (manual page selection or manual Touch Bar profile lock) always take precedence over automatic scene switching.

---

## 2. Responsive Breakpoints (`LoyViewport`)

Computed dynamically from `BoxWithConstraints` (`maxWidth`, `maxHeight`):

| Viewport Class | Condition | Examples | Layout Pattern |
| :--- | :--- | :--- | :--- |
| `COMPACT_PORTRAIT` | `maxWidth < 560.dp && maxHeight > maxWidth` | Galaxy A17 Portrait (~412×915dp), Flip5 Portrait (~412×1004dp) | Single-column vertical rhythm; stacked hero + detail panes; 2-column Stream Deck grid |
| `WIDE_LANDSCAPE` | `maxWidth >= 560.dp && maxWidth < 960.dp && maxWidth >= maxHeight` | Galaxy A17 Landscape (~915×412dp), Flip5 Landscape (~1004×412dp) | True 2-pane horizontal split (no stretched portrait); horizontal Touch Bar or 4-column Stream Deck grid |
| `TABLET_WIDE` | `maxWidth >= 960.dp` | Tablets / Desktop preview | 2-pane or 3-zone split with generous desk-distance typography |

---

## 3. Adaptive Touch Bar 2.0 Layout Modes

Users can switch Touch Bar layout directly from the Control Deck header (persisted in `DeskSettings.touchBarLayout`):

1. **Compact Horizontal Touch Bar (`touch_bar`):** Single-row scrollable/fixed horizontal strip (best for wide unfolded Flip5 landscape), keeping Context Actions, Pinned strip, and System/Inbox controls visible simultaneously.
2. **Stream Deck Grid (`stream_deck`):** Fixed-slot tactile grid (4 columns in landscape, 2–3 columns in portrait, ≥56dp key height) where each action occupies a stable coordinate so muscle memory never breaks.
3. **Expanded Control Deck (`expanded`):** Full 6-zone workspace with Context Header, Profile Override rail, Developer Task Progress strip, Contextual Grid, Pinned Strip, and System Controls.
