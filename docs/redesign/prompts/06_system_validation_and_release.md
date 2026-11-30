# Track 06 - System validation and release

Final quality gate for all approved workstreams

## Role and constraints

Act as a principal product / visual designer and senior engineer. Repository: https://github.com/WahdanZ/loy-studio. Work against the latest checked-out branch; record its commit. Read START_HERE.md and open prototypes/LOY_Design_Lab.html plus the supplied original clock lab and relevant plans. Use them as a baseline; preserve strengths, document departures, and refine instead of starting from scratch. Use the approved LOY Design Language. Preserve existing local-first architecture, permissions, asset identifiers, saved configuration and user data. Verify claims against source and actual output; label simulations and unsupported capabilities. Produce design artifacts and isolated prototypes first; do not modify production files or open implementation PRs before approval. After approval, use small reviewable PRs, regression tests and rollback instructions. Do not introduce a new production framework just for visual polish.

## Compare and measure

Record baseline and after results on actual 64x64 hardware and target Android phone. Compare all changed assets and critical screens, readability, visual alignment, animations, transfer performance, command latency, reconnection, long-running power/heat and accessibility. Report real measurements, not invented benchmarks.

## Regression and rollout

Test existing protocol, RTC offline operation, flash programs, temporary alerts, double buffering, saved IDs/favorites, user uploads, scene priority, old clients, permission checks, layouts, local settings and themes. Use deterministic screenshots and fixtures; include boundary data, long titles and invalid values. Keep existing functionality unless explicitly approved for deprecation.

## Release decision

Deliver a pass/fail matrix, known limitations, remaining device tests, asset migration map and rollback instructions. No merge of visual changes that compromise hardware reliability or hide data errors. Update documentation and release notes only after validated implementation.

## Output rule

Show evidence, concrete decisions, changed file candidates, dependencies, acceptance criteria, risks and unverified assumptions. Stop at design approval unless implementation is explicitly authorized.
