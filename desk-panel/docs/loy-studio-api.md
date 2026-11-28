# LOY Studio API for Desk Panel

Desk Panel shows the LOY LED panel and controls it. LOY Studio (`io.github.wahdanz.loystudio`)
owns the Bluetooth link in `DisplayService`, which is `exported="false"`. This page is the small
API LOY Studio needs to add so Desk Panel (`io.github.wahdanz.deskpanel`) on the same phone can
use that link. Nothing else in LOY Studio changes.

Until LOY Studio has it, Desk Panel shows **"LOY Studio not connected"** and an
**Open LOY Studio** button.

## 1. A signature permission

Only apps signed with the same key as LOY Studio may control the panel.

```xml
<!-- LOY Studio AndroidManifest.xml -->
<permission
    android:name="io.github.wahdanz.loystudio.permission.DISPLAY_CONTROL"
    android:label="Control the LOY LED display"
    android:protectionLevel="signature" />
<!-- LOY Studio holds it too, so it may send the STATUS broadcast below. -->
<uses-permission android:name="io.github.wahdanz.loystudio.permission.DISPLAY_CONTROL" />
```

Desk Panel already asks for it (`uses-permission`). Notes:

- Both apps must be signed with the same key. Debug builds on one Mac share
  `~/.android/debug.keystore`, so they match. Release builds must use the same release key.
- Android grants the permission when Desk Panel is installed. If Desk Panel was installed
  **before** LOY Studio added the permission, reinstall or update Desk Panel once.

## 2. Commands: an exported receiver

Desk Panel sends broadcasts with `setPackage("io.github.wahdanz.loystudio")`. The first three
actions are the **same strings `DisplayService` already handles**, so the receiver only forwards
them.

| Action | Extras | What it does |
|---|---|---|
| `io.github.wahdanz.loystudio.MODE` | `gif` (String, bundled GIF file name), `label` (String) | Play a mode GIF (Coding, ON AIR, Focus, Break) |
| `io.github.wahdanz.loystudio.TOGGLE_POWER` | none | Screen on/off |
| `io.github.wahdanz.loystudio.BRIGHTNESS` | `delta` (Int, e.g. -2 or 2) | Brightness up or down |
| `io.github.wahdanz.loystudio.GET_STATUS` | none | **New.** Reply with one STATUS broadcast |
| `io.github.wahdanz.loystudio.RESTORE` | none | **New, optional.** Go back to what played before the last MODE (used after a meeting ends when the earlier program was not a GIF). Ignore it if not supported. |

Every command also carries `api` (Int, currently `1`).

The mode GIFs Desk Panel sends: `10_mode_coding.gif`, `11_mode_on_air_meeting.gif`,
`09_mode_deep_focus.gif`, `13_mode_coffee_break.gif` (the same list as `LoyWidgetProvider.MODES`).
The receiver should accept only file names from the bundled GIF list.

```xml
<receiver
    android:name=".display.DeskPanelReceiver"
    android:exported="true"
    android:permission="io.github.wahdanz.loystudio.permission.DISPLAY_CONTROL">
    <intent-filter>
        <action android:name="io.github.wahdanz.loystudio.MODE" />
        <action android:name="io.github.wahdanz.loystudio.TOGGLE_POWER" />
        <action android:name="io.github.wahdanz.loystudio.BRIGHTNESS" />
        <action android:name="io.github.wahdanz.loystudio.GET_STATUS" />
        <action android:name="io.github.wahdanz.loystudio.RESTORE" />
    </intent-filter>
</receiver>
```

```kotlin
class DeskPanelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            DisplayService.ACTION_MODE, DisplayService.ACTION_TOGGLE_POWER, DisplayService.ACTION_BRIGHTNESS -> {
                if (!DisplayHub.isConnected) return DeskPanelStatus.send(context) // "Panel not connected"
                // DisplayService is a running foreground service while the link is up, so a
                // plain startService() from here is allowed.
                context.startService(Intent(intent).setClass(context, DisplayService::class.java))
            }
            ACTION_GET_STATUS -> DeskPanelStatus.send(context)
            ACTION_RESTORE -> { /* optional */ }
        }
    }
}
```

Why only when connected: Android 12+ does not let a broadcast from another app start a
foreground service from the background. When the panel is not connected, LOY Studio replies with
`connected=false` and Desk Panel asks the user to open LOY Studio.

## 3. Status: a protected broadcast

LOY Studio sends `io.github.wahdanz.loystudio.STATUS` after every `DisplayHub` state change
and in reply to `GET_STATUS`, **with the permission as receiverPermission**, so only apps that
hold it get the broadcast:

```kotlin
object DeskPanelStatus {
    fun send(context: Context) {
        val s = DisplayHub.statusJson()
        val i = Intent("io.github.wahdanz.loystudio.STATUS")
            .putExtra("api", 1)
            .putExtra("connected", DisplayHub.isConnected)
            .putExtra("powerOn", s.optBoolean("powerOn", true))
            .putExtra("brightness", s.optInt("brightness", 12))
            .putExtra("name", s.optString("name"))
            .putExtra("nowPlaying", s.optString("nowPlaying"))
            .putExtra("nowPlayingPreview", s.optString("nowPlayingPreview")) // e.g. "/gifs/11_mode_on_air_meeting.gif"
            .putExtra("lastError", s.optString("lastError"))
        context.sendBroadcast(i, "io.github.wahdanz.loystudio.permission.DISPLAY_CONTROL")
    }
}
```

Desk Panel registers its receiver at runtime with the same permission as
`broadcastPermission`, so only LOY Studio (or another app with the same key) can send it a status.

| Extra | Type | Meaning |
|---|---|---|
| `api` | Int | API version, `1` |
| `connected` | Boolean | The panel's Bluetooth link is up |
| `powerOn` | Boolean | The panel screen is on |
| `brightness` | Int | 1..15 |
| `name` | String | Panel name, may be empty |
| `nowPlaying` | String | What the panel plays, in words |
| `nowPlayingPreview` | String | `/gifs/<file>.gif` when a bundled GIF plays; Desk Panel matches modes by this |
| `lastError` | String | Short error, may be empty |

## 4. Checklist for LOY Studio

1. Add the `<permission>` and `<uses-permission>`.
2. Add `DeskPanelReceiver` (exported, protected by the permission).
3. Call `DeskPanelStatus.send()` from the `DisplayHub` state listener and on `GET_STATUS`.
4. Reinstall Desk Panel once, then open it: the LED row turns green.

## Later: LOY Studio as the hub for many displays

Desk Panel also serves the **Wi-Fi Display API** (`display-api.md`). LOY Studio on the Mac can
use it to add this phone (and later more phones or screens) as displays next to the LED panel,
and send a mode to all of them at once.
