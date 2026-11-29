package io.github.wahdanz.deskpanel

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import io.github.wahdanz.deskpanel.data.AppsRepo
import io.github.wahdanz.deskpanel.data.CalendarRepo
import io.github.wahdanz.deskpanel.data.DeckButton
import io.github.wahdanz.deskpanel.data.LaunchableApp
import io.github.wahdanz.deskpanel.data.MacFeed
import io.github.wahdanz.deskpanel.data.MacFeedJson
import io.github.wahdanz.deskpanel.data.NoteItem
import io.github.wahdanz.deskpanel.data.PhoneMusic
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.data.Weather
import io.github.wahdanz.deskpanel.data.WeatherRepo
import io.github.wahdanz.deskpanel.displays.DeskLedRegistry
import io.github.wahdanz.deskpanel.displays.DisplayHub
import io.github.wahdanz.deskpanel.host.DeskHostService
import io.github.wahdanz.deskpanel.host.HostAnnouncer
import io.github.wahdanz.deskpanel.host.HostDesk
import io.github.wahdanz.deskpanel.host.HostLayout
import io.github.wahdanz.deskpanel.host.HostRules
import io.github.wahdanz.deskpanel.host.HostServer
import io.github.wahdanz.deskpanel.hub.AdminState
import io.github.wahdanz.deskpanel.hub.Cards
import io.github.wahdanz.deskpanel.hub.DeskGrid
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.HubDesk
import io.github.wahdanz.deskpanel.hub.HubFinder
import io.github.wahdanz.deskpanel.hub.LayoutItem
import io.github.wahdanz.deskpanel.logic.CalEvent
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.logic.DeskMode
import io.github.wahdanz.deskpanel.logic.Meeting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

sealed interface WeatherState {
    data object Off : WeatherState
    data object Loading : WeatherState
    data class Ok(val weather: Weather) : WeatherState
    data class Failed(val message: String) : WeatherState
}

/**
 * The app's brain, alive as long as the process: clock ticks, calendar, weather, displays and the
 * Mac hub link. The UI only reads its flows and calls its functions.
 */
class DeskController(private val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs = Prefs(app)
    private val weatherRepo = WeatherRepo()
    val calendar = CalendarRepo(app)
    val appsRepo = AppsRepo(app)
    val music = PhoneMusic(app)
    val hub = DisplayHub(prefs, scope)

    /** The live link to LOY Studio on the Mac (Desk OS hub). */
    lateinit var hubClient: HubClient
        private set

    init {
        hubClient = HubClient(prefs, scope, object : HubClient.Listener {
            override fun onHubState(state: JSONObject) = applyHubState(HubDesk.parse(state))
            override fun onHubLayout(layout: JSONObject) = applyHubLayout(layout)
            override fun onHubFeed(feed: JSONObject) {
                _macFeed.value = MacFeedJson.parse(feed, System.currentTimeMillis())
            }
            override fun onHubAdminState(state: JSONObject) {
                _adminState.value = AdminState.parse(state)
            }
            override fun onHubAdminError(error: String) {
                _adminError.tryEmit(error)
            }
            override fun onHubGone() {
                _hubDesk.value = null
                _hubItems.value = null
                _adminState.value = null
                hub.led.setHubLed(null, null, null)
                if (hubClient.link.value is HubClient.Link.NotPaired) resetLayout()
            }
        })
    }

    /** The Mac's grid for this phone in the current scene (phase 3); null = use the phone's own pages. */
    private val _hubItems = MutableStateFlow<List<LayoutItem>?>(null)
    val hubItems: StateFlow<List<LayoutItem>?> = _hubItems

    /** LOY Studio hubs announced on this Wi-Fi (phase 4: join without typing). */
    val hostAnnouncer = HostAnnouncer(app)
    val finder = HubFinder(app) { hostAnnouncer.registeredName }
    private var seenAlerts: Set<String> = emptySet()

    /** In-process Desk OS hub when this phone is in Host mode. */
    lateinit var hostDesk: HostDesk
        private set
    private var hostServer: HostServer? = null
    private var hostTickerJob: Job? = null
    private val _hostUrl = MutableStateFlow<String?>(null)
    val hostUrl: StateFlow<String?> = _hostUrl
    private val _hostError = MutableStateFlow<String?>(null)
    val hostError: StateFlow<String?> = _hostError

    init {
        hostDesk = HostDesk(
            storeFile = File(app.filesDir, "desk_host.json"),
            hubName = prefs.settings.value.deviceName,
            led = { scene, prev ->
                val l = DeskLedRegistry.led ?: return@HostDesk
                // Explicit on/off: the cached power state can be stale, and a toggle could turn
                // the panel on at night.
                if (scene == "night") {
                    l.setPower(false)
                } else {
                    if (prev == "night") l.setPower(true)
                    scene?.let { DeskMode.fromId(hostDesk.sceneInfo(it)?.mode) }?.let { m -> l.mode(m.gif, m.label) }
                }
            },
        )
    }

    val isHosting: Boolean get() = settings.value.role == "host"

    private val _hubDesk = MutableStateFlow<HubDesk?>(null)
    /** The desk state from the hub; null when not connected. */
    val hubDesk: StateFlow<HubDesk?> = _hubDesk

    private val _adminState = MutableStateFlow<AdminState?>(null)
    /** Live admin view from the hub when this phone has remote rights. */
    val adminState: StateFlow<AdminState?> = _adminState

    private val _adminError = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val adminError: SharedFlow<String> = _adminError

    /** "home", "focus" or "mac": the page to show when the hub's scene changes. */
    private val _pageJump = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val pageJump: SharedFlow<String> = _pageJump
    private var lastHubScene: String? = "-"
    /** Last meeting signal sent to the hub ("" = none running), so it is sent only on change. */
    private var sentMeeting: String? = null
    private var sentNext: String? = null

    val settings get() = prefs.settings

    private val _now = MutableStateFlow(System.currentTimeMillis())
    val now: StateFlow<Long> = _now

    /** null = no calendar permission. */
    private val _events = MutableStateFlow<List<CalEvent>?>(emptyList())
    val events: StateFlow<List<CalEvent>?> = _events

    private val _meeting = MutableStateFlow<Meeting>(Meeting.Free)
    val meeting: StateFlow<Meeting> = _meeting

    private val _night = MutableStateFlow(false)
    val night: StateFlow<Boolean> = _night

    private val _weather = MutableStateFlow<WeatherState>(WeatherState.Off)
    val weather: StateFlow<WeatherState> = _weather

    private val _apps = MutableStateFlow<List<LaunchableApp>?>(null)
    val apps: StateFlow<List<LaunchableApp>?> = _apps

    // --- Mac hub -------------------------------------------------------------------------------
    private val _macFeed = MutableStateFlow<MacFeed?>(null)
    val macFeed: StateFlow<MacFeed?> = _macFeed

    private val _layout = MutableStateFlow(prefs.layoutCards)
    /** Cards the Mac hub turned on; null = this phone's own choice. */
    val layout: StateFlow<Set<String>?> = _layout

    private val _deck = MutableStateFlow(prefs.deck)
    val deck: StateFlow<List<DeckButton>> = _deck

    // --- focus tools ---------------------------------------------------------------------------
    private val _notes = MutableStateFlow(prefs.notes)
    val notes: StateFlow<List<NoteItem>> = _notes

    private val _pomodoro = MutableStateFlow(prefs.pomodoro)
    val pomodoro: StateFlow<Pomodoro> = _pomodoro
    private var pomodoroJob: Job? = null

    // --- UI events -----------------------------------------------------------------------------
    /** Fired when Home is pressed while Desk Panel is already in front: go back to the dashboard. */
    private val _home = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val home: SharedFlow<Unit> = _home

    /** +1 / -1 from the volume keys: next or previous page. */
    private val _pageStep = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val pageStep: SharedFlow<Int> = _pageStep

    private var started = false
    private var autoEvent: CalEvent? = null

    fun start() {
        if (started) return
        started = true
        hub.start()
        hubClient.start()
        music.start()
        schedulePomodoro()
        scope.launch { ticker() }
        scope.launch {
            while (true) {
                delay(5 * 60_000)
                loadEvents()
                loadWeather()
            }
        }
        scope.launch {
            settings.map { it.city }.distinctUntilChanged().collect {
                weatherRepo.clear()
                loadWeather()
            }
        }
        scope.launch {
            settings.map { it.role }.distinctUntilChanged().collect { role ->
                if (role == "host") startHosting() else stopHosting()
            }
        }
        scope.launch {
            settings.map { it.deviceName }.distinctUntilChanged().collect { name ->
                hostRun { hostDesk.hubName = name; hostDesk.broadcastState() }
            }
        }
        scope.launch {
            hostDesk.state.collect { st ->
                if (isHosting) {
                    val mode = st.scene?.let { DeskMode.fromId(hostDesk.sceneInfo(it)?.mode) }
                    hub.phone.set(mode)
                    pomodoroJob?.cancel()
                    _pomodoro.value = st.timer
                    _hubDesk.value = HubDesk.parse(hostDesk.localState.value)
                }
            }
        }
        scope.launch { settings.collect { tick() } }
        loadEvents()
        loadApps()
    }

    /** The dashboard came to the front. */
    fun onResume() {
        loadEvents()
        loadWeather()
        hub.refresh()
        if (isHosting) {
            refreshHostUrl()
        } else {
            hubClient.nudge()
            updateFinder(true)
        }
        music.start()
        tick()
    }

    fun homePressed() {
        _home.tryEmit(Unit)
    }

    fun stepPage(delta: Int) {
        _pageStep.tryEmit(delta)
    }

    private suspend fun ticker() {
        while (true) {
            tick()
            val now = System.currentTimeMillis()
            val toNextMinute = 60_000 - now % 60_000
            delay(minOf(15_000L, toNextMinute + 50))
        }
    }

    private fun tick() {
        val nowMs = System.currentTimeMillis()
        _now.value = nowMs
        val s = settings.value
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        _night.value = s.nightDim && DashLogic.inWindow(s.nightFrom, s.nightTo, minuteOfDay)

        val m = DashLogic.pickMeeting(_events.value, nowMs)
        _meeting.value = m
        if (isHosting) {
            val endsAt = (m as? Meeting.Now)?.event?.end?.takeIf { s.autoOnAir }
            val nextAt = (m as? Meeting.Next)?.takeIf { s.autoOnAir && it.minutesUntil <= 60 }?.event?.begin
            hostRun {
                hostDesk.setHostMeeting(endsAt, nextAt)
                hostDesk.evaluate(HostRules.Signals(minuteOfDay = minuteOfDay))
            }
            return
        }
        sendMeetingSignal(m, s.autoOnAir)
        // Auto ON AIR: once per meeting, so a mode the user picks during the meeting sticks.
        // With the hub connected, the hub owns the scene (its rules come in phase 2).
        if (hubClient.connected) return
        if (s.autoOnAir && m is Meeting.Now) {
            if (m.event != autoEvent) {
                autoEvent = m.event
                hub.meetingStarted()
            }
        } else if (autoEvent != null) {
            autoEvent = null
            hub.meetingEnded()
        }
    }

    fun loadEvents() {
        scope.launch {
            _events.value = try {
                calendar.upcoming(24)
            } catch (_: Exception) {
                emptyList()
            }
            tick()
        }
    }

    fun loadWeather() {
        val city = settings.value.city.ifBlank { _hubDesk.value?.weather?.city.orEmpty() }
        if (city.isBlank()) {
            _weather.value = WeatherState.Off
            return
        }
        scope.launch {
            if (_weather.value !is WeatherState.Ok) _weather.value = WeatherState.Loading
            _weather.value = try {
                weatherRepo.current(city)?.let { WeatherState.Ok(it) } ?: WeatherState.Off
            } catch (e: Exception) {
                WeatherState.Failed(e.message?.takeIf { it.startsWith("City not found") } ?: "Weather unavailable")
            }
        }
    }

    fun loadApps() {
        scope.launch {
            _apps.value = try {
                appsRepo.load()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    // --- layout --------------------------------------------------------------------------------

    private fun onLayout(cards: Set<String>?, deck: List<DeckButton>?) {
        prefs.layoutCards = cards
        _layout.value = cards
        if (deck != null) {
            prefs.deck = deck
            _deck.value = deck
        }
    }

    /** Back to this phone's own layout (Settings). */
    fun resetLayout() = onLayout(null, null)

    // --- Desk OS hub ----------------------------------------------------------------------------

    /**
     * Tell the hub that this phone's calendar has a meeting running, and until when. Never the
     * title: the hub's Meeting rule only needs to know that there is one.
     */
    private fun sendMeetingSignal(m: Meeting, enabled: Boolean) {
        if (!hubClient.connected) {
            sentMeeting = null
            return
        }
        val endsAt = (m as? Meeting.Now)?.event?.end?.takeIf { enabled }
        val key = endsAt?.toString() ?: ""
        if (key != sentMeeting && hubClient.signal("meeting") { put("active", endsAt != null).put("endsAt", endsAt ?: 0) }) sentMeeting = key
        // The next meeting's start (within the hour), for the hub's "Meeting soon" alert. No title.
        val startsAt = (m as? Meeting.Next)?.takeIf { enabled && it.minutesUntil <= 60 }?.event?.begin
        val nextKey = startsAt?.toString() ?: ""
        if (nextKey != sentNext && hubClient.signal("meeting_next") { put("startsAt", startsAt ?: 0) }) sentNext = nextKey
    }

    private fun applyHubState(d: HubDesk) {
        val first = _hubDesk.value == null
        _hubDesk.value = d
        if (d.you?.role != "remote") _adminState.value = null
        if (first) {
            finder.stop()
            sentMeeting = null
            sentNext = null
            sendMeetingSignal(_meeting.value, settings.value.autoOnAir)
        }
        val ids = d.alerts.map { it.id }.toSet()
        if (d.buzz && (ids - seenAlerts).isNotEmpty()) buzz()
        seenAlerts = ids
        hub.phone.set(d.mode)
        hub.led.setHubLed(
            status = d.led,
            onTogglePower = { hubClient.tap("led") { put("action", "toggle_power") } },
            onBrightness = { delta -> hubClient.tap("led") { put("action", "brightness").put("delta", delta) } },
        )
        // The hub runs the focus timer; the phone only shows it.
        pomodoroJob?.cancel()
        _pomodoro.value = d.timer
        // If no local city is set on the phone, inherit weather (or city) from the Mac hub.
        if (settings.value.city.isBlank() && d.weather != null) {
            val w = d.weather
            if (w.tempC != null && w.code != null) {
                _weather.value = WeatherState.Ok(Weather(w.city, w.tempC, DashLogic.wmoKind(w.code, w.isDay)))
            } else if (_weather.value !is WeatherState.Ok) {
                loadWeather()
            }
        }
    }

    private fun applyHubLayout(j: JSONObject) {
        val a = j.optJSONArray("cards")
        val cards = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it in Cards.IDS }.toSet()
        onLayout(cards, MacFeedJson.parseDeck(j.optJSONArray("deck")))
        _hubItems.value = if (j.has("items")) DeskGrid.parse(j.optJSONArray("items")) else null
        val scene = if (j.isNull("scene")) null else j.optString("scene")
        if (scene != lastHubScene) {
            lastHubScene = scene
            _pageJump.tryEmit(j.optString("page").ifBlank { "home" })
        }
    }

    fun dismissAlert(id: String) {
        if (isHosting) {
            hostRun { hostDesk.dismissAlert(id) }
            return
        }
        hubClient.tap("alert") { put("action", "dismiss").put("id", id) }
    }

    private fun buzz() {
        try {
            val v = if (android.os.Build.VERSION.SDK_INT >= 31) {
                app.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(android.os.Vibrator::class.java)
            }
            v?.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 180, 120, 180), -1))
        } catch (_: Exception) {
        }
    }

    /** Look for LOY Studio on the Wi-Fi while this phone has not joined a desk. */
    fun updateFinder(inFront: Boolean) {
        if (inFront && prefs.hubToken == null && !isHosting) finder.start() else finder.stop()
    }

    /** A mode button: through the host/hub when active (sets every display), else on this phone. */
    fun chooseMode(mode: DeskMode?) {
        if (isHosting) {
            hostSetScene(mode?.id?.let { HostDesk.MODE_TO_SCENE[it] })
            return
        }
        if (!hubClient.tap("mode") { put("mode", mode?.id ?: JSONObject.NULL) }) hub.setMode(mode)
    }

    fun chooseScene(id: String?) {
        if (isHosting) {
            hostSetScene(id)
            return
        }
        if (!hubClient.tap("scene") { put("scene", id ?: JSONObject.NULL) }) hub.say("Not connected to LOY Studio")
    }

    fun adminJoin(id: String, allow: Boolean) {
        if (!hubClient.admin("join") { put("id", id).put("allow", allow) }) _adminError.tryEmit("Not connected")
    }

    fun adminLayout(displayId: String, scene: String, items: List<LayoutItem>?) {
        val ok = hubClient.admin("layout") {
            put("display", displayId)
            put("scene", scene)
            if (items == null) {
                put("items", JSONObject.NULL)
            } else {
                val arr = JSONArray()
                for (it in items) {
                    arr.put(JSONObject().put("card", it.card).put("w", it.w).put("h", it.h))
                }
                put("items", arr)
            }
        }
        if (!ok) _adminError.tryEmit("Not connected")
    }

    fun adminAlerts(displayId: String, on: Boolean) {
        if (!hubClient.admin("alerts") { put("display", displayId).put("on", on) }) _adminError.tryEmit("Not connected")
    }

    fun adminRemove(displayId: String) {
        if (!hubClient.admin("remove") { put("display", displayId) }) _adminError.tryEmit("Not connected")
    }

    fun adminRules(patch: JSONObject.() -> Unit) {
        if (!hubClient.admin("rules") { put("patch", JSONObject().apply(patch)) }) _adminError.tryEmit("Not connected")
    }

    fun pressDeck(button: DeckButton) = toMac(JSONObject().put("type", "deck").put("id", button.id), "${button.emoji} ${button.label}")

    fun macMedia(action: String) = toMac(JSONObject().put("type", "media").put("action", action), null)

    private fun toMac(event: JSONObject, label: String?) {
        if (!hubClient.connected) {
            hub.say("The Mac is not connected")
            return
        }
        hubClient.tap(event.getString("type")) {
            event.keys().forEach { k -> if (k != "type") put(k, event.get(k)) }
        }
        if (label != null) hub.say("$label sent to the Mac")
    }

    // --- host mode (this phone runs the Desk OS hub) -------------------------------------------

    private fun startHosting() {
        if (hostServer != null) return
        finder.stop()
        // Stay off the Mac's hub while hosting, but keep the pairing for when hosting stops.
        hubClient.pause()
        _hostError.value = null
        val srv = HostServer(
            desk = hostDesk,
            assetLoader = { name ->
                runCatching { app.assets.open("display/$name").use { it.readBytes() } }.getOrNull()
            },
            port = HostServer.DEFAULT_PORT,
        )
        try {
            srv.startServer()
            hostServer = srv
            hostAnnouncer.start(settings.value.deviceName, HostServer.DEFAULT_PORT)
            DeskHostService.start(app)
            refreshHostUrl()
            _hubDesk.value = HubDesk.parse(hostDesk.localState.value)
            hostTickerJob?.cancel()
            hostTickerJob = scope.launch {
                var ticks = 0
                while (true) {
                    delay(1_000L)
                    ticks++
                    srv.postHub {
                        hostDesk.tickTimer()
                        if (ticks % 15 == 0) {
                            val cal = Calendar.getInstance()
                            val min = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                            hostDesk.evaluate(HostRules.Signals(minuteOfDay = min))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            _hostError.value = "Can't start host on port ${HostServer.DEFAULT_PORT}: ${e.message}"
            runCatching { srv.stopServer() }
            hostServer = null
        }
    }

    private fun stopHosting() {
        hostTickerJob?.cancel()
        hostTickerJob = null
        hostAnnouncer.stop()
        hostServer?.stopServer()
        hostServer = null
        DeskHostService.stop(app)
        _hostUrl.value = null
        _hostError.value = null
        if (!hubClient.connected) _hubDesk.value = null
        hubClient.resume()
    }

    private fun refreshHostUrl() {
        val ip = HostServer.localIp()
        _hostUrl.value = ip?.let { "http://$it:${HostServer.DEFAULT_PORT}/display" }
    }

    private fun hostRun(block: () -> Unit) {
        val srv = hostServer
        if (srv != null) srv.postHub(block) else runCatching(block)
    }

    fun hostSetScene(scene: String?) = hostRun { hostDesk.setScene(scene) }
    fun hostStartTimer() = hostRun { hostDesk.startTimer(settings.value.focusMinutes, settings.value.breakMinutes) }
    fun hostStopTimer() = hostRun { hostDesk.stopTimer() }
    fun hostAnswerJoin(id: String, allow: Boolean) = hostRun { hostDesk.answerJoin(id, allow) }
    fun hostSetAlerts(displayId: String, on: Boolean) = hostRun { hostDesk.setDisplayAlerts(displayId, on) }
    fun hostSetRole(displayId: String, role: String) = hostRun { hostDesk.setDisplayRole(displayId, role) }
    fun hostSetLayout(displayId: String, scene: String, items: List<LayoutItem>?) = hostRun {
        hostDesk.setLayout(displayId, scene, items?.let { HostLayout.itemsToJson(it) })
    }
    fun hostRemoveDisplay(displayId: String) = hostRun { hostDesk.removeDisplay(displayId) }
    fun hostUpdateRules(patch: JSONObject.() -> Unit) = hostRun { hostDesk.updateRules(JSONObject().apply(patch)) }

    // --- pomodoro --------------------------------------------------------------------------------

    fun startPomodoro() {
        if (isHosting) {
            hostStartTimer()
            return
        }
        if (hubClient.tap("timer") {
                put("action", "start").put("focusMin", settings.value.focusMinutes).put("breakMin", settings.value.breakMinutes)
            }
        ) return
        setPomodoro(Pomodoro(Pomodoro.Phase.FOCUS, System.currentTimeMillis() + settings.value.focusMinutes * 60_000L))
        hub.setMode(DeskMode.FOCUS)
    }

    fun stopPomodoro() {
        if (isHosting) {
            hostStopTimer()
            return
        }
        if (hubClient.tap("timer") { put("action", "stop") }) return
        val wasRunning = _pomodoro.value.phase != Pomodoro.Phase.IDLE
        setPomodoro(Pomodoro())
        if (wasRunning && hub.phone.status.value.mode in setOf(DeskMode.FOCUS, DeskMode.BREAK)) hub.setMode(null)
    }

    private fun setPomodoro(p: Pomodoro) {
        prefs.pomodoro = p
        _pomodoro.value = p
        schedulePomodoro()
    }

    private fun schedulePomodoro() {
        pomodoroJob?.cancel()
        val p = _pomodoro.value
        if (p.phase == Pomodoro.Phase.IDLE) return
        pomodoroJob = scope.launch {
            delay((p.endsAt - System.currentTimeMillis()).coerceAtLeast(0))
            beep()
            when (p.phase) {
                Pomodoro.Phase.FOCUS -> {
                    setPomodoro(Pomodoro(Pomodoro.Phase.BREAK, System.currentTimeMillis() + settings.value.breakMinutes * 60_000L))
                    hub.setMode(DeskMode.BREAK)
                }
                else -> {
                    setPomodoro(Pomodoro())
                    hub.setMode(null)
                }
            }
        }
    }

    private fun beep() {
        try {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80).apply {
                startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
                scope.launch {
                    delay(600)
                    release()
                }
            }
        } catch (_: Exception) {
        }
    }

    // --- notes -----------------------------------------------------------------------------------

    fun addNote(text: String) {
        val t = text.trim().take(120)
        if (t.isEmpty()) return
        saveNotes(_notes.value + NoteItem(System.currentTimeMillis(), t, false))
    }

    fun toggleNote(id: Long) = saveNotes(_notes.value.map { if (it.id == id) it.copy(done = !it.done) else it })
    fun removeNote(id: Long) = saveNotes(_notes.value.filterNot { it.id == id })
    fun clearDoneNotes() = saveNotes(_notes.value.filterNot { it.done })

    private fun saveNotes(list: List<NoteItem>) {
        val l = list.takeLast(30)
        prefs.notes = l
        _notes.value = l
    }

    companion object {
        /** What the phone shows when no hub chose a layout. Mac cards appear once a hub is paired. */
        val LOCAL_CARDS = setOf("clock", "mode", "meeting", "weather", "displays", "controls", "pomodoro", "notes", "music")
        val MAC_CARDS = setOf("mac_stats", "mac_music", "mac_sessions", "deck")
    }
}
