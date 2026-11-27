package io.github.wahdanz.loystudio.display

import android.Manifest
import android.os.Build
import android.util.Base64
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Bridge between the web UI's BleTransport (mobile/protocol/adapters.js NativeDisplayAdapter) and
 * [DisplayHub]. The JS side keeps the whole protocol; this plugin only moves bytes and the session.
 *
 * Events: "notify" {value: base64} for each FFF1 notification, "disconnected" when the link drops
 * or is closed from the notification, "state" {…DisplayState, connected} after native changes.
 */
@CapacitorPlugin(
    name = "LoyDisplay",
    permissions = [
        Permission(alias = "notifications", strings = [Manifest.permission.POST_NOTIFICATIONS]),
        Permission(alias = "calendar", strings = [Manifest.permission.READ_CALENDAR]),
    ],
)
class LoyDisplayPlugin : Plugin(), DisplayHub.Listener {
    /** Link calls run in order on one thread; session waits get their own threads. */
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "loy-plugin-io").apply { isDaemon = true } }
    private val waits = Executors.newCachedThreadPool { r -> Thread(r, "loy-plugin-wait").apply { isDaemon = true } }
    @Volatile private var jsSession = 0L

    override fun load() {
        DisplayHub.init(context)
        DisplayHub.listeners.add(this)
    }

    override fun handleOnDestroy() {
        DisplayHub.listeners.remove(this)
        if (jsSession != 0L) DisplayHub.releaseJs(jsSession)
        jsSession = 0L
    }

    private fun run(call: PluginCall, block: () -> JSObject?) {
        io.execute {
            try {
                call.resolve(DisplayHub.jsCall(block) ?: JSObject())
            } catch (e: Exception) {
                call.reject(e.message ?: e.toString(), e)
            }
        }
    }

    @PluginMethod
    fun status(call: PluginCall) {
        call.resolve(JSObject.fromJSONObject(DisplayHub.statusJson().put("deviceId", DisplayHub.deviceId ?: JSONObject.NULL)))
    }

    /** Connect to the panel (BLE address from the scan). Asks once for notification permission on Android 13+. */
    @PluginMethod
    fun connect(call: PluginCall) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            getPermissionState("notifications") == PermissionState.PROMPT
        ) {
            requestPermissionForAlias("notifications", call, "afterNotificationPermission")
            return
        }
        doConnect(call)
    }

    @PermissionCallback
    private fun afterNotificationPermission(call: PluginCall) = doConnect(call) // works either way; denied hides the notification

    private fun doConnect(call: PluginCall) {
        val address = call.getString("deviceId")
        if (address.isNullOrBlank()) {
            call.reject("deviceId is required")
            return
        }
        run(call) {
            val already = DisplayHub.connect(address, call.getString("name"))
            JSObject().put("alreadyConnected", already).put("mtu", DisplayHub.mtu ?: JSONObject.NULL)
        }
    }

    @PluginMethod
    fun disconnect(call: PluginCall) = run(call) {
        DisplayHub.disconnect()
        null
    }

    @PluginMethod
    fun write(call: PluginCall) {
        val value = call.getString("value") ?: return call.reject("value is required")
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        run(call) {
            DisplayHub.jsWrite(bytes, call.getBoolean("withResponse", false) ?: false)
            null
        }
    }

    /** Waits until no native job uses the panel; returns {sessionId, state}. */
    @PluginMethod
    fun acquireSession(call: PluginCall) {
        val timeout = (call.getInt("timeoutMs") ?: 90_000).toLong()
        waits.execute {
            try {
                val id = DisplayHub.acquireJs(timeout)
                jsSession = id
                call.resolve(JSObject().put("sessionId", id.toString()).put("state", JSObject.fromJSONObject(DisplayHub.statusJson())))
            } catch (e: Exception) {
                call.reject(e.message ?: e.toString(), e)
            }
        }
    }

    /** Ends the session and stores the UI's view of the panel ({activeSlot, nowPlaying, …}). */
    @PluginMethod
    fun releaseSession(call: PluginCall) {
        val id = call.getString("sessionId")?.toLongOrNull() ?: 0L
        call.getObject("state")?.let { DisplayHub.state.mergeFromJs(it) }
        DisplayHub.releaseJs(id)
        if (jsSession == id) jsSession = 0L
        DisplayHub.refreshViews() // notification + home-screen widgets
        call.resolve()
    }

    /** The UI's view of the panel changed (now playing, screen, brightness): update the notification. */
    @PluginMethod
    fun publishState(call: PluginCall) {
        call.getObject("state")?.let { DisplayHub.state.mergeFromJs(it) }
        DisplayHub.refreshViews() // notification + home-screen widgets
        call.resolve()
    }

    // --- phone alerts (settings card) ----------------------------------------------------------

    private fun notificationAccess(): Boolean =
        androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** {settings, notificationAccess, notificationsAllowed} */
    @PluginMethod
    fun getAlertSettings(call: PluginCall) {
        call.resolve(
            JSObject().put("settings", JSObject.fromJSONObject(DisplayHub.alertSettings.get()))
                .put("notificationAccess", notificationAccess())
                .put("notificationsAllowed", androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()),
        )
    }

    /** Partial update: {notify?: {...}, hydration?: {...}, disconnectAlert?}. Reschedules the reminder. */
    @PluginMethod
    fun setAlertSettings(call: PluginCall) {
        val saved = DisplayHub.alertSettings.update(call.data)
        PhoneAlerts.scheduleHydration(context)
        call.resolve(JSObject().put("settings", JSObject.fromJSONObject(saved)))
    }

    /** Opens Settings → Notification access (the user switches LOY Studio on there). */
    @PluginMethod
    fun openNotificationAccess(call: PluginCall) {
        val component = android.content.ComponentName(context, LoyNotificationListener::class.java)
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
        } else {
            android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
        }
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            activity.startActivity(android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        call.resolve()
    }

    /** Show a sample phone notification on the panel now (connected panel needed). */
    @PluginMethod
    fun testAlert(call: PluginCall) {
        if (!DisplayHub.isConnected) return call.reject("Connect your display first.")
        DisplayHub.queueAlert(
            DisplayHub.PendingAlert.Notification(call.getString("title") ?: "LOY", call.getString("subtitle") ?: "TEST", call.getString("style") ?: "info"),
        )
        call.resolve()
    }

    /** Fire the drink-water reminder now (phone notification + panel), ignoring the hours. */
    @PluginMethod
    fun testReminder(call: PluginCall) {
        PhoneAlerts.hydrationReminder(context, force = true)
        call.resolve()
    }

    // --- dashboard mode (phone as a desk display) -------------------------------------------------

    /** Keep the screen on while the dashboard is open. */
    @PluginMethod
    fun setKeepAwake(call: PluginCall) {
        val on = call.getBoolean("on", false) ?: false
        activity.runOnUiThread {
            if (on) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            call.resolve()
        }
    }

    /** Hide the status and navigation bars (a swipe from the edge shows them briefly). */
    @PluginMethod
    fun setFullscreen(call: PluginCall) {
        val on = call.getBoolean("on", false) ?: false
        activity.runOnUiThread {
            val window = activity.window
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            if (on) {
                controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
            call.resolve()
        }
    }

    /** This window's screen brightness: 0.01..1, or null/negative to follow the system setting. */
    @PluginMethod
    fun setScreenBrightness(call: PluginCall) {
        val level = call.getDouble("level") ?: -1.0
        activity.runOnUiThread {
            val lp = activity.window.attributes
            lp.screenBrightness = if (level < 0) android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else level.toFloat().coerceIn(0.01f, 1f)
            activity.window.attributes = lp
            call.resolve()
        }
    }

    /**
     * The phone's calendar events from now for `hours` (default 24): [{title, begin, end, allDay, calendar}].
     * Asks for calendar access the first time; {denied: true} if the user says no. Stays on the phone.
     */
    @PluginMethod
    fun upcomingEvents(call: PluginCall) {
        if (getPermissionState("calendar") != PermissionState.GRANTED) {
            if (call.getBoolean("ask", true) == true && getPermissionState("calendar") == PermissionState.PROMPT) {
                requestPermissionForAlias("calendar", call, "afterCalendarPermission")
            } else {
                call.resolve(JSObject().put("denied", true).put("events", com.getcapacitor.JSArray()))
            }
            return
        }
        io.execute { call.resolve(readEvents(call.getInt("hours") ?: 24)) }
    }

    @PermissionCallback
    private fun afterCalendarPermission(call: PluginCall) {
        if (getPermissionState("calendar") != PermissionState.GRANTED) {
            call.resolve(JSObject().put("denied", true).put("events", com.getcapacitor.JSArray()))
            return
        }
        io.execute { call.resolve(readEvents(call.getInt("hours") ?: 24)) }
    }

    private fun readEvents(hours: Int): JSObject {
        val now = System.currentTimeMillis()
        // Started up to 12 h ago (still running) through `hours` from now.
        val uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath((now - 12 * 3_600_000L).toString())
            .appendPath((now + hours.coerceIn(1, 72) * 3_600_000L).toString())
            .build()
        val cols = arrayOf(
            android.provider.CalendarContract.Instances.TITLE,
            android.provider.CalendarContract.Instances.BEGIN,
            android.provider.CalendarContract.Instances.END,
            android.provider.CalendarContract.Instances.ALL_DAY,
            android.provider.CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            android.provider.CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val events = com.getcapacitor.JSArray()
        context.contentResolver.query(
            uri, cols, "${android.provider.CalendarContract.Instances.VISIBLE} = 1", null,
            "${android.provider.CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext() && events.length() < 50) {
                if (c.getInt(5) == android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val end = c.getLong(2)
                if (end <= now) continue
                events.put(
                    JSObject().put("title", c.getString(0) ?: "(no title)").put("begin", c.getLong(1)).put("end", end)
                        .put("allDay", c.getInt(3) == 1).put("calendar", c.getString(4) ?: ""),
                )
            }
        }
        return JSObject().put("events", events)
    }

    // --- DisplayHub.Listener -------------------------------------------------------------------

    override fun onNotify(data: ByteArray) {
        notifyListeners("notify", JSObject().put("value", Base64.encodeToString(data, Base64.NO_WRAP)))
    }

    override fun onLinkDropped() {
        notifyListeners("disconnected", JSObject())
    }

    override fun onStateChanged(state: JSONObject) {
        notifyListeners("state", JSObject.fromJSONObject(state))
    }
}
