# LOY Studio — Design package v2

One visual identity, two rendering systems, shared scene semantics. Physical LED redesign takes priority; phone StandBy is a separate track. This bundle supersedes the earlier master plan and prompts. Earlier detailed PDFs are supporting references, not independent conflicting specifications.

## Start now

1. Extract this entire folder into `docs/redesign/` in the LOY Studio repository. Keep the relative paths unchanged.
2. Open `prototypes/LOY_Design_Lab.html` in a browser. Compare the physical LED and phone concepts, toggle appearance, select scenes, inspect the GIFs. Open the original clock prototype for additional faces.
3. Read `plans/LOY_Unified_Design_Master_Plan_v2.pdf`.
4. Give your coding agent `START_AGENT_PROMPT.md`, then run only Track 01. Require a design approval checkpoint. No production changes yet.
5. After approval, run Tracks 02 and 03 on separate branches or worktrees. Establish Track 04 contracts early; integrate after agreement. Track 05 is targeted integration, not a repeat desktop audit. Track 06 validates before release.

## Contents

- `plans/`: revised 11-page master PDF, plus earlier detailed StandBy and clock plans.
- `prompts/`: six independently executable Markdown prompts and a ZIP of those prompts.
- `prototypes/`: unified Design Lab (12 native LED concepts, seven phone screens, sample data, three palettes, basic mock scene/brightness/media controls, Moment preview and 12 animated GIFs); original six-face clock HTML and gallery; lab screenshot.
- `assets/`: original 12 native 64x64 GIF files, manifest, ZIP and static/animated previews.
- `reference/`: original StandBy Markdown and desktop screenshot.

## Evidence and limitations

Repository baseline reviewed earlier: commit `35748508b8de0f7246ed5b553524309e60ad5723`, 52 catalogued GIFs and 15 RTC clock layouts. Recheck the current branch. The unified lab recreates the earlier in-chat designs as a portable HTML reference and embeds the supplied GIFs. The original clock prototype is preserved unchanged. Browser smoke checks covered all 12 GIF dimensions/load, scene selection, theme switching, page navigation and Moment dismissal, using the HTML content loaded into Chromium. Local file navigation was restricted by the test environment. No real hardware, Android or BLE testing was performed. Not all 52 repository GIFs are bundled; Track 02 must inventory them. Mock data and controls are intentionally not connected to hardware. Firmware glyph fidelity, adaptive sensor behavior, full portrait layouts and production state/command handling remain implementation and validation tasks.
