package io.github.wahdanz.deskpanel.ui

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
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import kotlinx.coroutines.launch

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

    LaunchedEffect(Unit) {
        ctl.home.collect {
            showSettings = false
            showMeetingNotes = false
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
