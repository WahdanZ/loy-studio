# 07 · Competitive Design Benchmark

[← Index](README.md)

**Limitation:** the review workspace can't fetch external sites (network allowlist), so no reference screenshots were captured. The patterns below are long-standing, publicly documented interaction patterns of each product, described rather than pictured. Validate visuals before using them in a presentation.

| Reference | Pattern worth borrowing | LOY problem it solves | How to adapt | Don't copy |
|---|---|---|---|---|
| **Apple Home** | Scenes as large tappable tiles above device tiles; a status summary at top; device detail opens as a focused sheet with only relevant controls | UX-07 (Home doesn't show desk state), UX-10 (chip overload) | Home: scene strip above screen tiles. Screen detail shows capability-filtered controls only. | Hiding automations deep in a separate tab with poor "why did this happen" visibility |
| **Home Assistant** | Logbook/"activity" that names the automation that changed an entity; automation editor in *When / And if / Then do* blocks; trace view | UX-02, scenario #8 "why did it change" | Rule sentence When → Then → Until. Activity with reason per row. "Last ran". | YAML-first configuration. Dashboards of everything. Developer-centric density as the default. |
| **Elgato Stream Deck** | Drag actions from a categorized library onto a grid that mirrors the physical device; per-profile (per-app) layouts | Layout Builder (UX-11), Control deck | Builder shows a device-shaped grid. The catalog is filtered by device. Layouts per scene ≈ profiles. | Tiny key icons as the only label. Profile switching that's invisible to the user. |
| **Philips Hue** | Scenes previewed by their colors before applying; "Natural light" style time-based scenes on a timeline | Scene comprehension, time rules | Scene cards show LED content + layout thumbnails. "Today" timeline for time rules. | Room-first hierarchy (LOY has one desk; rooms don't apply) |
| **Raycast** | Command palette for everything, with fuzzy search and keyboard-first actions | Daily speed for P1 | ⌘K: switch scene, start focus, open screen, navigate | Hiding primary features *only* behind the palette |
| **Linear** | Calm dark UI: neutral surfaces, one accent, dense lists, inspector panel; small, consistent type scale; subtle status colors | UX-29 nesting, UX-40 style sprawl | Token system ([09](09-design-system.md)): 4 radii, 7 type sizes, list + inspector pattern | Monochrome to the point of losing scene color meaning |
| **Notion** | Progressive disclosure via toggles; settings grouped in one modal with a left list | Settings sprawl (UX-17) | Settings as grouped list; Advanced collapsed | Everything-is-a-block flexibility (not needed) |
| **Things 3** | Restraint: one primary action per view, generous but purposeful whitespace, quick-entry | UX-21 competing primaries | ≤1 primary per view | Extreme minimalism that hides status |
| **Figma** | Left layers/assets, centre canvas, right properties inspector; contextual toolbar | Studio layout (UX-31) and Layout Builder | Studio: tool rail + canvas + inspector. Builder: catalog + device + props. | Multiplayer and pro complexity |
| **Procreate** | Gesture shortcuts (two-finger tap undo: already in LOY), minimal chrome around the canvas, quick color | Studio on touch | Keep existing gestures. Collapse chrome on phones. | Hidden gestures as the *only* way to do something |
| **Aseprite** | Pixel-specific tools, timeline with frames and onion skin, single-key tool shortcuts, pixel grid | Studio Animate mode | Bottom frame strip only in Animate. B/E/G/I shortcuts. | Dense retro UI chrome |
| **Divoom (Pixoo app)** | Huge content gallery with one-tap send to a pixel display; clock faces as a category | Library | Library tabs (Clocks, Animations…). Show = override. | Social feed, cloud accounts, ads (contradicts local-first) |
