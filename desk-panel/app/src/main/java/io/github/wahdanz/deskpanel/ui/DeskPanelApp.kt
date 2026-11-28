package io.github.wahdanz.deskpanel.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.wahdanz.deskpanel.DeskController
import kotlinx.coroutines.launch

/** Pages, swipe between them: 0 = dashboard, 1 = apps. Settings opens on top. */
@Composable
fun DeskPanelApp(ctl: DeskController, settingsActions: SettingsActions) {
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        ctl.home.collect {
            showSettings = false
            pager.animateScrollToPage(0)
        }
    }
    BackHandler(enabled = showSettings || pager.currentPage != 0) {
        if (showSettings) showSettings = false else scope.launch { pager.animateScrollToPage(0) }
    }

    val dashActions = remember(ctl) {
        DashActions(
            setMode = ctl.hub::setMode,
            togglePower = { ctl.hub.togglePower(it) },
            brightness = { d, delta -> ctl.hub.changeBrightness(d, delta) },
            openLoyStudio = ctl.hub.led::openLoyStudio,
            allowCalendar = settingsActions.allowCalendar,
            openSettings = { showSettings = true },
        )
    }

    Box(Modifier.fillMaxSize().background(Desk.bg)) {
        HorizontalPager(pager, beyondViewportPageCount = 1) { page ->
            when (page) {
                0 -> DashboardScreen(ctl, dashActions, onOpenApps = { scope.launch { pager.animateScrollToPage(1) } })
                else -> AppsScreen(ctl, onBack = { scope.launch { pager.animateScrollToPage(0) } })
            }
        }
        if (showSettings) SettingsScreen(ctl, settingsActions, onClose = { showSettings = false })
    }
}
