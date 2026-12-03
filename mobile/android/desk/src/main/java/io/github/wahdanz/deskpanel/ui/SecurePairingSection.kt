package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.hub.HubCapabilities
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.MacList
import kotlinx.coroutines.launch

/**
 * Native Compose pairing & security-state UI (PR 1B).
 * Uses Track 01 semantic tokens, adapts cleanly to phones & tablets in portrait or landscape,
 * and surfaces all security states explicitly without silent recovery.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecureHubConnectionContent(
    ctl: DeskController,
    macPicker: @Composable (connectedName: String?) -> Unit,
    legacyJoinForm: @Composable () -> Unit,
) {
    val link by ctl.hubClient.link.collectAsState()
    val caps by ctl.hubClient.capabilities.collectAsState()
    val paired = ctl.prefs.hubToken != null

    when (val l = link) {
        is HubClient.Link.Connected -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connected to ${l.hub}", color = Desk.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                SecurityPill(
                    text = if (l.secure) "TLS Pinned" else "Legacy LAN",
                    color = if (l.secure) Color(0xFF57D7A1) else Color(0xFFEFB066),
                )
            }
            CapabilityStrip(caps)
            macPicker(l.hub)
            DeskButton("Leave the desk", small = true, onClick = { ctl.hubClient.forget() })
        }

        is HubClient.Link.Joining -> {
            Text(
                if (l.sasBound) "Verify this security code matches LOY Studio on your Mac, then tap Allow:"
                else "In LOY Studio on the Mac, open Home or Screens and tap Allow. Check the code:",
                color = Desk.muted,
                fontSize = 13.sp,
            )
            Text(
                "${l.code.take(3)} ${l.code.drop(3)}",
                color = Desk.text,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            if (l.sasBound && !l.spkiFingerprint.isNullOrBlank()) {
                SecurityPill("SPKI-bound SAS · ${l.spkiFingerprint.take(18)}…", Color(0xFF57D7A1))
            }
            if (paired) {
                Text("This device stays on its current Mac until the new hub approves it.", color = Desk.dim, fontSize = 12.sp)
            }
            DeskButton("Cancel", small = true, onClick = { ctl.hubClient.cancelJoin() })
        }

        is HubClient.Link.Connecting -> {
            Text("Connecting securely…", color = Desk.muted, fontSize = 14.sp)
        }

        is HubClient.Link.CertMismatch -> {
            SecurityAlertCard(
                title = "Certificate fingerprint mismatch",
                detail = "The hub's TLS identity did not match the authenticated pairing code. Pairing was aborted to protect against network interception.",
                color = Color(0xFFFA574F),
            )
            SecurePairForm(ctl, legacyJoinForm)
        }

        is HubClient.Link.HostIdentityChanged -> {
            SecurityAlertCard(
                title = "Host identity changed (${l.hubName})",
                detail = "This hub presented a different TLS certificate than the one pinned when paired. Automatic reconnect is blocked until you re-pair.",
                color = Color(0xFFFA574F),
            )
            DeskButton("Forget & re-pair", small = true, onClick = { ctl.hubClient.forget() })
        }

        is HubClient.Link.PairingExpired -> {
            SecurityAlertCard(
                title = "Pairing request expired",
                detail = "The pairing code timed out before approval on the Mac. Start a fresh pairing request.",
                color = Color(0xFFEFB066),
            )
            SecurePairForm(ctl, legacyJoinForm)
        }

        is HubClient.Link.Revoked -> {
            SecurityAlertCard(
                title = "Device access revoked",
                detail = "This device was removed or its token was rotated on the Mac. Re-pair to reconnect.",
                color = Color(0xFFFA574F),
            )
            SecurePairForm(ctl, legacyJoinForm)
        }

        is HubClient.Link.MigrationRequired -> {
            SecurityAlertCard(
                title = "Secure re-pairing required",
                detail = l.reason,
                color = Color(0xFFEFB066),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeskButton("Forget old pairing", small = true, onClick = { ctl.hubClient.forget() })
            }
            SecurePairForm(ctl, legacyJoinForm)
        }

        is HubClient.Link.Offline -> {
            if (paired) {
                Text("${l.reason}. Reconnecting automatically.", color = Desk.muted, fontSize = 13.sp)
                macPicker(null)
                DeskButton("Leave the desk", small = true, onClick = { ctl.hubClient.forget() })
            } else {
                Text("${l.reason}. Try again.", color = Desk.muted, fontSize = 13.sp)
                SecurePairForm(ctl, legacyJoinForm)
            }
        }

        HubClient.Link.NotPaired -> SecurePairForm(ctl, legacyJoinForm)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapabilityStrip(caps: HubCapabilities) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (caps.isRoomSafe) {
            SecurityPill("Room-Safe Read-Only", Color(0xFF60717E))
        } else {
            SecurityPill("Personal Info", Color(0xFF66B9F1))
        }
        if (caps.canControlScene) SecurityPill("Scene Control", Color(0xFF57D7A1))
        if (caps.canControlDeck) SecurityPill("Control Deck", Color(0xFF57D7A1))
        if (caps.canRunDevTasks) SecurityPill("Dev Tasks", Color(0xFF57D7A1))
        if (caps.isRemoteAdmin) SecurityPill("Remote Admin", Color(0xFFEFB066))
    }
}

@Composable
private fun SecurityPill(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
private fun SecurityAlertCard(title: String, detail: String, color: Color) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Desk.text, fontSize = 13.sp)
    }
}

@Composable
private fun SecurePairForm(
    ctl: DeskController,
    legacyJoinForm: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("legacy") } // "legacy" | "qr" | "sas"
    var qrUri by remember { mutableStateOf("") }
    var sasHost by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DeskButton("Standard", active = mode == "legacy", small = true, onClick = { mode = "legacy"; msg = null })
        DeskButton("Secure QR", active = mode == "qr", small = true, onClick = { mode = "qr"; msg = null })
        DeskButton("Secure SAS", active = mode == "sas", small = true, onClick = { mode = "sas"; msg = null })
    }

    when (mode) {
        "qr" -> {
            Text(
                "Paste or scan the pairing QR URI from LOY Studio on the Mac (loy-pair://v1?...). The host certificate fingerprint is pinned before connecting.",
                color = Desk.muted,
                fontSize = 13.sp,
            )
            OutlinedTextField(
                value = qrUri,
                onValueChange = { qrUri = it.trim().take(512) },
                label = { Text("Pairing QR URI") },
                placeholder = { Text("loy-pair://v1?host=192.168.1.10&port=18420&spki=sha256/...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            DeskButton(
                "Pair securely",
                enabled = qrUri.startsWith("loy-pair://"),
                onClick = {
                    msg = null
                    scope.launch { msg = ctl.hubClient.joinWithQrUri(qrUri, ctl.settings.value.deviceName) }
                },
            )
            msg?.let { Text(it, color = Desk.now, fontSize = 13.sp) }
        }

        "sas" -> {
            Text(
                "Connect over TLS and verify a cryptographically bound 6-digit code side-by-side with your Mac.",
                color = Desk.muted,
                fontSize = 13.sp,
            )
            val found by ctl.finder.found.collectAsState()
            val rows = MacList.rows(found, pairedUrl = null, pairedName = null)
            for (row in rows) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(row.name, color = Desk.text)
                        Text(row.address, color = Desk.dim, fontSize = 12.sp)
                    }
                    DeskButton("Pair TLS", small = true, onClick = {
                        msg = null
                        scope.launch { msg = ctl.hubClient.joinWithSas(row.address, ctl.settings.value.deviceName) }
                    })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = sasHost,
                    onValueChange = { sasHost = it.trim().take(60) },
                    label = { Text("Mac address (TLS)") },
                    placeholder = { Text("192.168.1.10:18420") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.weight(1f),
                )
                DeskButton("Pair", enabled = sasHost.isNotBlank(), onClick = {
                    msg = null
                    scope.launch { msg = ctl.hubClient.joinWithSas(sasHost, ctl.settings.value.deviceName) }
                })
            }
            msg?.let { Text(it, color = Desk.now, fontSize = 13.sp) }
        }

        else -> legacyJoinForm()
    }
}
