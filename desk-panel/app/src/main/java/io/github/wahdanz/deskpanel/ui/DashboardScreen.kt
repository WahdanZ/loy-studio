package io.github.wahdanz.deskpanel.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.logic.DashLogic
import kotlinx.coroutines.delay
import java.util.Calendar

@Composable
fun DashboardScreen(ctl: DeskController, actions: DashActions, onOpenApps: () -> Unit) {
    val now by ctl.now.collectAsState()
    val settings by ctl.settings.collectAsState()
    val meeting by ctl.meeting.collectAsState()
    val events by ctl.events.collectAsState()
    val weather by ctl.weather.collectAsState()
    val night by ctl.night.collectAsState()
    val displays by ctl.hub.displays.collectAsState()
    val phoneStatus by ctl.hub.phone.status.collectAsState()
    // Collect every display's status so the cards recompose when one changes.
    val statuses = displays.map { d -> d to d.status.collectAsState().value }

    var barVisible by remember { mutableStateOf(false) }
    var barText by remember { mutableStateOf("") }
    var barPokes by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        ctl.hub.messages.collect {
            barText = it
            barVisible = true
            barPokes++
        }
    }
    LaunchedEffect(barPokes) {
        if (barVisible) {
            delay(5_000)
            barVisible = false
            barText = ""
        }
    }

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
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .offset(ox.dp, oy.dp)
                .alpha(dim),
        ) {
            val landscape = maxWidth > maxHeight
            val clock = if (landscape) minOf(maxWidth.value * 0.15f, maxHeight.value * 0.34f, 190f)
            else (maxWidth.value * 0.27f).coerceIn(72f, 160f)
            val state = DashState(
                now = now,
                settings = settings,
                meeting = meeting,
                calendarOff = events == null,
                weather = weather,
                phoneMode = phoneStatus.mode,
                displays = statuses,
                clockSize = clock,
            )
            val main = DashCards.all.filter { it.area == CardArea.MAIN }
            val side = DashCards.all.filter { it.area == CardArea.SIDE }
            val bottom = DashCards.all.filter { it.area == CardArea.BOTTOM }

            if (landscape) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.Center) { main.forEach { it.content(state, actions) } }
                        Spacer(Modifier.width(22.dp))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { side.forEach { it.content(state, actions) } }
                    }
                    bottom.forEach { it.content(state, actions) }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                        main.forEach { it.content(state, actions) }
                    }
                    side.forEach { it.content(state, actions) }
                    Spacer(Modifier.height(18.dp))
                    bottom.forEach { it.content(state, actions) }
                }
            }
        }

        // Top bar: tap the screen to show it. Hides again after 5 s.
        AnimatedVisibility(
            visible = barVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (barText.isNotEmpty()) Text(barText, color = Desk.muted, fontSize = 14.sp)
                DeskButton("Apps", onClick = onOpenApps, small = true)
                DeskButton("Settings", onClick = actions.openSettings, small = true)
            }
        }
    }
}
