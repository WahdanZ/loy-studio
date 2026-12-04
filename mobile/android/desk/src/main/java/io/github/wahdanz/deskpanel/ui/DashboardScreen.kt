package io.github.wahdanz.deskpanel.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.hub.DeskGrid
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.LayoutItem
import io.github.wahdanz.deskpanel.logic.Agenda
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.standby.DisplayRole
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.size
import kotlinx.coroutines.delay
import java.util.Calendar

@Composable
fun DashboardScreen(
    ctl: DeskController,
    actions: DashActions,
    page: DeskPage,
    enabled: Set<String>,
    onOpenApps: () -> Unit,
    gridItems: List<LayoutItem>? = null,
    onOpenHost: (() -> Unit)? = null,
) {
    val now by ctl.now.collectAsState()
    val settings by ctl.settings.collectAsState()
    val events by ctl.events.collectAsState()
    val weather by ctl.weather.collectAsState()
    val night by ctl.night.collectAsState()
    val displays by ctl.hub.displays.collectAsState()
    val phoneStatus by ctl.hub.phone.status.collectAsState()
    val macFeed by ctl.macFeed.collectAsState()
    val deck by ctl.deck.collectAsState()
    val notes by ctl.notes.collectAsState()
    val meetingNotes by ctl.meetingNotes.collectAsState()
    val pomodoro by ctl.pomodoro.collectAsState()
    val phoneTrack by ctl.music.track.collectAsState()
    val hubDesk by ctl.hubDesk.collectAsState()
    val ledStatus by ctl.ledStatus.collectAsState()
    // Collect every display's status so the cards recompose when one changes.
    val statuses = displays.map { d -> d to d.status.collectAsState().value }

    var barVisible by remember { mutableStateOf(false) }
    var barText by remember { mutableStateOf("") }
    var barPokes by remember { mutableIntStateOf(0) }
    var showCityDialog by remember { mutableStateOf(false) }
    var cityDraft by remember(settings.city) { mutableStateOf(settings.city) }
    val dashActions = remember(actions) {
        DashActions(
            setMode = actions.setMode,
            togglePower = actions.togglePower,
            brightness = actions.brightness,
            openLoyStudio = actions.openLoyStudio,
            allowCalendar = actions.allowCalendar,
            openSettings = actions.openSettings,
            pressDeck = actions.pressDeck,
            macMedia = actions.macMedia,
            startPomodoro = actions.startPomodoro,
            stopPomodoro = actions.stopPomodoro,
            addNote = actions.addNote,
            toggleNote = actions.toggleNote,
            removeNote = actions.removeNote,
            clearDoneNotes = actions.clearDoneNotes,
            phoneMusic = actions.phoneMusic,
            allowMusic = actions.allowMusic,
            chooseScene = actions.chooseScene,
            setCity = actions.setCity,
            pickCity = {
                cityDraft = settings.city
                showCityDialog = true
            },
            openMeetingNotes = actions.openMeetingNotes,
            startMeetingRecording = actions.startMeetingRecording,
            stopMeetingRecording = actions.stopMeetingRecording,
        )
    }
    LaunchedEffect(Unit) {
        ctl.hub.messages.collect {
            barText = it
            barVisible = true
            barPokes++
        }
    }
    LaunchedEffect(barPokes) {
        if (barVisible) {
            delay(15_000)
            barVisible = false
            barText = ""
        }
    }

    // Not on a desk yet, and LOY Studio is on this Wi-Fi: offer to join with one tap.
    val link by ctl.hubClient.link.collectAsState()
    val found by ctl.finder.found.collectAsState()
    val joinScope = rememberCoroutineScope()
    val joinHub = found.firstOrNull()?.takeIf { !ctl.isHosting && link is HubClient.Link.NotPaired }
    val joinBanner: (@Composable (Modifier) -> Unit)? = joinHub?.let { hub ->
        { modifier ->
            Text(
                "💻 LOY Studio found: ${hub.name} · Join the desk",
                color = Desk.text,
                fontSize = 15.sp,
                modifier = modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Desk.accentBg)
                    .border(1.dp, Desk.accent, RoundedCornerShape(12.dp))
                    .clickableNoRipple {
                        joinScope.launch { ctl.hubClient.join(hub.address, ctl.settings.value.deviceName) }
                        actions.openSettings()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }

    // With the Controller preset the Home buttons sit at the top, so the tap bar and the
    // meeting prompt move to the bottom instead of covering them.
    val overlaysAtBottom = page == DeskPage.HOME && gridItems == null &&
        PresetHome.controlsFirst(DisplayRole.fromKey(settings.displayRole))
    val dim by animateFloatAsState(if (night) 0.42f else 1f, tween(600), label = "night")
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val (dx, dy) = DashLogic.burnInOffset(cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE))
    val ox by animateFloatAsState(dx, tween(2_000), label = "dx")
    val oy by animateFloatAsState(dy, tween(2_000), label = "dy")

    Box(
        Modifier
            .fillMaxSize()
            .clickableNoRipple {
                barVisible = !barVisible
                barPokes++
            },
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = if (gridItems != null) 14.dp else 24.dp, vertical = if (gridItems != null) 10.dp else 20.dp)
                .offset(ox.dp, oy.dp)
                .alpha(dim),
        ) {
            val landscape = maxWidth > maxHeight
            val clock = if (landscape) minOf(maxWidth.value * 0.15f, maxHeight.value * 0.34f, 190f)
            else (maxWidth.value * 0.27f).coerceIn(72f, 160f)
            // Both calendars, merged on this phone: the phone calendar never leaves it.
            val agenda = remember(events, hubDesk?.agenda, now / 60_000) { Agenda.merge(events, hubDesk?.agenda.orEmpty(), now) }
            val state = DashState(
                now = now,
                macFeed = macFeed,
                hubListening = ctl.hubClient.connected,
                deck = deck,
                notes = notes,
                meetingNotes = meetingNotes,
                pomodoro = pomodoro,
                phoneTrack = phoneTrack,
                musicAccess = ctl.music.hasAccess(),
                hubDesk = hubDesk,
                settings = settings,
                meeting = Agenda.pick(agenda, now),
                agenda = agenda,
                calendarOff = events == null,
                weather = weather,
                phoneMode = phoneStatus.mode,
                displays = statuses,
                ledStatus = ledStatus,
                hubUrl = ctl.activeHubUrl,
                clockSize = clock,
                ledMirrorShown = gridItems?.any { it.card == "led" } ?: (page == DeskPage.HOME && "led" in enabled),
            )
            val cards = DashCards.all.filter { it.page == page && it.id in enabled }
            val controlsFirst = PresetHome.controlsFirst(DisplayRole.fromKey(settings.displayRole))
            val main = cards.filter { it.area == CardArea.MAIN }
            val side = cards.filter { it.area == CardArea.SIDE }
            val bottom = cards.filter { it.area == CardArea.BOTTOM }

            if (gridItems != null) {
                GridPage(gridItems, state, dashActions)
            } else if (page != DeskPage.HOME) {
                PanelsPage(page, cards, state, dashActions, landscape)
            } else if (landscape) {
                // The Controller preset puts the scene and LED buttons first; the Display preset the clock.
                Column(Modifier.fillMaxSize()) {
                    if (controlsFirst) {
                        bottom.forEach { it.content(state, dashActions) }
                        Spacer(Modifier.height(14.dp))
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.Center) {
                            main.forEach { it.content(state, dashActions) }
                            // In the clock column, so the side column keeps its full height.
                            joinBanner?.invoke(Modifier.padding(top = 14.dp))
                        }
                        Spacer(Modifier.width(22.dp))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { side.forEach { it.content(state, dashActions) } }
                    }
                    if (!controlsFirst) bottom.forEach { it.content(state, dashActions) }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    if (controlsFirst) {
                        bottom.forEach { it.content(state, dashActions) }
                        Spacer(Modifier.height(18.dp))
                    }
                    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                        main.forEach { it.content(state, dashActions) }
                    }
                    side.forEach { it.content(state, dashActions) }
                    Spacer(Modifier.height(18.dp))
                    joinBanner?.invoke(Modifier.padding(bottom = 10.dp))
                    if (!controlsFirst) bottom.forEach { it.content(state, dashActions) }
                }
            }
        }

        // Alerts from the hub (Claude Code needs you): on every page, until they clear.
        hubDesk?.alerts?.takeIf { it.isNotEmpty() }?.let { alerts ->
            Column(
                Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (al in alerts.take(3)) {
                    Text(
                        "⚠ ${al.text}   ✕",
                        color = Color(0xFFFBBF24),
                        fontSize = 17.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x33F59E0B))
                            .border(1.dp, Color(0x99F59E0B), RoundedCornerShape(12.dp))
                            .clickableNoRipple { ctl.dismissAlert(al.id) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // Off the Home page the join offer floats at the bottom; on Home it sits above the buttons.
        if (joinBanner != null && (page != DeskPage.HOME || gridItems != null)) {
            joinBanner(Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(12.dp))
        }

        // Live meeting recording indicator (always visible while recording).
        if (meetingNotes.isRecording) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x33EF4444))
                    .border(1.dp, Color(0x99EF4444), RoundedCornerShape(12.dp))
                    .clickableNoRipple { actions.openMeetingNotes() }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text("🔴 Recording meeting · Open", color = Color(0xFFFCA5A5), fontSize = 14.sp)
            }
        }

        // One-tap prompt when a meeting starts (never records silently).
        meetingNotes.prompt?.let { prompt ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(if (overlaysAtBottom) Alignment.BottomCenter else Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Desk.card)
                    .border(1.dp, Desk.accent, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    "🎙 ${prompt.title} · Record notes & transcript?",
                    color = Desk.text,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f, fill = false),
                )
                DeskButton("Record", small = true, active = true, onClick = { actions.startMeetingRecording(prompt.title) })
                Text("✕", color = Desk.dim, fontSize = 16.sp, modifier = Modifier.clickableNoRipple { ctl.dismissMeetingPrompt() })
            }
        }

        // Top bar (bottom with the Controller preset): tap the screen to show it. Hides again after 15 s.
        AnimatedVisibility(
            visible = barVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (overlaysAtBottom) Alignment.BottomEnd else Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(12.dp)
                // Above the meeting prompt when both sit at the bottom.
                .padding(bottom = if (overlaysAtBottom && meetingNotes.prompt != null) 64.dp else 0.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (barText.isNotEmpty()) Text(barText, color = Desk.muted, fontSize = 14.sp)
                if (onOpenHost != null) DeskButton("Host", onClick = onOpenHost, small = true)
                DeskButton("CC Captions", onClick = actions.openLiveCaptions, small = true)
                DeskButton("🎙 Notes", onClick = actions.openMeetingNotes, small = true)
                DeskButton("Apps", onClick = onOpenApps, small = true)
                DeskButton("Settings", onClick = actions.openSettings, small = true)
            }
        }

        if (showCityDialog) {
            AlertDialog(
                onDismissRequest = { showCityDialog = false },
                containerColor = Desk.card,
                title = { Text("Weather city", color = Desk.text) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Only the city name is sent to Open-Meteo.", color = Desk.muted, fontSize = 13.sp)
                        OutlinedTextField(
                            value = cityDraft,
                            onValueChange = { cityDraft = it.take(60) },
                            placeholder = { Text("e.g. Berlin") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        actions.setCity(cityDraft)
                        showCityDialog = false
                    }) { Text("Save", color = Desk.accent) }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (settings.city.isNotBlank()) {
                            TextButton(onClick = {
                                actions.setCity("")
                                showCityDialog = false
                            }) { Text("Clear", color = Desk.dim) }
                        }
                        TextButton(onClick = { showCityDialog = false }) { Text("Cancel", color = Desk.muted) }
                    }
                },
            )
        }
    }
}

/** Focus and Mac pages: each card in a panel; two columns in landscape, one scrolling column in portrait. */
@Composable
private fun PanelsPage(page: DeskPage, cards: List<DashCard>, state: DashState, actions: DashActions, landscape: Boolean) {
    Column(Modifier.fillMaxSize()) {
        Text(page.title, color = Desk.dim, fontSize = 15.sp, modifier = Modifier.padding(bottom = 10.dp))
        if (landscape) {
            val left = cards.filterIndexed { i, _ -> i % 2 == 0 }
            val right = cards.filterIndexed { i, _ -> i % 2 == 1 }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (col in listOf(left, right)) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) { col.forEach { Panel(it, state, actions) } }
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) { cards.forEach { Panel(it, state, actions) } }
        }
    }
}

@Composable
private fun Panel(card: DashCard, state: DashState, actions: DashActions) {
    val shape = RoundedCornerShape(if (Desk.pixel) Desk.corner else 18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Desk.card)
            .border(1.dp, Desk.border, shape)
            .padding(18.dp),
    ) {
        card.title?.let {
            Text(
                if (Desk.pixel) it.uppercase(Locale.ROOT) else it,
                color = Desk.muted,
                fontSize = 15.sp,
                fontFamily = if (Desk.pixel) FontFamily.Monospace else null,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        card.content(state, actions)
    }
}

/** The Mac's layout for this phone (phase 3): cards packed on a 4-column grid that fills the screen. */
@Composable
private fun GridPage(items: List<LayoutItem>, state: DashState, actions: DashActions) {
    val byId = DashCards.all.associateBy { it.id }
    val placed = DeskGrid.place(items.filter { it.card in byId })
    if (placed.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing on this screen yet. Add cards in LOY Studio on the Mac.", color = Desk.dim)
        }
        return
    }
    val rows = DeskGrid.rows(placed)
    val gap = 8.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val unitW = (maxWidth - gap * (DeskGrid.COLS - 1)) / DeskGrid.COLS
        val unitH = (maxHeight - gap * (rows - 1)) / rows
        for (p in placed) {
            val w = unitW * p.w + gap * (p.w - 1)
            val h = unitH * p.h + gap * (p.h - 1)
            val card = byId.getValue(p.item.card)
            val bare = card.id in setOf("clock", "mode", "controls", "meeting", "weather")
            val cellState = state.copy(clockSize = minOf(h.value * 0.56f, w.value * 0.25f).coerceIn(28f, 160f), cellHeight = h.value)
            val cardShape = RoundedCornerShape(Desk.corner)
            Box(
                Modifier
                    .offset(x = (unitW + gap) * p.x, y = (unitH + gap) * p.y)
                    .size(w, h)
                    .then(
                        if (bare) Modifier.padding(horizontal = 4.dp)
                        else Modifier.clip(cardShape).background(Desk.card)
                            .border(1.dp, Desk.border, cardShape).padding(if (cellState.compact) 8.dp else 12.dp),
                    ),
                contentAlignment = if (bare || cellState.compact) Alignment.CenterStart else Alignment.TopStart,
            ) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (!bare && !cellState.compact) card.title?.let {
                        Text(
                            if (Desk.pixel) it.uppercase(Locale.ROOT) else it,
                            color = Desk.muted,
                            fontSize = 13.sp,
                            fontFamily = if (Desk.pixel) FontFamily.Monospace else null,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    card.content(cellState, actions)
                }
            }
        }
    }
}
