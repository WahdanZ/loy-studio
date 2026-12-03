package io.github.wahdanz.deskpanel.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.hub.AdaptiveContextState
import io.github.wahdanz.deskpanel.hub.AdaptiveTouchGuard
import io.github.wahdanz.deskpanel.hub.DevHubState
import io.github.wahdanz.deskpanel.hub.EventTimelineState
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.SemanticActionItem
import io.github.wahdanz.deskpanel.hub.SyncedDeckLayout
import io.github.wahdanz.deskpanel.standby.TouchBarLayoutMode

/**
 * Adaptive Touch Bar 2.0 (P4 / ADR-003).
 *
 * Clear 6-zone separation:
 * 1. Application Context Header (app name, auto/manual badge, layout mode switcher, Inbox pill)
 * 2. Profile Override Rail (Auto + explicit profiles)
 * 3. Task Feedback Strip (trusted developer workspace + live progress bar)
 * 4. Contextual Action Area (fixed-column Stream Deck grid or Compact Touch Bar rail — stable slots)
 * 5. Persistent User-Pinned Actions
 * 6. System Controls & Honest Disabled/Command Feedback
 *
 * Never fabricates Run/Debug/Hot Reload implementations; shows clear disabled reasons.
 */
@Composable
fun AdaptiveTouchBarView(
    context: AdaptiveContextState?,
    link: HubClient.Link,
    timeline: EventTimelineState,
    commandFeedback: String?,
    onExecuteAction: (SemanticActionItem) -> Unit,
    onSelectProfileOverride: (String?) -> Unit,
    onOpenNotifications: () -> Unit,
    devState: DevHubState = DevHubState(),
    onSelectWorkspace: (String) -> Unit = {},
    layoutMode: TouchBarLayoutMode = TouchBarLayoutMode.STREAM_DECK,
    onLayoutModeChange: (TouchBarLayoutMode) -> Unit = {},
    syncedDeckLayout: SyncedDeckLayout? = null,
    nativeTouchBarPng: ByteArray? = null,
    onNativeTouchBarTouch: (String, Float, Float) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    var disabledNotice by remember { mutableStateOf<String?>(null) }
    val syncedProfile = remember(syncedDeckLayout, context?.bundleId, context?.profileId) {
        syncedDeckLayout?.resolveProfile(context?.bundleId, context?.profileId)
    }
    val effectiveLayoutMode = syncedProfile?.layoutMode ?: layoutMode

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val viewport = LoyViewport.resolve(maxWidth, maxHeight)
        val gridCols = if (effectiveLayoutMode == TouchBarLayoutMode.TOUCH_BAR) 1 else viewport.gridColumns

        LoySurfaceCard(modifier = Modifier.fillMaxWidth(), padding = 14.dp) {
            // Connection status banner when not connected
            if (link !is HubClient.Link.Connected) {
                val statusText = when (link) {
                    is HubClient.Link.Connecting -> "Reconnecting to Mac hub…"
                    is HubClient.Link.Offline -> "Offline · ${link.reason}"
                    is HubClient.Link.Revoked -> "Device revoked · Re-pair in Settings"
                    else -> "Mac hub not connected"
                }
                LoyStatusPill(label = statusText, color = Desk.warn)
                Spacer(Modifier.height(10.dp))
            }

            // EXPERIMENTAL: Live Native macOS Apple Touch Bar Strip (cohesive Track 01 bezel + proportional height)
            val nativeBmp = remember(nativeTouchBarPng) {
                nativeTouchBarPng?.let { bytes ->
                    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                }
            }
            var selectedMode by remember { mutableStateOf("hybrid") }
            val effectiveMode = if (nativeBmp == null) "semantic" else selectedMode

            if (nativeBmp != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LoySectionKicker("Native macOS Touch Bar", color = Desk.ok)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for ((modeId, modeLabel) in listOf("semantic" to "Semantic", "hybrid" to "Hybrid", "native" to "Native")) {
                            LoyStatusPill(
                                label = modeLabel,
                                color = if (effectiveMode == modeId) Desk.accent else Desk.muted,
                                onClick = { selectedMode = modeId },
                            )
                        }
                        if (context != null && context.accessibilityStatus != "granted") {
                            LoyStatusPill(label = "Grant Mac Accessibility", color = Desk.warn)
                        } else {
                            LoyStatusPill(label = "Live · Interactive", color = Desk.ok)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (effectiveMode != "semantic") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                            .border(1.dp, Desk.border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 4.dp, vertical = 3.dp)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    val downX = down.position.x
                                    var dragging = false
                                    // Always target vertical center (0.5f) so finger taps anywhere in the 50dp bezel
                                    // land squarely inside macOS's 30pt Touch Bar button hit targets.
                                    onNativeTouchBarTouch("down", downX / w, 0.5f)
                                    do {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull() ?: break
                                        ch.consume()
                                        if (ch.pressed) {
                                            if (!dragging && kotlin.math.abs(ch.position.x - downX) > 14f) {
                                                dragging = true
                                            }
                                            if (dragging) {
                                                onNativeTouchBarTouch("move", ch.position.x / w, 0.5f)
                                            }
                                        } else {
                                            val upX = if (dragging) ch.position.x else downX
                                            onNativeTouchBarTouch("up", upX / w, 0.5f)
                                            break
                                        }
                                    } while (true)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = nativeBmp,
                            contentDescription = "Live Native macOS Touch Bar",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                if (effectiveMode == "native") {
                    return@LoySurfaceCard
                }
            }

            if (context == null) {
                LoyEmptyState(
                    title = "Waiting for Mac context",
                    detail = "Contextual actions appear automatically when connected to LOY Studio on macOS.",
                )
                return@LoySurfaceCard
            }

            // ZONE 1: Application Context Header + Layout Switcher + Notifications Entry
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = context.appName,
                            color = Desk.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val modeColor = if (context.manualOverrideProfile != null) Desk.warn else Desk.ok
                        LoyStatusPill(
                            label = if (context.manualOverrideProfile != null) "Manual · ${context.profileId}" else "Auto · ${context.profileId}",
                            color = modeColor,
                        )
                    }
                    Text(
                        text = "Rev #${context.contextRevision}" +
                            (if (syncedDeckLayout != null && syncedDeckLayout.revision > 0) " · Deck rev #${syncedDeckLayout.revision}" else "") +
                            (if (context.accessibilityStatus != "granted") " · Accessibility: ${context.accessibilityStatus}" else ""),
                        color = Desk.muted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Layout mode cycle pill (Touch Bar / Stream Deck / Expanded)
                LoyStatusPill(
                    label = layoutMode.label,
                    color = Desk.accent,
                    onClick = {
                        val all = TouchBarLayoutMode.entries
                        val next = all[(all.indexOf(layoutMode) + 1) % all.size]
                        onLayoutModeChange(next)
                    },
                )

                // Persistent Notifications Entry Point
                LoyStatusPill(
                    label = if (timeline.activeNotifications > 0) "Inbox (${timeline.activeNotifications})" else "Inbox",
                    color = if (timeline.activeNotifications > 0) Desk.warn else Desk.muted,
                    onClick = onOpenNotifications,
                )
            }

            Spacer(Modifier.height(10.dp))

            // ZONE 2: Profile Override Rail
            val profileChoices = remember {
                listOf(
                    null to "Auto",
                    "android_studio" to "Studio",
                    "vscode" to "VS Code",
                    "browser" to "Browser",
                    "finder" to "Finder",
                    "media" to "Media",
                    "meeting" to "Meeting",
                    "generic" to "Generic",
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for ((pid, label) in profileChoices) {
                    val selected = context.manualOverrideProfile == pid
                    LoyStatusPill(
                        label = label,
                        color = if (selected) Desk.accent else Desk.muted,
                        onClick = { onSelectProfileOverride(pid) },
                    )
                }
            }

            // ZONE 3: Task Feedback Strip (stable height, zero layout jump)
            if (devState.workspaces.isNotEmpty() || devState.task != null) {
                Spacer(Modifier.height(10.dp))
                val activeWs = devState.activeWorkspace
                val task = devState.task
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LoyTokens.radiusKey))
                        .background(Desk.bg.copy(alpha = 0.65f))
                        .border(1.dp, Desk.border, RoundedCornerShape(LoyTokens.radiusKey))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val wsTitle = when {
                            activeWs != null -> "${activeWs.name}" + (if (activeWs.trusted) " · Trusted" else " · Untrusted")
                            devState.ambiguous -> "Select trusted workspace"
                            else -> "Developer Workspace"
                        }
                        Text(wsTitle, color = Desk.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (task != null) {
                            val badgeCol = when (task.status) {
                                "running", "queued" -> Desk.accent
                                "succeeded" -> Desk.ok
                                "failed", "error", "timed_out" -> Desk.danger
                                else -> Desk.warn
                            }
                            LoyStatusPill(
                                label = if (task.isRunning) "${task.progressPct}%" else task.status.uppercase(),
                                color = badgeCol,
                            )
                        }
                    }
                    if (devState.ambiguous && devState.workspaces.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            devState.workspaces.filter { it.trusted }.forEach { w ->
                                LoyStatusPill(label = w.name, color = Desk.accent, onClick = { onSelectWorkspace(w.workspaceId) })
                            }
                        }
                    }
                    if (task != null) {
                        val barColor = when (task.status) {
                            "succeeded" -> Desk.ok
                            "failed", "error", "timed_out" -> Desk.danger
                            else -> Desk.accent
                        }
                        LoyProgressBar(
                            progress = if (task.isRunning) task.progressPct / 100f else 1f,
                            color = barColor,
                        )
                        Text(
                            text = task.summary.ifBlank { "${task.passed} passed · ${task.failed} failed" },
                            color = Desk.muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // ZONE 4: Contextual Actions (fixed slot grid or compact horizontal Touch Bar, ordered by synced Deck Studio profile)
            val effectiveContextActions = remember(syncedDeckLayout, syncedProfile, context.contextActions) {
                syncedDeckLayout?.applyContextActions(syncedProfile, context.contextActions) ?: context.contextActions
            }
            if (effectiveContextActions.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                LoySectionKicker("Contextual Actions")
                Spacer(Modifier.height(6.dp))
                StableActionSection(
                    actions = effectiveContextActions,
                    layoutMode = effectiveLayoutMode,
                    columns = gridCols,
                    accentFor = { act ->
                        when (act.category) {
                            "developer" -> Desk.ok
                            "meeting" -> Desk.danger
                            "accessibility" -> Desk.warn
                            else -> Desk.accent
                        }
                    },
                    onTap = { act ->
                        if (!act.available) {
                            disabledNotice = honestDisabledReason(act)
                        } else if (AdaptiveTouchGuard.canExecute(act, context)) {
                            disabledNotice = null
                            onExecuteAction(act)
                        } else {
                            disabledNotice = "App context just changed — tap again to confirm"
                        }
                    },
                )
            }

            // ZONE 5: Persistent User-Pinned Actions (overlays synced profile pinned slots onto authorized actions)
            val effectivePinnedActions = remember(syncedDeckLayout, syncedProfile, context.contextActions, context.pinnedActions, context.systemActions) {
                syncedDeckLayout?.applyPinnedActions(syncedProfile, context.contextActions, context.pinnedActions, context.systemActions)
                    ?: context.pinnedActions
            }
            if (effectivePinnedActions.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                LoySectionKicker("Pinned")
                Spacer(Modifier.height(6.dp))
                StableActionSection(
                    actions = effectivePinnedActions,
                    layoutMode = TouchBarLayoutMode.TOUCH_BAR,
                    columns = gridCols,
                    accentFor = { Desk.ok },
                    onTap = { act ->
                        if (act.available) {
                            disabledNotice = null
                            onExecuteAction(act)
                        } else {
                            disabledNotice = honestDisabledReason(act)
                        }
                    },
                )
            }

            // ZONE 6: System Controls
            if (context.systemActions.isNotEmpty() && layoutMode != TouchBarLayoutMode.TOUCH_BAR) {
                Spacer(Modifier.height(12.dp))
                LoySectionKicker("System Controls")
                Spacer(Modifier.height(6.dp))
                StableActionSection(
                    actions = context.systemActions,
                    layoutMode = layoutMode,
                    columns = gridCols,
                    accentFor = { Desk.accent },
                    onTap = { act ->
                        if (act.available) {
                            disabledNotice = null
                            onExecuteAction(act)
                        } else {
                            disabledNotice = honestDisabledReason(act)
                        }
                    },
                )
            }

            // Honest Command Feedback / Disabled Explanation
            val notice = disabledNotice ?: commandFeedback
            if (!notice.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = notice,
                    color = if (disabledNotice != null) Desk.warn else Desk.ok,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LoyTokens.radiusChip))
                        .background(Desk.bg.copy(alpha = 0.7f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun StableActionSection(
    actions: List<SemanticActionItem>,
    layoutMode: TouchBarLayoutMode,
    columns: Int,
    accentFor: (SemanticActionItem) -> Color,
    onTap: (SemanticActionItem) -> Unit,
) {
    if (layoutMode == TouchBarLayoutMode.TOUCH_BAR) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (act in actions) {
                key("${act.provider}:${act.actionId}") {
                    LoyActionKey(
                        label = act.label,
                        subtitle = if (!act.available) honestShortTag(act) else null,
                        accent = accentFor(act),
                        enabled = act.available,
                        onClick = { onTap(act) },
                        modifier = Modifier.width(128.dp),
                    )
                }
            }
        }
    } else {
        val rows = actions.chunked(columns.coerceAtLeast(1))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { act ->
                        key("${act.provider}:${act.actionId}") {
                            LoyActionKey(
                                label = act.label,
                                subtitle = if (!act.available) honestShortTag(act) else act.category.replaceFirstChar { it.uppercase() },
                                accent = accentFor(act),
                                enabled = act.available,
                                onClick = { onTap(act) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    // Pad incomplete last row with invisible spacers so slot positions never shift
                    repeat((columns - rowItems.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

internal fun honestShortTag(act: SemanticActionItem): String = when {
    act.requiredPermission == "accessibility" -> "Needs Accessibility"
    act.maturity == "future" -> "Not supported yet"
    !act.requiredPermission.isNullOrBlank() -> "Needs ${act.requiredPermission}"
    else -> "Unavailable"
}

internal fun honestDisabledReason(act: SemanticActionItem): String =
    act.disabledReason?.takeIf { it.isNotBlank() } ?: when {
        act.requiredPermission == "accessibility" -> "${act.label} requires macOS Accessibility permission."
        act.maturity == "future" -> "${act.label} is not yet supported for this application."
        else -> "${act.label} is currently unavailable."
    }
