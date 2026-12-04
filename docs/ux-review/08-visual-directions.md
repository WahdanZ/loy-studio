# 08 · Visual Design Directions

[← Index](README.md) · Rendered comparison: `screenshots/proposed/visual_directions.png` (source `prototype/directions.html`)

_The rendered comparison image is in git history (see the [index](README.md))._

## Directions

**A · Native macOS productivity.** System materials: translucent sidebar, `#1e1e20` window, system blue, SF metrics, 5–6px radii. Feels like Finder, Notes or System Settings.

**B · Premium smart-desk control center** *(recommended)*. Neutral near-black surfaces (`--n-0…n-2`), one blue accent, scene hues used only as dots and stripes, dense lists with an inspector, 4 radii and 7 type sizes. LED previews are always true black, so they're the most vivid thing on screen. This is the language the prototype uses.

**C · Creative pixel workspace.** Monospace uppercase labels, phosphor green, dashed rules, 2px radii, a subtle glow on the scene name. It echoes the LED panel and Android's existing "Pixel look".

## Evaluation (1 = poor, 5 = best; reasoned, not measured)

| Criterion | A Native | B Control center | C Pixel |
|---|---|---|---|
| Readability | 5 | 5 | 2 (uppercase mono slows reading, see UX-19) |
| Accessibility | 3 (white on system blue `#0a84ff` = 3.65:1, fails AA for small button text) | 5 (all text tokens ≥ 5.6:1, verified) | 2 (green-on-black is fine; glow + all-caps hurt dyslexic readers) |
| Professional appearance | 5 | 5 | 3 |
| Information density | 4 | 5 | 3 (letter-spacing costs width) |
| Long-term maintainability | 3 (chasing macOS materials per OS release; pywebview vibrancy limits) | 5 (plain tokens) | 4 |
| Desktop usability | 5 | 5 | 3 |
| Mobile compatibility (PWA, Android, `/display`) | 2 (looks foreign off macOS) | 5 | 4 |
| Implementation complexity in vanilla CSS | Medium (backdrop-filter, vibrancy) | Low (tokens + components in [09](09-design-system.md)) | Low |
| Product personality | Low | Medium | High |

## Recommendation

**B everywhere, with contextual C accents in two places:**
1. **Studio**: tool rail and canvas surround may use `--font-pixel` for frame numbers and the canvas ruler. The rest of the chrome stays B.
2. **Always-on displays** (Android Pixel look, `/display`): already C-like by design, and that's correct for glanceable, burn-in-aware screens.

Why not A: LOY runs on Windows, Android, any browser and the LED panel. A native-Mac look makes every non-Mac surface feel second-class, and system blue competes with the scene colors, which carry meaning. B keeps A's restraint (density, small radii, no decoration) without OS-specific materials.

**What's deliberately removed from today's style** (`app/static/style.css`): radial gradient page glow (`body` background), `backdrop-filter` glass on cards and dock (8 uses), `--accent-glow` shadows, 20px card radii, emoji as icons, card-within-card nesting, badge pills on every card header ("Local", "MCU", "Hardware", "1-Tap": decorative, no information).

**Dark mode** is the default. It's calm because there's no glow, no gradients, low-contrast borders (6–10% white), and color reserved for status and scenes. **Light mode** ships from the same tokens (`[data-theme="light"]`; try `prototype/index.html?theme=light`). It's a preference for daytime desk use, not a separate design.
