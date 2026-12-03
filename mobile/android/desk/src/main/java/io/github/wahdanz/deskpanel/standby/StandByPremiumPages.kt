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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.hub.AdaptiveContextState
import io.github.wahdanz.deskpanel.hub.DevHubState
import io.github.wahdanz.deskpanel.hub.EventTimelineState
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.NotificationInboxState
import io.github.wahdanz.deskpanel.ui.Desk
import io.github.wahdanz.deskpanel.ui.LoyActionKey
import io.github.wahdanz.deskpanel.ui.LoyEmptyState
import io.github.wahdanz.deskpanel.ui.LoyProgressBar
import io.github.wahdanz.deskpanel.ui.LoySectionKicker
import io.github.wahdanz.deskpanel.ui.LoyStatusPill
import io.github.wahdanz.deskpanel.ui.LoySurfaceCard
import io.github.wahdanz.deskpanel.ui.LoyTokens
import io.github.wahdanz.deskpanel.ui.LoyViewport
import io.github.wahdanz.deskpanel.ui.Palettes
import io.github.wahdanz.deskpanel.ui.PixelText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * P4 Premium StandBy Pages — responsive across portrait, landscape, phones, foldables, and tablets.
 */
@Composable
fun PremiumClockPage(
    model: StandByUiModel,
    face: String,
    clockStyle: ClockStyle,
    viewport: LoyViewport,
    onCycleFace: () -> Unit,
    onCycleStyle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onCycleFace)
            .padding(horizontal = LoyTokens.spaceXl, vertical = LoyTokens.spaceLg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (face) {
            "pixel" -> PixelText(
                text = model.timeText,
                dot = if (viewport.isPortrait) 8.dp else 13.dp,
                color = Desk.clock,
            )
            "analog" -> {
                if (viewport.isPortrait) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        PremiumAnalogDial(model.hour24, model.minute, Modifier.size(164.dp))
                        Text(
                            text = model.timeText,
                            color = Desk.clock,
                            fontSize = viewport.clockMediumSize,
                            fontWeight = FontWeight.Light,
                            style = LoyTokens.tabular,
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                    ) {
                        PremiumAnalogDial(model.hour24, model.minute, Modifier.size(164.dp))
                        Column {
                            Text(
                                text = model.timeText,
                                color = Desk.clock,
                                fontSize = 68.sp,
                                fontWeight = FontWeight.Light,
                                style = LoyTokens.tabular,
                            )
                            Text(
                                text = model.dateText.uppercase(),
                                color = Desk.muted,
                                fontSize = 13.sp,
                                letterSpacing = 1.8.sp,
                            )
                        }
                    }
                }
            }
            "dual" -> {
                if (viewport.isPortrait) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        LoySectionKicker("Local")
                        Text(model.timeText, color = Desk.clock, fontSize = 62.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                        Box(Modifier.width(96.dp).height(1.dp).background(Desk.border))
                        LoySectionKicker("UTC", color = Desk.accent)
                        Text(model.utcTimeText, color = Desk.accent, fontSize = 48.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(36.dp),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LoySectionKicker("Local")
                            Text(model.timeText, color = Desk.clock, fontSize = 72.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                        }
                        Box(Modifier.width(1.dp).height(76.dp).background(Desk.border))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LoySectionKicker("UTC", color = Desk.accent)
                            Text(model.utcTimeText, color = Desk.accent, fontSize = 72.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                        }
                    }
                }
            }
            else -> {
                val weight = when (clockStyle) {
                    ClockStyle.MINIMAL -> FontWeight.Thin
                    ClockStyle.EDITORIAL -> FontWeight.Light
                    ClockStyle.UTILITY -> FontWeight.Medium
                }
                Text(
                    text = model.timeText,
                    color = Desk.clock,
                    fontSize = viewport.clockHeroSize,
                    fontWeight = weight,
                    style = LoyTokens.tabular,
                    maxLines = 1,
                )
            }
        }

        if (face != "analog" || viewport.isPortrait) {
            Spacer(Modifier.height(10.dp))
            val dateLine = buildString {
                append(model.dateText.uppercase())
                if (!model.weatherSummary.isNullOrBlank() && clockStyle != ClockStyle.MINIMAL) {
                    append(" · ")
                    append(model.weatherSummary)
                }
            }
            Text(
                text = dateLine,
                color = Desk.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Optional countdown / utility metadata without wrapping clock in cards
        if (clockStyle == ClockStyle.UTILITY || (clockStyle == ClockStyle.EDITORIAL && model.focusRunning)) {
            Spacer(Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (model.focusRunning && !model.focusRemainingText.isNullOrBlank()) {
                    LoyStatusPill(label = "Focus · ${model.focusRemainingText}", color = Desk.accent)
                } else if (!model.nextMeetingWhen.isNullOrBlank()) {
                    LoyStatusPill(
                        label = "Next · ${model.nextMeetingWhen}",
                        color = Desk.warn,
                    )
                }
                LoyStatusPill(
                    label = clockStyle.label,
                    color = Desk.muted,
                    onClick = onCycleStyle,
                )
            }
        }
    }
}

@Composable
private fun PremiumAnalogDial(hour24: Int, minute: Int, modifier: Modifier = Modifier) {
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
fun PremiumTodayPage(
    model: StandByUiModel,
    viewport: LoyViewport,
    displayRole: DisplayRole,
    notificationInbox: NotificationInboxState,
    adaptiveContext: AdaptiveContextState?,
    onOpenInbox: () -> Unit,
) {
    val weekLetters = remember { listOf("M", "T", "W", "T", "F", "S", "S") }
    val nowMin = model.hour24 * 60 + model.minute
    val roomSafe = displayRole.roomSafeDefault

    val leftPane: @Composable (Modifier) -> Unit = { mod ->
        LoySurfaceCard(modifier = mod) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                weekLetters.forEachIndexed { idx, ch ->
                    val isToday = idx == model.dayOfWeekIndex
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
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
            Spacer(Modifier.height(12.dp))
            LoySectionKicker(model.dateText)
            Text(
                text = model.timeText,
                color = Desk.text,
                fontSize = viewport.clockMediumSize,
                fontWeight = FontWeight.Light,
                style = LoyTokens.tabular,
            )
            if (!model.weatherSummary.isNullOrBlank()) {
                Text(model.weatherSummary, color = Desk.warn, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (model.focusRunning) {
                    LoyStatusPill(label = "Focus · ${model.focusRemainingText ?: "Active"}", color = Desk.accent)
                } else if (!model.activeSceneId.isNullOrBlank()) {
                    LoyStatusPill(
                        label = model.activeSceneId.replaceFirstChar { it.uppercase() },
                        color = Palettes.sceneColor(model.activeSceneId, Desk.palette),
                    )
                }
                if (!roomSafe && notificationInbox.unreadCount > 0) {
                    LoyStatusPill(
                        label = "${notificationInbox.unreadCount} unread",
                        color = Desk.warn,
                        onClick = onOpenInbox,
                    )
                }
            }
        }
    }

    val rightPane: @Composable (Modifier) -> Unit = { mod ->
        LoySurfaceCard(modifier = mod) {
            LoySectionKicker("Up Next", color = Desk.accent)
            Spacer(Modifier.height(6.dp))
            Text(
                text = model.nextMeetingWhen ?: "Clear schedule",
                color = Desk.text,
                fontSize = viewport.titleSize,
                fontWeight = FontWeight.SemiBold,
                style = LoyTokens.tabular,
                maxLines = 1,
            )
            if (!model.nextMeetingTitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (roomSafe) "Scheduled event" else model.nextMeetingTitle,
                    color = Desk.muted,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
            val workdayPct = ((nowMin - 8 * 60).coerceIn(0, 12 * 60)) / (12f * 60f)
            LoySectionKicker("Workday · 08:00 — 20:00")
            Spacer(Modifier.height(6.dp))
            LoyProgressBar(progress = workdayPct, color = Desk.ok)
            Spacer(Modifier.height(12.dp))
            val contextText = when {
                adaptiveContext != null -> "Active · ${adaptiveContext.appName}"
                !model.devProject.isNullOrBlank() -> "Session · ${model.devProject}"
                else -> "Desk ready"
            }
            Text(
                text = contextText,
                color = Desk.muted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (viewport.isWide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 20.dp, end = 20.dp, top = 46.dp, bottom = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            leftPane(Modifier.weight(1f).fillMaxHeight())
            rightPane(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 50.dp, bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leftPane(Modifier.fillMaxWidth())
            rightPane(Modifier.fillMaxWidth())
        }
    }
}

/**
 * Dedicated Timeline page separating Planned (Calendar) from Observed (Developer / Activity / Automation).
 */
@Composable
fun PremiumTimelinePage(
    model: StandByUiModel,
    viewport: LoyViewport,
    displayRole: DisplayRole,
    eventTimeline: EventTimelineState,
    hubLink: HubClient.Link,
) {
    val roomSafe = displayRole.roomSafeDefault
    var filter by remember { mutableStateOf("all") }
    val filters = remember { listOf("all" to "All", "developer" to "Dev", "automation" to "Automation", "calendar" to "Calendar") }

    val observedFiltered = remember(eventTimeline.completed, filter) {
        if (filter == "all") eventTimeline.completed
        else eventTimeline.completed.filter { it.category.equals(filter, ignoreCase = true) }
    }

    val plannedPane: @Composable (Modifier) -> Unit = { mod ->
        LoySurfaceCard(modifier = mod) {
            LoySectionKicker("Planned · Calendar", color = Desk.accent)
            Spacer(Modifier.height(10.dp))
            if (model.todaySlots.isEmpty()) {
                LoyEmptyState(
                    title = "No scheduled events",
                    detail = "Upcoming calendar blocks appear here separately from observed activity.",
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    model.todaySlots.take(5).forEach { slot ->
                        val startTxt = "%02d:%02d".format(slot.startMin / 60, slot.startMin % 60)
                        val endTxt = "%02d:%02d".format(slot.endMin / 60, slot.endMin % 60)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (roomSafe) "Scheduled block" else slot.title,
                                color = Desk.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "$startTxt–$endTxt",
                                color = Desk.accent,
                                fontSize = 12.sp,
                                style = LoyTokens.tabular,
                            )
                        }
                    }
                }
            }
        }
    }

    val observedPane: @Composable (Modifier) -> Unit = { mod ->
        LoySurfaceCard(modifier = mod) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LoySectionKicker("Observed · Activity & Dev", color = Desk.ok)
                if (hubLink !is HubClient.Link.Connected) {
                    LoyStatusPill(label = "Offline cache", color = Desk.warn)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                filters.forEach { (id, lbl) ->
                    val sel = filter == id
                    LoyStatusPill(
                        label = lbl,
                        color = if (sel) Desk.ok else Desk.muted,
                        onClick = { filter = id },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            if (observedFiltered.isEmpty()) {
                LoyEmptyState(
                    title = "No observed events yet",
                    detail = "Completed developer tasks, scene transitions, and automations will appear here.",
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    observedFiltered.take(5).forEach { ev ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = ev.title,
                                    color = Desk.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (ev.subtitle.isNotBlank()) {
                                    Text(ev.subtitle, color = Desk.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(ev.category, color = Desk.muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    if (viewport.isWide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 20.dp, end = 20.dp, top = 46.dp, bottom = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            plannedPane(Modifier.weight(1f).fillMaxHeight())
            observedPane(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 50.dp, bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            plannedPane(Modifier.fillMaxWidth())
            observedPane(Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun PremiumDeveloperPage(
    model: StandByUiModel,
    viewport: LoyViewport,
    devState: DevHubState,
    adaptiveContext: AdaptiveContextState?,
) {
    val task = devState.task
    val ws = devState.activeWorkspace

    val primaryPane: @Composable (Modifier) -> Unit = { mod ->
        LoySurfaceCard(modifier = mod) {
            val header = buildString {
                append(adaptiveContext?.appName ?: "Developer Workspace")
                if (ws != null) append(" · ${ws.name}")
            }
            LoySectionKicker(header, color = Desk.ok)
            Spacer(Modifier.height(8.dp))
            if (task != null) {
                val statusColor = when (task.status) {
                    "succeeded" -> Desk.ok
                    "failed", "error", "timed_out" -> Desk.danger
                    "running", "queued" -> Desk.accent
                    else -> Desk.warn
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = task.workspaceName.ifBlank { ws?.name ?: "Trusted Task" },
                        color = Desk.text,
                        fontSize = viewport.titleSize,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    LoyStatusPill(
                        label = if (task.isRunning) "${task.progressPct}%" else task.status.uppercase(),
                        color = statusColor,
                    )
                }
                Spacer(Modifier.height(10.dp))
                LoyProgressBar(
                    progress = if (task.isRunning) task.progressPct / 100f else 1f,
                    color = statusColor,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${task.passed} passed · ${task.failed} failed · ${"%.1f".format(task.durationMs / 1000.0)}s",
                    color = statusColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = LoyTokens.tabular,
                )
                if (task.summary.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(task.summary, color = Desk.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                LoyEmptyState(
                    title = ws?.name ?: "No running developer task",
                    detail = "Trigger a trusted workspace test suite from Adaptive Touch Bar or Mac Studio.",
                )
            }
            if (!model.devProject.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                LoyStatusPill(
                    label = "AI Agent · ${model.devProject}: ${model.devStatus ?: "Active"}",
                    color = Desk.warn,
                )
            }
        }
    }

    val telemetryPane: @Composable (Modifier) -> Unit = { mod ->
        LoySurfaceCard(modifier = mod) {
            LoySectionKicker("Mac Telemetry")
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    LoySectionKicker("CPU")
                    Text(model.macCpuText ?: "—", color = Desk.text, fontSize = 30.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                }
                Column {
                    LoySectionKicker("Memory")
                    Text(model.macMemText ?: "—", color = Desk.text, fontSize = 30.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (ws != null) "Workspace trusted · ${ws.kind.uppercase()}" else "Read-only telemetry",
                color = Desk.muted,
                fontSize = 12.sp,
            )
        }
    }

    if (viewport.isWide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 20.dp, end = 20.dp, top = 46.dp, bottom = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            primaryPane(Modifier.weight(1.45f).fillMaxHeight())
            telemetryPane(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 50.dp, bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            primaryPane(Modifier.fillMaxWidth())
            telemetryPane(Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun PremiumMediaPage(
    model: StandByUiModel,
    viewport: LoyViewport,
    onMediaAction: (String) -> Unit,
) {
    val artBox: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(if (viewport.isPortrait) 128.dp else 112.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Desk.bg)
                .border(1.dp, Desk.border, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (model.musicPlaying) "NOW PLAYING" else "PAUSED", color = Desk.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Spacer(Modifier.height(4.dp))
                Text("MAC AUDIO", color = Desk.muted, fontSize = 11.sp)
            }
        }
    }

    val controls: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LoyActionKey(label = "Prev", accent = Desk.muted, onClick = { onMediaAction("previous") }, modifier = Modifier.width(84.dp))
            LoyActionKey(
                label = if (model.musicPlaying) "Pause" else "Play",
                accent = Desk.accent,
                selected = model.musicPlaying,
                onClick = { onMediaAction("play_pause") },
                modifier = Modifier.width(104.dp),
            )
            LoyActionKey(label = "Next", accent = Desk.muted, onClick = { onMediaAction("next") }, modifier = Modifier.width(84.dp))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 20.dp, end = 20.dp, top = 46.dp, bottom = 52.dp),
        contentAlignment = Alignment.Center,
    ) {
        LoySurfaceCard(modifier = Modifier.fillMaxWidth()) {
            if (viewport.isWide) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    artBox()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LoySectionKicker("Media · Mac")
                        Text(model.musicTitle ?: "Nothing playing", color = Desk.text, fontSize = viewport.titleSize, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!model.musicArtist.isNullOrBlank()) {
                            Text(model.musicArtist, color = Desk.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(6.dp))
                        controls()
                    }
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    artBox()
                    LoySectionKicker("Media · Mac")
                    Text(model.musicTitle ?: "Nothing playing", color = Desk.text, fontSize = viewport.titleSize, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!model.musicArtist.isNullOrBlank()) {
                        Text(model.musicArtist, color = Desk.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    controls()
                }
            }
        }
    }
}

@Composable
fun PremiumNotificationsPage(
    displayRole: DisplayRole,
    notificationInbox: NotificationInboxState,
    onAck: (String) -> Unit,
    onDismissLoy: (String) -> Unit,
    onOpenInbox: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 20.dp, end = 20.dp, top = 46.dp, bottom = 52.dp),
        contentAlignment = Alignment.Center,
    ) {
        LoySurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LoySectionKicker("Notifications", color = Desk.warn)
                LoyStatusPill(
                    label = if (displayRole.roomSafeDefault) "Room-Safe" else "${notificationInbox.unreadCount} unread",
                    color = if (notificationInbox.unreadCount > 0 && !displayRole.roomSafeDefault) Desk.warn else Desk.muted,
                )
            }
            Spacer(Modifier.height(12.dp))
            if (displayRole.roomSafeDefault) {
                LoyEmptyState(
                    title = "Personal notifications suppressed",
                    detail = "Shared Room displays never show private notification previews or sender details.",
                )
            } else {
                val top = notificationInbox.highestPriority ?: notificationInbox.items.firstOrNull()
                if (top == null) {
                    LoyEmptyState(
                        title = "All caught up",
                        detail = "No active notifications in your LOY inbox.",
                        accent = Desk.accent,
                        actionLabel = "Open Unified Inbox",
                        onAction = onOpenInbox,
                    )
                } else {
                    Text(top.title.ifBlank { "Notification" }, color = Desk.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (top.subtitle.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(top.subtitle, color = Desk.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!top.acknowledged) {
                            LoyActionKey(label = "Ack", accent = Desk.ok, onClick = { onAck(top.notificationId) })
                        }
                        LoyActionKey(label = "Dismiss in LOY", accent = Desk.muted, onClick = { onDismissLoy(top.notificationId) })
                        LoyActionKey(label = "Open Inbox", accent = Desk.accent, onClick = onOpenInbox)
                    }
                }
            }
        }
    }
}

@Composable
fun PremiumFocusPage(
    model: StandByUiModel,
    viewport: LoyViewport,
    onToggleFocus: () -> Unit,
) {
    val ring: @Composable () -> Unit = {
        Box(modifier = Modifier.size(156.dp), contentAlignment = Alignment.Center) {
            val accent = if (model.focusRunning) Desk.accent else Desk.border
            Canvas(Modifier.fillMaxSize()) {
                drawArc(Desk.border, 0f, 360f, false, style = Stroke(8f, cap = StrokeCap.Round))
                if (model.focusRunning) {
                    drawArc(accent, -90f, 240f, false, style = Stroke(8f, cap = StrokeCap.Round))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(model.focusRemainingText ?: "25:00", color = Desk.text, fontSize = 36.sp, fontWeight = FontWeight.Light, style = LoyTokens.tabular)
                LoySectionKicker(if (model.focusRunning) "Remaining" else "Ready")
            }
        }
    }

    val details: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LoySectionKicker("Focus Session", color = Desk.accent)
            Text(if (model.focusRunning) "Deep Work" else "Ready for Focus", color = Desk.text, fontSize = viewport.titleSize, fontWeight = FontWeight.SemiBold)
            if (!model.nextMeetingWhen.isNullOrBlank()) {
                Text("Next: ${model.nextMeetingWhen} · ${model.nextMeetingTitle.orEmpty()}", color = Desk.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LoyActionKey(
                label = if (model.focusRunning) "Stop Focus" else "Start Focus",
                accent = Desk.accent,
                selected = model.focusRunning,
                onClick = onToggleFocus,
                modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 48.dp),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 24.dp, top = 46.dp, bottom = 52.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (viewport.isWide) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                ring()
                details()
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ring()
                details()
            }
        }
    }
}
