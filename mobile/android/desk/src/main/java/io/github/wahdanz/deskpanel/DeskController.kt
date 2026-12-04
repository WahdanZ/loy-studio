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
import io.github.wahdanz.deskpanel.data.MeetingNoteRecord
import io.github.wahdanz.deskpanel.data.MeetingNotesStore
import io.github.wahdanz.deskpanel.data.MeetingTodo
import io.github.wahdanz.deskpanel.data.NoteItem
import io.github.wahdanz.deskpanel.data.PhoneMusic
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.data.TranscriptLine
import io.github.wahdanz.deskpanel.data.Weather
import io.github.wahdanz.deskpanel.data.WeatherRepo
import io.github.wahdanz.deskpanel.meeting.MeetingSummarizer
import io.github.wahdanz.deskpanel.meeting.MeetingTranscriber
import io.github.wahdanz.intelligence.AudioSourceType
import io.github.wahdanz.intelligence.CaptionLanguage
import io.github.wahdanz.intelligence.DeviceCapabilities
import io.github.wahdanz.intelligence.DeviceCapabilityDetector
import io.github.wahdanz.intelligence.InferenceBackend
import io.github.wahdanz.intelligence.LiveCaptionsForegroundService
import io.github.wahdanz.intelligence.LiveTranscriptionController
import io.github.wahdanz.intelligence.ModelCatalog
import io.github.wahdanz.intelligence.ModelSpec
import io.github.wahdanz.intelligence.PerformanceProfile
import io.github.wahdanz.intelligence.TranscriptionEvent
import io.github.wahdanz.intelligence.TranscriptionState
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

data class MeetingPrompt(
    val key: String,
    val title: String,
)

data class MeetingNotesUiState(
    val records: List<MeetingNoteRecord> = emptyList(),
    val activeId: String? = null,
    val isRecording: Boolean = false,
    val partialText: String = "",
    val isSummarizing: Boolean = false,
    val statusMessage: String? = null,
    val prompt: MeetingPrompt? = null,
) {
    val activeRecord: MeetingNoteRecord?
        get() = records.firstOrNull { it.id == activeId } ?: records.firstOrNull()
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
            override fun onHubMeetingImport(result: JSONObject) {
                val msg = if (result.optBoolean("ok")) "Saved on the Mac" else when (result.optString("error")) {
                    "meetings_unavailable" -> "The Mac has meeting notes turned off"
                    "scope_denied" -> "This phone isn't allowed to send meetings to the Mac"
                    "tls_required" -> "Pair with the Mac again to send meetings"
                    else -> "The Mac couldn't save this meeting"
                }
                _meetingNotes.value = _meetingNotes.value.copy(statusMessage = msg)
            }
            override fun onHubTranscription(event: JSONObject) {
                val parsed = TranscriptionEvent.fromProtocolJson(event) ?: return
                _remoteCaption.value = if (parsed.state == "stopped") null else parsed
            }
            override fun onHubGone() {
                _hubDesk.value = null
                _hubItems.value = null
                _adminState.value = null
                hub.led.setHubLed(null, null, null)
                if (hubClient.link.value is HubClient.Link.NotPaired) resetLayout()
                syncFinder() // after "Leave the desk", start looking for Macs right away
            }
        })
    }

    /** The Mac's grid for this phone in the current scene (phase 3); null = use the phone's own pages. */
    private val _hubItems = MutableStateFlow<List<LayoutItem>?>(null)
    val hubItems: StateFlow<List<LayoutItem>?> = _hubItems

    /** Seconds between pages, set per display on the Mac (Screens); 0 = only by swiping. */
    private val _slideshow = MutableStateFlow(0)
    val slideshow: StateFlow<Int> = _slideshow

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

    @Volatile private var lastHostLedGif: String? = null
    @Volatile private var lastHostLedLabel: String? = null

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
                    scene?.let { DeskMode.fromId(hostDesk.sceneInfo(it)?.mode) }?.let { m ->
                        lastHostLedGif = m.gif
                        lastHostLedLabel = m.label
                        l.mode(m.gif, m.label)
                    }
                }
            },
            ledStatus = { hostLedStatus() },
        )
    }

    private fun hostLedStatus(): io.github.wahdanz.deskpanel.displays.LedStatus? {
        val local = DeskLedRegistry.led?.status?.value ?: return null
        val gif = local.nowPlayingGif ?: lastHostLedGif
        val preview = local.preview ?: gif?.let { "/gifs/$it" }
        val label = local.nowPlaying?.takeIf { it.isNotBlank() } ?: lastHostLedLabel
        return local.copy(nowPlaying = label, nowPlayingGif = gif, preview = preview)
    }

    val ledStatus: StateFlow<io.github.wahdanz.deskpanel.displays.LedStatus?>
        get() = hub.led.ledStatus

    val activeHubUrl: String?
        // The phone host serves its own files; hostUrl is the /display page link, not a base URL.
        get() = if (isHosting) "http://127.0.0.1:${HostServer.DEFAULT_PORT}" else prefs.hubUrl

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

    private val _charging = MutableStateFlow(false)
    val charging: StateFlow<Boolean> = _charging
    fun setCharging(value: Boolean) { _charging.value = value }

    private val _sensorDark = MutableStateFlow(false)
    val sensorDark: StateFlow<Boolean> = _sensorDark
    fun setSensorDark(value: Boolean) { _sensorDark.value = value }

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

    // --- meeting notes & live transcription ----------------------------------------------------
    val intelligence = LiveTranscriptionController(app)
    val deviceCapabilities: DeviceCapabilities by lazy { DeviceCapabilityDetector.detect(app) }
    private val _remoteCaption = MutableStateFlow<TranscriptionEvent?>(null)
    val remoteCaption: StateFlow<TranscriptionEvent?> = _remoteCaption
    private var modelDownloadJob: Job? = null
    @Volatile private var meetingUsingLocalAi = false

    private val meetingNotesStore = MeetingNotesStore(File(app.filesDir, "meeting_notes.json"))
    private val transcriber = MeetingTranscriber(app) { finalChunk -> appendTranscriptChunk(finalChunk) }
    private val _meetingNotes = MutableStateFlow(MeetingNotesUiState(records = meetingNotesStore.load()))
    val meetingNotes: StateFlow<MeetingNotesUiState> = _meetingNotes
    private var dismissedPromptKey: String? = null
    private var recordedPromptKey: String? = null
    private var summarizeJob: Job? = null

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
        scope.launch {
            hub.led.ledStatus.collect {
                if (isHosting) {
                    hostRun { hostDesk.broadcastState() }
                }
            }
        }
        scope.launch { settings.collect { tick() } }
        scope.launch {
            transcriber.isRecording.collect { rec ->
                _meetingNotes.value = _meetingNotes.value.copy(isRecording = rec)
                if (rec) _meetingNotes.value = _meetingNotes.value.copy(prompt = null)
            }
        }
        scope.launch {
            transcriber.partialText.collect { partial ->
                _meetingNotes.value = _meetingNotes.value.copy(partialText = partial)
            }
        }
        scope.launch {
            transcriber.error.collect { err ->
                if (err != null) _meetingNotes.value = _meetingNotes.value.copy(statusMessage = err)
            }
        }
        scope.launch {
            transcriber.notice.collect { note ->
                if (note != null) _meetingNotes.value = _meetingNotes.value.copy(statusMessage = note)
            }
        }
        LiveCaptionsForegroundService.onStopRequested = {
            if (meetingUsingLocalAi) stopMeetingRecording() else intelligence.stop()
        }
        scope.launch {
            intelligence.snapshot.collect { snap ->
                if (!meetingUsingLocalAi) return@collect
                val active = snap.state == TranscriptionState.LISTENING || snap.state == TranscriptionState.LOADING_MODEL
                _meetingNotes.value = _meetingNotes.value.copy(
                    isRecording = active,
                    partialText = snap.partialText,
                    statusMessage = when (snap.state) {
                        TranscriptionState.LOADING_MODEL -> "Loading ${ModelCatalog.byId(snap.activeModelId)?.name ?: "local model"}…"
                        TranscriptionState.LISTENING -> "On-device · ${ModelCatalog.byId(snap.activeModelId)?.name ?: "Local AI"} (offline)"
                        TranscriptionState.ERROR -> snap.error ?: "Local AI error"
                        else -> _meetingNotes.value.statusMessage
                    },
                )
                if (snap.state == TranscriptionState.ERROR) {
                    meetingUsingLocalAi = false
                }
            }
        }
        scope.launch {
            intelligence.events.collect { ev ->
                if (meetingUsingLocalAi && ev.isFinal && ev.text.isNotBlank()) {
                    appendTranscriptChunk(ev.text)
                }
                if (!settings.value.aiShareToNetwork) return@collect
                val payload = ev.toProtocolJson()
                if (isHosting) {
                    hostRun { hostDesk.handleTranscription(null, payload) }
                } else if (hubClient.connected) {
                    hubClient.sendTranscription(payload)
                }
            }
        }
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
        refreshMeetingPrompt()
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
            syncFinder()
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
        refreshMeetingPrompt()
    }

    private fun applyHubLayout(j: JSONObject) {
        val a = j.optJSONArray("cards")
        val cards = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it in Cards.IDS }.toSet()
        onLayout(cards, MacFeedJson.parseDeck(j.optJSONArray("deck")))
        _hubItems.value = if (j.has("items")) DeskGrid.parse(j.optJSONArray("items")) else null
        _slideshow.value = j.optInt("slideshow", 0).coerceIn(0, 600)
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

    private var dashboardInFront = false
    private var macListOpen = false

    /** The app came to the front (true) or went away (false). */
    fun updateFinder(inFront: Boolean) {
        dashboardInFront = inFront
        syncFinder()
    }

    /** Settings shows the list of Macs: keep looking for them, also while this phone has joined one. */
    fun setMacListOpen(open: Boolean) {
        macListOpen = open
        syncFinder()
    }

    /**
     * Look for LOY Studio on the Wi-Fi while the app is in front and either this phone has not joined
     * a desk or Settings lists the Macs to switch to. Never while this phone hosts the desk itself.
     */
    private fun syncFinder() {
        val want = dashboardInFront && !isHosting && (macListOpen || prefs.hubToken == null)
        if (want) finder.start() else finder.stop()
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
                val path = if (name.startsWith("public/")) name else "display/$name"
                runCatching { app.assets.open(path).use { it.readBytes() } }.getOrNull()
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

    // --- meeting notes & live transcription ------------------------------------------------------

    private fun currentMeetingInfo(): Pair<String, String>? {
        val m = _meeting.value
        if (m is Meeting.Now) {
            val t = m.event.title.ifBlank { "Meeting" }
            return "cal:${m.event.begin}:$t" to t
        }
        val hubMeeting = _hubDesk.value?.meeting
        if (hubMeeting != null) {
            val t = hubMeeting.title.ifBlank { "Meeting" }
            return "hub:${hubMeeting.endsAt}:$t" to t
        }
        val inMeetingScene = _hubDesk.value?.scene == "meeting" || hub.phone.status.value.mode == DeskMode.ON_AIR
        if (inMeetingScene) {
            return "scene:meeting" to "Meeting"
        }
        return null
    }

    private fun refreshMeetingPrompt() {
        val st = _meetingNotes.value
        if (!settings.value.meetingPromptOnStart || st.isRecording) {
            if (st.prompt != null) _meetingNotes.value = st.copy(prompt = null)
            return
        }
        val info = currentMeetingInfo()
        if (info == null) {
            if (dismissedPromptKey == "scene:meeting") dismissedPromptKey = null
            if (recordedPromptKey == "scene:meeting") recordedPromptKey = null
            if (st.prompt != null) _meetingNotes.value = st.copy(prompt = null)
            return
        }
        val (key, title) = info
        if (key == dismissedPromptKey || key == recordedPromptKey) {
            if (st.prompt != null) _meetingNotes.value = st.copy(prompt = null)
            return
        }
        if (st.prompt?.key != key) {
            _meetingNotes.value = st.copy(prompt = MeetingPrompt(key, title))
        }
    }

    fun dismissMeetingPrompt() {
        val key = _meetingNotes.value.prompt?.key ?: return
        dismissedPromptKey = key
        _meetingNotes.value = _meetingNotes.value.copy(prompt = null)
    }

    fun openOrCreateMeetingDraft(titleHint: String? = null): String {
        val st = _meetingNotes.value
        val existing = st.activeRecord
        if (existing != null && existing.endedAt == null) {
            _meetingNotes.value = st.copy(activeId = existing.id)
            return existing.id
        }
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val fallbackTitle = "Meeting · %02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val title = titleHint?.trim()?.takeIf { it.isNotEmpty() }
            ?: currentMeetingInfo()?.second?.takeIf { it != "Meeting" }
            ?: fallbackTitle
        val rec = MeetingNoteRecord(
            id = "mtg_$nowMs",
            title = title,
            startedAt = nowMs,
        )
        val updated = listOf(rec) + st.records
        saveMeetingRecords(updated, activeId = rec.id)
        return rec.id
    }

    fun startMeetingRecording(titleHint: String? = null, targetRecordId: String? = null): Boolean {
        val st = _meetingNotes.value
        if (st.isRecording) return true
        val recordId = if (targetRecordId != null && st.records.any { it.id == targetRecordId }) {
            targetRecordId
        } else {
            val active = st.activeRecord
            if (active != null && active.endedAt == null && active.transcript.isEmpty() && active.manualNotes.isBlank()) {
                active.id
            } else {
                val nowMs = System.currentTimeMillis()
                val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
                val fallbackTitle = "Meeting · %02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
                val title = titleHint?.trim()?.takeIf { it.isNotEmpty() }
                    ?: currentMeetingInfo()?.second?.takeIf { it != "Meeting" }
                    ?: fallbackTitle
                val rec = MeetingNoteRecord(id = "mtg_$nowMs", title = title, startedAt = nowMs)
                saveMeetingRecords(listOf(rec) + st.records, activeId = rec.id)
                rec.id
            }
        }
        // Prefer 100% offline LOY Intelligence model when installed (uses the user's selected model).
        val s = settings.value
        val localSpec = resolveInstalledLocalAsrModel(s.aiModelId)
        if (localSpec != null) {
            meetingUsingLocalAi = true
            val ok = intelligence.start(
                modelId = localSpec.id,
                language = CaptionLanguage.fromCode(s.aiLanguage.ifBlank { s.meetingSpeechLang }),
                profile = PerformanceProfile.fromId(s.aiProfile),
                backend = InferenceBackend.fromId(s.aiBackend),
                audioSource = AudioSourceType.fromId(s.aiAudioSource),
                deviceName = s.deviceName,
                useForegroundService = true,
            )
            if (!ok) {
                meetingUsingLocalAi = false
                _meetingNotes.value = _meetingNotes.value.copy(
                    activeId = recordId,
                    statusMessage = intelligence.snapshot.value.error ?: "Could not start local AI recording",
                )
                return false
            }
            recordedPromptKey = currentMeetingInfo()?.first
            _meetingNotes.value = _meetingNotes.value.copy(
                activeId = recordId,
                isRecording = true,
                prompt = null,
                statusMessage = "On-device · ${localSpec.name} (offline)",
            )
            return true
        }

        // Fallback to Android SpeechRecognizer only if no local AI model is installed yet.
        val ok = transcriber.start(s.meetingSpeechLang)
        if (!ok) {
            _meetingNotes.value = _meetingNotes.value.copy(
                activeId = recordId,
                statusMessage = transcriber.error.value ?: "Could not start recording",
            )
            return false
        }
        recordedPromptKey = currentMeetingInfo()?.first
        _meetingNotes.value = _meetingNotes.value.copy(
            activeId = recordId,
            prompt = null,
            statusMessage = "Listening…",
        )
        return true
    }

    private fun resolveInstalledLocalAsrModel(preferredId: String): ModelSpec? {
        if (!intelligence.modelManager.isInstalled(ModelCatalog.SILERO_VAD_ID)) return null
        val preferred = ModelCatalog.byId(preferredId)
        if (preferred != null && intelligence.modelManager.isInstalled(preferred.id)) return preferred
        return ModelCatalog.asrModels.firstOrNull { intelligence.modelManager.isInstalled(it.id) }
    }

    fun stopMeetingRecording() {
        if (!_meetingNotes.value.isRecording && !meetingUsingLocalAi) return
        val recordId = _meetingNotes.value.activeId
        if (meetingUsingLocalAi) {
            val pending = _meetingNotes.value.partialText.trim()
            meetingUsingLocalAi = false
            intelligence.stop()
            _meetingNotes.value = _meetingNotes.value.copy(isRecording = false, partialText = "")
            if (pending.isNotEmpty()) appendTranscriptChunk(pending)
        } else {
            transcriber.stop()
        }
        if (recordId != null) {
            val nowMs = System.currentTimeMillis()
            updateMeetingRecord(recordId) { it.copy(endedAt = nowMs) }
            val rec = _meetingNotes.value.records.firstOrNull { it.id == recordId }
            if (rec != null && (rec.transcript.isNotEmpty() || rec.manualNotes.isNotBlank())) {
                summarizeMeeting(recordId)
            } else {
                _meetingNotes.value = _meetingNotes.value.copy(statusMessage = "Recording stopped")
            }
        }
    }

    private fun appendTranscriptChunk(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val recordId = _meetingNotes.value.activeId ?: return
        val line = TranscriptLine(System.currentTimeMillis(), clean)
        updateMeetingRecord(recordId) { it.copy(transcript = it.transcript + line) }
    }

    fun selectMeetingRecord(id: String) {
        if (_meetingNotes.value.records.any { it.id == id }) {
            _meetingNotes.value = _meetingNotes.value.copy(activeId = id, statusMessage = null)
        }
    }

    fun updateMeetingTitle(id: String, title: String) {
        val clean = title.trim().take(80)
        if (clean.isEmpty()) return
        updateMeetingRecord(id) { it.copy(title = clean) }
    }

    fun updateMeetingManualNotes(id: String, notes: String) {
        updateMeetingRecord(id) { it.copy(manualNotes = notes.take(8000)) }
    }

    fun summarizeMeeting(id: String) {
        val rec = _meetingNotes.value.records.firstOrNull { it.id == id } ?: return
        summarizeJob?.cancel()
        _meetingNotes.value = _meetingNotes.value.copy(isSummarizing = true, statusMessage = "Generating summary & to-dos…")
        summarizeJob = scope.launch {
            val s = settings.value
            val result = MeetingSummarizer.summarize(
                title = rec.title,
                transcript = rec.transcript,
                manualNotes = rec.manualNotes,
                provider = s.meetingAiProvider,
                apiKey = s.meetingAiApiKey,
            )
            updateMeetingRecord(id) { cur ->
                val existingKeys = cur.todos.map { it.text.lowercase() }.toMutableSet()
                var nextId = (cur.todos.maxOfOrNull { it.id } ?: System.currentTimeMillis()) + 1L
                val added = buildList {
                    for (t in result.todos) {
                        if (existingKeys.add(t.lowercase())) {
                            add(MeetingTodo(nextId++, t, false))
                        }
                    }
                }
                cur.copy(
                    summary = result.summary,
                    summarySource = result.source,
                    todos = cur.todos + added,
                )
            }
            val msg = result.note ?: when (result.source) {
                "gemini" -> "Summary ready (Gemini)"
                "openai" -> "Summary ready (OpenAI)"
                else -> "Summary ready (Offline)"
            }
            _meetingNotes.value = _meetingNotes.value.copy(isSummarizing = false, statusMessage = msg)
        }
    }

    fun toggleMeetingTodo(recordId: String, todoId: Long) {
        updateMeetingRecord(recordId) { cur ->
            cur.copy(todos = cur.todos.map { if (it.id == todoId) it.copy(done = !it.done) else it })
        }
    }

    fun addMeetingTodo(recordId: String, text: String) {
        val clean = text.trim().take(180)
        if (clean.isEmpty()) return
        updateMeetingRecord(recordId) { cur ->
            val nextId = maxOf(System.currentTimeMillis(), (cur.todos.maxOfOrNull { it.id } ?: 0L) + 1L)
            cur.copy(todos = cur.todos + MeetingTodo(nextId, clean, false))
        }
    }

    fun removeMeetingTodo(recordId: String, todoId: Long) {
        updateMeetingRecord(recordId) { cur ->
            cur.copy(todos = cur.todos.filterNot { it.id == todoId })
        }
    }

    /** Sends one saved meeting to the Mac. Sending it again replaces the Mac's copy. */
    fun sendMeetingToMac(recordId: String) {
        val record = _meetingNotes.value.records.firstOrNull { it.id == recordId } ?: return
        val msg = when {
            hubClient.link.value !is HubClient.Link.Connected -> "Not connected to the Mac"
            !hubClient.canSendMeetings -> "This phone isn't allowed to send meetings to the Mac"
            hubClient.sendMeetingImport(MeetingNotesStore.toJson(record)) -> "Sending to the Mac…"
            else -> "Couldn't send. Try again when connected."
        }
        _meetingNotes.value = _meetingNotes.value.copy(statusMessage = msg)
    }

    fun deleteMeetingRecord(recordId: String) {
        if (_meetingNotes.value.isRecording && _meetingNotes.value.activeId == recordId) {
            if (meetingUsingLocalAi) {
                meetingUsingLocalAi = false
                intelligence.stop()
                _meetingNotes.value = _meetingNotes.value.copy(isRecording = false, partialText = "")
            } else {
                transcriber.stop()
            }
        }
        val remaining = _meetingNotes.value.records.filterNot { it.id == recordId }
        val nextActive = if (_meetingNotes.value.activeId == recordId) remaining.firstOrNull()?.id else _meetingNotes.value.activeId
        saveMeetingRecords(remaining, activeId = nextActive)
    }

    private fun updateMeetingRecord(id: String, transform: (MeetingNoteRecord) -> MeetingNoteRecord) {
        val list = _meetingNotes.value.records.map { if (it.id == id) transform(it) else it }
        saveMeetingRecords(list, activeId = _meetingNotes.value.activeId)
    }

    private fun saveMeetingRecords(list: List<MeetingNoteRecord>, activeId: String?) {
        val sorted = list.sortedByDescending { it.startedAt }.take(50)
        meetingNotesStore.save(sorted)
        _meetingNotes.value = _meetingNotes.value.copy(
            records = sorted,
            activeId = activeId?.takeIf { id -> sorted.any { it.id == id } } ?: sorted.firstOrNull()?.id,
        )
    }

    fun startLiveCaptions(): Boolean {
        val s = settings.value
        return intelligence.start(
            modelId = s.aiModelId,
            language = CaptionLanguage.fromCode(s.aiLanguage),
            profile = PerformanceProfile.fromId(s.aiProfile),
            backend = InferenceBackend.fromId(s.aiBackend),
            audioSource = AudioSourceType.fromId(s.aiAudioSource),
            deviceName = s.deviceName,
            useForegroundService = true,
        )
    }

    fun pauseLiveCaptions() = intelligence.pause()
    fun resumeLiveCaptions() = intelligence.resume()
    fun stopLiveCaptions() = intelligence.stop()
    fun clearLiveCaptions() = intelligence.clearHistory()

    fun downloadAiModel(spec: ModelSpec) {
        modelDownloadJob?.cancel()
        modelDownloadJob = scope.launch {
            intelligence.modelManager.download(spec)
        }
    }

    fun cancelAiModelDownload() {
        modelDownloadJob?.cancel()
        modelDownloadJob = null
    }

    fun deleteAiModel(modelId: String) {
        if (intelligence.snapshot.value.activeModelId == modelId) {
            intelligence.unloadModels()
        }
        intelligence.modelManager.delete(modelId)
    }

    companion object {
        /** What the phone shows when no hub chose a layout. Mac cards appear once a hub is paired. */
        val LOCAL_CARDS = setOf("clock", "mode", "meeting", "weather", "displays", "led", "controls", "pomodoro", "notes", "meeting_notes", "music")
        val MAC_CARDS = setOf("mac_stats", "mac_music", "mac_sessions", "deck")
    }
}
