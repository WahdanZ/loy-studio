# Desk Panel

Turns an old Android phone into an always-on desk screen. It replaces the home screen and shows
a big clock, your next meeting, the weather, and the desk **displays**: this phone, the LOY LED
panel, and other phones. Tap **Coding**, **ON AIR**, **Focus** or **Break** and every display
shows it. During a meeting, everything switches to ON AIR by itself.

**LOY Studio on the Mac is the hub** (Desk OS). Join the desk from Settings and the Mac decides
the scene and what the phone shows, sends it Mac stats, music and Claude Code sessions, and runs
the Control deck buttons you tap.

Part of LOY Studio. Kotlin + Jetpack Compose, Android 8.0 (API 26) and newer.

## What it does

| | |
|---|---|
| **Clock** | Big clock and date. 24-hour, or 12-hour in Settings. |
| **Next meeting** | From the phone's own calendar. A running meeting stays until it ends, then the next one. All-day and declined events are skipped. The calendar never leaves the phone. |
| **Weather** | Open-Meteo, only after you type a city. Only the city name is sent. Cached for 30 minutes. |
| **Modes on every display** | Coding, ON AIR, Focus, Break. The phone shows a coloured banner; the LED panel plays the mode GIF. |
| **ON AIR during meetings** | On by default. Puts each display back afterwards. A mode you tap during the meeting wins. |
| **LED panel** | Status, on/off and brightness, through LOY Studio on the same phone. Needs the small API in [docs/loy-studio-api.md](docs/loy-studio-api.md); until then it says "LOY Studio not connected". |
| **More displays** | Add another phone over Wi-Fi (Settings › Displays). Or let LOY Studio on the Mac add this phone: [docs/display-api.md](docs/display-api.md). |
| **Screen care** | Stays on while charging (or always), dims 22:00–07:00, drifts a few pixels each minute against burn-in. |
| **Apps** | The last page (or tap the screen › **Apps**). Long-press an app for its info. |
| **Pages** | Home, Focus and Mac. Swipe, or use the **volume keys** (Settings can turn that off). A page with no cards is hidden. |
| **Focus timer** | 25 min focus, 5 min break (change it in Settings). Every display shows Focus, then Break. |
| **Notes** | A short checklist on the Focus page. Stays on the phone. |
| **Phone music** | What plays on the phone, with play/pause/next. Needs Notification access (Settings › Music); reads only what is playing. |
| **Mac page** | From LOY Studio on the Mac: CPU, memory, battery and disk; Mac music with controls; Claude Code sessions (folder, branch, working/waiting/idle; never the conversation); Control deck. |
| **QR pairing** | Settings › Wi-Fi display shows a QR code. Another phone's camera opens it in Desk Panel to add this phone. |

Tap the screen to show **Apps** and **Settings**. Home always returns to the dashboard.

## Join the desk (LOY Studio on the Mac)

Desk Panel is one display of **Desk OS** ([../docs/desk-os.md](../docs/desk-os.md)): LOY Studio
on the Mac runs one desk state, and every screen (this phone, the LED panel, other phones, any
browser) shows it and can change it.

1. Open LOY Studio on the Mac (same Wi-Fi).
2. The phone finds it by itself: tap **LOY Studio found · Join the desk** on the dashboard, or
   **Settings › LOY Studio on the Mac › Connect**. (Or type the address the Desk card shows.)
3. On the Mac: check the code matches and tap **Allow**.

Then tap a scene on any screen and every display follows; the phone jumps to the page the scene is
about (the Focus page for Focus). The focus timer, the Control deck and the Mac page all go
through the Mac. With the Mac off, the phone keeps its own dashboard and reconnects by itself.

The Mac's **rules** switch the scene by themselves: a meeting (Mac calendar, or this phone's
calendar, which sends only "meeting until X", never the title), a call, nobody at the Mac, night
hours. The dashboard says why ("Automatic: Standup in the Mac calendar"), and an amber banner
shows when a Claude Code session needs you or a meeting starts in 5 minutes. The phone buzzes once
per new alert; tap the alert to close it on every screen.

**What the phone shows comes from the Mac**: in LOY Studio › Device › Desk › **Layouts**, drag,
resize, add and remove cards for this phone, per scene. The phone redraws as you edit.

## Build

```bash
cd desk-panel
./gradlew assembleDebug testDebugUnitTest
```

Gradle 8.13 and AGP 8.12 need JDK 17 or newer. If your `~/.gradle/gradle.properties` pins an
older JDK, pass `-Dorg.gradle.java.home=<path to JDK 17+>`.

The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## Install on the phone

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.wahdanz.deskpanel/.MainActivity
```

Then in Desk Panel: **Settings › Home screen › Choose home app** and pick Desk Panel.
To go back, choose the old launcher there (Samsung: Settings › Apps › Default apps › Home app).

## Code map

| Path | What |
|---|---|
| `logic/DashLogic.kt` | Pure logic ported from LOY Studio's `mobile/dashboard/logic.js` (meeting pick, night window, drift, clock). Unit tested. |
| `logic/DeskMode.kt` | The modes and their LOY GIFs. |
| `data/` | Settings, calendar, Open-Meteo weather, the app list. |
| `displays/` | `Display` interface, `ThisPhoneDisplay`, `LoyLedDisplay`, `RemoteDisplay`, and `DisplayHub` (modes to all, auto ON AIR). |
| `server/` | The Wi-Fi Display API server and a small JSON client. |
| `ui/Cards.kt`, `ui/PageCards.kt` | The cards, their pages and the registry (`DashCards.all`). |
| `data/MacFeed.kt`, `data/PhoneMusic.kt` | Mac hub data; phone media sessions. |
| `DeskController.kt` | Ticks, loads, and wires everything; lives as long as the app. |

## Add a feature

- **A new card:** write a `@Composable` and add a `DashCard(id, page, …)` to `DashCards.all`.
  On Home, `MAIN` is the big column, `SIDE` the right column, `BOTTOM` the full-width row. Add the
  id to `DisplayApiServer.CARD_IDS` and to `CARD_IDS` in `app/desk_hub.py` so the Mac can turn it on.
- **A new kind of display:** implement `Display` (show a mode, report a status) and add it in
  `DisplayHub`.
