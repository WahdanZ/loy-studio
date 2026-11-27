package io.github.wahdanz.loystudio.display

import android.content.Context
import android.util.Log
import io.github.wahdanz.loystudio.protocol.Commands
import io.github.wahdanz.loystudio.protocol.PanelState
import io.github.wahdanz.loystudio.protocol.SlotPresenter
import io.github.wahdanz.loystudio.protocol.Slots
import io.github.wahdanz.loystudio.protocol.StopAndWaitTransport
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * The app's one BLE link to the panel (the panel accepts a single connection), shared by:
 *   - the web UI (JS BleTransport, through LoyDisplayPlugin), and
 *   - native jobs (notification actions now; the widget and phone alerts next), via [runNative].
 *
 * Both sides hold the *session* while they talk to the panel, so their frames never interleave
 * (a multi-frame upload cut by another command corrupts the program). JS holds it for each locked
 * operation in localapi/server.js; a JS session that stops writing for [JS_LEASE_MS] is released,
 * so a frozen web view never blocks the widget.
 *
 * The link lives in this process-wide object; [DisplayService] keeps the process in the foreground
 * while connected, so it survives the app going to the background or being swiped away.
 */
object DisplayHub {
    private const val TAG = "LoyHub"
    private const val JS_LEASE_MS = 30_000L

    enum class Holder { NONE, JS, NATIVE }

    interface Listener {
        fun onNotify(data: ByteArray)
        fun onLinkDropped()
        fun onStateChanged(state: JSONObject)
    }

    private lateinit var appContext: Context
    private lateinit var link: GattLink
    private lateinit var transport: StopAndWaitTransport
    lateinit var state: DisplayState
        private set

    val listeners = CopyOnWriteArraySet<Listener>()

    private val session = Semaphore(1, true)
    @Volatile var holder = Holder.NONE
        private set
    @Volatile private var sessionId = 0L
    @Volatile private var lastJsTouch = 0L
    /** Plugin calls from the web UI in progress (a 20 s connect must not let the lease expire). */
    private val jsCallsInFlight = java.util.concurrent.atomic.AtomicInteger(0)

    /** Native jobs run here one at a time (notification buttons, widget, alerts). */
    val jobs = Executors.newSingleThreadExecutor { r -> Thread(r, "loy-display-jobs").apply { isDaemon = true } }
    private val watchdog = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "loy-display-lease").apply { isDaemon = true } }

    @Synchronized
    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        state = DisplayState(appContext)
        link = GattLink(appContext, ::onNotify, ::onDropped)
        transport = StopAndWaitTransport(link)
        watchdog.scheduleWithFixedDelay(::expireStaleJsSession, 5, 5, TimeUnit.SECONDS)
        // Widgets can still show their empty starting layout after an update or a force stop.
        runCatching { LoyWidgetProvider.updateAll(appContext) }
    }

    val isConnected: Boolean get() = ::link.isInitialized && link.isConnected
    val mtu: Int? get() = link.mtu
    val deviceId: String? get() = link.deviceId

    // --- link ---------------------------------------------------------------------------------

    /** Connect (no-op when already connected to this panel) and keep the app alive while connected. */
    fun connect(address: String, name: String?): Boolean {
        val already = link.isConnected && link.deviceId == address
        if (!already) {
            transport.reset()
            link.connect(address)
        }
        state.update { it.put("deviceId", address); if (!name.isNullOrBlank()) it.put("name", name) }
        DisplayService.start(appContext)
        broadcastState()
        return already
    }

    /** Graceful disconnect. [fromNative]: started here (notification), so tell the web UI the link is gone. */
    fun disconnect(fromNative: Boolean = false) {
        transport.failPending(IllegalStateException("Disconnected"))
        link.disconnect()
        DisplayService.stop(appContext)
        if (fromNative) listeners.forEach { it.onLinkDropped() }
        broadcastState()
    }

    private fun onNotify(data: ByteArray) {
        if (holder == Holder.NATIVE) transport.onNotify(data) else listeners.forEach { it.onNotify(data) }
    }

    private fun onDropped() {
        transport.failPending(IllegalStateException("BLE link dropped"))
        listeners.forEach { it.onLinkDropped() }
        DisplayService.stop(appContext)
        refreshViews()
    }

    /** A write from the web UI. Refused while a native job owns the panel. */
    fun jsWrite(chunk: ByteArray, withResponse: Boolean) {
        check(holder != Holder.NATIVE) { "The display is busy with another action. Try again in a moment." }
        lastJsTouch = System.currentTimeMillis()
        link.write(chunk, withResponse)
    }

    // --- session --------------------------------------------------------------------------------

    /** Blocks until the web UI owns the session. Returns its id (pass it to [releaseJs]). */
    fun acquireJs(timeoutMs: Long): Long {
        check(session.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) { "The display is busy. Try again in a moment." }
        synchronized(this) {
            holder = Holder.JS
            lastJsTouch = System.currentTimeMillis()
            sessionId += 1
            return sessionId
        }
    }

    fun touchJs() {
        if (holder == Holder.JS) lastJsTouch = System.currentTimeMillis()
    }

    /** Wrap each web UI plugin call: the lease never expires while one is running. */
    fun <T> jsCall(block: () -> T): T {
        jsCallsInFlight.incrementAndGet()
        try {
            return block()
        } finally {
            jsCallsInFlight.decrementAndGet()
            touchJs()
        }
    }

    /** Ends the web UI's session; a stale id (lease already expired) is ignored. */
    fun releaseJs(id: Long) {
        synchronized(this) {
            if (holder != Holder.JS || id != sessionId) return
            holder = Holder.NONE
        }
        session.release()
    }

    private fun expireStaleJsSession() {
        synchronized(this) {
            if (holder != Holder.JS || jsCallsInFlight.get() > 0) return
            if (System.currentTimeMillis() - lastJsTouch < JS_LEASE_MS) return
            Log.w(TAG, "web UI session $sessionId idle for ${JS_LEASE_MS / 1000}s; releasing it")
            holder = Holder.NONE
        }
        session.release()
    }

    /**
     * Run a native job with exclusive use of the panel (waits for the web UI to finish its operation).
     * Keep the slot rules of CLAUDE.md #3/#6 inside [job]; update [state] for anything it changes.
     */
    fun <T> runNative(timeoutMs: Long = 60_000, job: (StopAndWaitTransport) -> T): T {
        check(link.isConnected) { "The display is not connected." }
        check(session.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) { "The display is busy." }
        synchronized(this) { holder = Holder.NATIVE }
        try {
            return job(transport)
        } finally {
            synchronized(this) { holder = Holder.NONE }
            session.release()
        }
    }

    // --- native actions (notification buttons, widget) ------------------------------------------

    /** What a native job is doing right now (shown on the widget); null when idle. */
    @Volatile var busy: String? = null
        private set

    /** Reconnect to the last panel when the app is closed and a widget button is tapped. */
    fun ensureConnected() {
        if (link.isConnected) return
        val snap = state.snapshot()
        val id = snap.optString("deviceId").ifBlank { null }
            ?: throw IllegalStateException("Open LOY Studio and connect your display first.")
        busy = "Connecting…"
        refreshViews()
        connect(id, snap.optString("name").ifBlank { null })
    }

    /** Run a widget/notification action: connect if needed, report progress and errors on the widget. */
    fun action(label: String, block: () -> Unit) {
        try {
            ensureConnected()
            busy = label
            refreshViews()
            block()
            state.update { it.remove("lastError") }
        } catch (e: Exception) {
            Log.w(TAG, "$label failed: ${e.message}")
            state.update { it.put("lastError", friendlyError(e)) }
            throw e
        } finally {
            busy = null
            broadcastState(nativeChange = true)
        }
    }

    /** One short line for the widget. */
    private fun friendlyError(e: Exception): String {
        val m = e.message ?: return "Something went wrong. Try again."
        return when {
            m.contains("not found", ignoreCase = true) -> "Display not found. Is it on, and closed in LOY on the Mac?"
            m.contains("turned off", ignoreCase = true) -> "Bluetooth is off. Turn it on, then tap again."
            m.contains("busy", ignoreCase = true) -> "Display busy. Tap again in a moment."
            else -> m
        }
    }

    fun setPower(on: Boolean) {
        runNative { t ->
            t.command(Commands.setPower(on, t.nextSno()))
            state.update { it.put("powerOn", on) }
        }
    }

    fun setBrightness(level: Int) {
        val lvl = level.coerceIn(1, 15)
        runNative { t ->
            t.command(Commands.setBrightness(lvl, t.nextSno()))
            state.update { it.put("brightness", lvl) }
        }
    }

    /** Show a bundled GIF (www/gifs, shipped in the APK) through the slot rules (CLAUDE.md #3). */
    fun presentBundledGif(filename: String) {
        require(Regex("^[A-Za-z0-9_\\-]+\\.gif$").matches(filename)) { "Bad GIF name" }
        val gif = appContext.assets.open("public/gifs/$filename").use { it.readBytes() }
        val title = gifLabel(filename)
        runNative { t ->
            val snap = state.snapshot()
            val ps = PanelState(
                activeSlot = snap.optInt("activeSlot", 1).takeIf { it in Slots.LIVE } ?: 1,
                tempAlertActive = snap.optBoolean("tempAlertActive", false),
                inModalMode = snap.optBoolean("inModalMode", false),
                width = snap.optInt("width", 64).takeIf { it > 0 } ?: 64,
                height = snap.optInt("height", 64).takeIf { it > 0 } ?: 64,
            )
            try {
                SlotPresenter.presentGif(t, ps, gif)
            } finally {
                // Whatever happened, store where the panel really is (live slot, alert, game).
                state.update {
                    it.put("activeSlot", ps.activeSlot).put("tempAlertActive", ps.tempAlertActive).put("inModalMode", ps.inModalMode)
                }
            }
            state.update {
                it.put("nowPlaying", title).put("nowPlayingKind", "gif").put("nowPlayingPreview", "/gifs/$filename")
                    .put("nowPlayingSource", "Widget").put("powerOn", true)
            }
        }
    }

    /** The GIF's display name from the bundled catalogue (same label the app shows). */
    private fun gifLabel(filename: String): String = runCatching {
        val catalog = JSONObject(appContext.assets.open("public/mobile/assets/catalog.json").use { it.readBytes().decodeToString() })
        catalog.getJSONObject("gifs").getJSONObject(filename).getString("label")
    }.getOrDefault(filename.removeSuffix(".gif"))

    /** Tell the web UI, the notification and the widgets. [nativeChange]: a native job changed the panel. */
    fun broadcastState(nativeChange: Boolean = false) {
        val s = statusJson().put("nativeChange", nativeChange)
        listeners.forEach { it.onStateChanged(s) }
        refreshViews()
    }

    fun refreshViews() {
        DisplayService.refresh(appContext)
        LoyWidgetProvider.updateAll(appContext)
    }

    fun statusJson(): JSONObject = state.snapshot().put("connected", isConnected).put("mtu", mtu ?: JSONObject.NULL)
}
