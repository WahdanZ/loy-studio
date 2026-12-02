package io.github.wahdanz.deskpanel.standby

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.ui.Desk
import io.github.wahdanz.deskpanel.ui.Palettes
import io.github.wahdanz.deskpanel.ui.PixelText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Track 03 — Full-screen StandBy horizontal pager with 7 configurable experiences.
 * Defaults: Clock, Today, Control Deck; Focus, Music, Pixel, Developer are opt-in.
 * Uses Track 01 semantic tokens, zero raw emoji, and Dark / Light / Red Night palettes.
 */
enum class StandByPage(val id: String, val label: String) {
    CLOCK("clock", "Clock"),
    TODAY("today", "Today"),
    FOCUS("focus", "Focus"),
    MUSIC("music", "Music"),
    PIXEL("pixel", "Pixel"),
    CONTROL_DECK("deck", "Control Deck"),
    DEVELOPER("developer", "Developer");

    companion object {
        fun parseList(csv: String): List<StandByPage> {
            val picked = csv.split(",").mapNotNull { id ->
                entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
            }.distinct()
            return picked.ifEmpty { listOf(CLOCK, TODAY, CONTROL_DECK) }
        }
    }
}

data class StandByDeckTile(val sceneId: String, val label: String)

data class StandByDeviceChip(
    val name: String,
    val address: String,
    val current: Boolean,
    val saved: Boolean = false,
)

val DEFAULT_STANDBY_SCENES = listOf(
    StandByDeckTile("coding", "Coding"),
    StandByDeckTile("meeting", "Meeting"),
    StandByDeckTile("focus", "Focus"),
    StandByDeckTile("break", "Break"),
    StandByDeckTile("away", "Away"),
    StandByDeckTile("night", "Night"),
)

data class StandByTimelineSlot(
    val startMin: Int,
    val endMin: Int,
    val title: String,
)

data class StandByUiModel(
    val timeText: String,
    val utcTimeText: String,
    val hour24: Int,
    val minute: Int,
    val dateText: String,
    val dayOfWeekIndex: Int = 0, // 0 = Mon .. 6 = Sun
    val dayOfMonth: Int = 1,
    val todaySlots: List<StandByTimelineSlot> = emptyList(),
    val activeSceneId: String?,
    val nextMeetingTitle: String?,
    val nextMeetingWhen: String?,
    val weatherSummary: String?,
    val focusRemainingText: String?,
    val focusRunning: Boolean,
    val musicTitle: String?,
    val musicArtist: String?,
    val musicPlaying: Boolean,
    val ledNowPlaying: String?,
    val devProject: String?,
    val devStatus: String?,
    val macCpuText: String?,
    val macMemText: String?,
    val driftPxX: Int = 0,
    val driftPxY: Int = 0,
)

@Composable
fun StandByScreen(
    model: StandByUiModel,
    initialClockFace: String,
    activeMoment: MomentEvent?,
    onSelectScene: (String) -> Unit,
    onClockFaceChange: (String) -> Unit,
    onToggleFocus: () -> Unit,
    onMediaAction: (String) -> Unit,
    onDismissMoment: () -> Unit,
    onExitStandBy: () -> Unit,
    onOpenCaptions: () -> Unit = {},
    devices: List<StandByDeviceChip> = emptyList(),
    joiningCode: String? = null,
    onSwitchDevice: (String) -> Unit = {},
    onCancelJoin: () -> Unit = {},
    onDeckVisible: (Boolean) -> Unit = {},
    pages: List<StandByPage> = listOf(StandByPage.CLOCK, StandByPage.TODAY, StandByPage.CONTROL_DECK),
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState(pageCount = { pages.size })
    val faces = remember { listOf("digital", "pixel", "analog", "dual") }
    var faceIdx by remember(initialClockFace) {
        mutableIntStateOf(faces.indexOf(initialClockFace).coerceAtLeast(0))
    }
    var showDeviceBar by remember { mutableStateOf(false) }

    DisposableEffect(showDeviceBar) {
        if (showDeviceBar) onDeckVisible(true)
        onDispose { if (showDeviceBar) onDeckVisible(false) }
    }

    Box(modifier = modifier.fillMaxSize().background(Desk.bg)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().offset { IntOffset(model.driftPxX, model.driftPxY) },
        ) { idx ->
            when (pages[idx]) {
                StandByPage.CLOCK -> StandByClockPage(
                    model = model,
                    face = faces[faceIdx],
                    onCycleFace = {
                        faceIdx = (faceIdx + 1) % faces.size
                        onClockFaceChange(faces[faceIdx])
                    },
                )
                StandByPage.TODAY -> StandByTodayPage(model)
                StandByPage.FOCUS -> StandByFocusPage(model, onToggleFocus)
                StandByPage.MUSIC -> StandByMusicPage(model, onMediaAction)
                StandByPage.PIXEL -> StandByPixelPage(model)
                StandByPage.CONTROL_DECK -> StandByControlDeckPage(
                    activeSceneId = model.activeSceneId,
                    onSelectScene = onSelectScene,
                    onOpenCaptions = onOpenCaptions,
                    onExitStandBy = onExitStandBy,
                    devices = devices,
                    joiningCode = joiningCode,
                    onSwitchDevice = onSwitchDevice,
                    onCancelJoin = onCancelJoin,
                    onDeckVisible = onDeckVisible,
                )
                StandByPage.DEVELOPER -> StandByDeveloperPage(model)
            }
        }

        // Subtle top-right device pill available on every StandBy page (Clock, Today, Pixel, etc.)
        val currentDev = devices.firstOrNull { it.current }
        val onDeckPage = pages.getOrNull(pager.currentPage) == StandByPage.CONTROL_DECK
        if (!onDeckPage) {
            if (showDeviceBar || joiningCode != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 14.dp, end = 16.dp, start = 16.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Desk.card.copy(alpha = 0.94f))
                        .border(1.dp, Desk.border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (joiningCode != null) {
                        Text(
                            text = "Code ${joiningCode.take(3)} ${joiningCode.drop(3)} · Tap Allow",
                            color = Desk.warn,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Cancel",
                            color = Desk.muted,
                            fontSize = 12.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Desk.border, RoundedCornerShape(8.dp))
                                .clickable { onCancelJoin(); showDeviceBar = false }.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    } else {
                        Row(
                            modifier = Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (devices.isEmpty()) {
                                Text("Scanning Wi-Fi…", color = Desk.dim, fontSize = 12.sp)
                            } else {
                                for (dev in devices) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(if (dev.current) Desk.accentBg else Desk.bg)
                                            .border(1.dp, if (dev.current) Desk.ok.copy(alpha = 0.7f) else Desk.border, RoundedCornerShape(9.dp))
                                            .clickable(enabled = !dev.current) {
                                                onSwitchDevice(dev.address)
                                                showDeviceBar = false
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Box(
                                            Modifier.size(7.dp).clip(CircleShape)
                                                .background(if (dev.current) Desk.ok else if (dev.saved) Desk.accent else Desk.dim),
                                        )
                                        Text(
                                            text = dev.name,
                                            color = if (dev.current) Desk.text else Desk.muted,
                                            fontSize = 13.sp,
                                            fontWeight = if (dev.current) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = "CC",
                            color = Desk.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Desk.accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                .clickable { showDeviceBar = false; onOpenCaptions() }.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                        Text(
                            text = "✕",
                            color = Desk.muted,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable { showDeviceBar = false }.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 14.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Desk.card.copy(alpha = 0.45f))
                        .border(1.dp, Desk.border.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .clickable { showDeviceBar = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Box(
                        Modifier.size(6.dp).clip(CircleShape)
                            .background(if (currentDev != null) Desk.ok.copy(alpha = 0.8f) else Desk.dim),
                    )
                    Text(
                        text = (currentDev?.name ?: "Devices") + " ▾",
                        color = Desk.muted.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }

        // Subtle bottom page dots (dim against OLED burn-in)
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            repeat(pages.size) { i ->
                Box(
                    Modifier
                        .size(if (pager.currentPage == i) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(if (pager.currentPage == i) Desk.muted else Desk.dim.copy(alpha = 0.45f)),
                )
            }
        }

        if (activeMoment != null) {
            StandByMomentOverlay(moment = activeMoment, onDismiss = onDismissMoment)
        }
    }
}

@Composable
private fun StandByClockPage(model: StandByUiModel, face: String, onCycleFace: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().clickable(onClick = onCycleFace).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (face) {
            "pixel" -> PixelText(text = model.timeText, dot = 13.dp, color = Desk.clock)
            "analog" -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                AnalogClockDial(model.hour24, model.minute, Modifier.size(164.dp))
                Column {
                    Text(model.timeText, color = Desk.clock, fontSize = 68.sp, fontWeight = FontWeight.Light, style = TextStyle(fontFeatureSettings = "tnum"))
                    Text(model.dateText.uppercase(), color = Desk.muted, fontSize = 14.sp, letterSpacing = 1.8.sp)
                }
            }
            "dual" -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("LOCAL", color = Desk.muted, fontSize = 13.sp, letterSpacing = 2.sp)
                    Text(model.timeText, color = Desk.clock, fontSize = 72.sp, fontWeight = FontWeight.Light, style = TextStyle(fontFeatureSettings = "tnum"))
                }
                Box(Modifier.width(1.dp).height(76.dp).background(Desk.border))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("UTC", color = Desk.accent, fontSize = 13.sp, letterSpacing = 2.sp)
                    Text(model.utcTimeText, color = Desk.accent, fontSize = 72.sp, fontWeight = FontWeight.Light, style = TextStyle(fontFeatureSettings = "tnum"))
                }
            }
            else -> Text(
                text = model.timeText,
                color = Desk.clock,
                fontSize = 136.sp,
                fontWeight = FontWeight.Light,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        if (face != "analog") {
            Spacer(Modifier.height(10.dp))
            Text(model.dateText.uppercase(), color = Desk.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
        }
    }
}

@Composable
private fun AnalogClockDial(hour24: Int, minute: Int, modifier: Modifier = Modifier) {
    val fg = Desk.clock
    val mut = Desk.dim
    val acc = Desk.accent
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension / 2f - 4f
        drawCircle(mut, radius = r, style = Stroke(width = 2f))
        for (i in 0 until 12) {
            val a = (i * 30.0 - 90.0) * PI / 180.0
            val inner = r - if (i % 3 == 0) 12f else 6f
            drawLine(
                color = if (i % 3 == 0) fg else mut,
                start = Offset(cx + (cos(a) * inner).toFloat(), cy + (sin(a) * inner).toFloat()),
                end = Offset(cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat()),
                strokeWidth = if (i % 3 == 0) 3f else 2f,
                cap = StrokeCap.Round,
            )
        }
        val ha = (((hour24 % 12) + minute / 60.0) * 30.0 - 90.0) * PI / 180.0
        val ma = (minute * 6.0 - 90.0) * PI / 180.0
        drawLine(fg, Offset(cx, cy), Offset(cx + (cos(ha) * r * 0.52).toFloat(), cy + (sin(ha) * r * 0.52).toFloat()), 5f, StrokeCap.Round)
        drawLine(acc, Offset(cx, cy), Offset(cx + (cos(ma) * r * 0.78).toFloat(), cy + (sin(ma) * r * 0.78).toFloat()), 3f, StrokeCap.Round)
        drawCircle(fg, radius = 5f, center = Offset(cx, cy))
    }
}

@Composable
private fun StandByTodayPage(model: StandByUiModel) {
    val weekLetters = remember { listOf("M", "T", "W", "T", "F", "S", "S") }
    val nowMin = model.hour24 * 60 + model.minute
    val leftPager = rememberPagerState(pageCount = { 2 })
    val rightPager = rememberPagerState(pageCount = { 2 })

    Row(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Left Smart Stack (swipe vertically: Clock+Week / Weather+Focus)
        VerticalPager(
            state = leftPager,
            modifier = Modifier.weight(1f).fillMaxHeight()
                .semantics { contentDescription = "Left smart stack, swipe vertically to switch cards" },
        ) { cardIdx ->
            Column(
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
                    .background(Desk.card).border(1.dp, Desk.border, RoundedCornerShape(18.dp)).padding(20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                if (cardIdx == 0) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        weekLetters.forEachIndexed { idx, ch ->
                            val isToday = idx == model.dayOfWeekIndex
                            Box(
                                modifier = Modifier.size(28.dp).clip(CircleShape)
                                    .background(if (isToday) Desk.accent else Color.Transparent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = ch,
                                    color = if (isToday) Desk.onAccent else Desk.muted,
                                    fontSize = 12.sp,
                                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                    Column {
                        Text(model.dateText.uppercase(), color = Desk.muted, fontSize = 12.sp, letterSpacing = 1.5.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(model.timeText, color = Desk.text, fontSize = 48.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        if (!model.weatherSummary.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(model.weatherSummary, color = Desk.warn, fontSize = 18.sp)
                        }
                    }
                } else {
                    Text("WEATHER & FOCUS", color = Desk.warn, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(model.weatherSummary ?: "Weather off", color = Desk.text, fontSize = 28.sp)
                        Text(
                            text = if (model.focusRunning) "Focus · ${model.focusRemainingText ?: ""}" else "Focus ready",
                            color = Desk.accent,
                            fontSize = 18.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }

        // Right Smart Stack (swipe vertically: Up Next + Timeline / Developer + Mac)
        VerticalPager(
            state = rightPager,
            modifier = Modifier.weight(1f).fillMaxHeight()
                .semantics { contentDescription = "Right smart stack, swipe vertically to switch cards" },
        ) { cardIdx ->
            Column(
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
                    .background(Desk.card).border(1.dp, Desk.border, RoundedCornerShape(18.dp)).padding(20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                if (cardIdx == 0) {
                    Column {
                        Text("UP NEXT", color = Desk.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(model.nextMeetingWhen ?: "Clear schedule", color = Desk.text, fontSize = 30.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        if (!model.nextMeetingTitle.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(model.nextMeetingTitle, color = Desk.muted, fontSize = 15.sp, maxLines = 2)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WorkdayTimelineBar(slots = model.todaySlots, nowMin = nowMin, modifier = Modifier.fillMaxWidth().height(16.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("08:00", color = Desk.dim, fontSize = 10.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                            Text("12:00", color = Desk.dim, fontSize = 10.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                            Text("16:00", color = Desk.dim, fontSize = 10.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                            Text("20:00", color = Desk.dim, fontSize = 10.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        }
                    }
                } else {
                    Text("DEVELOPER & MAC", color = Desk.warn, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(model.devProject ?: "No active session", color = Desk.text, fontSize = 24.sp, maxLines = 1)
                        Text(model.devStatus ?: "Connected to Mac", color = Desk.muted, fontSize = 14.sp)
                        Text(
                            text = "CPU ${model.macCpuText ?: "—"} · RAM ${model.macMemText ?: "—"}",
                            color = Desk.accent,
                            fontSize = 16.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkdayTimelineBar(slots: List<StandByTimelineSlot>, nowMin: Int, modifier: Modifier = Modifier) {
    val track = Desk.border
    val blockFuture = Desk.accent
    val blockNow = Desk.warn
    val blockPast = Desk.dim.copy(alpha = 0.5f)
    val needle = Desk.danger
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barTop = h * 0.25f
        val barH = h * 0.50f
        drawRoundRect(track, topLeft = Offset(0f, barTop), size = Size(w, barH), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f))
        val dayStart = 8 * 60
        val dayEnd = 20 * 60
        val span = (dayEnd - dayStart).toFloat()
        for (slot in slots) {
            val s = slot.startMin.coerceIn(dayStart, dayEnd)
            val e = slot.endMin.coerceIn(dayStart, dayEnd)
            if (e <= s) continue
            val x0 = ((s - dayStart) / span) * w
            val x1 = ((e - dayStart) / span) * w
            val col = when {
                slot.startMin <= nowMin && nowMin < slot.endMin -> blockNow
                slot.endMin <= nowMin -> blockPast
                else -> blockFuture
            }
            drawRoundRect(col, topLeft = Offset(x0, barTop), size = Size((x1 - x0).coerceAtLeast(6f), barH), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f))
        }
        val clampedNow = nowMin.coerceIn(dayStart, dayEnd)
        val nx = ((clampedNow - dayStart) / span) * w
        drawLine(needle, Offset(nx, 0f), Offset(nx, h), strokeWidth = 3f, cap = StrokeCap.Round)
    }
}

@Composable
private fun StandByFocusPage(model: StandByUiModel, onToggleFocus: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Box(
            modifier = Modifier.size(152.dp).clip(CircleShape)
                .border(5.dp, if (model.focusRunning) Desk.accent else Desk.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(model.focusRemainingText ?: "25:00", color = Desk.text, fontSize = 36.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                Text(if (model.focusRunning) "REMAINING" else "READY", color = Desk.muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("FOCUS SESSION", color = Desk.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)
            Text(if (model.focusRunning) "Deep work" else "Start a session", color = Desk.text, fontSize = 30.sp)
            Text(
                text = if (model.focusRunning) "Stop" else "Start focus",
                color = Desk.onAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Desk.accent)
                    .clickable(onClick = onToggleFocus).padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun StandByMusicPage(model: StandByUiModel, onMediaAction: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("PLAYING ON MAC", color = Desk.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)
        Spacer(Modifier.height(8.dp))
        Text(model.musicTitle ?: "Nothing playing", color = Desk.text, fontSize = 32.sp, maxLines = 1)
        if (!model.musicArtist.isNullOrBlank()) {
            Text(model.musicArtist, color = Desk.muted, fontSize = 18.sp, maxLines = 1)
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("previous" to "Prev", "play_pause" to if (model.musicPlaying) "Pause" else "Play", "next" to "Next").forEach { (act, lbl) ->
                Text(
                    text = lbl,
                    color = Desk.text,
                    fontSize = 15.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Desk.card)
                        .border(1.dp, Desk.border, RoundedCornerShape(12.dp))
                        .clickable { onMediaAction(act) }.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun StandByPixelPage(model: StandByUiModel) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("LED PANEL", color = Desk.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
        Spacer(Modifier.height(10.dp))
        PixelText(text = (model.ledNowPlaying ?: "LOY 64X64").take(12), dot = 6.dp, color = Desk.accent)
        Spacer(Modifier.height(10.dp))
        Text(model.ledNowPlaying ?: "Waiting for LED status", color = Desk.muted, fontSize = 15.sp)
    }
}

@Composable
private fun StandByDeveloperPage(model: StandByUiModel) {
    Row(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            modifier = Modifier.weight(1.5f).fillMaxHeight().clip(RoundedCornerShape(18.dp))
                .background(Desk.card).border(1.dp, Desk.border, RoundedCornerShape(18.dp)).padding(20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("CLAUDE CODE", color = Desk.warn, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)
            Spacer(Modifier.height(6.dp))
            Text(model.devProject ?: "No active sessions", color = Desk.text, fontSize = 28.sp, maxLines = 1)
            if (!model.devStatus.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(model.devStatus, color = Desk.muted, fontSize = 16.sp)
            }
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp))
                .background(Desk.card).border(1.dp, Desk.border, RoundedCornerShape(18.dp)).padding(20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("MAC CPU", color = Desk.muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
            Text(model.macCpuText ?: "—", color = Desk.text, fontSize = 32.sp, style = TextStyle(fontFeatureSettings = "tnum"))
            Spacer(Modifier.height(12.dp))
            Text("MEMORY", color = Desk.muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
            Text(model.macMemText ?: "—", color = Desk.text, fontSize = 22.sp, style = TextStyle(fontFeatureSettings = "tnum"))
        }
    }
}

@Composable
private fun StandByControlDeckPage(
    activeSceneId: String?,
    onSelectScene: (String) -> Unit,
    onOpenCaptions: () -> Unit,
    onExitStandBy: () -> Unit,
    devices: List<StandByDeviceChip> = emptyList(),
    joiningCode: String? = null,
    onSwitchDevice: (String) -> Unit = {},
    onCancelJoin: () -> Unit = {},
    onDeckVisible: (Boolean) -> Unit = {},
) {
    DisposableEffect(Unit) {
        onDeckVisible(true)
        onDispose { onDeckVisible(false) }
    }
    val rows = remember { DEFAULT_STANDBY_SCENES.chunked(3) }
    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { rowTiles ->
            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowTiles.forEach { tile ->
                    val selected = activeSceneId.equals(tile.sceneId, ignoreCase = true)
                    val sceneColor = Palettes.sceneColor(tile.sceneId, Desk.palette)
                    val bg = if (selected) sceneColor else Desk.card
                    val fg = if (selected) Desk.onAccent else Desk.text
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                            .background(bg).border(1.dp, if (selected) sceneColor else Desk.border, RoundedCornerShape(14.dp))
                            .clickable { onSelectScene(tile.sceneId) }.padding(12.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SceneGlyph(sceneId = tile.sceneId, color = fg, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(tile.label, color = fg, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
        // Quick device/hub switcher + action buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (joiningCode != null) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Pair code ${joiningCode.take(3)} ${joiningCode.drop(3)} · Tap Allow",
                        color = Desk.warn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Cancel",
                        color = Desk.muted,
                        fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Desk.border, RoundedCornerShape(8.dp))
                            .clickable(onClick = onCancelJoin).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (devices.isEmpty()) {
                        Text("Scanning Wi-Fi devices…", color = Desk.dim, fontSize = 12.sp)
                    } else {
                        for (dev in devices) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (dev.current) Desk.accentBg else Desk.card)
                                    .border(
                                        1.dp,
                                        if (dev.current) Desk.ok.copy(alpha = 0.7f) else Desk.border,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable(enabled = !dev.current) { onSwitchDevice(dev.address) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (dev.current) Desk.ok else if (dev.saved) Desk.accent else Desk.dim),
                                )
                                Text(
                                    text = dev.name,
                                    color = if (dev.current) Desk.text else Desk.muted,
                                    fontSize = 13.sp,
                                    fontWeight = if (dev.current) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            Text(
                text = "CC Captions",
                color = Desk.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, Desk.accent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenCaptions).padding(horizontal = 12.dp, vertical = 7.dp),
            )
            Text(
                text = "Exit StandBy",
                color = Desk.muted,
                fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, Desk.border, RoundedCornerShape(10.dp))
                    .clickable(onClick = onExitStandBy).padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun SceneGlyph(sceneId: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.09f
        when (sceneId) {
            "coding" -> {
                drawLine(color, Offset(w * 0.34f, h * 0.24f), Offset(w * 0.12f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.12f, h * 0.50f), Offset(w * 0.34f, h * 0.76f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.66f, h * 0.24f), Offset(w * 0.88f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.88f, h * 0.50f), Offset(w * 0.66f, h * 0.76f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.58f, h * 0.18f), Offset(w * 0.42f, h * 0.82f), sw, StrokeCap.Round)
            }
            "meeting" -> {
                drawCircle(color, radius = w * 0.20f)
                drawCircle(color, radius = w * 0.40f, style = Stroke(width = sw))
            }
            "focus" -> {
                drawCircle(color, radius = w * 0.42f, style = Stroke(width = sw))
                drawCircle(color, radius = w * 0.20f, style = Stroke(width = sw))
                drawCircle(color, radius = w * 0.06f)
            }
            "break" -> {
                drawRect(color, topLeft = Offset(w * 0.18f, h * 0.36f), size = Size(w * 0.52f, h * 0.44f), style = Stroke(width = sw))
                drawLine(color, Offset(w * 0.34f, h * 0.16f), Offset(w * 0.34f, h * 0.28f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.54f, h * 0.16f), Offset(w * 0.54f, h * 0.28f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.70f, h * 0.44f), Offset(w * 0.84f, h * 0.44f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.84f, h * 0.44f), Offset(w * 0.84f, h * 0.66f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.84f, h * 0.66f), Offset(w * 0.70f, h * 0.66f), sw, StrokeCap.Round)
            }
            "away" -> {
                drawLine(color, Offset(w * 0.24f, h * 0.76f), Offset(w * 0.76f, h * 0.24f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.42f, h * 0.24f), Offset(w * 0.76f, h * 0.24f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.76f, h * 0.58f), sw, StrokeCap.Round)
            }
            else -> {
                // Crisp crescent moon (outer arc + inner cutout arc)
                drawArc(
                    color = color,
                    startAngle = 45f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(w * 0.14f, h * 0.14f),
                    size = Size(w * 0.72f, h * 0.72f),
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
                drawArc(
                    color = color,
                    startAngle = 95f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(w * 0.34f, h * 0.14f),
                    size = Size(w * 0.56f, h * 0.62f),
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
            }
        }
    }
}

@Composable
private fun StandByMomentOverlay(moment: MomentEvent, onDismiss: () -> Unit) {
    val accent = when (moment.severity) {
        MomentSeverity.SUCCESS -> Desk.ok
        MomentSeverity.ATTENTION -> Desk.warn
        MomentSeverity.ERROR, MomentSeverity.URGENT -> Desk.danger
        MomentSeverity.INFO -> Desk.accent
    }
    Column(
        modifier = Modifier.fillMaxSize().background(Desk.bg).clickable(onClick = onDismiss).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(moment.severity.name, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
        Spacer(Modifier.height(10.dp))
        Text(moment.title, color = Desk.text, fontSize = 36.sp, fontWeight = FontWeight.Medium)
        if (moment.subtitle.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(moment.subtitle, color = Desk.muted, fontSize = 18.sp)
        }
        Spacer(Modifier.height(18.dp))
        Text("Tap to dismiss", color = Desk.dim, fontSize = 13.sp)
    }
}
