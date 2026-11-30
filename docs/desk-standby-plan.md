# LOY Desk StandBy: plan

**Goal:** when the phone lies on its side and charges, LOY Desk turns into a calm, glanceable nightstand-style screen, in the spirit of iPhone StandBy: big widgets, a full-screen clock, a red night mode, and full-screen moments for what needs you. Upright or unplugged, it stays the normal dashboard.

**Status:** plan only. Builds on `feat/desk-pages` (pages, page dots, scene strip, bigger text), which should land first.

---

## 1. What StandBy does, and what LOY Desk gets

| iPhone StandBy | LOY Desk StandBy |
| :--- | :--- |
| Turns on when charging + on its side + idle | Same rule: landscape + charging (+ a setting to allow it on battery) |
| 3 views, swipe left/right: Widgets, Photos, Clock | 3 views: **Widgets**, **Pixel**, **Clock** |
| Widgets: two Smart Stacks side by side, swipe up/down in each | Two stacks of desk cards, swipe up/down; the stack picks the most relevant card by itself |
| Photos: featured photos | **Pixel**: the LED panel's live picture big, then your Library art as a slow slideshow |
| Clock: full-screen styles, swipe up/down to change | Clock faces: Big digital, Pixel (dot-matrix), Analog, Flip, World; swipe up/down |
| Night mode: everything in red when the room is dark | Red night mode from the light sensor, with Night hours / the Night scene as a fallback |
| Live Activities and calls go full screen | **Moments**: meeting starting, Claude Code needs you, focus done, a new screen wants to join |
| Long-press to edit stacks | Long-press a stack to edit it on the phone; the Mac can set it per display too |
| Remembers the view per MagSafe charger | Remembers the last view (per Wi-Fi network as a stretch goal) |

## 2. What we already have

- Charging detection and keep-awake-while-charging (`DeskActivity`, `Prefs.keepAwake`).
- Night dimming of the backlight (`Prefs.nightDim`, night hours).
- Pixel look and a 5×7 dot-matrix clock (`PixelText.kt`), burn-in drift.
- LED mirror card (`LedMirror.kt`), Mac feed (music, stats, Claude Code), agenda, focus timer.
- Pages from `feat/desk-pages`: `DeskGrid.pages`, slideshow, page dots, scene strip, text that scales with the card.

## 3. How it behaves

1. **Enter:** phone turns landscape while charging (and StandBy is on in Settings). A soft 1 s fade, no flash.
2. **Leave:** upright, unplugged, or a tap on "Exit StandBy" in the long-press menu. Back to the normal dashboard and its pages.
3. **Navigate:** swipe left/right between the 3 views; swipe up/down inside a stack or the clock to change card/face. Volume keys step views (already how pages work).
4. **Smart stacks:** after 30 s without a touch, each stack shows its most relevant card (table below); touching it keeps your pick for 2 minutes.
5. **Moments:** urgent items take the whole screen for up to 30 s (or until tapped), then go back. One at a time, newest wins.
6. **Night:** when dark, every view switches to a red-on-black palette and the lowest brightness; no blue or white pixels.

### Smart stack: what comes to the top

| Priority | When | Card |
| :---: | :--- | :--- |
| 1 | A meeting starts within 10 minutes or is running | Meeting (title, countdown, join) |
| 2 | A Claude Code session needs you | Claude Code |
| 3 | The focus timer is running | Focus timer |
| 4 | Music is playing on the Mac or phone | Mac music / phone music |
| 5 | Otherwise | Your first card in that stack |

Default stacks: **left** = Clock + Agenda + Weather; **right** = Meeting + Claude Code + Focus timer + Mac music + Mac stats.

## 4. Design rules

- One idea per view; text readable from 2 m (minimum ~28 sp for primary values in StandBy).
- Pure black background; no static bright elements (shift everything a few pixels every minute, as today).
- The scene shows as the thin strip only; no banners in StandBy.
- Motion: 300 ms slides, 1 s cross-fades; respect "Remove animations".
- Everything works with one finger and with no network (cards show "Waiting for the Mac" calmly, not as errors).

## 5. Data (all additive)

- **Phone (`Prefs`):** `standby: "charging" | "always" | "off"` (default `charging`), `standbyClock` (face id), `standbyLeft` / `standbyRight` (card id lists), `standbyNight: "auto" | "always" | "off"`, `standbyView` (last view).
- **Mac (optional, per display):** `display.standby = {left, right, clock}` in `desk_os`, sent in the `layout` message as `standby`. When present it wins over the phone's own stacks; edited in the Layout Builder under a "StandBy" tab.
- **Browser `/display`:** same `standby` object, used when the window is landscape and "StandBy look" is on for that display (tablets on a stand).

## 6. Phases

### Phase 1: StandBy shell and Clock (≈2 days)
1. `StandByScreen.kt`: horizontal pager with Widgets / Pixel / Clock placeholders; enter/leave rule in `DeskPanelApp` (landscape + charging + setting).
2. Clock view with vertical pager of faces: Big digital, Pixel (reuse `PixelText`), Analog (Canvas), Flip.
3. Settings › StandBy: on / while charging / off; clock face.
4. **Done when:** on the Samsung, `adb shell dumpsys battery set ac 1` + landscape enters StandBy within 1 s; `dumpsys battery reset` leaves it; faces swipe.

### Phase 2: Smart stacks (≈3 days)
1. `StandByStack` (vertical pager of existing cards, rendered big) ×2.
2. Pure `StackLogic.top(cards, signals, now)` implementing the priority table, with unit tests.
3. Auto-return after 30 s idle, keep the user's pick for 2 min.
4. Long-press stack → edit sheet (add/remove/reorder cards), saved to `Prefs`.
5. **Done when:** a meeting 5 min away brings Meeting to the top of the right stack (unit test + on device with a test calendar event).

### Phase 3: Night mode and burn-in care (≈1.5 days)
1. Light sensor (`TYPE_LIGHT`, < 5 lux for 20 s = dark, > 15 lux for 20 s = light) with fallback to night hours / Night scene.
2. Red palette in `Theme.kt` (`Desk.palette` variant), lowest backlight, drift kept.
3. **Done when:** covering the sensor turns the screen red within ~20 s and back when uncovered.

### Phase 4: Pixel view and Moments (≈2 days)
1. Pixel view: the live LED mirror full screen; after 1 min idle, a slow slideshow of Library GIFs (from the Mac, cached).
2. Moments overlay for: meeting starting, Claude needs you, focus done, join request (Mac alerts already arrive in `state`).
3. **Done when:** `POST /api/notify` and a Claude "needs you" both show full screen and return after tap/30 s.

### Phase 5: Mac and browser (≈2 days)
1. `desk_os`: `standby` per display, admin endpoint, sent with `layout`; tests in `tests/test_desk_layout.py`.
2. Layout Builder "StandBy" tab: two stack lists + clock face; Screens shows a StandBy preview.
3. `/display`: StandBy look for landscape browser displays (same views, CSS only where possible).
4. **Done when:** changing a stack on the Mac updates the phone within 2 s; old Android builds ignore the field.

### Phase 6: Polish and checks (≈1 day)
- TalkBack labels, "Remove animations", 12-hour clock, Pixel look in StandBy, battery/CPU check over 8 hours on the charger, README screenshots.

## 7. Testing on the Samsung (adb)

```bash
adb shell dumpsys battery set ac 1     # pretend to charge
adb shell dumpsys battery unplug       # pretend to unplug
adb shell dumpsys battery reset        # back to real battery
adb shell settings put system accelerometer_rotation 0 && adb shell settings put system user_rotation 1   # force landscape
adb shell settings put system accelerometer_rotation 1   # back to auto-rotate
```

Unit tests for `StackLogic`, the enter/leave rule, and night detection thresholds; screenshots per view in light and red night mode.

## 8. Risks

- **Burn-in** on OLED (Samsung A-series): keep drift, no static bright pixels, dim strip/dots.
- **Battery heat** while always on and charging: cap redraws (clock 1/min, cards on change), stop the LED GIF slideshow at night.
- **Two layout models** (grid pages vs stacks): keep stacks as plain card-id lists that reuse existing card composables; no new card types.
- **Nested swipes** (horizontal views, vertical stacks): Compose `HorizontalPager` + `VerticalPager` with clear touch slop; test on the device.

## 9. Decisions to make before Phase 1

1. Should StandBy also turn on in landscape **without** charging (e.g. a phone on a stand with a power bank)? Recommended: setting, default off.
2. Who owns the stacks: **phone first, Mac can override** (recommended), or Mac only?
3. Pixel view: LED mirror + Library slideshow (recommended), or your phone's photos too (needs photo permission)?
4. Night mode red, or just very dim (keeps colors)? Recommended: red, like StandBy.
