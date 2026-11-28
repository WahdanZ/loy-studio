package io.github.wahdanz.deskpanel.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.wahdanz.deskpanel.DeskController
import kotlinx.coroutines.launch

/** Pages, swipe between them (or volume keys): Home, Focus, Mac, then Apps. Settings opens on top. */
@Composable
fun DeskPanelApp(ctl: DeskController, settingsActions: SettingsActions) {
    val layout by ctl.layout.collectAsState()
    val server by ctl.server.state.collectAsState()
    val link by ctl.hubClient.link.collectAsState()
    val paired = link !is io.github.wahdanz.deskpanel.hub.HubClient.Link.NotPaired
    val enabled = layout ?: (DeskController.LOCAL_CARDS + if (paired || server.clients.isNotEmpty()) DeskController.MAC_CARDS else emptySet())
    val hubItems by ctl.hubItems.collectAsState()
    val hubDesk by ctl.hubDesk.collectAsState()
    // With the Mac, its grid is the whole dashboard (one page, then Apps). Without, the phone's own pages.
    val grid = hubItems?.takeIf { hubDesk != null }
    val pages = if (grid != null) listOf(DeskPage.HOME)
    else DeskPage.entries.filter { p -> DashCards.all.any { it.page == p && it.id in enabled } }.ifEmpty { listOf(DeskPage.HOME) }
    val pagesNow by rememberUpdatedState(pages)

    val pager = rememberPagerState(pageCount = { pagesNow.size + 1 })
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    val pending by ctl.pendingAdd.collectAsState()

    LaunchedEffect(Unit) {
        ctl.home.collect {
            showSettings = false
            pager.animateScrollToPage(0)
        }
    }
    LaunchedEffect(Unit) {
        ctl.pageStep.collect { step ->
            if (showSettings) return@collect
            val n = pagesNow.size
            val cur = pager.currentPage
            val target = if (cur >= n) 0 else ((cur + step) % n + n) % n
            pager.animateScrollToPage(target)
        }
    }
    LaunchedEffect(Unit) {
        // The hub changed the scene: show the page that scene is about (Focus page for Focus).
        ctl.pageJump.collect { name ->
            if (showSettings) return@collect
            val target = pagesNow.indexOfFirst { it.name.equals(name, ignoreCase = true) }.takeIf { it >= 0 } ?: 0
            pager.animateScrollToPage(target)
        }
    }
    // A home screen never closes on Back: Back closes Settings, then returns to the first page.
    BackHandler(enabled = true) {
        if (showSettings) showSettings = false else if (pager.currentPage != 0) scope.launch { pager.animateScrollToPage(0) }
    }

    val dashActions = remember(ctl) {
        DashActions(
            setMode = ctl::chooseMode,
            togglePower = { ctl.hub.togglePower(it) },
            brightness = { d, delta -> ctl.hub.changeBrightness(d, delta) },
            openLoyStudio = ctl.hub.led::openLoyStudio,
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
        )
    }

    Box(Modifier.fillMaxSize().background(Desk.bg)) {
        HorizontalPager(pager, beyondViewportPageCount = 1) { index ->
            val page = pages.getOrNull(index)
            if (page != null) {
                DashboardScreen(ctl, dashActions, page, enabled, onOpenApps = { scope.launch { pager.animateScrollToPage(pagesNow.size) } }, gridItems = grid)
            } else {
                AppsScreen(ctl, onBack = { scope.launch { pager.animateScrollToPage(0) } })
            }
        }
        if (showSettings) SettingsScreen(ctl, settingsActions, onClose = { showSettings = false })
    }

    pending?.let { p ->
        AlertDialog(
            onDismissRequest = ctl::dismissPendingAdd,
            title = { Text("Add a display?") },
            text = { Text("Add \"${p.name}\" at ${p.url.removePrefix("http://")} as a display? Every mode you tap will show there too.") },
            confirmButton = {
                DeskButton("Add", onClick = {
                    ctl.dismissPendingAdd()
                    scope.launch { ctl.hub.say(ctl.addRemoteDisplay(p.url, p.code) ?: "Added ${p.name}") }
                })
            },
            dismissButton = { DeskButton("Cancel", onClick = ctl::dismissPendingAdd) },
        )
    }
}
