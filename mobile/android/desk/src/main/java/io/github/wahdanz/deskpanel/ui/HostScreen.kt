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
import androidx.compose.ui.text.font.FontWeight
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
 * Host control screen when role = Host: drives HostDesk directly on this phone.
 * Reuses the Remote screen's sections (Now, Join requests, Displays, Layout, Rules),
 * plus the join link, Remote role switch per display, and "This phone shows the desk too".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HostScreen(
    ctl: DeskController,
    onOpenDesk: (() -> Unit)?,
    onOpenApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by ctl.hostDesk.state.collectAsState()
    val settings by ctl.settings.collectAsState()
    val hostUrl by ctl.hostUrl.collectAsState()
    val hostError by ctl.hostError.collectAsState()
    val now by ctl.now.collectAsState()

    var editingDisplayId by remember { mutableStateOf<String?>(null) }
    var editingScene by remember { mutableStateOf("coding") }
    val editingDisplay = state.displayList.firstOrNull { it.id == editingDisplayId }

    Column(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Top bar
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("LOY Desk · Host", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Desk.text)
                    Text(hostUrl ?: "Waiting for Wi-Fi…", color = Desk.muted, fontSize = 13.sp)
                }
                if (onOpenDesk != null) DeskButton("Desk", small = true, onClick = onOpenDesk)
                DeskButton("Apps", small = true, onClick = onOpenApps)
                DeskButton("Settings", small = true, onClick = onOpenSettings)
            }

            hostError?.let { err ->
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

            // Host info & dashboard toggle
            HostSection("This phone") {
                if (hostUrl != null) {
                    Text("Open $hostUrl in a browser, or connect another phone on this Wi-Fi.", color = Desk.muted, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("This phone shows the desk too", color = Desk.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = settings.hostShowDesk,
                        onCheckedChange = { on -> ctl.prefs.update { it.copy(hostShowDesk = on) } },
                    )
                }
            }

            // 1. Now
            HostNowSection(state, now, ctl)

            // 2. Join requests
            if (state.joins.isNotEmpty()) {
                HostSection("Join requests") {
                    for (j in state.joins) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(j.name, color = Desk.text, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${if (j.kind == "android") "Phone" else "Browser"} · Code ${j.code.take(3)} ${j.code.drop(3)}",
                                    color = Desk.muted,
                                    fontSize = 13.sp,
                                )
                            }
                            DeskButton("Allow", small = true, active = true, onClick = { ctl.hostAnswerJoin(j.id, true) })
                            DeskButton("Deny", small = true, onClick = { ctl.hostAnswerJoin(j.id, false) })
                        }
                    }
                }
            }

            // 3. Displays
            HostSection("Displays") {
                if (state.displayList.isEmpty()) {
                    Text("No other screens joined yet.", color = Desk.muted, fontSize = 14.sp)
                }
                for (d in state.displayList) {
                    HostDisplayRow(
                        d = d,
                        editing = editingDisplayId == d.id,
                        onToggleAlerts = { on -> ctl.hostSetAlerts(d.id, on) },
                        onToggleRemote = { on -> ctl.hostSetRole(d.id, if (on) "remote" else "display") },
                        onOpenLayout = {
                            if (editingDisplayId == d.id) {
                                editingDisplayId = null
                            } else {
                                editingDisplayId = d.id
                                editingScene = state.scene ?: state.scenes.firstOrNull()?.id ?: "coding"
                            }
                        },
                        onRemove = { ctl.hostRemoveDisplay(d.id) },
                    )
                }
            }

            // 4. Layout editor
            if (editingDisplay != null) {
                HostLayoutEditorSection(
                    display = editingDisplay,
                    scenes = state.scenes.map { it.id to it.label },
                    selectedScene = editingScene,
                    catalog = state.catalog,
                    onSelectScene = { editingScene = it },
                    onSaveItems = { items -> ctl.hostSetLayout(editingDisplay.id, editingScene, items) },
                    onClose = { editingDisplayId = null },
                )
            }

            // 5. Rules
            HostRulesSection(state, ctl)

            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostNowSection(state: AdminState, now: Long, ctl: DeskController) {
    val activeScene = state.scenes.firstOrNull { it.id == state.scene }
    HostSection("Now") {
        Text(
            activeScene?.label ?: "No scene",
            color = Desk.text,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )
        state.autoReason?.let { reason ->
            Text("Automatic: $reason", color = Desk.muted, fontSize = 13.sp)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (sc in state.scenes) {
                val active = state.scene == sc.id
                DeskButton(
                    text = sc.label,
                    active = active,
                    small = true,
                    onClick = { ctl.hostSetScene(if (active) null else sc.id) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val timer = state.timer
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val running = timer.phase != Pomodoro.Phase.IDLE
            val label = if (running) {
                val remSec = ((timer.endsAt - now).coerceAtLeast(0L) / 1000L).toInt()
                val m = remSec / 60
                val s = remSec % 60
                val phaseName = if (timer.phase == Pomodoro.Phase.FOCUS) "Focus" else "Break"
                "$phaseName · %d:%02d".format(m, s)
            } else {
                "Focus timer off"
            }
            Text(label, color = Desk.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (running) {
                DeskButton("Stop timer", small = true, onClick = ctl::hostStopTimer)
            } else {
                DeskButton("Start focus", small = true, onClick = ctl::hostStartTimer)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostDisplayRow(
    d: AdminDisplay,
    editing: Boolean,
    onToggleAlerts: (Boolean) -> Unit,
    onToggleRemote: (Boolean) -> Unit,
    onOpenLayout: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Desk.bg.copy(alpha = 0.45f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (d.online) Desk.ok else Desk.off),
            )
            Column(Modifier.weight(1f)) {
                Text(d.name, color = Desk.text, fontWeight = FontWeight.SemiBold)
                val kindLabel = if (d.kind == "android") "Phone" else "Browser"
                val roleLabel = if (d.role == "remote") " · Remote" else ""
                Text("$kindLabel$roleLabel", color = Desk.muted, fontSize = 12.sp)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Alerts", color = Desk.muted, fontSize = 12.sp)
                Switch(checked = d.alerts, onCheckedChange = onToggleAlerts)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Remote", color = Desk.muted, fontSize = 12.sp)
                Switch(checked = d.role == "remote", onCheckedChange = onToggleRemote)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeskButton(if (editing) "Close layout" else "Layout", small = true, active = editing, onClick = onOpenLayout)
            DeskButton("Remove", small = true, onClick = onRemove)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostLayoutEditorSection(
    display: AdminDisplay,
    scenes: List<Pair<String, String>>,
    selectedScene: String,
    catalog: List<CatalogCard>,
    onSelectScene: (String) -> Unit,
    onSaveItems: (List<LayoutItem>?) -> Unit,
    onClose: () -> Unit,
) {
    val items = display.layouts[selectedScene].orEmpty()
    val labels = remember(catalog) { catalog.associate { it.id to it.label } }
    val usedIds = remember(items) { items.map { it.card }.toSet() }
    val addable = remember(catalog, display.kind, usedIds) {
        catalog.filter { display.kind in it.kinds && it.id !in usedIds }
    }

    HostSection("Layout · ${display.name}") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Scene", color = Desk.muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeskButton("Reset", small = true, onClick = { onSaveItems(null) })
                DeskButton("Close", small = true, onClick = onClose)
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for ((sid, label) in scenes) {
                DeskButton(label, small = true, active = sid == selectedScene, onClick = { onSelectScene(sid) })
            }
        }

        items.forEachIndexed { idx, item ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Desk.bg.copy(alpha = 0.45f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(labels[item.card] ?: item.card, color = Desk.text, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text("${item.w}×${item.h}", color = Desk.muted, fontSize = 12.sp)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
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
                    DeskButton("✕", small = true, onClick = {
                        onSaveItems(items.filterIndexed { i, _ -> i != idx })
                    })
                }
            }
        }

        if (addable.isNotEmpty()) {
            Text("Add card", color = Desk.muted, fontSize = 13.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (c in addable) {
                    DeskButton("+ ${c.label}", small = true, onClick = {
                        onSaveItems(items + LayoutItem(c.id, c.w, c.h))
                    })
                }
            }
        }
    }
}

@Composable
private fun HostRulesSection(state: AdminState, ctl: DeskController) {
    val rules = state.rules
    HostSection("Rules") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Automatic rules", color = Desk.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Switch(
                checked = rules.enabled,
                onCheckedChange = { on -> ctl.hostUpdateRules { put("enabled", on) } },
            )
        }
        for (r in state.ruleList) {
            val checked = rules.rules[r.id] == true
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(r.label, color = Desk.text, fontSize = 14.sp)
                    if (r.detail.isNotBlank()) {
                        Text(r.detail, color = Desk.dim, fontSize = 12.sp)
                    }
                }
                Switch(
                    checked = checked,
                    enabled = rules.enabled,
                    onCheckedChange = { on -> ctl.hostUpdateRules { put("rules", JSONObject().put(r.id, on)) } },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Phones buzz on new alerts", color = Desk.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = rules.alertBuzz,
                enabled = rules.enabled,
                onCheckedChange = { on -> ctl.hostUpdateRules { put("alertBuzz", on) } },
            )
        }
    }
}

@Composable
private fun HostSection(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Desk.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = Desk.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}
