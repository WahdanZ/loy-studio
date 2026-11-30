# 02 · Product Identity & Mental Model

[← Index](README.md)

## The core problem in one paragraph

LOY Studio grew in layers: an LED controller (v1–v3), then a creative studio, then Mac automations, then Desk OS (v4.x). Each layer brought its own idea of what "the current state" is. The LED layer thinks in **content sent to a panel** (`now_playing`, GIF names, "modes"). The automation layer thinks in **time rules** (24h Schedule) and **Mac context** (Auto-Mode). Desk OS thinks in **scenes across many screens**, with its own rules and priority list (`docs/desk-os.md` › "Who wins"). The UI shows all three at once. The words overlap ("Coding" is a scene, a mode, a GIF, a pinned tile, a rule, and a schedule entry), but the behavior does not. A user can't predict what a tap will change. This is the root cause behind most of the findings in [03](03-ux-audit.md), and it is a **product-model problem first and a UI problem second**.

## Positioning options

| Direction | What the app "is" | Strengths | Weaknesses | Fit with what's built |
|---|---|---|---|---|
| LED display controller | Remote for one 64×64 panel | Simple; matches README title and origin | Undersells Desk OS, phones, rules, deck. These would become "extras". | Low: half the code (desk_*, Android Desk, display.*) has no home |
| Creative pixel studio | Aseprite-lite for LED art | Clear, demo-able | The daily value (scenes, meetings, focus) is not creative. Creation is occasional. | Medium |
| Smart desk OS | One hub that drives every screen on your desk from your context | Matches v4 architecture: one desk state, scenes, rules, many displays | "OS" overpromises. Needs a clear device model. | High |
| Multi-device control center | Home-Assistant-style device dashboard | Scales to N devices | Generic. Loses personality. Pushes users toward per-device micromanagement. | Medium |
| Personal productivity companion | Focus/meeting assistant that happens to have screens | Strong daily habit loop | Weak on hardware and creative identity | Medium |

## Recommendation: "Your desk, in one place" (a desk hub with a studio attached)

**Positioning statement:** *LOY Studio runs your desk's screens. Pick a scene, or let your calendar and Mac pick it, and every screen follows: the LED panel, old phones, and browser tabs. When you want something new on them, make it in the Studio.*

Boundaries:

| Layer | Role | Visibility |
|---|---|---|
| **Desk** (scenes, now-state, overrides) | The product's centre. The one thing that is "current". | Primary, always visible |
| **Screens** (LED panel, phones, browsers, menu bar) | Outputs of the desk, each with capabilities | Primary list, detail on demand |
| **Automations** (one engine: triggers → scene/alert/content) | Why the desk changes by itself | Secondary, explained inline wherever a change happens |
| **Library + Studio** (clocks, GIFs, art, creation) | Content that scenes and screens use | Secondary workspace |
| **Settings** (connection, LAN, updates, diagnostics, repair) | Configure once | Tertiary |

Why this, and not "LED controller":
- **Evidence from the code:** Desk OS has an explicit desk state and priority model (`app/desk_os.py`, `docs/desk-os.md`). It already drives the LED (`ledSend` with `linked`, `desk.js:156–174`). The LED-only paths (Quick Moods, menu bar, Matter scene switches, 24h Schedule) are the *older* model. Making the desk the centre means **demoting the older paths to "content you can put in a scene" or "temporary override"**, not removing them.
- **It resolves the "Coding" ambiguity:** "Coding" becomes exactly one thing, a scene. The GIF that the LED plays in Coding is that scene's *LED content*.
- **It works with a single panel:** a user with only the LED and no phones still has one "screen" and uses scenes. The desk model costs nothing for the simplest setup.

## Personas (proposed, not researched)

No user research was performed. These are working personas derived from README claims and feature set, to be validated.

| Persona | Setup | Needs | Primary surfaces |
|---|---|---|---|
| **P1 Desk Developer** (primary; matches the repo owner's own use: Claude Code monitoring, IDE rules, Mac) | Mac + LED panel + 1 old Android phone | Panel and phone reflect what I'm doing without me touching them. Meetings show ON AIR. Claude Code nudges me. One-tap override. | Menu bar, Mac app Home, phone as display |
| **P2 Pixel Hobbyist** | LED panel + iPhone | Make and send art and GIFs. Browse clocks. | Studio, Library, phone PWA |
| **P3 Remote Worker / Streamer** | Mac + LED + browser display + Google Home | ON AIR reliably during calls. Voice control. Focus sessions. | Home, automations, Matter |
| **P4 Tinkerer / Maintainer** | Many devices, Host mode on Android | Diagnose BLE. Repair the panel. Pair screens. Permissions. | Settings, Screens detail |

## Jobs to be done

| Job | Frequency | Today | Target |
|---|---|---|---|
| "When I sit down, show I'm working and give me a clock" | D | Automatic only if the right one of 3 engines is on | One automation engine, visible on Home |
| "When a meeting starts, tell people I'm on air, then put things back" | D | Desk rule *or* Mac Context Auto ON AIR (both on by default) | One rule, explained in the Home activity line |
| "Override just for now" | D | Tap a scene (stays forever, "manual") or a Quick Mood (LED-only, desyncs) | Override with an explicit **until**: until next rule / 30 min / I change it |
| "Change one screen without the others" | W | "LED independent" toggle (not persisted) or a per-display chip | Per-screen "Override" on the screen detail, shown as a badge |
| "Focus for 25 minutes" | D | Two different timers | One timer, on Home and the menu bar |
| "Put new art or a GIF on the panel" | W | Gallery or Studio → Send | Library item → "Show on…" with a screen picker that defaults to the LED |
| "Add a phone as a desk screen" | O | Open URL / app → approve on Displays | Guided "Add screen" sheet with code, live status |
| "Why did my desk change?" | O | Displays header "Automatic: …" (only there) | Activity line on Home + history list |

## The first 30 seconds

A new user opens the app. What they should understand, in order:

1. **What the desk is doing now:** big scene name ("Coding · automatic, IDE in front"), and live previews of every screen.
2. **How to change it:** a scene strip under that (6 scenes), one tap.
3. **What else is here:** sidebar groups: *Desk* (Home, Screens, Automations), *Content* (Library, Studio), and *Settings* at the bottom.

Not in the first 30 seconds: BLE profiles, slots, firmware faces, webhooks, transit, scoreboards.

Empty-state first run, when no panel is connected: Home shows a single setup card: "Connect your LED panel" · "Try the simulator" · "Add a phone or browser screen". Today the first screen is a full dashboard of disabled tiles plus a "Connect" pill (`screenshots/current-empty/d1440_wsHome.png`).

## Core vs secondary vs advanced

| Core (Home / Screens) | Secondary (Automations, Library, Studio) | Advanced (behind Settings › Advanced or contextual) |
|---|---|---|
| Scenes, focus timer, overrides, power and brightness per screen, live previews, join requests, "why it changed" | Rules (meeting, call, away, night, coding, Claude, schedule by time), library browsing, creation tools, layouts per screen | BLE profile and benchmark, packet diagnostics, firmware clock faces (TLV 0x33), flash slots and playlist, flash schedule to device (experimental), Repair Display, webhook tester, scoreboard, room mic, online GIF search |
