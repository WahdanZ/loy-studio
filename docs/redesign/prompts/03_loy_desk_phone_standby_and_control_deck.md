# Track 03 - LOY Desk phone: StandBy and Control Deck

Native Android foreground experience; no LED asset replacement

## Role and constraints

Act as a principal product / visual designer and senior engineer. Repository: https://github.com/WahdanZ/loy-studio. Work against the latest checked-out branch; record its commit. Read START_HERE.md and open prototypes/LOY_Design_Lab.html plus the supplied original clock lab and relevant plans. Use them as a baseline; preserve strengths, document departures, and refine instead of starting from scratch. Use the approved LOY Design Language. Preserve existing local-first architecture, permissions, asset identifiers, saved configuration and user data. Verify claims against source and actual output; label simulations and unsupported capabilities. Produce design artifacts and isolated prototypes first; do not modify production files or open implementation PRs before approval. After approval, use small reviewable PRs, regression tests and rollback instructions. Do not introduce a new production framework just for visual polish.

## Discover and design

Start from the supplied seven-page phone prototype and StandBy PDF. Refine the compositions rather than creating an unrelated design. Inspect DeskActivity, DeskPanelApp, DeskGrid, Prefs, Theme.kt, PixelText.kt, LedMirror.kt, cards, role permissions and WebSocket state. Verify feat/desk-pages and actual branch status. Capture portrait and landscape. Create high-fidelity prototype before production changes. Use native Compose conventions and the shared visual language.

## Seven screen experiences

Configurable horizontal pager: Clock (digital, analog, flip, pixel, world, editorial), Today (two independently swipeable smart stacks), Focus (actual countdown), Music (artwork and supported controls), Pixel (mirror vs local gallery), Control Deck (large scene/action tiles and editing mode), Developer (agent states and Mac stats). Default Clock, Today and Deck; others opt-in. Improve portrait Deck too. Show acknowledged command state, targets, pending/failure and unsupported controls.

## Interaction and lifecycle

Horizontal swipe switches pages, vertical swipe changes variations or stack items; tap reveals controls; long press opens customization. Provide accessible alternatives and gesture arbitration for sliders. Persist page/variation, reorder and enable pages. Define manual/pinned/smart stack policies; manual selection retained for configured duration. Auto-enter foreground StandBy on landscape charging if enabled; optional battery/manual entry. Manual exit suppresses re-entry until trigger changes. Handle rotation, resume, disconnect and Android restrictions.

## Theme and validation

Support light, dark, adaptive and red night across media, dialogs and Moments. Sensor hysteresis with schedule fallback, dimming, reduced motion, optional screen-off and burn-in mitigation. Test physical Samsung, both orientations, TalkBack, large fonts, nested swipes, offline cache, state restoration and extended charging/thermal/CPU behavior. Deliver prototype, screenshot matrix, file-level Compose plan, acceptance tests and incremental PR sequence.

## Output rule

Show evidence, concrete decisions, changed file candidates, dependencies, acceptance criteria, risks and unverified assumptions. Stop at design approval unless implementation is explicitly authorized.
