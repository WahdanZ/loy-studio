package io.github.wahdanz.deskpanel.ui

import android.content.res.Configuration
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.intelligence.AudioSourceType
import io.github.wahdanz.intelligence.CaptionLanguage
import io.github.wahdanz.intelligence.LiveCaptionsSnapshot
import io.github.wahdanz.intelligence.ModelCatalog
import io.github.wahdanz.intelligence.ModelInstallState
import io.github.wahdanz.intelligence.ModelSpec
import io.github.wahdanz.intelligence.PerformanceProfile
import io.github.wahdanz.intelligence.TranscriptPostProcessor
import io.github.wahdanz.intelligence.TranscriptionState

/**
 * LOY Intelligence — Live Captions display mode.
 * Adapts automatically between:
 * - Portrait: full scrollable transcript, partial indicator, language/model controls, privacy badge.
 * - Landscape / Desk Standby: large OLED-friendly typography with current sentence focus & minimal chrome.
 * Also hosts the on-device Model Manager & Performance Telemetry sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveCaptionsScreen(
    ctl: DeskController,
    requestMic: (() -> Unit) -> Unit,
    onClose: () -> Unit,
) {
    val snap by ctl.intelligence.snapshot.collectAsState()
    val settings by ctl.settings.collectAsState()
    val modelStates by ctl.intelligence.modelManager.states.collectAsState()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var showModels by remember { mutableStateOf(false) }

    val activeSpec = ModelCatalog.byId(settings.aiModelId) ?: ModelCatalog.whisperBase
    val isInstalled = modelStates[activeSpec.id] is ModelInstallState.Installed &&
        modelStates[ModelCatalog.SILERO_VAD_ID] is ModelInstallState.Installed

    Box(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .safeDrawingPadding(),
    ) {
        if (showModels) {
            ModelManagerPane(
                ctl = ctl,
                activeModelId = settings.aiModelId,
                activeProfile = PerformanceProfile.fromId(settings.aiProfile),
                modelStates = modelStates,
                snap = snap,
                onBack = { showModels = false },
            )
            return@Box
        }

        if (isLandscape && (snap.state == TranscriptionState.LISTENING || snap.state == TranscriptionState.PAUSED)) {
            LandscapeCaptionsView(
                snap = snap,
                activeSpec = activeSpec,
                shareEnabled = settings.aiShareToNetwork,
                onTogglePause = {
                    if (snap.state == TranscriptionState.PAUSED) ctl.resumeLiveCaptions() else ctl.pauseLiveCaptions()
                },
                onStop = ctl::stopLiveCaptions,
                onOpenModels = { showModels = true },
                onClose = onClose,
            )
        } else {
            PortraitCaptionsView(
                ctl = ctl,
                snap = snap,
                activeSpec = activeSpec,
                isInstalled = isInstalled,
                shareEnabled = settings.aiShareToNetwork,
                requestMic = requestMic,
                onOpenModels = { showModels = true },
                onClose = onClose,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortraitCaptionsView(
    ctl: DeskController,
    snap: LiveCaptionsSnapshot,
    activeSpec: ModelSpec,
    isInstalled: Boolean,
    shareEnabled: Boolean,
    requestMic: (() -> Unit) -> Unit,
    onOpenModels: () -> Unit,
    onClose: () -> Unit,
) {
    val listState = rememberLazyListState()
    val settings by ctl.settings.collectAsState()

    LaunchedEffect(snap.entries.size, snap.partialText) {
        if (snap.entries.isNotEmpty()) {
            listState.animateScrollToItem(snap.entries.size - 1)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header with explicit privacy indicator
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Live Captions", color = Desk.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val dotColor = when (snap.state) {
                        TranscriptionState.LISTENING -> Desk.danger
                        TranscriptionState.PAUSED -> Desk.warn
                        TranscriptionState.LOADING_MODEL -> Desk.accent
                        else -> Desk.ok
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                    val statusLabel = when (snap.state) {
                        TranscriptionState.LISTENING -> "On-Device · Mic Active · ${activeSpec.name}"
                        TranscriptionState.PAUSED -> "Paused · Mic Off"
                        TranscriptionState.LOADING_MODEL -> "Loading ${activeSpec.name}…"
                        TranscriptionState.ERROR -> "Error"
                        TranscriptionState.IDLE -> "100% Local · No Cloud"
                    }
                    Text(statusLabel, color = Desk.muted, fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeskButton("Models", small = true, onClick = onOpenModels)
                DeskButton("Done", small = true, onClick = onClose)
            }
        }

        // Language & network share row
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val selectedLang = CaptionLanguage.fromCode(settings.aiLanguage)
            for (lang in CaptionLanguage.entries) {
                DeskButton(
                    text = lang.label,
                    small = true,
                    active = selectedLang == lang,
                    onClick = { ctl.prefs.update { it.copy(aiLanguage = lang.code) } },
                )
            }
            DeskButton(
                text = if (shareEnabled) "LAN Sync: On" else "LAN Sync: Off",
                small = true,
                active = shareEnabled,
                onClick = { ctl.prefs.update { it.copy(aiShareToNetwork = !it.aiShareToNetwork) } },
            )
            if (ctl.intelligence.hasBluetoothMic()) {
                val bt = settings.aiAudioSource == AudioSourceType.BLUETOOTH_MIC.id
                DeskButton(
                    text = if (bt) "BT Mic: On" else "BT Mic: Off",
                    small = true,
                    active = bt,
                    onClick = {
                        ctl.prefs.update {
                            it.copy(aiAudioSource = if (bt) AudioSourceType.BUILTIN_MIC.id else AudioSourceType.BLUETOOTH_MIC.id)
                        }
                    },
                )
            }
        }

        if (snap.error != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Desk.danger.copy(alpha = 0.14f))
                    .border(1.dp, Desk.danger.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(snap.error ?: "", color = Desk.danger, fontSize = 13.sp)
            }
        }

        if (snap.resource?.advisory != null) {
            Text(snap.resource?.advisory ?: "", color = Desk.warn, fontSize = 12.sp)
        }

        // Transcript viewport
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(Desk.corner))
                .background(Desk.card)
                .border(1.dp, Desk.border, RoundedCornerShape(Desk.corner))
                .padding(14.dp),
        ) {
            if (!isInstalled && snap.entries.isEmpty()) {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("No local AI model installed yet", color = Desk.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Download ${activeSpec.name} (~${activeSpec.totalSizeMb} MB) once to transcribe English, German, and Arabic completely offline.",
                        color = Desk.muted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    DeskButton("Open Model Manager", active = true, onClick = onOpenModels)
                }
            } else if (snap.entries.isEmpty() && snap.partialText.isEmpty()) {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        when (snap.state) {
                            TranscriptionState.LISTENING -> "Listening locally… speak in English, German, or Arabic."
                            TranscriptionState.LOADING_MODEL -> "Loading on-device Whisper model…"
                            else -> "Tap Start to begin offline live captions."
                        },
                        color = Desk.muted,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(snap.entries, key = { it.sequence }) { item ->
                        val dir = if (TranscriptPostProcessor.isRtlText(item.text)) LayoutDirection.Rtl else LayoutDirection.Ltr
                        CompositionLocalProvider(LocalLayoutDirection provides dir) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(item.text, color = Desk.text, fontSize = 17.sp, lineHeight = 24.sp)
                                if (item.language.isNotEmpty() || item.rtf > 0f) {
                                    Text(
                                        "${item.language.uppercase()} · ${item.inferenceMs}ms · RTF ${"%.2f".format(item.rtf)}",
                                        color = Desk.dim,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                    if (snap.partialText.isNotEmpty()) {
                        item(key = "partial") {
                            val dir = if (TranscriptPostProcessor.isRtlText(snap.partialText)) LayoutDirection.Rtl else LayoutDirection.Ltr
                            CompositionLocalProvider(LocalLayoutDirection provides dir) {
                                Text(
                                    text = snap.partialText + " …",
                                    color = Desk.accent,
                                    fontSize = 17.sp,
                                    lineHeight = 24.sp,
                                    fontStyle = FontStyle.Italic,
                                    modifier = Modifier.fillMaxWidth().animateContentSize(),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Audio activity bar + telemetry strip
        if (snap.state == TranscriptionState.LISTENING || snap.lastInferenceMs > 0L) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (snap.state == TranscriptionState.LISTENING) {
                    LinearProgressIndicator(
                        progress = { (snap.audioLevel * 4.5f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = if (snap.isSpeechActive) Desk.ok else Desk.accent,
                        trackColor = Desk.border,
                    )
                }
                val res = snap.resource
                Text(
                    "Backend: ${snap.activeBackend.id.uppercase()} · Load: ${snap.modelLoadMs}ms · " +
                        "RTF: ${"%.2f".format(snap.lastRtf)} · RAM: ${res?.pssRamMb ?: 0} MB · Thermal: ${res?.thermalLabel ?: "ok"}",
                    color = Desk.dim,
                    fontSize = 11.sp,
                )
            }
        }

        // Bottom controls
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (snap.state) {
                TranscriptionState.LISTENING -> {
                    DeskButton("Pause", onClick = ctl::pauseLiveCaptions)
                    DeskButton("Stop", active = true, onClick = ctl::stopLiveCaptions)
                }
                TranscriptionState.PAUSED -> {
                    DeskButton("Resume", active = true, onClick = ctl::resumeLiveCaptions)
                    DeskButton("Stop", onClick = ctl::stopLiveCaptions)
                }
                TranscriptionState.LOADING_MODEL -> {
                    DeskButton("Cancel", onClick = ctl::stopLiveCaptions)
                }
                else -> {
                    DeskButton(
                        text = "Start Captions",
                        active = true,
                        onClick = { requestMic { ctl.startLiveCaptions() } },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (snap.entries.isNotEmpty()) {
                DeskButton("Clear", small = true, onClick = ctl::clearLiveCaptions)
            }
        }
    }
}

@Composable
private fun LandscapeCaptionsView(
    snap: LiveCaptionsSnapshot,
    activeSpec: ModelSpec,
    shareEnabled: Boolean,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onOpenModels: () -> Unit,
    onClose: () -> Unit,
) {
    val primaryText = snap.partialText.ifEmpty {
        snap.entries.lastOrNull()?.text ?: if (snap.state == TranscriptionState.PAUSED) "Captions paused" else "Listening on-device…"
    }
    val isPartial = snap.partialText.isNotEmpty()
    val previousLines = if (isPartial) snap.entries.takeLast(2) else snap.entries.dropLast(1).takeLast(2)
    val primaryDir = if (TranscriptPostProcessor.isRtlText(primaryText)) LayoutDirection.Rtl else LayoutDirection.Ltr

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Minimal top status strip
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (snap.state == TranscriptionState.PAUSED) Desk.warn else Desk.danger),
                )
                Text(
                    "ON-DEVICE · ${activeSpec.name.uppercase()}" +
                        (if (shareEnabled) " · LAN SYNC" else "") +
                        (if (snap.lastRtf > 0f) " · RTF ${"%.2f".format(snap.lastRtf)}" else ""),
                    color = Desk.dim,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeskButton(if (snap.state == TranscriptionState.PAUSED) "Resume" else "Pause", small = true, onClick = onTogglePause)
                DeskButton("Stop", small = true, onClick = onStop)
                DeskButton("Models", small = true, onClick = onOpenModels)
                DeskButton("Exit", small = true, onClick = onClose)
            }
        }

        // Hero OLED caption area
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            for (prev in previousLines) {
                val dir = if (TranscriptPostProcessor.isRtlText(prev.text)) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides dir) {
                    Text(
                        text = prev.text,
                        color = Desk.muted.copy(alpha = 0.55f),
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides primaryDir) {
                Text(
                    text = if (isPartial) "$primaryText …" else primaryText,
                    color = if (isPartial) Desk.text.copy(alpha = 0.85f) else Desk.text,
                    fontSize = 32.sp,
                    lineHeight = 42.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = if (isPartial) FontStyle.Italic else FontStyle.Normal,
                    modifier = Modifier.fillMaxWidth().animateContentSize(),
                )
            }
        }

        // Subtle voice activity indicator bar
        LinearProgressIndicator(
            progress = { if (snap.state == TranscriptionState.LISTENING) (snap.audioLevel * 4.5f).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = if (snap.isSpeechActive) Desk.ok else Desk.dim,
            trackColor = Desk.border.copy(alpha = 0.4f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelManagerPane(
    ctl: DeskController,
    activeModelId: String,
    activeProfile: PerformanceProfile,
    modelStates: Map<String, ModelInstallState>,
    snap: LiveCaptionsSnapshot,
    onBack: () -> Unit,
) {
    val caps = ctl.deviceCapabilities
    val totalInstalledMb = ctl.intelligence.modelManager.totalInstalledBytes() / 1_048_576L
    val freeMb = (ctl.intelligence.modelManager.availableBytes() / 1_048_576L).coerceAtLeast(0L)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("LOY Intelligence Models", color = Desk.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${caps.model} (${caps.socModel}) · ${caps.totalRamMb} MB RAM · $totalInstalledMb MB used · ${freeMb / 1024} GB free",
                    color = Desk.muted,
                    fontSize = 12.sp,
                )
            }
            DeskButton("Back", small = true, onClick = onBack)
        }

        // Performance profile selector
        Text("Performance Profile", color = Desk.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (prof in PerformanceProfile.entries) {
                DeskButton(
                    text = prof.label,
                    small = true,
                    active = activeProfile == prof,
                    onClick = { ctl.prefs.update { it.copy(aiProfile = prof.id) } },
                )
            }
        }
        Text(activeProfile.description, color = Desk.dim, fontSize = 12.sp)

        // Model cards
        for (spec in ModelCatalog.asrModels) {
            val st = modelStates[spec.id] ?: ModelInstallState.NotInstalled
            val selected = activeModelId == spec.id
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Desk.corner))
                    .background(Desk.card)
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) Desk.accent else Desk.border,
                        shape = RoundedCornerShape(Desk.corner),
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(spec.name, color = Desk.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("${spec.totalSizeMb} MB · ~${spec.estimatedRamMb} MB RAM", color = Desk.muted, fontSize = 12.sp)
                }
                Text(spec.description, color = Desk.muted, fontSize = 13.sp)
                Text("${spec.languagesSummary} · License: ${spec.license}", color = Desk.dim, fontSize = 11.sp)

                when (st) {
                    is ModelInstallState.Downloading -> {
                        LinearProgressIndicator(
                            progress = { st.progress },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = Desk.accent,
                            trackColor = Desk.border,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "Downloading ${st.currentFile} (${(st.progress * 100).toInt()}%)",
                                color = Desk.accent,
                                fontSize = 12.sp,
                            )
                            DeskButton("Cancel", small = true, onClick = ctl::cancelAiModelDownload)
                        }
                    }
                    is ModelInstallState.Verifying -> {
                        Text("Verifying SHA-256 checksum…", color = Desk.accent, fontSize = 12.sp)
                    }
                    is ModelInstallState.Installed -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DeskButton(
                                text = if (selected) "Selected" else "Use Model",
                                small = true,
                                active = selected,
                                onClick = { ctl.prefs.update { it.copy(aiModelId = spec.id) } },
                            )
                            DeskButton("Delete", small = true, onClick = { ctl.deleteAiModel(spec.id) })
                        }
                    }
                    is ModelInstallState.Failed -> {
                        Text(st.message, color = Desk.danger, fontSize = 12.sp)
                        DeskButton("Retry Download", small = true, active = true, onClick = { ctl.downloadAiModel(spec) })
                    }
                    ModelInstallState.NotInstalled -> {
                        DeskButton("Download (~${spec.totalSizeMb} MB)", small = true, active = true, onClick = { ctl.downloadAiModel(spec) })
                    }
                }
            }
        }

        // Hardware capabilities note
        Text(
            "Backends detected: ${caps.availableBackends.joinToString { it.label }} · " +
                "Hexagon FastRPC: ${if (caps.hasHexagonFastRpc) "present" else "absent"} · " +
                "QNN HTP libs: ${if (caps.hasQnnRuntimeLibs) "present" else "not bundled (CPU baseline active)"}",
            color = Desk.dim,
            fontSize = 11.sp,
        )
    }
}
