# LOY Desk (`:desk`)

Turns an Android phone into an always-on desk screen, built right into the **LOY Studio** Android
app (`io.github.wahdanz.loystudio`). It replaces the home screen and shows a big clock, your next
meeting, the weather, and the desk **displays**: this phone and the LOY LED panel (driven
in-process through `DisplayHub`). Tap **Coding**, **ON AIR**, **Focus** or **Break** and every
display shows it. During a meeting, everything switches to ON AIR by itself.

**LOY Studio on the Mac is the hub** (Desk OS). Join the desk from Settings and the Mac decides
the scene and what the phone shows, sends it Mac stats, music and Claude Code sessions, and runs
the Control deck buttons you tap.

Kotlin + Jetpack Compose library module (`:desk`) inside `mobile/android`, Android 8.0 (API 26)
and newer.

## Screenshots

| Coding scene | Pixel look |
| :---: | :---: |
| <img src="../../../docs/screenshots/desk_phone_coding.jpg" width="420" alt="Coding scene with Claude Code sessions, Mac stats and the LED mirror card" /> | <img src="../../../docs/screenshots/desk_phone_pixel.jpg" width="420" alt="Pixel look with a dot-matrix clock" /> |

| Focus timer, Mac music and LED mirror | Joining: the Mac asks you to allow the phone |
| :---: | :---: |
| <img src="../../../docs/screenshots/desk_phone_focus.jpg" width="420" alt="Focus timer, Mac music and the LED mirror card" /> | <img src="../../../docs/screenshots/desk_mac_join.png" width="420" alt="LOY Studio on the Mac with a join request" /> |

Taken on the Android emulator with a test hub and demo data.

## What it does

| | |
|---|---|
| **Clock** | Big clock and date. 24-hour, or 12-hour in Settings. |
| **Next meeting** | From the phone's own calendar and, when joined to the Mac, the Mac's calendar too. A running meeting stays until it ends, then the next one. All-day and declined events are skipped. The phone calendar never leaves the phone. |
| **Today's meetings (`agenda`)** | The rest of today from both calendars in one list, sorted by time. A meeting in both (same title, start within 5 minutes) is shown once as "Phone + Mac". Add it in LOY Studio › Screens. |
| **Weather** | Open-Meteo, only after you type a city. Only the city name is sent. Cached for 30 minutes. |
| **Modes on every display** | Coding, ON AIR, Focus, Break. The phone shows a coloured banner; the LED panel plays the mode GIF. |
| **ON AIR during meetings** | On by default. Puts each display back afterwards. A mode you tap during the meeting wins. |
| **LED panel** | Status, on/off and brightness, driven in-process through LOY Studio's `DisplayHub` and `DisplayService`. When disconnected, shows "Panel not connected" with an **Open Studio** button. |
| **LED mirror card (`led`)** | Shows the same 64×64 animation the LED panel plays right now (built-in GIFs from APK assets, user GIFs or hardware clock previews from the hub, or `data:` previews) with crisp square pixels. |
| **Pixel look** | Switch in **Settings › Clock and pages** for a retro LED-style desk screen: built-in 5×7 dot-matrix pixel clock (`PixelText`), LED amber/green/red palette, square 2 dp corners, and monospace uppercase titles. Off by default. |
| **Screen care** | Stays on while charging (or always), dims 22:00–07:00, drifts a few pixels each minute against burn-in. |
| **Apps** | The last page (or tap the screen › **Apps**). Long-press an app for its info. |
| **Pages** | Home, Focus and Mac. Swipe, or use the **volume keys** (Settings can turn that off). A page with no cards is hidden. |
| **Focus timer** | 25 min focus, 5 min break (change it in Settings). Every display shows Focus, then Break. |
| **Notes** | A short checklist on the Focus page. Stays on the phone. |
| **Phone music** | What plays on the phone, with play/pause/next. Shares LOY Studio's Notification access switch (`LoyNotificationListener`). |
| **Mac page** | From LOY Studio on the Mac: CPU, memory, battery and disk; Mac music with controls; Claude Code sessions (folder, branch, working/waiting/idle; never the conversation); Control deck. |

Tap the screen to show **Apps** and **Settings**. Home always returns to the dashboard.

## Open LOY Desk & set it as the home app

Installing the LOY Studio APK adds two launcher icons:

- **LOY Studio**: the Studio screens (gallery, create, modes, BLE panel connection).
- **LOY Desk**: the native desk dashboard, remote controller, and home screen.

On first open, LOY Desk asks you to choose a role (switchable anytime in **Settings › Role**):

- **Display**: the always-on desk dashboard (clock, meetings, weather, modes, LED panel).
- **Remote**: controls a desk hosted by LOY Studio on the Mac (scenes, focus timer, join requests,
  display alerts and layouts, and rules). Turn on **Remote rights** for this phone in LOY Studio on the
  Mac (`Screens › <this phone>`) to grant them.
- **Host**: runs the Desk OS hub on this phone (port 18420, Bonjour `_loystudio._tcp`, foreground
  service "Hosting the desk"), with no Mac needed. Other phones and any browser
  (`http://<phone IP>:18420/display`) join it directly. Toggle **This phone shows the desk too**
  on the Host screen to use the phone as both host and desk screen.

To open LOY Desk from ADB (for example on an emulator):

```bash
adb -s emulator-5554 shell am start -n io.github.wahdanz.loystudio/io.github.wahdanz.deskpanel.DeskActivity
```

To make it the default home screen: in LOY Desk, open **Settings › Home screen › Choose home app**
and pick **LOY Desk**. To switch back, choose your previous launcher there (Samsung: Settings ›
Apps › Default apps › Home app).

## Join the desk (LOY Studio on the Mac)

LOY Desk is one display of **Desk OS** ([../../../docs/desk-os.md](../../../docs/desk-os.md)):
LOY Studio on the Mac runs one desk state, and every screen (this phone, the LED panel, other
phones, any browser) shows it and can change it.

1. Open LOY Studio on the Mac (same Wi-Fi).
2. The phone finds it by itself: tap **LOY Studio found · Join the desk** on the dashboard, or
   **Settings › LOY Studio on the Mac › Connect**. (Or type the address the Desk card shows.)
3. On the Mac: check the code matches and tap **Allow**.

Then tap a scene on any screen and every display follows; the phone jumps to the page the scene is
about (the Focus page for Focus). The focus timer, the Control deck and the Mac page all go
through the Mac. With the Mac off, the phone keeps its own dashboard and reconnects by itself.

## Build

First build the web assets and sync Capacitor (once after checkout, or after web UI changes):

```bash
cd mobile
npm ci
npm run android
```

Then build and test Android:

```bash
cd mobile/android
./gradlew :desk:testDebugUnitTest :app:assembleDebug
```

If `~/.gradle/gradle.properties` pins JDK 17, pass a newer JDK (e.g.
`-Dorg.gradle.java.home=<path to a JDK 21+>`).

The APK is at `mobile/android/app/build/outputs/apk/debug/app-debug.apk`.

## Code map

| Path | What |
|---|---|
| `logic/DashLogic.kt` | Pure logic ported from LOY Studio's `mobile/dashboard/logic.js` (meeting pick, night window, drift, clock). Unit tested. |
| `logic/DeskMode.kt` | The modes and their LOY GIFs. |
| `data/` | Settings, calendar, Open-Meteo weather, the app list, Mac feed, phone music. |
| `displays/` | `Display` interface, `ThisPhoneDisplay`, `DeskLed`/`LedDisplay` (bridged to `:app`'s `DisplayHub`), and `DisplayHub`. |
| `hub/` | `HubClient`, `HubDesk`, `HubFinder`, `DeskGrid`, `Cards`. |
| `server/HttpJson.kt` | Small HTTP JSON helper used by `HubClient.join`. |
| `ui/Cards.kt`, `ui/PageCards.kt`, `ui/LedMirror.kt`, `ui/PixelText.kt` | The cards, their pages, the LED mirror card, the 5×7 pixel font, and the registry (`DashCards.all`). |
| `Desk.kt`, `DeskActivity.kt`, `DeskController.kt` | Singleton controller, home-screen activity, and state wiring. |

## Add a feature

- **A new card:** write a `@Composable` and add a `DashCard(id, page, …)` to `DashCards.all`.
  On Home, `MAIN` is the big column, `SIDE` the right column, `BOTTOM` the full-width row. Add the
  id to `Cards.IDS` (`hub/Cards.kt`) and to `CARD_IDS` in `app/desk_hub.py` so the Mac can turn it on.
- **A new kind of display:** implement `Display` (show a mode, report a status) and add it in
  `DisplayHub`.
