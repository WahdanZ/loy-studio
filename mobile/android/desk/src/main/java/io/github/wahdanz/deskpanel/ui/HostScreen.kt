package io.github.wahdanz.deskpanel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.wahdanz.deskpanel.DeskController

/** Host control screen when role = Host: drives HostDesk directly on this phone. */
@Composable
fun HostScreen(
    ctl: DeskController,
    onOpenDesk: (() -> Unit)?,
    onOpenApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by ctl.hostDesk.state.collectAsState()
    val hostUrl by ctl.hostUrl.collectAsState()
    val hostError by ctl.hostError.collectAsState()
    val now by ctl.now.collectAsState()

    val actions = remember(ctl) {
        ControlHubActions(
            onSelectScene = ctl::hostSetScene,
            onStartTimer = ctl::hostStartTimer,
            onStopTimer = ctl::hostStopTimer,
            onAnswerJoin = ctl::hostAnswerJoin,
            onToggleAlerts = ctl::hostSetAlerts,
            onToggleRemote = { id, on -> ctl.hostSetRole(id, if (on) "remote" else "display") },
            onSaveLayout = ctl::hostSetLayout,
            onRemoveDisplay = ctl::hostRemoveDisplay,
            onUpdateRules = ctl::hostUpdateRules,
            canRemove = { true },
            showAlertLedToggle = false,
        )
    }

    ControlHubView(
        title = "LOY Desk · Host",
        subtitle = hostUrl ?: "Waiting for Wi-Fi…",
        state = state,
        now = now,
        errorText = hostError,
        ctl = ctl,
        actions = actions,
        isHost = true,
        onOpenDesk = onOpenDesk,
        onOpenApps = onOpenApps,
        onOpenSettings = onOpenSettings,
    )
}
