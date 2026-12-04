package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.MacList
import io.github.wahdanz.deskpanel.standby.ClockStyle
import io.github.wahdanz.deskpanel.standby.DisplayRole
import io.github.wahdanz.deskpanel.standby.OrientationMode
import io.github.wahdanz.deskpanel.standby.StandByPage
import io.github.wahdanz.deskpanel.standby.StandByPages
import io.github.wahdanz.deskpanel.standby.TouchBarLayoutMode
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.update.AppUpdater
import io.github.wahdanz.deskpanel.data.AppBackup
import io.github.wahdanz.deskpanel.data.BackupIo
import kotlinx.coroutines.launch

class SettingsActions(
    val allowCalendar: () -> Unit,
    val allowMusic: () -> Unit,
    val openHomeSettings: () -> Unit,
    val isDefaultHome: () -> Boolean,
    val requestMic: (() -> Unit) -> Unit = { it() },
)

@Composable
fun SettingsScreen(ctl: DeskController, actions: SettingsActions, onClose: () -> Unit) {
    val s by ctl.settings.collectAsState()
    val events by ctl.events.collectAsState()

    Column(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Settings", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Desk.text, modifier = Modifier.weight(1f))
            DeskButton("Done", onClick = onClose)
        }

        Section("Role") {
            val hubDesk by ctl.hubDesk.collectAsState()
            RoleChoices(selected = s.role, onPick = { picked -> ctl.prefs.update { it.copy(role = picked) } })
            if (s.role == "remote") {
                val phoneName = hubDesk?.you?.name?.ifBlank { null } ?: s.deviceName
                if (hubDesk == null) {
                    Hint("Connect to LOY Studio on the Mac below, then tick Remote next to $phoneName.")
                } else if (hubDesk?.you?.role != "remote") {
                    Text("On the Mac, tick Remote next to $phoneName in LOY Studio › Device › Desk.", color = Desk.now, fontSize = 13.sp)
                }
            }
        }

        Section("Home screen") {
            val isHome = actions.isDefaultHome()
            Text(if (isHome) "LOY Desk is your home app." else "Make LOY Desk the home app, so the phone opens it after Home and after a restart.", color = Desk.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!isHome) DeskButton("Choose home app", onClick = actions.openHomeSettings)
                DeskButton("Open Studio", onClick = { ctl.hub.led.openStudio() })
            }
        }

        Section("LOY Studio on the Mac") {
            // Look for Macs on the Wi-Fi while this section is on screen, also when already joined.
            DisposableEffect(Unit) {
                ctl.setMacListOpen(true)
                onDispose { ctl.setMacListOpen(false) }
            }
            SecureHubConnectionContent(
                ctl = ctl,
                macPicker = { name -> MacPicker(ctl, connectedName = name) },
                legacyJoinForm = { JoinForm(ctl) },
            )
        }

        Section("Appearance & StandBy") {
            Hint("Choose a theme for this phone. Light mode never turns the physical LED panel white.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("dark" to "Dark", "light" to "Light", "red_night" to "Red Night", "adaptive" to "Adaptive").forEach { (key, lbl) ->
                    DeskButton(
                        lbl,
                        active = s.appearance == key,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(appearance = key) } },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Hint("StandBy turns landscape into a calm nightstand display.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("charging" to "While charging", "always" to "Always", "off" to "Off").forEach { (key, lbl) ->
                    DeskButton(
                        lbl,
                        active = s.standbyMode == key,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(standbyMode = key) } },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            val preset = DisplayRole.fromKey(s.displayRole)
            val shownPages = StandByPages.resolve(preset, s.standbyPages)
            val enabledPages = shownPages.map { it.id }.toSet()
            Hint(
                if (s.standbyPages.isBlank()) "StandBy pages (${preset.label} preset, tap to change):"
                else "StandBy pages (your own list, tap to toggle):",
            )
            for (rowPages in listOf(
                listOf(StandByPage.CLOCK, StandByPage.TODAY, StandByPage.TIMELINE, StandByPage.CONTROL_DECK, StandByPage.FOCUS),
                listOf(StandByPage.MUSIC, StandByPage.NOTIFICATIONS, StandByPage.PIXEL, StandByPage.DEVELOPER),
            )) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowPages.forEach { page ->
                        val on = page.id in enabledPages
                        DeskButton(page.label, active = on, small = true, onClick = {
                            val next = when {
                                on && shownPages.size > 1 -> shownPages - page
                                on -> shownPages
                                else -> shownPages + page
                            }
                            val csv = if (next == preset.defaultPages) "" else StandByPages.csv(next)
                            ctl.prefs.update { it.copy(standbyPages = csv) }
                        })
                    }
                }
            }
            if (s.standbyPages.isNotBlank()) {
                DeskButton("Use the ${preset.label} pages", small = true, onClick = {
                    ctl.prefs.update { it.copy(standbyPages = "") }
                })
            }
        }

        Section("Clock and pages") {
            Toggle("Pixel look — LED-style screen", s.pixelLook) { v -> ctl.prefs.update { it.copy(pixelLook = v) } }
            Toggle("12-hour clock", s.hour12) { v -> ctl.prefs.update { it.copy(hour12 = v) } }
            Toggle("Volume keys switch pages", s.volumeKeysPages) { v -> ctl.prefs.update { it.copy(volumeKeysPages = v) } }
            Hint("Swipe left and right for the Home, Focus and Mac pages, then Apps.")
            val layout by ctl.layout.collectAsState()
            if (layout != null) {
                Text("The Mac chooses which cards this phone shows.", color = Desk.muted)
                DeskButton("Use this phone's own layout", small = true, onClick = { ctl.resetLayout() })
            }
        }

        Section("Focus timer") {
            var focus by remember(s.focusMinutes) { mutableStateOf(s.focusMinutes.toString()) }
            var pause by remember(s.breakMinutes) { mutableStateOf(s.breakMinutes.toString()) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(focus, { focus = it.filter(Char::isDigit).take(3) }, label = { Text("Focus min") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(pause, { pause = it.filter(Char::isDigit).take(2) }, label = { Text("Break min") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                DeskButton("Save", enabled = (focus.toIntOrNull() ?: 0) > 0 && (pause.toIntOrNull() ?: 0) > 0, onClick = {
                    ctl.prefs.update { it.copy(focusMinutes = focus.toInt(), breakMinutes = pause.toInt()) }
                })
            }
        }

        Section("Music") {
            if (ctl.music.hasAccess()) Text("Music info is on.", color = Desk.muted)
            else {
                Text("Allow Desk Panel under Notification access to show what plays on this phone. It reads only what is playing.", color = Desk.muted)
                DeskButton("Allow music info", onClick = actions.allowMusic)
            }
        }

        Section("Weather") {
            var city by remember(s.city) { mutableStateOf(s.city) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(city, { city = it.take(60) }, label = { Text("City") }, placeholder = { Text("e.g. Amsterdam") }, singleLine = true, modifier = Modifier.weight(1f))
                DeskButton("Save", onClick = { ctl.prefs.update { it.copy(city = city) } })
            }
            Hint("Weather comes from Open-Meteo. Only the city name is sent. Leave empty for no weather.")
        }

        Section("Meetings") {
            if (events == null) {
                Text("Desk Panel needs calendar access to show your next meeting.", color = Desk.muted)
                DeskButton("Allow calendar", onClick = actions.allowCalendar)
            } else {
                Text("Calendar access is on.", color = Desk.muted)
            }
            Toggle("ON AIR during meetings", s.autoOnAir) { v -> ctl.prefs.update { it.copy(autoOnAir = v) } }
            Toggle("Prompt to record notes when a meeting starts", s.meetingPromptOnStart) { v ->
                ctl.prefs.update { it.copy(meetingPromptOnStart = v) }
            }
            Hint("Meetings stay on this phone. Recording only starts when you tap Record.")

            Spacer(Modifier.height(4.dp))
            Text("Summary & to-do engine", color = Desk.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in listOf("offline" to "Offline", "gemini" to "Gemini", "openai" to "OpenAI")) {
                    DeskButton(
                        text = label,
                        active = s.meetingAiProvider == id,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(meetingAiProvider = id) } },
                    )
                }
            }
            if (s.meetingAiProvider == "gemini" || s.meetingAiProvider == "openai") {
                var apiKey by remember(s.meetingAiApiKey) { mutableStateOf(s.meetingAiApiKey) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it.trim().take(256) },
                        label = { Text(if (s.meetingAiProvider == "gemini") "Gemini API key" else "OpenAI API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                    )
                    DeskButton("Save", onClick = { ctl.prefs.update { it.copy(meetingAiApiKey = apiKey) } })
                }
                Hint(
                    "Summaries send the transcript and your notes to " +
                        (if (s.meetingAiProvider == "gemini") "Google" else "OpenAI") +
                        ". The meeting title stays on this phone. The key is stored only on this phone. " +
                        "Without a connection, LOY Desk makes the summary on the phone.",
                )
            } else {
                Hint("Runs 100% on-device with no API key. Switch to Gemini or OpenAI anytime for AI summaries.")
            }

            var speechLang by remember(s.meetingSpeechLang) { mutableStateOf(s.meetingSpeechLang) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = speechLang,
                    onValueChange = { speechLang = it.trim().take(20) },
                    label = { Text("Speech language (optional)") },
                    placeholder = { Text("e.g. en-US (blank = default)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                DeskButton("Save", onClick = { ctl.prefs.update { it.copy(meetingSpeechLang = speechLang) } })
            }
        }

        Section("Multi-Display Experience (P4)") {
            Toggle("Premium StandBy & Touch Bar 2.0", s.premiumDisplayUi) { v ->
                ctl.prefs.update {
                    it.copy(
                        premiumDisplayUi = v,
                        standbyMode = if (v && it.standbyMode == "charging") "always" else it.standbyMode,
                    )
                }
            }
            Hint("Adaptive portrait and landscape StandBy, Timeline, and Stream Deck Touch Bar.")
            Text("This phone is a", color = Desk.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (r in DisplayRole.entries) {
                    DeskButton(
                        text = r.label,
                        active = s.displayRole == r.key,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(displayRole = r.key) } },
                    )
                }
            }
            Hint(DisplayRole.fromKey(s.displayRole).description)
            Toggle("Shared room privacy", s.roomSafe) { v -> ctl.prefs.update { it.copy(roomSafe = v) } }
            Hint("Hides notification text, meeting titles, captions and the assistant on this screen.")
            Text("Orientation", color = Desk.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (o in OrientationMode.entries) {
                    DeskButton(
                        text = o.key.replaceFirstChar { it.uppercase() },
                        active = s.orientationMode == o.key,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(orientationMode = o.key) } },
                    )
                }
            }
            Text("Touch Bar Layout", color = Desk.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (lm in TouchBarLayoutMode.entries) {
                    DeskButton(
                        text = lm.label,
                        active = s.touchBarLayout == lm.key,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(touchBarLayout = lm.key) } },
                    )
                }
            }
            Text("Clock Style", color = Desk.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (cs in ClockStyle.entries) {
                    DeskButton(
                        text = cs.label,
                        active = s.clockStyle == cs.key,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(clockStyle = cs.key) } },
                    )
                }
            }
        }

        Section("Screen") {
            Text("Screen Brightness", color = Desk.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((pct, lbl) in listOf(-1 to "System", 25 to "25%", 50 to "50%", 75 to "75%", 100 to "100%")) {
                    DeskButton(
                        text = lbl,
                        active = s.screenBrightnessPct == pct,
                        small = true,
                        onClick = { ctl.prefs.update { it.copy(screenBrightnessPct = pct) } },
                    )
                }
            }
            Hint("Choose System to use Android's normal brightness slider, or pick a fixed brightness for desk use.")
            Toggle("Keep the screen on, also when not charging", s.keepAwake == "always") { v ->
                ctl.prefs.update { it.copy(keepAwake = if (v) "always" else "charging") }
            }
            Hint("By default the screen stays on while charging.")
            Toggle("Dim at night", s.nightDim) { v -> ctl.prefs.update { it.copy(nightDim = v) } }
            var from by remember(s.nightFrom) { mutableStateOf(s.nightFrom) }
            var to by remember(s.nightTo) { mutableStateOf(s.nightTo) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(from, { from = it.take(5) }, label = { Text("From") }, singleLine = true, isError = DashLogic.minutesOf(from) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(to, { to = it.take(5) }, label = { Text("To") }, singleLine = true, isError = DashLogic.minutesOf(to) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                DeskButton("Save", enabled = DashLogic.minutesOf(from) != null && DashLogic.minutesOf(to) != null,
                    onClick = { ctl.prefs.update { it.copy(nightFrom = from, nightTo = to) } })
            }
        }
        Section("Backup & restore") { BackupRestore() }
        Section("About") { AboutUpdates() }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Settings, layouts and meetings to one file, and back. Secrets (Mac pairing, API keys) stay on the
 * phone, so after a restore the phone joins the Mac again.
 */
@Composable
private fun BackupRestore() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val version = remember { AppUpdater.get(ctx).currentVersion }
    var msg by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<AppBackup.Backup?>(null) }

    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            msg = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackupIo.write(ctx, uri, BackupIo.export(ctx, version)) }
                "Backup saved"
            }.getOrElse { "Not saved: ${it.message}" }
        }
    }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackupIo.read(ctx, uri) } }
                .onSuccess { pending = it; msg = null }
                .onFailure { msg = it.message ?: "Can't read that file" }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DeskButton("Save backup…", onClick = { save.launch(BackupIo.fileName()) })
        DeskButton("Share backup", onClick = {
            scope.launch {
                msg = runCatching {
                    val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackupIo.export(ctx, version) }
                    shareBackup(ctx, text); null
                }.getOrElse { "Not shared: ${it.message}" }
            }
        })
        DeskButton("Restore…", onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
    }
    Hint("One file with your settings, desk layouts, deck and every meeting. Mac pairing and API keys are not included: after a restore, join the Mac again.")
    msg?.let { Text(it, color = Desk.dim, fontSize = 13.sp) }

    pending?.let { b ->
        val date = java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(b.createdAt))
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Restore this backup?") },
            text = {
                Text("From $date (LOY ${b.appVersion}).\n${b.meetingCount} meetings are added to the ones on this phone. " +
                    "Settings and layouts are replaced. LOY restarts afterwards.")
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    pending = null
                    scope.launch {
                        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackupIo.restore(ctx, b) } }
                            .onSuccess { BackupIo.restartApp(ctx) }
                            .onFailure { msg = "Not restored: ${it.message}" }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

private fun shareBackup(context: android.content.Context, text: String) {
    val dir = java.io.File(context.cacheDir, "backups").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val file = java.io.File(dir, BackupIo.fileName()).apply { writeText(text, Charsets.UTF_8) }
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(android.content.Intent.createChooser(send, "Share backup").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Version, "Check for updates", release notes and the optional daily check (notify only). */
@Composable
private fun AboutUpdates() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val updater = remember { AppUpdater.get(ctx) }
    val st by updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    var daily by remember { mutableStateOf(updater.dailyCheck) }
    val busy = st.phase in setOf(AppUpdater.Phase.CHECKING, AppUpdater.Phase.DOWNLOADING, AppUpdater.Phase.VERIFYING, AppUpdater.Phase.INSTALLING)

    Text("LOY ${updater.currentVersion}" + if (updater.isDevBuild) " · development build" else "", color = Desk.text)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DeskButton(if (st.phase == AppUpdater.Phase.CHECKING) "Checking…" else "Check for updates", enabled = !busy,
            onClick = { scope.launch { updater.check() } })
        if (st.phase == AppUpdater.Phase.READY || (st.apk != null && st.phase == AppUpdater.Phase.ERROR)) {
            DeskButton("Install ${st.latest?.version ?: ""}", enabled = !busy && !updater.isDevBuild && !updater.isDevChannel,
                onClick = { scope.launch { updater.downloadAndInstall() } })
        }
    }
    when (st.phase) {
        AppUpdater.Phase.READY -> Text("Version ${st.latest?.version} is available.", color = Desk.now)
        AppUpdater.Phase.DOWNLOADING -> Text("Downloading… ${st.progress}%", color = Desk.text)
        AppUpdater.Phase.VERIFYING -> Text("Checking the signature…", color = Desk.text)
        else -> Unit
    }
    st.message?.let { Text(it, color = if (st.phase == AppUpdater.Phase.ERROR) Desk.now else Desk.dim, fontSize = 13.sp) }
    if (updater.isDevBuild && st.phase == AppUpdater.Phase.READY) {
        Hint("This phone runs a development build. A release update can't install over it until the release app is installed once by hand.")
    }
    st.latest?.notes?.takeIf { it.isNotBlank() && st.phase == AppUpdater.Phase.READY }?.let {
        Text("What's new", color = Desk.text, fontWeight = FontWeight.Medium)
        Text(it.take(800), color = Desk.dim, fontSize = 13.sp)
    }
    Toggle("Check once a day and notify me", daily) { v -> daily = v; updater.dailyCheck = v }
    Hint("Updates come from LOY Studio's GitHub releases. They are installed only after the signature checks out, and only when you confirm.")
}

/**
 * Every Mac running LOY Studio on this Wi-Fi, plus the one this phone is paired with. The paired one
 * is marked; the others get Switch (stays on the current Mac until the new one taps Allow).
 */
@Composable
private fun MacPicker(ctl: DeskController, connectedName: String?) {
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    val found by ctl.finder.found.collectAsState()
    val rows = MacList.rows(found, ctl.prefs.hubUrl, connectedName)
    Text(if (rows.size > 1) "Macs on this Wi-Fi:" else "Looking for other Macs on this Wi-Fi…", color = Desk.dim, fontSize = 13.sp)
    for (row in rows) MacRow(row, if (row.current) null else "Switch") {
        msg = null
        scope.launch { msg = ctl.hubClient.switchTo(row.address, ctl.settings.value.deviceName) }
    }
    msg?.let { Text(it, color = Desk.now) }
}

@Composable
private fun MacRow(row: MacList.Row, action: String?, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text("💻 ${row.name}", color = Desk.text)
            Text(row.address, color = Desk.dim, fontSize = 13.sp)
        }
        if (action != null) DeskButton(action, small = true, onClick = onAction)
        else Text("✓ Connected", color = Desk.ok, fontSize = 14.sp)
    }
}

@Composable
private fun JoinForm(ctl: DeskController) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var legacyHttpMode by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    Text("Join the desk: the Mac decides the scene and what this phone shows, and every screen stays in sync.", color = Desk.muted)
    val found by ctl.finder.found.collectAsState()
    val rows = MacList.rows(found, pairedUrl = null, pairedName = null)
    if (rows.isNotEmpty()) {
        Text("Macs on this Wi-Fi:", color = Desk.text)
        for (row in rows) MacRow(row, if (legacyHttpMode) "Legacy HTTP" else "Connect (TLS)") {
            msg = null
            scope.launch {
                msg = if (legacyHttpMode) {
                    ctl.hubClient.joinLegacyHttp(row.address, ctl.settings.value.deviceName)
                } else {
                    ctl.hubClient.join(row.address, ctl.settings.value.deviceName)
                }
            }
        }
        Text("Or type the address:", color = Desk.dim, fontSize = 13.sp)
    } else {
        Text("Looking for LOY Studio on this Wi-Fi…", color = Desk.dim, fontSize = 13.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(address, { address = it.trim().take(60) }, label = { Text("Mac address") }, placeholder = { Text("192.168.1.10") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.weight(1f))
        DeskButton(if (legacyHttpMode) "Legacy HTTP" else "Connect", enabled = address.isNotBlank(), onClick = {
            msg = null
            scope.launch {
                msg = if (legacyHttpMode) {
                    ctl.hubClient.joinLegacyHttp(address, ctl.settings.value.deviceName)
                } else {
                    ctl.hubClient.join(address, ctl.settings.value.deviceName)
                }
            }
        })
    }
    Toggle("Legacy HTTP compatibility (unencrypted)", legacyHttpMode) { legacyHttpMode = it }
    if (legacyHttpMode) {
        Text(
            "Explicit compatibility mode for older non-TLS hubs only. Never downgrades an already securely paired host.",
            color = Desk.warn,
            fontSize = 12.sp,
        )
    }
    Text("LOY Studio on the Mac shows its address under Screens › Add.", color = Desk.dim, fontSize = 13.sp)
    msg?.let { Text(it, color = Desk.now) }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .widthIn(max = 640.dp)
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

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Desk.text, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun Hint(text: String) = Text(text, color = Desk.dim, fontSize = 13.sp)
