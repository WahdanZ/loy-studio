package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.displays.RemoteDisplay
import io.github.wahdanz.deskpanel.logic.DashLogic
import kotlinx.coroutines.launch

class SettingsActions(
    val allowCalendar: () -> Unit,
    val allowMusic: () -> Unit,
    val openHomeSettings: () -> Unit,
    val isDefaultHome: () -> Boolean,
)

@Composable
fun SettingsScreen(ctl: DeskController, actions: SettingsActions, onClose: () -> Unit) {
    val s by ctl.settings.collectAsState()
    val events by ctl.events.collectAsState()
    val server by ctl.server.state.collectAsState()
    val displays by ctl.hub.displays.collectAsState()
    val scope = rememberCoroutineScope()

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

        Section("Home screen") {
            val isHome = actions.isDefaultHome()
            Text(if (isHome) "Desk Panel is your home app." else "Make Desk Panel the home app, so the phone opens it after Home and after a restart.", color = Desk.muted)
            if (!isHome) DeskButton("Choose home app", onClick = actions.openHomeSettings)
        }

        Section("LOY Studio on the Mac") {
            val link by ctl.hubClient.link.collectAsState()
            when (val l = link) {
                is io.github.wahdanz.deskpanel.hub.HubClient.Link.Connected -> {
                    Text("Connected to ${l.hub}. The Mac runs the desk: scenes, the focus timer and what this phone shows.", color = Desk.muted)
                    DeskButton("Leave the desk", small = true, onClick = { ctl.hubClient.forget() })
                }
                is io.github.wahdanz.deskpanel.hub.HubClient.Link.Joining -> {
                    Text("In LOY Studio on the Mac, open Device and tap Allow. Check the code:", color = Desk.muted)
                    Text("${l.code.take(3)} ${l.code.drop(3)}", color = Desk.text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    DeskButton("Cancel", small = true, onClick = { ctl.hubClient.cancelJoin() })
                }
                is io.github.wahdanz.deskpanel.hub.HubClient.Link.Connecting -> Text("Connecting…", color = Desk.muted)
                is io.github.wahdanz.deskpanel.hub.HubClient.Link.Offline -> {
                    if (ctl.prefs.hubToken != null) {
                        Text("${l.reason}. Trying again by itself.", color = Desk.muted)
                        DeskButton("Leave the desk", small = true, onClick = { ctl.hubClient.forget() })
                    } else {
                        Text("${l.reason}. Try again.", color = Desk.muted)
                        JoinForm(ctl)
                    }
                }
                io.github.wahdanz.deskpanel.hub.HubClient.Link.NotPaired -> JoinForm(ctl)
            }
        }

        Section("Clock and pages") {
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
            Hint("Meetings stay on this phone. All-day and declined events are skipped.")
        }

        Section("Screen") {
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

        Section("Phone to phone (without the Mac)") {
            Hint("A mode goes to every display at once.")
            for (d in displays) {
                val st by d.status.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name, color = Desk.text)
                        Text(st.summary, color = Desk.muted, fontSize = 13.sp)
                    }
                    if (d is RemoteDisplay) DeskButton("Remove", small = true, onClick = { ctl.hub.removeRemote(d.id) })
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Add a display", color = Desk.text, fontWeight = FontWeight.SemiBold)
            Hint("On the other phone, open Desk Panel › Settings › Wi-Fi display and turn it on. Then type its address and code here.")
            var address by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            var msg by remember { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) }
            OutlinedTextField(address, { address = it.trim().take(60) }, label = { Text("Address") }, placeholder = { Text("192.168.1.20") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("Code") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.weight(1f))
                DeskButton(if (busy) "Adding…" else "Add", enabled = !busy && address.isNotBlank() && code.length == 6, onClick = {
                    busy = true
                    msg = null
                    scope.launch {
                        val err = ctl.addRemoteDisplay(address, code)
                        busy = false
                        msg = err ?: "Added."
                        if (err == null) {
                            address = ""
                            code = ""
                        }
                    }
                })
            }
            msg?.let { Text(it, color = Desk.muted) }
        }

        Section("Wi-Fi display (phone to phone)") {
            Toggle("Let other apps add this phone as a display", s.serverEnabled) { v -> ctl.prefs.update { it.copy(serverEnabled = v) } }
            var name by remember(s.deviceName) { mutableStateOf(s.deviceName) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("This phone's name") }, singleLine = true, modifier = Modifier.weight(1f))
                DeskButton("Save", enabled = name.isNotBlank(), onClick = { ctl.prefs.update { it.copy(deviceName = name) } })
            }
            if (s.serverEnabled) {
                server.error?.let { Text(it, color = Desk.now) }
                if (server.running) {
                    Text("Address: ${server.address ?: "no Wi-Fi"}", color = Desk.text)
                    Text("Pairing code: ${server.pairingCode.chunked(3).joinToString(" ")}", color = Desk.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    server.address?.let { addr ->
                        val qr = remember(addr, server.pairingCode, s.deviceName) { pairingQr(addr, server.pairingCode, s.deviceName) }
                        Image(qr, contentDescription = "Pairing QR code", modifier = Modifier.size(200.dp))
                        Hint("Another phone with Desk Panel: scan this with its camera to add this phone as a display.")
                    }
                    Hint("Only phones and apps on the same Wi-Fi can reach it. The code changes after each pairing. Your calendar is never shared.")
                }
                if (server.clients.isNotEmpty()) {
                    Text("Paired: ${server.clients.joinToString()}", color = Desk.muted)
                    DeskButton("Forget paired apps", small = true, onClick = { ctl.server.forgetClients() })
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun JoinForm(ctl: DeskController) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    Text("Join the desk: the Mac decides the scene and what this phone shows, and every screen stays in sync.", color = Desk.muted)
    val found by ctl.finder.found.collectAsState()
    if (found.isNotEmpty()) {
        Text("Found on this Wi-Fi:", color = Desk.text)
        for (hub in found) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("💻 ${hub.name}", color = Desk.text, modifier = Modifier.weight(1f))
                DeskButton("Connect", onClick = {
                    msg = null
                    scope.launch { msg = ctl.hubClient.join(hub.address, ctl.settings.value.deviceName) }
                })
            }
        }
        Text("Or type the address:", color = Desk.dim, fontSize = 13.sp)
    } else {
        Text("Looking for LOY Studio on this Wi-Fi…", color = Desk.dim, fontSize = 13.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(address, { address = it.trim().take(60) }, label = { Text("Mac address") }, placeholder = { Text("192.168.1.10") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.weight(1f))
        DeskButton("Connect", enabled = address.isNotBlank(), onClick = {
            msg = null
            scope.launch { msg = ctl.hubClient.join(address, ctl.settings.value.deviceName) }
        })
    }
    Text("LOY Studio on the Mac shows its address under Device › Desk.", color = Desk.dim, fontSize = 13.sp)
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
