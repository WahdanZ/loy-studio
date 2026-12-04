package io.github.wahdanz.deskpanel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.wahdanz.deskpanel.DeskController
import kotlinx.coroutines.delay

/** Remote control screen when role = Remote and the Mac granted remote rights. */
@Composable
fun RemoteScreen(
    ctl: DeskController,
    onOpenApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val admin by ctl.adminState.collectAsState()
    val hubDesk by ctl.hubDesk.collectAsState()
    val now by ctl.now.collectAsState()
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        ctl.adminError.collect { msg ->
            errorText = msg
            delay(5_000)
            if (errorText == msg) errorText = null
        }
    }

    val actions = remember(ctl) {
        ControlHubActions(
            onSelectScene = ctl::chooseScene,
            onStartTimer = ctl::startPomodoro,
            onStopTimer = ctl::stopPomodoro,
            onAnswerJoin = ctl::adminJoin,
            onToggleAlerts = ctl::adminAlerts,
            onToggleRemote = null,
            onSaveLayout = null, // Deck Studio on the Mac is the only layout editor
            onRemoveDisplay = ctl::adminRemove,
            onUpdateRules = null, // rules are edited on the Mac (Automations)
            canRemove = { it.role != "remote" },
            showAlertLedToggle = true,
        )
    }

    ControlHubView(
        title = "LOY Desk · Remote",
        subtitle = admin?.hub ?: hubDesk?.hub ?: "Mac",
        state = admin,
        now = now,
        errorText = errorText,
        ctl = ctl,
        actions = actions,
        isHost = false,
        onOpenDesk = null,
        onOpenApps = onOpenApps,
        onOpenSettings = onOpenSettings,
    )
}
