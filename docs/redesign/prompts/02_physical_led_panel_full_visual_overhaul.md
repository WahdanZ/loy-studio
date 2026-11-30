# Track 02 - Physical LED panel: full visual overhaul

All content on the native 64x64 panel, not the phone

## Role and constraints

Act as a principal product / visual designer and senior engineer. Repository: https://github.com/WahdanZ/loy-studio. Work against the latest checked-out branch; record its commit. Read START_HERE.md and open prototypes/LOY_Design_Lab.html plus the supplied original clock lab and relevant plans. Use them as a baseline; preserve strengths, document departures, and refine instead of starting from scratch. Use the approved LOY Design Language. Preserve existing local-first architecture, permissions, asset identifiers, saved configuration and user data. Verify claims against source and actual output; label simulations and unsupported capabilities. Produce design artifacts and isolated prototypes first; do not modify production files or open implementation PRs before approval. After approval, use small reviewable PRs, regression tests and rollback instructions. Do not introduce a new production framework just for visual polish.

## Discover and classify

Start from the supplied 12 physical-panel concepts and GIF pack; extend them to cover the entire current catalog. Inspect app/server.py, app/smart_features.py, app/transit.py, app/catalog.py, app/creative.py, protocol/commands.py, protocol/image_codec.py, mobile/localapi/hwClocks.js, mobile/assets/hw_clock_bg.json, tools/generate* and gifs/. Verify current inventory; baseline was 52 catalogued GIFs and 15 RTC presets. Render every existing asset, record dimensions, frame timings, palette, loop, file size and dependencies. Classify Keep / Refine / Redesign / Merge / Archive; keep all referenced IDs and favorites compatible.

## Clock and live data

Review all hardware and custom clocks: minimal, stacked, seconds, date/time, flip, neon ring, synthwave, HUD, retro handheld, terminal, galaxy, arcade, heartbeat, gradient and cyber frame. Redesign weather, workday calendar (retain full-day information as an optional view), next meeting, transit, focus and existing live status. Preserve true RTC time and background/mask compositing. Distinguish autonomous RTC from snapshots and host-updated screens. Fix preview fidelity using measured firmware glyph metrics; no invented autonomous analog hands, progress rings or time zones.

## Modes and assets

Redesign work modes and alerts as a family: coding, meeting/on air, focus, DND, coffee, lunch, away, night, recording, gaming, reading, workout, music, commuting, release and build states. Audit all ambient, arcade and seasonal GIFs, including Ramadan/Eid and Pixel Pack Vol. 1. Refine weak assets, consolidate duplicates with aliases, add meaningful variety. Produce native PNG/GIF and deterministic generation scripts; avoid stretched or downscaled art.

## Hardware lab

Build a standalone 64x64 design lab: original vs proposed animated assets, nearest-neighbor integer zoom, LED simulation, day/dark/red-night, brightness preview, sample data controls and rendering-strategy badges. Test real panel at 1-2 m, low/high brightness, live RTC with Mac offline, reconnect, alert restoration, flash schedules, BLE upload size/time and no flicker. Preserve program-slot semantics. Deliver a full review matrix, visual contact sheets, native assets, scripts and rollback plan.

## Output rule

Show evidence, concrete decisions, changed file candidates, dependencies, acceptance criteria, risks and unverified assumptions. Stop at design approval unless implementation is explicitly authorized.
