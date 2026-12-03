package io.github.wahdanz.deskpanel.standby

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import io.github.wahdanz.deskpanel.ui.LoyPageNavBar
import io.github.wahdanz.deskpanel.ui.LoyStatusPill
import io.github.wahdanz.deskpanel.ui.LoyViewport
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import io.github.wahdanz.deskpanel.hub.AdaptiveContextState
import io.github.wahdanz.deskpanel.hub.DevHubState
import io.github.wahdanz.deskpanel.hub.EventTimelineState
import io.github.wahdanz.deskpanel.hub.HubCapabilities
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.NotificationInboxState
import io.github.wahdanz.deskpanel.hub.SemanticActionItem
import io.github.wahdanz.deskpanel.hub.SyncedDeckLayout
import io.github.wahdanz.deskpanel.ui.AdaptiveTouchBarView
import io.github.wahdanz.deskpanel.ui.UnifiedInboxView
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
    TIMELINE("timeline", "Timeline"),
    FOCUS("focus", "Focus"),
    MUSIC("music", "Media"),
    NOTIFICATIONS("notifications", "Inbox"),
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
    adaptiveContext: AdaptiveContextState? = null,
    hubLink: HubClient.Link = HubClient.Link.NotPaired,
    eventTimeline: EventTimelineState = EventTimelineState(),
    commandFeedback: String? = null,
    devState: DevHubState = DevHubState(),
    notificationInbox: NotificationInboxState = NotificationInboxState(),
    hubCapabilities: HubCapabilities = HubCapabilities.LEGACY_DEFAULT,
    onExecuteSemanticAction: (SemanticActionItem) -> Unit = {},
    onSelectProfileOverride: (String?) -> Unit = {},
    onSelectWorkspace: (String) -> Unit = {},
    onNotificationAction: (String, String) -> Unit = { _, _ -> },
    displayRole: DisplayRole = DisplayRole.HYBRID,
    clockStyle: ClockStyle = ClockStyle.MINIMAL,
    onClockStyleChange: (ClockStyle) -> Unit = {},
    touchBarLayout: TouchBarLayoutMode = TouchBarLayoutMode.STREAM_DECK,
    onTouchBarLayoutChange: (TouchBarLayoutMode) -> Unit = {},
    syncedDeckLayout: SyncedDeckLayout? = null,
    nativeTouchBarPng: ByteArray? = null,
    onNativeTouchBarTouch: (String, Float, Float) -> Unit = { _, _, _ -> },
    remoteCaption: HubClient.RemoteCaptionState? = null,
    meetingSummary: HubClient.MeetingSummaryState? = null,
    assistantIntent: HubClient.AssistantIntentState? = null,
    assistantResult: HubClient.AssistantResultState? = null,
    onAssistantQuery: (String) -> Unit = {},
    onAssistantExecute: (HubClient.AssistantIntentState, Boolean) -> Unit = { _, _ -> },
    onAssistantClear: () -> Unit = {},
    premiumUi: Boolean = false,
    brightnessLabel: String = "System",
    onCycleBrightness: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val faces = remember { listOf("digital", "pixel", "analog", "dual") }
    var faceIdx by remember(initialClockFace) {
        mutableIntStateOf(faces.indexOf(initialClockFace).coerceAtLeast(0))
    }
    var showDeviceBar by remember { mutableStateOf(false) }
    var showInbox by remember { mutableStateOf(false) }
    var showMeetingSummary by remember { mutableStateOf(false) }
    var showAssistant by remember { mutableStateOf(false) }
    var assistantText by remember { mutableStateOf("") }
    var manualPageOverride by remember { mutableStateOf(false) }

    // Adaptive scene coordination (manual user page picks take precedence)
    LaunchedEffect(model.activeSceneId, displayRole, premiumUi) {
        if (!premiumUi || manualPageOverride) return@LaunchedEffect
        val suggested = DisplayCoordinator.suggestedPageForScene(displayRole, model.activeSceneId, pages)
        val targetIdx = suggested?.let { pages.indexOf(it) } ?: -1
        if (targetIdx >= 0 && targetIdx != pager.currentPage) {
            pager.animateScrollToPage(targetIdx)
        }
    }

    DisposableEffect(showDeviceBar) {
        if (showDeviceBar) onDeckVisible(true)
        onDispose { if (showDeviceBar) onDeckVisible(false) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Desk.bg)) {
        val viewport = LoyViewport.resolve(maxWidth, maxHeight)
        val currentPage = pages.getOrNull(pager.currentPage)
        Column(modifier = Modifier.fillMaxSize()) {
            // Docked non-overlapping top bar in Premium UI (hidden on pure OLED Clock page)
            if (premiumUi && currentPage != StandByPage.CLOCK) {
                val statusLabel = when (hubLink) {
                    is HubClient.Link.Connected -> model.activeSceneId?.replaceFirstChar { it.uppercase() } ?: "Connected"
                    is HubClient.Link.Connecting -> "Reconnecting…"
                    is HubClient.Link.Offline -> "Offline · Local"
                    is HubClient.Link.Revoked -> "Revoked"
                    else -> "Local Mode"
                }
                val statusColor = when (hubLink) {
                    is HubClient.Link.Connected -> Palettes.sceneColor(model.activeSceneId ?: "coding", Desk.palette)
                    is HubClient.Link.Revoked -> Desk.danger
                    else -> Desk.warn
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Desk.bg)
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Crisp LOY monogram badge
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Desk.accent.copy(alpha = 0.14f))
                                .border(1.dp, Desk.accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Desk.accent),
                            )
                            Text(
                                text = "LOY",
                                color = Desk.text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.4.sp,
                            )
                        }
                        LoyStatusPill(label = statusLabel, color = statusColor)
                        LoyStatusPill(label = "Brightness: $brightnessLabel", color = Desk.muted, onClick = onCycleBrightness)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!displayRole.roomSafeDefault) {
                            LoyStatusPill(
                                label = "✦ Assistant",
                                color = Desk.accent,
                                onClick = { showAssistant = true },
                            )
                        }
                        if (!displayRole.roomSafeDefault && meetingSummary != null) {
                            LoyStatusPill(
                                label = if (meetingSummary.reviewed) "Summary ✓" else "Summary",
                                color = Desk.ok,
                                onClick = { showMeetingSummary = true },
                            )
                        }
                        if (!displayRole.roomSafeDefault) {
                            LoyStatusPill(
                                label = if (remoteCaption != null) "CC · Live" else "CC",
                                color = if (remoteCaption != null) Desk.ok else Desk.accent,
                                onClick = onOpenCaptions,
                            )
                        }
                        if (currentPage == StandByPage.CONTROL_DECK) {
                            LoyStatusPill(label = "Exit StandBy", color = Desk.muted, onClick = onExitStandBy)
                        }
                    }
                }
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .offset { IntOffset(model.driftPxX, model.driftPxY) },
            ) { idx ->
            when (pages[idx]) {
                StandByPage.CLOCK -> if (premiumUi) {
                    PremiumClockPage(
                        model = model,
                        face = faces[faceIdx],
                        clockStyle = clockStyle,
                        viewport = viewport,
                        onCycleFace = {
                            faceIdx = (faceIdx + 1) % faces.size
                            onClockFaceChange(faces[faceIdx])
                        },
                        onCycleStyle = {
                            val all = ClockStyle.entries
                            onClockStyleChange(all[(all.indexOf(clockStyle) + 1) % all.size])
                        },
                    )
                } else {
                    StandByClockPage(
                        model = model,
                        face = faces[faceIdx],
                        onCycleFace = {
                            faceIdx = (faceIdx + 1) % faces.size
                            onClockFaceChange(faces[faceIdx])
                        },
                    )
                }
                StandByPage.TODAY -> if (premiumUi) {
                    PremiumTodayPage(
                        model = model,
                        viewport = viewport,
                        displayRole = displayRole,
                        notificationInbox = notificationInbox,
                        adaptiveContext = adaptiveContext,
                        onOpenInbox = { showInbox = true },
                    )
                } else {
                    StandByTodayPage(
                        model = model,
                        eventTimeline = eventTimeline,
                        notificationInbox = notificationInbox,
                        onOpenInbox = { showInbox = true },
                    )
                }
                StandByPage.TIMELINE -> PremiumTimelinePage(
                    model = model,
                    viewport = viewport,
                    displayRole = displayRole,
                    eventTimeline = eventTimeline,
                    hubLink = hubLink,
                )
                StandByPage.FOCUS -> if (premiumUi) {
                    PremiumFocusPage(model, viewport, onToggleFocus)
                } else {
                    StandByFocusPage(model, onToggleFocus)
                }
                StandByPage.MUSIC -> if (premiumUi) {
                    PremiumMediaPage(model, viewport, onMediaAction)
                } else {
                    StandByMusicPage(model, onMediaAction)
                }
                StandByPage.NOTIFICATIONS -> PremiumNotificationsPage(
                    displayRole = displayRole,
                    notificationInbox = notificationInbox,
                    onAck = { nid -> onNotificationAction(nid, "acknowledged") },
                    onDismissLoy = { nid -> onNotificationAction(nid, "dismissed_loy") },
                    onOpenInbox = { showInbox = true },
                )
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
                    adaptiveContext = adaptiveContext,
                    hubLink = hubLink,
                    eventTimeline = eventTimeline,
                    commandFeedback = commandFeedback,
                    devState = devState,
                    onExecuteSemanticAction = onExecuteSemanticAction,
                    onSelectProfileOverride = onSelectProfileOverride,
                    onSelectWorkspace = onSelectWorkspace,
                    onOpenInbox = { showInbox = true },
                    touchBarLayout = touchBarLayout,
                    onTouchBarLayoutChange = onTouchBarLayoutChange,
                    syncedDeckLayout = syncedDeckLayout,
                    nativeTouchBarPng = nativeTouchBarPng,
                    onNativeTouchBarTouch = onNativeTouchBarTouch,
                )
                StandByPage.DEVELOPER -> if (premiumUi) {
                    PremiumDeveloperPage(model, viewport, devState, adaptiveContext)
                } else {
                    StandByDeveloperPage(model, devState)
                }
            }
        }

            // Optional live-caption widget (strictly personal displays only; never shown on room_safe/shared)
            if (remoteCaption != null && remoteCaption.text.isNotBlank() && !displayRole.roomSafeDefault) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Desk.card)
                        .border(1.dp, Desk.ok.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenCaptions)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LoyStatusPill(
                        label = if (remoteCaption.state == "paused") "PAUSED" else "LIVE CC",
                        color = if (remoteCaption.state == "paused") Desk.warn else Desk.ok,
                    )
                    Text(
                        text = remoteCaption.text,
                        color = Desk.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (remoteCaption.modelId.isNotBlank()) {
                        Text(
                            text = remoteCaption.modelId,
                            color = Desk.muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Docked non-overlapping bottom page bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Desk.bg)
                    .padding(top = 6.dp, bottom = 8.dp, start = 12.dp, end = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (premiumUi) {
                    LoyPageNavBar(
                        labels = remember(pages) { pages.map { it.label } },
                        selectedIndex = pager.currentPage,
                        unreadCount = if (displayRole.roomSafeDefault) 0 else notificationInbox.unreadCount,
                        onSelectPage = { target ->
                            manualPageOverride = true
                            scope.launch { pager.animateScrollToPage(target) }
                        },
                        onOpenInbox = { showInbox = true },
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(pages.size) { i ->
                            Box(
                                Modifier
                                    .size(if (pager.currentPage == i) 8.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(if (pager.currentPage == i) Desk.muted else Desk.dim.copy(alpha = 0.45f)),
                            )
                        }
                    }
                }
            }
        }

        if (showAssistant && !displayRole.roomSafeDefault) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var pttListening by remember { mutableStateOf(false) }
            var pttStatus by remember { mutableStateOf<String?>(null) }
            var pttRecognizer by remember { mutableStateOf<android.speech.SpeechRecognizer?>(null) }

            fun stopPtt(clearStatus: Boolean = false) {
                pttListening = false
                runCatching {
                    pttRecognizer?.cancel()
                    pttRecognizer?.destroy()
                }
                pttRecognizer = null
                if (clearStatus) pttStatus = null
            }

            fun startIsolatedPtt() {
                stopPtt(clearStatus = false)
                val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                    ctx,
                    android.Manifest.permission.RECORD_AUDIO,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!hasMic) {
                    pttStatus = "Microphone permission not granted — type command below."
                    return
                }
                if (!android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)) {
                    pttStatus = "On-device speech recognition unavailable — type command below."
                    return
                }
                val sr = android.speech.SpeechRecognizer.createSpeechRecognizer(ctx)
                sr.setRecognitionListener(object : android.speech.RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {
                        pttListening = true
                        pttStatus = "Listening (ephemeral voice command — never saved)…"
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { pttListening = false }
                    override fun onError(error: Int) {
                        stopPtt(clearStatus = false)
                        pttStatus = "Voice capture cancelled or no speech detected."
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        val text = results
                            ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        stopPtt(clearStatus = false)
                        if (text.isNotBlank()) {
                            // Editable recognition result only — NEVER auto-executes and NEVER saves as a meeting recording.
                            assistantText = text.take(240)
                            pttStatus = "Captured (review/edit before tapping Resolve)."
                        } else {
                            pttStatus = "No speech recognized."
                        }
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotBlank()) assistantText = partial.take(240)
                    }
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
                val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                pttRecognizer = sr
                pttListening = true
                pttStatus = "Starting ephemeral voice capture…"
                runCatching { sr.startListening(intent) }.onFailure {
                    stopPtt(clearStatus = false)
                    pttStatus = "Could not start voice capture."
                }
            }

            DisposableEffect(Unit) {
                onDispose { stopPtt(clearStatus = true) }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Desk.bg.copy(alpha = 0.96f))
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("✦ LOY Assistant", color = Desk.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "${adaptiveContext?.appName ?: "Mac"} · ${devState.activeWorkspace?.name ?: "No workspace"} · Rev #${adaptiveContext?.contextRevision ?: 1}",
                                color = Desk.muted,
                                fontSize = 12.sp,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (pttListening) {
                                LoyStatusPill(
                                    label = "Cancel PTT",
                                    color = Desk.danger,
                                    onClick = { stopPtt(clearStatus = false); pttStatus = "Voice capture cancelled." },
                                )
                            } else {
                                LoyStatusPill(
                                    label = "Voice PTT",
                                    color = Desk.ok,
                                    onClick = { startIsolatedPtt() },
                                )
                            }
                            LoyStatusPill(
                                label = "Close",
                                color = Desk.muted,
                                onClick = { stopPtt(clearStatus = true); showAssistant = false; onAssistantClear() },
                            )
                        }
                    }

                    if (!pttStatus.isNullOrBlank()) {
                        Text(
                            pttStatus ?: "",
                            color = if (pttListening) Desk.ok else Desk.muted,
                            fontSize = 11.sp,
                        )
                    }

                    // Quick suggested commands (deterministic, zero background listening)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("Run my Flutter tests", "Start focus", "Show latest test result", "Show desk status", "Next meeting").forEach { q ->
                            LoyStatusPill(
                                label = q,
                                color = Desk.accent,
                                onClick = {
                                    assistantText = q
                                    onAssistantQuery(q)
                                },
                            )
                        }
                    }

                    // Text command input
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.OutlinedTextField(
                            value = assistantText,
                            onValueChange = { assistantText = it.take(240) },
                            placeholder = { Text("Ask LOY or type a command…", color = Desk.muted, fontSize = 13.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        LoyStatusPill(
                            label = "Resolve",
                            color = Desk.accent,
                            onClick = { if (assistantText.isNotBlank()) onAssistantQuery(assistantText) },
                        )
                    }

                    // Resolved intent preview + explicit confirmation
                    if (assistantIntent != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Desk.card)
                                .border(1.dp, Desk.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(assistantIntent.label, color = Desk.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                LoyStatusPill(
                                    label = "${assistantIntent.resolutionPath} · ${assistantIntent.latencyMs}ms",
                                    color = if (assistantIntent.supported) Desk.ok else Desk.danger,
                                )
                            }
                            Text(
                                assistantIntent.explanation.ifBlank { assistantIntent.clarification ?: "" },
                                color = Desk.muted,
                                fontSize = 12.sp,
                            )
                            if (assistantIntent.supported) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LoyStatusPill(
                                        label = if (assistantIntent.requiresConfirmation) "Confirm & Execute" else "Execute",
                                        color = Desk.ok,
                                        onClick = { onAssistantExecute(assistantIntent, true) },
                                    )
                                    LoyStatusPill(label = "Cancel", color = Desk.muted, onClick = onAssistantClear)
                                }
                            }
                        }
                    }

                    // Execution result feedback
                    if (assistantResult != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Desk.card)
                                .border(1.dp, if (assistantResult.ok) Desk.ok else Desk.danger, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            LoyStatusPill(
                                label = if (assistantResult.ok) "SUCCEEDED · ${assistantResult.executionMs}ms" else "REJECTED (${assistantResult.error ?: assistantResult.status})",
                                color = if (assistantResult.ok) Desk.ok else Desk.danger,
                            )
                            Text(
                                assistantResult.summary.ifBlank { assistantResult.error ?: "" },
                                color = Desk.text,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
        }

        if (showMeetingSummary && meetingSummary != null && !displayRole.roomSafeDefault) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Desk.bg.copy(alpha = 0.96f))
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(meetingSummary.title, color = Desk.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "${meetingSummary.modelId} · ${if (meetingSummary.reviewed) "Reviewed & Approved" else "Awaiting Review"}",
                                color = Desk.muted,
                                fontSize = 12.sp,
                            )
                        }
                        LoyStatusPill(label = "Close", color = Desk.muted, onClick = { showMeetingSummary = false })
                    }
                    if (meetingSummary.executiveSummary.isNotBlank()) {
                        Text("SUMMARY", color = Desk.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                        Text(meetingSummary.executiveSummary, color = Desk.text, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                    if (meetingSummary.decisions.isNotEmpty()) {
                        Text("DECISIONS", color = Desk.ok, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                        meetingSummary.decisions.forEach { dec ->
                            Text("• $dec", color = Desk.text, fontSize = 13.sp)
                        }
                    }
                    if (meetingSummary.confirmedActions.isNotEmpty()) {
                        Text("CONFIRMED ACTION ITEMS", color = Desk.warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                        meetingSummary.confirmedActions.forEach { act ->
                            val meta = listOfNotNull(act.owner, act.deadline).joinToString(" · ")
                            val prefix = if (act.completed) "☑" else "☐"
                            Text(
                                "$prefix ${act.description}" + (if (meta.isNotBlank()) " ($meta)" else ""),
                                color = Desk.text,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
        }

        if (showInbox) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Desk.bg.copy(alpha = 0.94f))
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                UnifiedInboxView(
                    inbox = notificationInbox,
                    link = hubLink,
                    capabilities = hubCapabilities,
                    onAck = { nid -> onNotificationAction(nid, "acknowledged") },
                    onDismissLoy = { nid -> onNotificationAction(nid, "dismissed_loy") },
                    onDismissSource = { nid -> onNotificationAction(nid, "dismiss_source") },
                    onClose = { showInbox = false },
                )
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
private fun StandByTodayPage(
    model: StandByUiModel,
    eventTimeline: EventTimelineState = EventTimelineState(),
    notificationInbox: NotificationInboxState = NotificationInboxState(),
    onOpenInbox: () -> Unit = {},
) {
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
                        if (notificationInbox.unreadCount > 0 || notificationInbox.highestPriority != null) {
                            Spacer(Modifier.height(8.dp))
                            val top = notificationInbox.highestPriority
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFEFB066).copy(alpha = 0.16f))
                                    .clickable(onClick = onOpenInbox)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = top?.title?.ifBlank { "New alert" } ?: "Notifications",
                                    color = Desk.text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${notificationInbox.unreadCount} unread",
                                    color = Color(0xFFEFB066),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        if (eventTimeline.completed.isNotEmpty()) "HUB TIMELINE" else "WEATHER & FOCUS",
                        color = Desk.warn,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (eventTimeline.completed.isNotEmpty()) {
                            eventTimeline.completed.take(3).forEach { ev ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = ev.title,
                                        color = Desk.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(ev.category, color = Desk.muted, fontSize = 11.sp)
                                }
                            }
                        } else {
                            Text(model.weatherSummary ?: "Weather off", color = Desk.text, fontSize = 28.sp)
                        }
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
private fun StandByDeveloperPage(
    model: StandByUiModel,
    devState: DevHubState = DevHubState(),
) {
    val task = devState.task
    val ws = devState.activeWorkspace
    Row(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            modifier = Modifier.weight(1.5f).fillMaxHeight().clip(RoundedCornerShape(18.dp))
                .background(Desk.card).border(1.dp, Desk.border, RoundedCornerShape(18.dp)).padding(20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            if (task != null || ws != null) {
                val statusColor = when (task?.status) {
                    "succeeded" -> Color(0xFF57D7A1)
                    "failed", "error", "timed_out" -> Color(0xFFFA574F)
                    "running", "queued" -> Color(0xFF66B9F1)
                    else -> Desk.warn
                }
                Text(
                    text = (task?.status?.uppercase() ?: "TRUSTED WORKSPACE"),
                    color = statusColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.6.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = task?.workspaceName?.ifBlank { ws?.name } ?: ws?.name ?: "Developer Workspace",
                    color = Desk.text,
                    fontSize = 26.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (task != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (task.isRunning) {
                            "${task.progressPct}% · ${task.passed} passed · ${task.failed} failed"
                        } else {
                            "${task.passed} passed · ${task.failed} failed · ${"%.1f".format(task.durationMs / 1000.0)}s"
                        },
                        color = statusColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (task.summary.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(task.summary, color = Desk.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                Text("CLAUDE CODE", color = Desk.warn, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)
                Spacer(Modifier.height(6.dp))
                Text(model.devProject ?: "No active sessions", color = Desk.text, fontSize = 28.sp, maxLines = 1)
                if (!model.devStatus.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(model.devStatus, color = Desk.muted, fontSize = 16.sp)
                }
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
    adaptiveContext: AdaptiveContextState? = null,
    hubLink: HubClient.Link = HubClient.Link.NotPaired,
    eventTimeline: EventTimelineState = EventTimelineState(),
    commandFeedback: String? = null,
    devState: DevHubState = DevHubState(),
    onExecuteSemanticAction: (SemanticActionItem) -> Unit = {},
    onSelectProfileOverride: (String?) -> Unit = {},
    onSelectWorkspace: (String) -> Unit = {},
    onOpenInbox: () -> Unit = {},
    touchBarLayout: TouchBarLayoutMode = TouchBarLayoutMode.STREAM_DECK,
    onTouchBarLayoutChange: (TouchBarLayoutMode) -> Unit = {},
    syncedDeckLayout: SyncedDeckLayout? = null,
    nativeTouchBarPng: ByteArray? = null,
    onNativeTouchBarTouch: (String, Float, Float) -> Unit = { _, _, _ -> },
) {
    DisposableEffect(Unit) {
        onDeckVisible(true)
        onDispose { onDeckVisible(false) }
    }
    if (adaptiveContext != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AdaptiveTouchBarView(
                context = adaptiveContext,
                link = hubLink,
                timeline = eventTimeline,
                commandFeedback = commandFeedback,
                onExecuteAction = onExecuteSemanticAction,
                onSelectProfileOverride = onSelectProfileOverride,
                onOpenNotifications = onOpenInbox,
                devState = devState,
                onSelectWorkspace = onSelectWorkspace,
                layoutMode = touchBarLayout,
                onLayoutModeChange = onTouchBarLayoutChange,
                syncedDeckLayout = syncedDeckLayout,
                nativeTouchBarPng = nativeTouchBarPng,
                onNativeTouchBarTouch = onNativeTouchBarTouch,
            )
        }
        return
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
