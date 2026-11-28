# Desk Panel

Turns an old Android phone into an always-on desk screen. It replaces the home screen and shows
a big clock, your next meeting, the weather, and the desk **displays**: this phone, the LOY LED
panel, and other phones. Tap **Coding**, **ON AIR**, **Focus** or **Break** and every display
shows it. During a meeting, everything switches to ON AIR by itself.

**LOY Studio on the Mac is the hub.** Add the phone there (Device tab › Desk displays) and the
Mac chooses what the phone shows, sends it Mac stats, music and Claude Code sessions, and runs the
Control deck buttons you tap on the phone.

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

## The Mac hub (LOY Studio)

1. On the phone: **Settings › Wi-Fi display**, turn it on. Note the address and code.
2. On the Mac: LOY Studio › **Device** › **Desk displays** › type the address and code › **Add phone**.
3. Tick which cards the phone shows. Edit the **Control deck** buttons: open an app, open a web
   page, run a Shortcut, music keys, mute the mic or the sound, turn the screen off.

The Mac code is `app/desk_hub.py` (tests: `tests/test_desk_hub.py`). Deck buttons run on the
Mac without a shell; the phone only sends the button id. Desk display settings are Mac-only
(`/api/desk/*` is refused from the LAN). Tokens are stored in LOY Studio's data folder.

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
