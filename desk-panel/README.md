# Desk Panel

Turns an old Android phone into an always-on desk screen. It replaces the home screen and shows
a big clock, your next meeting, the weather, and the desk **displays**: this phone, the LOY LED
panel, and other phones. Tap **Coding**, **ON AIR**, **Focus** or **Break** and every display
shows it. During a meeting, everything switches to ON AIR by itself.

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
| **Apps** | Swipe left (or tap the screen › **Apps**) for all apps. Long-press an app for its info. |

Tap the screen to show **Apps** and **Settings**. Home always returns to the dashboard.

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
| `ui/Cards.kt` | The dashboard cards and their registry. |
| `DeskController.kt` | Ticks, loads, and wires everything; lives as long as the app. |

## Add a feature

- **A new card:** write a `@Composable` in `ui/Cards.kt` and add a `DashCard(id, area)` to
  `DashCards.all`. `MAIN` is the big column, `SIDE` the right column, `BOTTOM` the full-width row.
- **A new kind of display:** implement `Display` (show a mode, report a status) and add it in
  `DisplayHub`.
