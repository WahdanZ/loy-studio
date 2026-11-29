# Plan: Pixel on the phone (LED mirror card + Pixel look)

Goal: two features, both on the phone (LOY Desk):

1. **LED mirror**: a new card that shows the same 64×64 animation the LED panel plays right now
   (Be Right Back, Deep Focus, a clock, a canvas…), with crisp square pixels.
2. **Pixel look**: a switch in Settings that gives the whole desk screen a retro LED-panel style:
   a pixel clock, square corners, LED colors. Off by default.

---

## Facts (checked 2026-11-29)

- Worktree `~/desk-panel`, branch `feat/desk-panel`. Android app `mobile/android` (`:app`) with the
  Desk part in the `:desk` module (package `io.github.wahdanz.deskpanel`). Kotlin 1.9.25, Compose BOM
  2024.12.01, compiler 1.5.15, minSdk 26. **Don't change these.**
- Build: `cd mobile/android && ./gradlew -Dorg.gradle.java.home=<path to a JDK 21+> :desk:testDebugUnitTest :app:assembleDebug`.
  Python tests: `~/loy-studio/.venv/bin/python -m pytest -q tests/`.
- **The hub already sends what the LED plays.** `desk_led_status()` in `app/server.py` puts
  `"led": {connected, powerOn, brightness, name, nowPlaying, preview}` in every Desk OS `state`
  message. `preview` comes from `state.now_playing["preview_url"]` and is one of:
  - `/gifs/<name>.gif` (built-in GIFs; public on the LAN),
  - `/user_gifs/<name>.gif` (user GIFs; public on the LAN),
  - `/api/hw_clock_preview/<shape>?color=…&accent=…` (hardware clock; public on the LAN),
  - `data:image/gif;base64,…` or `data:image/png;base64,…` (weather/calendar clocks, canvas, imports),
  - `""` (nothing known).
- The phone already parses it: `hub/HubDesk.kt` → `LedStatus.nowPlayingGif` (`displays/DeskLed.kt`).
  Nothing shows it yet.
- The built-in GIFs are already inside the APK: `mobile/android/app/src/main/assets/public/gifs/`
  (Capacitor web assets). The `:desk` module can read them with `context.assets.open("public/gifs/<name>")`.
- When the phone drives the LED itself (no Mac, or Host role), `DeskLed.mode(gif, label)` /
  `displays/LedDisplay.kt` know the GIF file name (`logic/DeskMode.kt`).
- Colors: `ui/Theme.kt` has `object Desk { val bg … }`, used directly in every screen.
- Card catalog (must match on all sides): `app/desk_layout.py` `CARDS`, phone `hub/Cards.kt`
  (`IDS`), phone host `host/HostLayout.kt`, browser `app/static/display.js` (`case "clock":` …).
- Phone host server `host/HostServer.kt` serves `display.html/js/css` from assets via `serveAsset`.

Rules: commits under the user's identity only (no `Co-Authored-By`, no "Generated with"); never
install/reinstall/force-stop LOY Studio on the user's phone (use `emulator-5554`); never grant
permissions; plain, short English in the UI; no new libraries (no Coil/Glide, no font packages);
no external images.

---

## Step 0. Clean start

Uncommitted meeting-notes work is in the worktree and touches the same files (`app/desk_layout.py`,
`hub/Cards.kt`, `ui/Cards.kt`, `DeskController.kt`, …). Finish and commit it first (its tests green),
or stop and ask. Don't mix it into the pixel commits.

## Step 1. LED mirror card, hub side (Python + browser)

1. `app/desk_layout.py`: add `"led": {"label": "LED panel", "kinds": ("android", "browser"), "size": (1, 1)}`.
   Don't add it to `DEFAULTS` (the user adds it with the layout editor). Update `tests/test_desk_layout.py`.
2. `desk_led_status()`: when `preview` is a `data:` URI longer than 200 KB, send `""` instead (keeps
   `state` messages small). Test it.
3. `app/static/display.js` + `display.css`: `case "led":` draws `<img>` with `image-rendering: pixelated`,
   square, black background, dimmed (`opacity: .35`) when `powerOn` is false, "LED panel off" / "LED
   not connected" text when there is no preview. Relative URLs resolve against the hub. Bump the
   `?v=` in `display.html`.

## Step 2. LED mirror card, phone

1. `hub/Cards.kt` and `host/HostLayout.kt`: add `"led"` (same label/size/kinds as Python).
2. New `ui/LedMirror.kt`: `@Composable fun LedMirror(status: LedStatus?, hubUrl: String?)`.
   - Source: `/gifs/<name>` → load from APK assets (`public/gifs/<name>`), no network. Other relative
     URLs → fetch from `hubUrl` + path on a background thread (`HttpURLConnection`, 5 s timeout, cache
     the last bytes by URL). `data:` → Base64-decode.
   - Draw: on API 28+ decode with `ImageDecoder`; if it is an `AnimatedImageDrawable`, start it and
     show it in an `AndroidView(ImageView)` with `isFilterBitmap = false` (square pixels). Below API 28
     or for still images: first frame with `BitmapFactory`, drawn with `FilterQuality.None`.
   - Square box, black, 1 dp border, rounded 6 dp. Label under it: `nowPlaying` (one line).
   - Power off → 35 % alpha + "Off". No preview → "Nothing playing". Not connected → "LED not connected".
   - Stop the animation when the card leaves the screen (`DisposableEffect`).
3. When the phone drives the LED itself (no hub, or Host): build the same `LedStatus` from what
   `DeskLed` last sent (`preview = "/gifs/<gif>"`, `nowPlaying = label`). In Host role also put it in
   the host's `state` message (`"led"` object, same shape as Python) and serve `GET /gifs/<name>` in
   `HostServer` from the same assets (only names matching `^[A-Za-z0-9_.-]+\.gif$`, 404 otherwise), so
   browser displays of a phone host show the mirror too.
4. Show the card in `DashboardScreen` (grid and phone pages) and in the layout editor chips.
5. Tests: unit tests for the source picker (`/gifs/x.gif` → asset, `/user_gifs/…` → hub URL,
   `data:` → bytes, `""` → none, bad names refused) and a `HostServerTest` for `GET /gifs/…`
   (200 for a real name, 404 for `../x.gif`).

## Step 3. Pixel look (phone only)

1. `data/Prefs.kt`: `pixelLook: Boolean = false`. Settings: a switch "Pixel look — LED-style screen".
2. `ui/Theme.kt`: make the colors switchable without touching every call site: a `Palette` data class
   (same fields as today), `Palettes.Default` (today's values) and `Palettes.Pixel` (pure black
   background, card `#0A0A0A`, borders `#1F1F1F`, text and clock in LED amber `#FFB000`, accent LED
   green `#00FF66`, `now` LED red `#FF3B3B`). `object Desk { var palette by mutableStateOf(Palettes.Default); val bg get() = palette.bg; … }`.
   Also `val pixel get() = palette.pixel` and a `val corner` (14 dp default, 2 dp pixel). The
   activity sets `Desk.palette` from `settings.pixelLook`.
3. New `ui/PixelText.kt`: a built-in 5×7 bitmap font (digits, `:`, A–Z, space, `·`, `%`, `°`, `-`) drawn
   on a `Canvas` as square dots with a 1-dot gap (like LEDs); unlit dots at 8 % alpha. No font files.
   `@Composable fun PixelText(text: String, dot: Dp, color: Color)`.
4. With the pixel look on: the clock card (and the Host/Remote screen clock, if any) uses `PixelText`;
   card titles use `FontFamily.Monospace` uppercase; `DeskButton` and cards use `Desk.corner`.
   Everything else keeps working unchanged. Keep the existing burn-in shift.
5. Tests: unit test that every character `PixelText` needs for "23:59", the weekday names and
   "BE RIGHT BACK" has a glyph, and each glyph is 5×7.

## Step 4. Verify

1. Python tests green (current count + new). `./gradlew :desk:testDebugUnitTest :app:assembleDebug` green.
2. Emulator against a test hub (`LOY_DATA_DIR=<scratch dir> ~/loy-studio/.venv/bin/python app/server.py --port 18431 --strict-port`,
   the emulator reaches `10.0.2.2:18431`): join, add the LED card with
   `POST /api/desk/admin/displays/<id>/layout`, connect a mock LED (`POST /api/connect {"mock": true}`), play a GIF
   (`POST /api/gif_pack/send {"file": "17_mode_away_brb.gif"}`) and check the card animates; switch the pixel look on and take
   screenshots of both looks; open `/display` in a browser with the LED card and check it.
3. Update `docs/desk-os.md` (the `led` card and the `led` field) and `mobile/android/desk/README.md`.
4. Commit per step (`feat(desk-os): …` Python/web, `feat(desk): …` Android). Report what passed,
   what didn't, what wasn't checked (the real LED panel and the A17 are for the user).
