# Track 05 - Desktop and browser integration

Targeted integration only; broader UX review is already complete

## Role and constraints

Act as a principal product / visual designer and senior engineer. Repository: https://github.com/WahdanZ/loy-studio. Work against the latest checked-out branch; record its commit. Read START_HERE.md and open prototypes/LOY_Design_Lab.html plus the supplied original clock lab and relevant plans. Use them as a baseline; preserve strengths, document departures, and refine instead of starting from scratch. Use the approved LOY Design Language. Preserve existing local-first architecture, permissions, asset identifiers, saved configuration and user data. Verify claims against source and actual output; label simulations and unsupported capabilities. Produce design artifacts and isolated prototypes first; do not modify production files or open implementation PRs before approval. After approval, use small reviewable PRs, regression tests and rollback instructions. Do not introduce a new production framework just for visual polish.

## Integrate existing work

Review the approved UX audit and current app/static files, builder, screen management, gallery, automation and browser display. Do not restart a broad audit or redesign unrelated desktop screens. Add the approved shared appearance and scene vocabulary where necessary.

## Configuration and previews

Expose physical panel assets and rendering strategy in the gallery; provide realistic hardware previews, device-specific brightness and day/night variants. Expose phone page ordering, widget stacks, control deck config and explicit remote-management policy in the existing layout builder. Browser display can opt into appropriate StandBy layouts without pretending to have charging sensors or native capabilities.

## Protect workflows

Keep existing assets, favorites, scheduling, pairing, privacy, creative editor and API semantics. Avoid a big-bang redesign. Test responsive views, old clients, desktop/mobile PWA compatibility, existing schedules and configuration sync. Deliver limited file-level integration plan and screenshots for review.

## Output rule

Show evidence, concrete decisions, changed file candidates, dependencies, acceptance criteria, risks and unverified assumptions. Stop at design approval unless implementation is explicitly authorized.
