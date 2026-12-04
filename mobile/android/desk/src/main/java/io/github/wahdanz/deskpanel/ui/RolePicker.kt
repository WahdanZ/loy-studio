package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Full-screen picker shown on first open when no role is chosen yet. */
@Composable
fun RolePickerScreen(onPick: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("LOY Desk", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Desk.text)
            Text("Choose how this phone works. You can change this anytime in Settings.", color = Desk.muted, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            RoleChoices(selected = null, onPick = onPick)
        }
    }
}

@Composable
fun RoleChoices(selected: String?, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RoleOption(
            title = "Display",
            detail = "Always-on desk screen: clock, meetings, weather, modes and the LED panel.",
            selected = selected == "display",
            enabled = true,
            onClick = { onPick("display") },
        )
        RoleOption(
            title = "Remote",
            detail = "Controls a desk hosted by LOY Studio on the Mac: scenes, focus timer and alerts. Layouts are edited in Deck Studio.",
            selected = selected == "remote",
            enabled = true,
            onClick = { onPick("remote") },
        )
        RoleOption(
            title = "Host",
            detail = "Runs the desk hub on this phone: other phones and browsers join it, no Mac needed.",
            selected = selected == "host",
            enabled = true,
            onClick = { onPick("host") },
        )
    }
}

@Composable
private fun RoleOption(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val borderColor = if (selected) Desk.accent else Desk.border
    val bg = if (selected) Desk.accent.copy(alpha = 0.14f) else Desk.card
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Desk.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (selected) {
                Text("Active", color = Desk.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            if (badge != null) {
                Text(badge, color = Desk.dim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        Text(detail, color = Desk.muted, fontSize = 14.sp)
    }
}
