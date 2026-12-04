package io.github.wahdanz.deskpanel.ui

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.hub.AdminDisplay
import io.github.wahdanz.deskpanel.hub.AdminState
import io.github.wahdanz.deskpanel.hub.CatalogCard
import io.github.wahdanz.deskpanel.hub.LayoutItem
import org.json.JSONObject

/**
 * Control UI shared by RemoteScreen and HostScreen:
 *   Top: Scenes + Focus timer bar, Join requests banner
 *   Screens (live mini previews, alerts and remove).
 * Layouts and rules are edited only where the hub lives: Deck Studio on the Mac for a Remote, or
 * the Layouts / Rules tabs on a phone Host (no Mac). A Remote passes null for both editors.
 */
class ControlHubActions(
    val onSelectScene: (String?) -> Unit,
    val onStartTimer: () -> Unit,
    val onStopTimer: () -> Unit,
    val onAnswerJoin: (id: String, allow: Boolean) -> Unit,
    val onToggleAlerts: (displayId: String, on: Boolean) -> Unit,
    val onToggleRemote: ((displayId: String, on: Boolean) -> Unit)?,
    val onSaveLayout: ((displayId: String, scene: String, items: List<LayoutItem>?) -> Unit)?,
    val onRemoveDisplay: (displayId: String) -> Unit,
    val onUpdateRules: ((JSONObject.() -> Unit) -> Unit)?,
    val canRemove: (AdminDisplay) -> Boolean,
    val showAlertLedToggle: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlHubView(
    title: String,
    subtitle: String,
    state: AdminState?,
    now: Long,
    errorText: String?,
    ctl: DeskController,
    actions: ControlHubActions,
    isHost: Boolean,
    onOpenDesk: (() -> Unit)?,
    onOpenApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var activeTab by remember { mutableStateOf("displays") }
    var editDisplayId by remember { mutableStateOf<String?>(null) }
    var editScene by remember { mutableStateOf("coding") }
    val settings by ctl.settings.collectAsState()
    val ledStatus by ctl.hub.led.status.collectAsState()

    Column(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = 860.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Desk.text)
                        val sc = state?.scenes?.firstOrNull { it.id == state.scene }
                        val badgeColor = sc?.let { Color(it.color) } ?: Desk.muted
                        Text(
                            sc?.label ?: "No scene",
                            color = badgeColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(badgeColor.copy(alpha = 0.16f))
                                .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(99.dp))
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    Text(subtitle, color = Desk.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (onOpenDesk != null) DeskButton("Desk", small = true, onClick = onOpenDesk)
                DeskButton("Apps", small = true, onClick = onOpenApps)
                DeskButton("Settings", small = true, onClick = onOpenSettings)
            }

            errorText?.let { err ->
                Text(
                    err,
                    color = Desk.now,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Desk.card)
                        .border(1.dp, Desk.now.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            if (state == null) {
                HubCard { Text("Loading desk controls…", color = Desk.muted) }
                return@Column
            }

            // Compact Scenes + Focus timer bar
            HubCard {
                state.autoReason?.let { reason ->
                    Text("Automatic: $reason", color = Desk.muted, fontSize = 12.sp)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (sc in state.scenes) {
                        val active = state.scene == sc.id
                        DeskButton(
                            text = sc.label,
                            active = active,
                            small = true,
                            onClick = { actions.onSelectScene(if (active) null else sc.id) },
                        )
                    }
                    val timer = state.timer
                    val running = timer.phase != Pomodoro.Phase.IDLE
                    val timerLabel = if (running) {
                        val remMin = (((timer.endsAt - now).coerceAtLeast(0L) + 59_999L) / 60_000L).toInt()
                        val phaseName = if (timer.phase == Pomodoro.Phase.FOCUS) "Focus" else "Break"
                        "⏹ $phaseName ${remMin}m"
                    } else {
                        "▶ Focus ${settings.focusMinutes}m"
                    }
                    DeskButton(
                        text = timerLabel,
                        active = running,
                        small = true,
                        onClick = if (running) actions.onStopTimer else actions.onStartTimer,
                    )
                }
            }

            // Pending join requests
            for (j in state.joins) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Desk.accent.copy(alpha = 0.12f))
                        .border(1.dp, Desk.accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${if (j.kind == "android") "📱" else "🖥️"} ${j.name} wants to join", color = Desk.text, fontWeight = FontWeight.SemiBold)
                        Text("Code ${j.code.take(3)} ${j.code.drop(3)}", color = Desk.muted, fontSize = 12.sp)
                    }
                    DeskButton("Allow", small = true, active = true, onClick = { actions.onAnswerJoin(j.id, true) })
                    DeskButton("Deny", small = true, onClick = { actions.onAnswerJoin(j.id, false) })
                }
            }

            // Segmented Tabs
            val totalDisplays = (if (isHost) 1 else 0) + state.displayList.size
            val saveLayout = actions.onSaveLayout
            val updateRules = actions.onUpdateRules
            if (activeTab == "layouts" && (state.displayList.isEmpty() || saveLayout == null)) activeTab = "displays"
            if (activeTab == "rules" && updateRules == null) activeTab = "displays"
            if (saveLayout == null && updateRules == null) {
                Text(
                    "Screens ($totalDisplays) · layouts and rules are edited in Deck Studio on the Mac.",
                    color = Desk.muted,
                    fontSize = 12.sp,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeskButton("Screens ($totalDisplays)", small = true, active = activeTab == "displays", onClick = { activeTab = "displays" })
                    if (saveLayout != null) {
                        DeskButton("Layouts", small = true, enabled = state.displayList.isNotEmpty(), active = activeTab == "layouts", onClick = { activeTab = "layouts" })
                    }
                    if (updateRules != null) {
                        DeskButton(
                            if (state.rules.enabled) "Rules · On" else "Rules",
                            small = true,
                            active = activeTab == "rules",
                            onClick = { activeTab = "rules" },
                        )
                    }
                }
            }

            when (activeTab) {
                "displays" -> {
                    if (isHost) {
                        // LED Panel card + Host dashboard switch
                        HubCard {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(if (ledStatus.online) Desk.ok else Desk.off))
                                Text("💡 LED Panel", color = Desk.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text(ledStatus.summary, color = Desk.muted, fontSize = 12.sp)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (ledStatus.online) {
                                    DeskButton(
                                        if (ledStatus.powerOn == false) "Screen off" else "Screen on",
                                        small = true,
                                        active = ledStatus.powerOn != false,
                                        onClick = { ctl.hub.togglePower(ctl.hub.led) },
                                    )
                                    DeskButton("☀ −", small = true, onClick = { ctl.hub.changeBrightness(ctl.hub.led, -2) })
                                    DeskButton("☀ +", small = true, onClick = { ctl.hub.changeBrightness(ctl.hub.led, 2) })
                                }
                                DeskButton("Open Studio", small = true, onClick = { ctl.hub.led.openStudio() })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("This phone shows the desk too", color = Desk.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = settings.hostShowDesk,
                                    onCheckedChange = { on -> ctl.prefs.update { it.copy(hostShowDesk = on) } },
                                )
                            }
                        }
                    }

                    if (state.displayList.isEmpty()) {
                        HubCard { Text("No other screens joined yet.", color = Desk.muted, fontSize = 14.sp) }
                    }
                    for (d in state.displayList) {
                        LiveDisplayCard(
                            d = d,
                            state = state,
                            actions = actions,
                            onOpenLayout = if (saveLayout == null) null else {
                                {
                                    editDisplayId = d.id
                                    editScene = state.scene ?: "coding"
                                    activeTab = "layouts"
                                }
                            },
                        )
                    }
                }
                "layouts" -> {
                    val picked = state.displayList.firstOrNull { it.id == editDisplayId } ?: state.displayList.firstOrNull()
                    if (picked != null && saveLayout != null) {
                        editDisplayId = picked.id
                        HubLayoutTab(
                            displays = state.displayList,
                            picked = picked,
                            scenes = state.scenes.map { it.id to it.label },
                            selectedScene = editScene,
                            catalog = state.catalog,
                            onPickDisplay = { editDisplayId = it },
                            onSelectScene = { editScene = it },
                            onSaveItems = { items -> saveLayout(picked.id, editScene, items) },
                        )
                    }
                }
                "rules" -> if (updateRules != null) HubRulesTab(state, updateRules, actions.showAlertLedToggle)
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveDisplayCard(
    d: AdminDisplay,
    state: AdminState,
    actions: ControlHubActions,
    onOpenLayout: (() -> Unit)?,
) {
    val currentScene = state.scene ?: "coding"
    val sceneObj = state.scenes.firstOrNull { it.id == state.scene }
    val items = d.layouts[currentScene].orEmpty()
    val labels = remember(state.catalog) { state.catalog.associate { it.id to it.label } }
    val shownIds = remember(items) { items.map { it.card }.toSet() }
    val supported = remember(state.catalog, d.kind) { state.catalog.filter { d.kind in it.kinds } }

    HubCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (d.online) Desk.ok else Desk.off))
            Text(
                "${if (d.kind == "android") "📱" else "🖥️"} ${d.name}",
                color = Desk.text,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (d.online) (if (d.role == "remote") "Remote" else "Connected") else "Offline",
                color = Desk.muted,
                fontSize = 12.sp,
            )
        }

        // Live mini screen preview
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Desk.bg)
                .border(1.dp, Desk.border, RoundedCornerShape(10.dp))
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (items.isEmpty()) {
                Text(if (actions.onSaveLayout != null) "Screen is empty — tap a card below to show it." else "Screen is empty.", color = Desk.dim, fontSize = 11.sp, modifier = Modifier.padding(4.dp))
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (it in items) {
                        val isMode = it.card == "mode" && sceneObj != null
                        val tint = if (isMode) Color(sceneObj!!.color) else Desk.clock
                        Text(
                            if (isMode) sceneObj!!.label else (labels[it.card] ?: it.card),
                            color = tint,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isMode) tint.copy(alpha = 0.2f) else Desk.card)
                                .border(1.dp, if (isMode) tint.copy(alpha = 0.6f) else Desk.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // 1-click show / hide toggles (only where layouts are edited on this phone)
        val saveLayout = actions.onSaveLayout
        if (saveLayout != null) Text("Show or hide (${sceneObj?.label ?: "Default"}):", color = Desk.muted, fontSize = 12.sp)
        if (saveLayout != null) FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (c in supported) {
                val on = c.id in shownIds
                DeskButton(
                    text = "${if (on) "✓ " else "+ "}${c.label}",
                    small = true,
                    active = on,
                    onClick = {
                        val next = if (on) items.filterNot { it.card == c.id } else items + LayoutItem(c.id, c.w, c.h)
                        saveLayout(d.id, currentScene, next)
                    },
                )
            }
        }

        // Footer toggles & actions
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Alerts", color = Desk.muted, fontSize = 12.sp)
                Switch(checked = d.alerts, onCheckedChange = { actions.onToggleAlerts(d.id, it) })
            }
            if (actions.onToggleRemote != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Remote", color = Desk.muted, fontSize = 12.sp)
                    Switch(checked = d.role == "remote", onCheckedChange = { actions.onToggleRemote.invoke(d.id, it) })
                }
            }
            if (onOpenLayout != null) DeskButton("Resize / Order", small = true, onClick = onOpenLayout)
            if (actions.canRemove(d)) {
                DeskButton("Remove", small = true, onClick = { actions.onRemoveDisplay(d.id) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HubLayoutTab(
    displays: List<AdminDisplay>,
    picked: AdminDisplay,
    scenes: List<Pair<String, String>>,
    selectedScene: String,
    catalog: List<CatalogCard>,
    onPickDisplay: (String) -> Unit,
    onSelectScene: (String) -> Unit,
    onSaveItems: (List<LayoutItem>?) -> Unit,
) {
    val items = picked.layouts[selectedScene].orEmpty()
    val labels = remember(catalog) { catalog.associate { it.id to it.label } }
    val usedIds = remember(items) { items.map { it.card }.toSet() }
    val addable = remember(catalog, picked.kind, usedIds) { catalog.filter { picked.kind in it.kinds && it.id !in usedIds } }

    HubCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Layout · ${picked.name}", color = Desk.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            DeskButton("Reset", small = true, onClick = { onSaveItems(null) })
        }
        if (displays.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in displays) {
                    DeskButton(d.name, small = true, active = d.id == picked.id, onClick = { onPickDisplay(d.id) })
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((sid, label) in scenes) {
                DeskButton(label, small = true, active = sid == selectedScene, onClick = { onSelectScene(sid) })
            }
        }

        items.forEachIndexed { idx, item ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Desk.bg.copy(alpha = 0.55f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(labels[item.card] ?: item.card, color = Desk.text, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text("${item.w}×${item.h}", color = Desk.muted, fontSize = 12.sp)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeskButton("◀", small = true, enabled = idx > 0, onClick = {
                        val next = items.toMutableList()
                        next[idx] = next[idx - 1].also { next[idx - 1] = next[idx] }
                        onSaveItems(next)
                    })
                    DeskButton("▶", small = true, enabled = idx < items.lastIndex, onClick = {
                        val next = items.toMutableList()
                        next[idx] = next[idx + 1].also { next[idx + 1] = next[idx] }
                        onSaveItems(next)
                    })
                    DeskButton("↔−", small = true, enabled = item.w > 1, onClick = {
                        onSaveItems(items.mapIndexed { i, x -> if (i == idx) x.copy(w = (x.w - 1).coerceAtLeast(1)) else x })
                    })
                    DeskButton("↔+", small = true, enabled = item.w < 4, onClick = {
                        onSaveItems(items.mapIndexed { i, x -> if (i == idx) x.copy(w = (x.w + 1).coerceAtMost(4)) else x })
                    })
                    DeskButton("↕−", small = true, enabled = item.h > 1, onClick = {
                        onSaveItems(items.mapIndexed { i, x -> if (i == idx) x.copy(h = (x.h - 1).coerceAtLeast(1)) else x })
                    })
                    DeskButton("↕+", small = true, enabled = item.h < 3, onClick = {
                        onSaveItems(items.mapIndexed { i, x -> if (i == idx) x.copy(h = (x.h + 1).coerceAtMost(3)) else x })
                    })
                    DeskButton("✕", small = true, onClick = { onSaveItems(items.filterIndexed { i, _ -> i != idx }) })
                }
            }
        }

        if (addable.isNotEmpty()) {
            Text("Add card", color = Desk.muted, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in addable) {
                    DeskButton("+ ${c.label}", small = true, onClick = { onSaveItems(items + LayoutItem(c.id, c.w, c.h)) })
                }
            }
        }
    }
}

@Composable
private fun HubRulesTab(state: AdminState, updateRules: (JSONObject.() -> Unit) -> Unit, showAlertLedToggle: Boolean) {
    val rules = state.rules
    HubCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Automatic rules", color = Desk.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Switch(checked = rules.enabled, onCheckedChange = { on -> updateRules { put("enabled", on) } })
        }
        for (r in state.ruleList) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(r.label, color = Desk.text, fontSize = 14.sp)
                    if (r.detail.isNotBlank()) Text(r.detail, color = Desk.dim, fontSize = 12.sp)
                }
                Switch(
                    checked = rules.rules[r.id] == true,
                    enabled = rules.enabled,
                    onCheckedChange = { on -> updateRules { put("rules", JSONObject().put(r.id, on)) } },
                )
            }
        }
        if (showAlertLedToggle) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LED flashes new alerts", color = Desk.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = rules.alertLed,
                    enabled = rules.enabled,
                    onCheckedChange = { on -> updateRules { put("alertLed", on) } },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Phones buzz on new alerts", color = Desk.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = rules.alertBuzz,
                enabled = rules.enabled,
                onCheckedChange = { on -> updateRules { put("alertBuzz", on) } },
            )
        }
    }
}

@Composable
private fun HubCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Desk.card)
            .border(1.dp, Desk.border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}
