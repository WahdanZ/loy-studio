# Track 01 - Shared design language

Foundation for both devices

## Role and constraints

Act as a principal product / visual designer and senior engineer. Repository: https://github.com/WahdanZ/loy-studio. Work against the latest checked-out branch; record its commit. Read START_HERE.md and open prototypes/LOY_Design_Lab.html plus the supplied original clock lab and relevant plans. Use them as a baseline; preserve strengths, document departures, and refine instead of starting from scratch. Use the approved LOY Design Language. Preserve existing local-first architecture, permissions, asset identifiers, saved configuration and user data. Verify claims against source and actual output; label simulations and unsupported capabilities. Produce design artifacts and isolated prototypes first; do not modify production files or open implementation PRs before approval. After approval, use small reviewable PRs, regression tests and rollback instructions. Do not introduce a new production framework just for visual polish.

## Audit and contract

Review the supplied interactive design baseline first and compare it with the current repo. Inventory existing fonts, colors, icons, scenes, states and motion. Establish a canonical semantic registry for scenes, status, alert severity and appearance. Separate shared meaning from platform-specific rendering. Define day/dark/red-night LED palettes, phone light/dark/red-night/adaptive themes, semantic color fallbacks and contrast rules.

## Visual grammar

Design a shared icon family in two representations: native integer-grid pixel assets and scalable phone vectors. Define 3x5, 5x7 and display glyphs for host-rendered pixels; phone typography follows platform conventions. Define spacing, alignment, safe margins, animation pacing and reduced-motion behavior. Build examples for Coding, Meeting, Focus, Break, Away, Night, success and error.

## Deliver and verify

Produce design-language.md, a machine-readable semantic token/scene registry, palette and icon reference sheets, representative phone and LED mockups and a compatibility/migration policy. Validate semantic equivalence, readability and red-night behavior across both targets. Do not force identical geometry, colors or font implementations across surfaces.

## Output rule

Show evidence, concrete decisions, changed file candidates, dependencies, acceptance criteria, risks and unverified assumptions. Stop at design approval unless implementation is explicitly authorized.
