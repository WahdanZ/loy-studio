# Track 04 - Shared scenes, alerts and synchronization

Behavior contract between the two independent visual surfaces

## Role and constraints

Act as a principal product / visual designer and senior engineer. Repository: https://github.com/WahdanZ/loy-studio. Work against the latest checked-out branch; record its commit. Read START_HERE.md and open prototypes/LOY_Design_Lab.html plus the supplied original clock lab and relevant plans. Use them as a baseline; preserve strengths, document departures, and refine instead of starting from scratch. Use the approved LOY Design Language. Preserve existing local-first architecture, permissions, asset identifiers, saved configuration and user data. Verify claims against source and actual output; label simulations and unsupported capabilities. Produce design artifacts and isolated prototypes first; do not modify production files or open implementation PRs before approval. After approval, use small reviewable PRs, regression tests and rollback instructions. Do not introduce a new production framework just for visual polish.

## State ownership

Inspect desk_os, desk_rules, desk_layout, server, native Android state, browser display and layout messages. Define desk scene, per-device presentation and temporary override separately. Host owns shared live desk state; local appearance/preferences remain local unless explicit Mac-managed policy. Preserve Display/Remote/Host capabilities and existing permission boundaries.

## Moments and alerts

Define stable event IDs, priority, deduplication, expiration, quiet hours, DND, privacy, dismissal and restoration. Same event semantics on LED and phone; LED gets concise status/short animation, phone can show rich Moment. No newest-wins-only rule. Restore exact previous content, screen/variation and state where applicable. Keep existing LED alert slot and double-buffer behavior.

## Compatibility and tests

Add optional versioned config fields only when needed; old clients ignore additions. Separate live state updates from persisted layout. Explicitly distinguish whole-desk vs device-only actions, local gallery vs physical panel playback, and stale vs live data. Test reconnect, ordering, simultaneous events, failure, permissions, old clients, local override and host unavailable. Deliver state diagrams, contract fixtures and migration/rollback plan.

## Output rule

Show evidence, concrete decisions, changed file candidates, dependencies, acceptance criteria, risks and unverified assumptions. Stop at design approval unless implementation is explicitly authorized.
