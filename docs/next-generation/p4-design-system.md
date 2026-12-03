# P4 Design System Specification (`LoyDesignSystem.kt`)

Reuses Track 01 semantic color palettes (`Theme.kt` / `docs/redesign/deliverables/01-design-language/tokens.json`) without introducing glassmorphism, neon glow, or unnecessary gradients.

---

## 1. Surface Hierarchy & Semantic Colors (Track 01)

| Token | Dark OLED (`default`) | Light (`day`) | Red Night (`red_night`) | Role |
| :--- | :---: | :---: | :---: | :--- |
| `bg` | `#050507` | `#F0F0EC` | `#070000` | Root OLED canvas |
| `surface` | `#15171C` | `#FFFFFF` | `#160403` | Primary container / pane |
| `surfaceRaised` | `#1B1C21` | `#F7F7F4` | `#1B0504` | Interactive key / elevated tile |
| `border` | `#31343A` | `#D1D2D5` | `#37100D` | Subtle 1dp structural hairlines |
| `textPrimary` | `#F2F2F4` | `#17191D` | `#BD352E` | Primary labels & time |
| `textSecondary` | `#B6B8C0` | `#43464D` | `#9E2B24` | Subtitles & metadata |
| `textMuted` | `#92939A` | `#63656C` | `#83251E` | Section headers, timestamps |
| `coding / ok` | `#57D7A1` | `#1E6F4B` | `#A32C23` | Coding scene, connected, test pass |
| `focus / info` | `#66B9F1` | `#235EA7` | `#B42D25` | Focus scene, running task, info |
| `attention / break` | `#EFB066` | `#995516` | `#B52D24` | Break, AI needs you, unread alerts |
| `meeting / danger` | `#FA574F` | `#B42321` | `#C7372C` | Meeting ON AIR, test fail, error |

> **Accessibility Rule:** Color is **never** the sole indicator of status. Every status pill pairs a semantic glyph/dot, concise text label, and semantic color.

---

## 2. Typography Scale (System Font + Tabular Numerals `tnum`)

| Style | Compact / Portrait | Wide / Landscape | Weight | Usage |
| :--- | :---: | :---: | :---: | :--- |
| `clockHero` | `72.sp` | `108.sp` | Light / Thin (`tnum`) | Clock-only Minimal & Editorial hero |
| `clockMedium` | `44.sp` | `56.sp` | Light (`tnum`) | Today time, Dual clock, Focus timer |
| `displayTitle` | `22.sp` | `28.sp` | SemiBold | Next event, Track title, Workspace |
| `sectionTitle` | `15.sp` | `17.sp` | SemiBold | Pane titles, Timeline items |
| `controlLabel` | `13.sp` | `14.sp` | SemiBold | Touch Bar & Stream Deck keys |
| `body` | `13.sp` | `14.sp` | Normal | Subtitles, summaries, disabled reasons |
| `overline` | `11.sp` | `11.sp` | SemiBold (`1.5.sp` tracking) | Section kickers (`PLANNED`, `OBSERVED`, `UP NEXT`) |

---

## 3. Spacing, Shape & Touch Targets

- **Spacing Scale:** `4.dp` (xs), `8.dp` (sm), `12.dp` (md), `16.dp` (lg), `24.dp` (xl), `32.dp` (xxl).
- **Corner Radii:** `8.dp` (chips/badges), `12.dp` (keys/action tiles), `16.dp` (panes/cards), `999.dp` (pills).
- **Minimum Touch Target:** `48.dp × 48.dp` enforced on all primary action keys, media controls, focus toggle, and navigation items.
- **Motion:** Restrained `180ms` state transitions (`animateColorAsState` / `animateFloatAsState`); zero perpetual decorative animations; respects OLED thermal and burn-in budgets.

---

## 4. Reusable Component Primitives (`LoyDesignSystem.kt`)

1. `LoyViewport` (`COMPACT_PORTRAIT`, `WIDE_LANDSCAPE`, `TABLET_WIDE`) computed from `BoxWithConstraints`.
2. `LoySurfaceCard` — clean neutral surface with 1dp border and consistent padding (never over-padded or nested-scrollable).
3. `LoyStatusPill` — icon/dot + text + semantic color (`Connected`, `Reconnecting`, `Offline`, `Focus`, `ON AIR`, `AI Attention`).
4. `LoyActionKey` — ≥48dp tactile key with fixed height, stable label slot, pending/disabled badge, and clear visual affordance.
5. `LoyProgressBar` — crisp 6dp rounded horizontal progress indicator with tabular percentage label.
6. `LoyEmptyState` — consistent offline, permission-required, and empty-data presentation with actionable recovery hint.
7. `LoyPageNavBar` — low-brightness OLED-safe bottom navigation strip showing active page, tap-to-jump tabs, and unread notification badge.
