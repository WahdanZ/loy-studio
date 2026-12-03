package io.github.wahdanz.deskpanel.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import io.github.wahdanz.deskpanel.hub.DeskGrid
import io.github.wahdanz.deskpanel.hub.FoundHub
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.MacList
import io.github.wahdanz.deskpanel.standby.StandByDeviceChip
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.WeatherState
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.logic.Meeting
import io.github.wahdanz.deskpanel.standby.ClockStyle
import io.github.wahdanz.deskpanel.standby.DisplayRole
import io.github.wahdanz.deskpanel.standby.MomentEvent
import io.github.wahdanz.deskpanel.standby.TouchBarLayoutMode
import io.github.wahdanz.deskpanel.standby.MomentPolicy
import io.github.wahdanz.deskpanel.standby.MomentQueueState
import io.github.wahdanz.deskpanel.standby.MomentSeverity
import io.github.wahdanz.deskpanel.standby.StandByActivationState
import io.github.wahdanz.deskpanel.standby.StandByPage
import io.github.wahdanz.deskpanel.standby.StandByPolicy
import io.github.wahdanz.deskpanel.standby.StandByScreen
import io.github.wahdanz.deskpanel.standby.StandByTimelineSlot
import io.github.wahdanz.deskpanel.standby.StandByTriggerMode
import io.github.wahdanz.deskpanel.standby.StandByUiModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Pages, swipe between them (or volume keys): Home, Focus, Mac, then Apps. Settings opens on top. */
@Composable
fun DeskPanelApp(ctl: DeskController, settingsActions: SettingsActions) {
    val settings by ctl.settings.collectAsState()
    if (settings.role == null) {
        RolePickerScreen(onPick = { picked -> ctl.prefs.update { it.copy(role = picked) } })
        return
    }

    val layout by ctl.layout.collectAsState()
    val link by ctl.hubClient.link.collectAsState()
    val paired = link !is io.github.wahdanz.deskpanel.hub.HubClient.Link.NotPaired
    val hubItems by ctl.hubItems.collectAsState()
    val hubDesk by ctl.hubDesk.collectAsState()
    val isHost = settings.role == "host"
    val isRemote = settings.role == "remote" && hubDesk?.you?.role == "remote"
    // The Mac's card choice applies only while it is connected; offline, the phone shows its own
    // cards (with the LED and mode controls), not a stale list from the last scene.
    val enabled = if (isHost) {
        DeskController.LOCAL_CARDS
    } else {
        layout?.takeIf { hubDesk != null }
            ?: (DeskController.LOCAL_CARDS + if (paired) DeskController.MAC_CARDS else emptySet())
    }
    // With the Mac, its grid is the dashboard: its pages (swipe, volume keys, optional slideshow), then
    // Apps. A page holds what fits this screen; the rest moves to the next page. Without, the phone's own pages.
    val grid = if (isHost) null else hubItems?.takeIf { hubDesk != null }
    val rowsFit = DeskGrid.rowsFit(LocalConfiguration.current.screenHeightDp - GRID_CHROME_DP)
    val gridPages = remember(grid, rowsFit) {
        val known = DashCards.all.mapTo(hashSetOf()) { it.id }
        grid?.let { items -> DeskGrid.pages(items.filter { it.card in known }, rowsFit).ifEmpty { listOf(emptyList()) } }
    }
    val pages = when {
        isHost && settings.hostShowDesk -> listOf(DeskPage.HOME, DeskPage.FOCUS) // slot 0 = Desk, slot 1 = Host controls
        isHost -> listOf(DeskPage.HOME) // slot 0 = Host controls
        isRemote -> listOf(DeskPage.HOME)
        gridPages != null -> List(gridPages.size) { DeskPage.HOME }
        else -> DeskPage.entries.filter { p -> DashCards.all.any { it.page == p && it.id in enabled } }.ifEmpty { listOf(DeskPage.HOME) }
    }
    val pagesNow by rememberUpdatedState(pages)

    val pager = rememberPagerState(pageCount = { pagesNow.size + 1 })
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    var showMeetingNotes by remember { mutableStateOf(false) }
    var showLiveCaptions by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        ctl.home.collect {
            showSettings = false
            showMeetingNotes = false
            showLiveCaptions = false
            pager.animateScrollToPage(0)
        }
    }
    LaunchedEffect(Unit) {
        ctl.pageStep.collect { step ->
            if (showSettings || showMeetingNotes) return@collect
            val n = pagesNow.size
            val cur = pager.currentPage
            val target = if (cur >= n) 0 else ((cur + step) % n + n) % n
            pager.animateScrollToPage(target)
        }
    }
    LaunchedEffect(Unit) {
        // The hub changed the scene: show the page that scene is about (Focus page for Focus).
        ctl.pageJump.collect { name ->
            if (showSettings || showMeetingNotes) return@collect
            val target = pagesNow.indexOfFirst { it.name.equals(name, ignoreCase = true) }.takeIf { it >= 0 } ?: 0
            pager.animateScrollToPage(target)
        }
    }
    // Slideshow: flip the Mac's pages every N seconds (set per display in LOY Studio › Screens).
    // Any touch pauses it for two minutes; it never moves off the Apps page.
    val slideshow by ctl.slideshow.collectAsState()
    var lastTouch by remember { mutableLongStateOf(0L) }
    val gridCount = gridPages?.size ?: 0
    LaunchedEffect(slideshow, gridCount, lastTouch, showSettings, showMeetingNotes) {
        if (slideshow <= 0 || gridCount < 2 || showSettings || showMeetingNotes) return@LaunchedEffect
        delay((lastTouch + SLIDESHOW_PAUSE_MS - System.currentTimeMillis()).coerceAtLeast(0L))
        while (true) {
            delay(slideshow * 1_000L)
            val cur = pager.currentPage
            if (cur < gridCount && !pager.isScrollInProgress) pager.animateScrollToPage((cur + 1) % gridCount)
        }
    }

    // A home screen never closes on Back: Back closes overlays, then returns to the first page.
    BackHandler(enabled = true) {
        when {
            showSettings -> showSettings = false
            showMeetingNotes -> showMeetingNotes = false
            showLiveCaptions -> showLiveCaptions = false
            pager.currentPage != 0 -> scope.launch { pager.animateScrollToPage(0) }
        }
    }

    val dashActions = remember(ctl) {
        DashActions(
            setMode = ctl::chooseMode,
            togglePower = { ctl.hub.togglePower(it) },
            brightness = { d, delta -> ctl.hub.changeBrightness(d, delta) },
            openLoyStudio = ctl.hub.led::openStudio,
            allowCalendar = settingsActions.allowCalendar,
            openSettings = { showSettings = true },
            pressDeck = ctl::pressDeck,
            macMedia = ctl::macMedia,
            startPomodoro = ctl::startPomodoro,
            stopPomodoro = ctl::stopPomodoro,
            addNote = ctl::addNote,
            toggleNote = ctl::toggleNote,
            removeNote = ctl::removeNote,
            clearDoneNotes = ctl::clearDoneNotes,
            phoneMusic = { action ->
                when (action) {
                    "next" -> ctl.music.next()
                    "previous" -> ctl.music.previous()
                    else -> ctl.music.playPause()
                }
            },
            allowMusic = settingsActions.allowMusic,
            chooseScene = ctl::chooseScene,
            setCity = { city -> ctl.prefs.update { it.copy(city = city.trim()) } },
            openMeetingNotes = { showMeetingNotes = true },
            openLiveCaptions = { showLiveCaptions = true },
            startMeetingRecording = { title ->
                settingsActions.requestMic {
                    ctl.startMeetingRecording(titleHint = title)
                    showMeetingNotes = true
                }
            },
            stopMeetingRecording = ctl::stopMeetingRecording,
        )
    }

    val waitingForRemote = settings.role == "remote" && hubDesk != null && !isRemote

    // Track 03 / P4: StandBy activation (supports portrait when premiumDisplayUi is enabled and orientationMode != landscape).
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isCharging by ctl.charging.collectAsState()
    val standbyTrigger = StandByTriggerMode.fromKey(settings.standbyMode)
    val allowPortraitStandBy = settings.premiumDisplayUi && settings.orientationMode != "landscape"
    var standbyState by remember { mutableStateOf(StandByActivationState()) }
    LaunchedEffect(standbyTrigger, isLandscape, isCharging, allowPortraitStandBy) {
        standbyState = StandByPolicy.step(standbyState, standbyTrigger, isLandscape, isCharging, allowPortrait = allowPortraitStandBy)
    }
    var momentQueue by remember { mutableStateOf(MomentQueueState()) }
    val hubAlerts = hubDesk?.alerts.orEmpty()
    LaunchedEffect(hubAlerts) {
        val nowMs = System.currentTimeMillis()
        var q = MomentPolicy.prune(momentQueue, nowMs)
        for (a in hubAlerts) {
            val sev = when {
                a.id.startsWith("meeting_soon:") -> MomentSeverity.URGENT
                a.id.startsWith("claude:") -> MomentSeverity.ATTENTION
                else -> MomentSeverity.INFO
            }
            q = MomentPolicy.enqueue(
                q,
                MomentEvent(a.id, sev, a.text, createdAtMs = nowMs, expiresAtMs = nowMs + 30_000L),
                nowMs = nowMs,
            )
        }
        momentQueue = q
    }

    if (standbyState.active && !showSettings && !showMeetingNotes && !showLiveCaptions && !isRemote) {
        val nowMs by ctl.now.collectAsState()
        val meeting by ctl.meeting.collectAsState()
        val weather by ctl.weather.collectAsState()
        val pomo by ctl.pomodoro.collectAsState()
        val feed by ctl.macFeed.collectAsState()
        val ledSt by ctl.ledStatus.collectAsState()
        val cal = remember(nowMs) { Calendar.getInstance().apply { timeInMillis = nowMs } }
        val timeFmt = remember(settings.hour12) { SimpleDateFormat(if (settings.hour12) "h:mm" else "HH:mm", Locale.getDefault()) }
        val utcFmt = remember { SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") } }
        val dateFmt = remember { SimpleDateFormat("EEEE · MMMM d", Locale.getDefault()) }
        val dt = remember(nowMs) { Date(nowMs) }
        val minuteSlot = (nowMs / 60_000L).toInt()
        val driftX = ((minuteSlot % 5) - 2) * 2
        val driftY = (((minuteSlot / 5) % 5) - 2) * 2
        val (mtgWhen, mtgTitle) = when (val m = meeting) {
            is Meeting.Now -> "Now · ${m.minutesLeft}m left" to m.event.title
            is Meeting.Next -> DashLogic.inMinutes(m.minutesUntil) to m.event.title
            Meeting.Free -> null to null
        }
        val weatherTxt = (weather as? WeatherState.Ok)?.weather?.let { "${it.tempC}° · ${it.kind.label}" }
        val pomoLeft = if (pomo.phase != Pomodoro.Phase.IDLE && pomo.endsAt > nowMs) {
            val sec = ((pomo.endsAt - nowMs) / 1000L).toInt().coerceAtLeast(0)
            "%02d:%02d".format(sec / 60, sec % 60)
        } else null
        val topSession = feed?.sessions?.firstOrNull { it.status == "needs_you" } ?: feed?.sessions?.firstOrNull()
        val phoneEvents by ctl.events.collectAsState()
        val midnightMs = remember(cal.get(Calendar.YEAR), cal.get(Calendar.DAY_OF_YEAR)) {
            (cal.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
        val dayEndMs = midnightMs + 86_400_000L
        val todaySlots = remember(phoneEvents, hubDesk?.agenda, midnightMs) {
            (phoneEvents.orEmpty() + hubDesk?.agenda.orEmpty())
                .filter { !it.allDay && it.end > midnightMs && it.begin < dayEndMs }
                .map { ev ->
                    val s = ((ev.begin - midnightMs) / 60_000L).toInt().coerceIn(0, 1440)
                    val e = ((ev.end - midnightMs) / 60_000L).toInt().coerceIn(s + 5, 1440)
                    StandByTimelineSlot(s, e, ev.title)
                }
                .distinctBy { it.startMin to it.title }
                .sortedBy { it.startMin }
        }
        val dowMon0 = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val uiModel = StandByUiModel(
            timeText = timeFmt.format(dt),
            utcTimeText = utcFmt.format(dt),
            hour24 = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE),
            dateText = dateFmt.format(dt),
            dayOfWeekIndex = dowMon0,
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
            todaySlots = todaySlots,
            activeSceneId = hubDesk?.scene,
            nextMeetingTitle = mtgTitle,
            nextMeetingWhen = mtgWhen,
            weatherSummary = weatherTxt,
            focusRemainingText = pomoLeft,
            focusRunning = pomo.phase != Pomodoro.Phase.IDLE,
            musicTitle = feed?.music?.title,
            musicArtist = feed?.music?.artist,
            musicPlaying = feed?.music?.playing == true,
            ledNowPlaying = ledSt?.nowPlaying,
            devProject = topSession?.project,
            devStatus = topSession?.let { "${it.status.replace('_', ' ')}${it.detail?.let { d -> " · $d" } ?: ""}" },
            macCpuText = feed?.stats?.cpu?.let { "$it%" },
            macMemText = feed?.stats?.ram?.let { "$it%" },
            driftPxX = driftX,
            driftPxY = driftY,
        )
        BackHandler(enabled = true) { standbyState = StandByPolicy.manualExit(standbyState) }
        val foundHubs by ctl.finder.found.collectAsState()
        val connectedName = (link as? HubClient.Link.Connected)?.hub ?: hubDesk?.hub
        val savedHubs = ctl.prefs.savedHubs()
        val combinedFound = remember(foundHubs, savedHubs) {
            foundHubs + savedHubs.map { sh ->
                FoundHub(
                    name = sh.name.ifBlank { MacList.hostPort(sh.url)?.substringBefore(':') ?: "Device" },
                    address = MacList.hostPort(sh.url) ?: sh.url,
                )
            }
        }
        val savedAddresses = remember(savedHubs) {
            savedHubs.mapNotNull { MacList.hostPort(it.url)?.lowercase() }.toSet()
        }
        val deviceChips = remember(combinedFound, ctl.prefs.hubUrl, connectedName, savedAddresses) {
            MacList.rows(combinedFound, ctl.prefs.hubUrl, connectedName).map { r ->
                StandByDeviceChip(
                    name = r.name,
                    address = r.address,
                    current = r.current,
                    saved = r.address.lowercase() in savedAddresses,
                )
            }
        }
        val joiningCode = (link as? HubClient.Link.Joining)?.code
        val adaptiveContext by ctl.hubClient.adaptiveContext.collectAsState()
        val eventTimeline by ctl.hubClient.eventTimeline.collectAsState()
        val commandFeedback by ctl.hubClient.commandFeedback.collectAsState()
        val devState by ctl.hubClient.devState.collectAsState()
        val notificationInbox by ctl.hubClient.notificationInbox.collectAsState()
        val syncedDeckLayout by ctl.hubClient.syncedDeckLayout.collectAsState()
        val nativeTouchBarPng by ctl.hubClient.nativeTouchBarPng.collectAsState()
        val hubCaps by ctl.hubClient.capabilities.collectAsState()
        val displayRole = remember(settings.displayRole) { DisplayRole.fromKey(settings.displayRole) }
        val resolvedPages = remember(settings.standbyPages, settings.premiumDisplayUi, displayRole) {
            if (settings.premiumDisplayUi && settings.standbyPages == "clock,today,deck") {
                displayRole.defaultPages
            } else {
                StandByPage.parseList(settings.standbyPages)
            }
        }
        StandByScreen(
            model = uiModel,
            initialClockFace = settings.standbyClockFace,
            activeMoment = momentQueue.active,
            onSelectScene = ctl::chooseScene,
            onClockFaceChange = { face -> ctl.prefs.update { it.copy(standbyClockFace = face) } },
            onToggleFocus = { if (pomo.phase == Pomodoro.Phase.IDLE) ctl.startPomodoro() else ctl.stopPomodoro() },
            onMediaAction = ctl::macMedia,
            onDismissMoment = { momentQueue = MomentPolicy.dismissActive(momentQueue, System.currentTimeMillis()).first },
            onExitStandBy = { standbyState = StandByPolicy.manualExit(standbyState) },
            onOpenCaptions = { showLiveCaptions = true },
            devices = deviceChips,
            joiningCode = joiningCode,
            onSwitchDevice = { addr -> scope.launch { ctl.hubClient.switchTo(addr, settings.deviceName) } },
            onCancelJoin = { ctl.hubClient.cancelJoin() },
            onDeckVisible = { visible -> ctl.setMacListOpen(visible) },
            pages = resolvedPages,
            adaptiveContext = adaptiveContext,
            hubLink = link,
            eventTimeline = eventTimeline,
            commandFeedback = commandFeedback,
            devState = devState,
            notificationInbox = notificationInbox,
            hubCapabilities = hubCaps,
            onExecuteSemanticAction = { act -> ctl.hubClient.sendSemanticAction(act) },
            onSelectProfileOverride = { pid -> ctl.hubClient.sendContextOverride(pid) },
            onSelectWorkspace = { wid -> ctl.hubClient.selectDevWorkspace(wid) },
            onNotificationAction = { nid, action -> ctl.hubClient.sendNotificationAction(nid, action) },
            displayRole = displayRole,
            clockStyle = ClockStyle.fromKey(settings.clockStyle),
            onClockStyleChange = { st -> ctl.prefs.update { it.copy(clockStyle = st.key) } },
            touchBarLayout = TouchBarLayoutMode.fromKey(settings.touchBarLayout),
            onTouchBarLayoutChange = { lm -> ctl.prefs.update { it.copy(touchBarLayout = lm.key) } },
            syncedDeckLayout = syncedDeckLayout,
            nativeTouchBarPng = nativeTouchBarPng,
            onNativeTouchBarTouch = { phase, nx, ny -> ctl.hubClient.sendTouchBarTouch(phase, nx, ny) },
            remoteCaption = ctl.hubClient.remoteCaption.collectAsState().value,
            meetingSummary = ctl.hubClient.meetingSummary.collectAsState().value,
            assistantIntent = ctl.hubClient.assistantIntent.collectAsState().value,
            assistantResult = ctl.hubClient.assistantResult.collectAsState().value,
            onAssistantQuery = { q -> ctl.hubClient.sendAssistantQuery(q, ctl.hubClient.meetingSummary.value?.sessionId) },
            onAssistantExecute = { intent, confirmed -> ctl.hubClient.sendAssistantExecute(intent, confirmed) },
            onAssistantClear = { ctl.hubClient.clearAssistantState() },
            premiumUi = settings.premiumDisplayUi,
            brightnessLabel = if (settings.screenBrightnessPct in 10..100) "${settings.screenBrightnessPct}%" else "System",
            onCycleBrightness = {
                val steps = listOf(-1, 25, 50, 75, 100)
                val next = steps[(steps.indexOf(settings.screenBrightnessPct).coerceAtLeast(0) + 1) % steps.size]
                ctl.prefs.update { it.copy(screenBrightnessPct = next) }
            },
        )
        return
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .pointerInput(Unit) {
                // See every touch (without taking it) so the slideshow can pause.
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastTouch = System.currentTimeMillis()
                    }
                }
            },
    ) {
        HorizontalPager(pager, beyondViewportPageCount = 1) { index ->
            when {
                isHost && settings.hostShowDesk -> when (index) {
                    0 -> DashboardScreen(
                        ctl = ctl,
                        actions = dashActions,
                        page = DeskPage.HOME,
                        enabled = enabled,
                        onOpenApps = { scope.launch { pager.animateScrollToPage(2) } },
                        gridItems = null,
                        onOpenHost = { scope.launch { pager.animateScrollToPage(1) } },
                    )
                    1 -> HostScreen(
                        ctl = ctl,
                        onOpenDesk = { scope.launch { pager.animateScrollToPage(0) } },
                        onOpenApps = { scope.launch { pager.animateScrollToPage(2) } },
                        onOpenSettings = { showSettings = true },
                    )
                    else -> AppsScreen(ctl, onBack = { scope.launch { pager.animateScrollToPage(0) } })
                }
                isHost -> if (index == 0) {
                    HostScreen(
                        ctl = ctl,
                        onOpenDesk = null,
                        onOpenApps = { scope.launch { pager.animateScrollToPage(1) } },
                        onOpenSettings = { showSettings = true },
                    )
                } else {
                    AppsScreen(ctl, onBack = { scope.launch { pager.animateScrollToPage(0) } })
                }
                isRemote -> if (index == 0) {
                    RemoteScreen(
                        ctl = ctl,
                        onOpenApps = { scope.launch { pager.animateScrollToPage(1) } },
                        onOpenSettings = { showSettings = true },
                    )
                } else {
                    AppsScreen(ctl, onBack = { scope.launch { pager.animateScrollToPage(0) } })
                }
                else -> {
                    val page = pages.getOrNull(index)
                    if (page != null) {
                        DashboardScreen(ctl, dashActions, page, enabled, onOpenApps = { scope.launch { pager.animateScrollToPage(pagesNow.size) } }, gridItems = gridPages?.getOrNull(index))
                    } else {
                        AppsScreen(ctl, onBack = { scope.launch { pager.animateScrollToPage(0) } })
                    }
                }
            }
        }
        if (waitingForRemote && !showSettings) {
            val phoneName = hubDesk?.you?.name?.ifBlank { null } ?: settings.deviceName
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .background(Desk.card),
            ) {
                Text(
                    "On the Mac, turn on Remote rights for $phoneName in LOY Studio › Screens.",
                    color = Desk.now,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        if (gridPages != null && !showSettings && !showMeetingNotes) {
            val sceneColor = hubDesk?.let { d -> d.scenes.firstOrNull { it.id == d.scene }?.color }
            DeskChrome(
                sceneLabel = hubDesk?.let { d -> d.scenes.firstOrNull { it.id == d.scene }?.label },
                sceneColor = sceneColor?.let { Color(it) },
                pageCount = gridPages.size,
                page = pager.currentPage.takeIf { it < gridPages.size },
            )
        }
        if (showMeetingNotes && !showSettings) {
            MeetingNotesScreen(ctl, settingsActions.requestMic, onClose = { showMeetingNotes = false })
        }
        if (showLiveCaptions && !showSettings) {
            LiveCaptionsScreen(ctl, settingsActions.requestMic, onClose = { showLiveCaptions = false })
        }
        if (showSettings) SettingsScreen(ctl, settingsActions, onClose = { showSettings = false })
    }
}

/** Space the grid can't use for rows: padding above and below, plus the page dots. */
private const val GRID_CHROME_DP = 36f
private const val SLIDESHOW_PAUSE_MS = 120_000L

/**
 * Always on screen while the Mac runs the desk: a slim strip in the scene's color along the top,
 * and at the bottom the scene's name and one dot per page. Dim, so it doesn't burn into the screen.
 */
@Composable
private fun DeskChrome(sceneLabel: String?, sceneColor: Color?, pageCount: Int, page: Int?) {
    Box(Modifier.fillMaxSize()) {
        if (sceneColor != null) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(3.dp).background(sceneColor.copy(alpha = 0.75f)))
        }
        if (page != null) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sceneLabel != null) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(sceneColor ?: Desk.dim))
                    Spacer(Modifier.width(6.dp))
                    Text(sceneLabel, color = Desk.dim, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                if (pageCount > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(pageCount) { i ->
                            Box(
                                Modifier
                                    .size(if (i == page) 8.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(if (i == page) Desk.muted else Desk.dim.copy(alpha = 0.6f)),
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (sceneLabel != null) Spacer(Modifier.width(80.dp)) // keeps the dots centered
            }
        }
    }
}
