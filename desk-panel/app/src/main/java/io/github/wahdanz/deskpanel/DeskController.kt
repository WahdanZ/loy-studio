package io.github.wahdanz.deskpanel

import android.app.Application
import io.github.wahdanz.deskpanel.data.AppsRepo
import io.github.wahdanz.deskpanel.data.CalendarRepo
import io.github.wahdanz.deskpanel.data.LaunchableApp
import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.data.RemoteDisplayConfig
import io.github.wahdanz.deskpanel.data.Weather
import io.github.wahdanz.deskpanel.data.WeatherRepo
import io.github.wahdanz.deskpanel.displays.DisplayHub
import io.github.wahdanz.deskpanel.logic.CalEvent
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.logic.Meeting
import io.github.wahdanz.deskpanel.server.DisplayApiServer
import io.github.wahdanz.deskpanel.server.HttpJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

sealed interface WeatherState {
    data object Off : WeatherState
    data object Loading : WeatherState
    data class Ok(val weather: Weather) : WeatherState
    data class Failed(val message: String) : WeatherState
}

/**
 * The app's brain, alive as long as the process: clock ticks, calendar, weather, displays and the
 * Wi-Fi Display API. The UI only reads its flows and calls its functions.
 */
class DeskController(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs = Prefs(app)
    private val weatherRepo = WeatherRepo()
    val calendar = CalendarRepo(app)
    val appsRepo = AppsRepo(app)
    val hub = DisplayHub(app, prefs, scope)
    val server = DisplayApiServer(prefs, hub.phone, BuildConfig.VERSION_NAME)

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

    /** Fired when Home is pressed while Desk Panel is already in front: go back to the dashboard. */
    private val _home = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val home: SharedFlow<Unit> = _home

    private var started = false
    private var autoEvent: CalEvent? = null

    fun start() {
        if (started) return
        started = true
        hub.start()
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
            settings.map { it.serverEnabled }.distinctUntilChanged().collect { on ->
                if (on) server.start() else server.stop()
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
        server.refreshAddress()
        tick()
    }

    fun homePressed() {
        _home.tryEmit(Unit)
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
        // Auto ON AIR: once per meeting, so a mode the user picks during the meeting sticks.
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
        val city = settings.value.city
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

    /**
     * Pair with another display's Wi-Fi Display API and add it. `address` is "192.168.1.20" or
     * "192.168.1.20:8787". Returns null on success or a short error.
     */
    suspend fun addRemoteDisplay(address: String, code: String): String? {
        val host = address.trim().removePrefix("http://").removeSuffix("/")
        if (host.isEmpty()) return "Type the address shown on the other display."
        val base = "http://" + if (':' in host) host else "$host:${DisplayApiServer.PORT}"
        val info = HttpJson.request("GET", "$base/api/v1/info")
        if (info.code != 200 || info.json == null) return "Can't reach $host. Is it on the same Wi-Fi, with the Wi-Fi API on?"
        val res = HttpJson.request(
            "POST", "$base/api/v1/pair", null,
            JSONObject().put("code", code.filter(Char::isDigit)).put("client", "Desk Panel · ${settings.value.deviceName}"),
        )
        val token = res.json?.optString("token").orEmpty()
        if (res.code != 200 || token.isEmpty()) return res.json?.optString("error")?.ifBlank { null } ?: "Pairing failed (${res.code})"
        val name = res.json?.optString("name")?.ifBlank { null } ?: info.json.optString("name", host)
        hub.addRemote(RemoteDisplayConfig(UUID.randomUUID().toString(), name, base, token))
        return null
    }
}
