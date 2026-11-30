package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.data.MacFeed
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.delay

// --- Focus page --------------------------------------------------------------------------------

@Composable
fun PomodoroCard(s: DashState, a: DashActions) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.pomodoro) {
        while (s.pomodoro.phase != Pomodoro.Phase.IDLE) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val p = s.pomodoro
    val left = ((p.endsAt - now).coerceAtLeast(0) / 1000).toInt()
    val color = when (p.phase) {
        Pomodoro.Phase.FOCUS -> Color(DeskMode.FOCUS.color)
        Pomodoro.Phase.BREAK -> Color(DeskMode.BREAK.color)
        Pomodoro.Phase.IDLE -> Desk.clock
    }
    Text(
        when (p.phase) {
            Pomodoro.Phase.IDLE -> "${s.settings.focusMinutes} min focus, then ${s.settings.breakMinutes} min break"
            Pomodoro.Phase.FOCUS -> "🎯 Focus"
            Pomodoro.Phase.BREAK -> "☕ Break"
        },
        color = if (p.phase == Pomodoro.Phase.IDLE) Desk.muted else color,
        fontSize = 18.sp,
    )
    if (p.phase != Pomodoro.Phase.IDLE) {
        Text("%d:%02d".format(left / 60, left % 60), color = color, fontSize = 64.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(8.dp))
    if (p.phase == Pomodoro.Phase.IDLE) DeskButton("▶ Start focus", onClick = a.startPomodoro)
    else DeskButton("■ Stop", onClick = a.stopPomodoro)
    Text("Every display shows Focus, then Break.", color = Desk.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
fun NotesCard(s: DashState, a: DashActions) {
    var text by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it.take(120) }, placeholder = { Text("Add a note") }, singleLine = true, modifier = Modifier.weight(1f))
        DeskButton("Add", enabled = text.isNotBlank(), onClick = {
            a.addNote(text)
            text = ""
        })
    }
    if (s.notes.isEmpty()) Text("Nothing here yet.", color = Desk.dim, modifier = Modifier.padding(top = 8.dp))
    for (n in s.notes) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(
                (if (n.done) "☑  " else "☐  ") + n.text,
                color = if (n.done) Desk.dim else Desk.text,
                fontSize = 18.sp,
                textDecoration = if (n.done) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f).clickableNoRipple { a.toggleNote(n.id) },
            )
            Text("✕", color = Desk.dim, fontSize = 18.sp, modifier = Modifier.padding(start = 12.dp).clickableNoRipple { a.removeNote(n.id) })
        }
    }
    if (s.notes.any { it.done }) {
        Spacer(Modifier.height(6.dp))
        DeskButton("Clear done", small = true, onClick = a.clearDoneNotes)
    }
}

@Composable
fun PhoneMusicCard(s: DashState, a: DashActions) {
    if (!s.musicAccess) {
        Text("To show music from this phone, allow Desk Panel under Notification access. It reads only what is playing.", color = Desk.muted)
        Spacer(Modifier.height(8.dp))
        DeskButton("Allow music info", onClick = a.allowMusic)
        return
    }
    val t = s.phoneTrack
    if (t == null) {
        Text("Nothing playing", color = Desk.dim, fontSize = 18.sp)
        return
    }
    if (shortForTrack(s)) CompactTrack(t.title, t.artist, t.playing) { a.phoneMusic(it) }
    else TrackView(t.title, t.artist, t.app, t.playing) { a.phoneMusic(it) }
}

// --- Mac page ------------------------------------------------------------------------------------

/** null when the feed is fresh, else a short line on why there is no Mac data. */
private fun macProblem(feed: MacFeed?, now: Long): String? = when {
    feed == null -> "Waiting for the Mac. In LOY Studio on the Mac, allow this phone under Home or Screens."
    now - feed.receivedAt > 60_000 -> "The Mac is offline. Last seen ${(now - feed.receivedAt) / 60_000} min ago."
    else -> null
}

@Composable
fun MacStatsCard(s: DashState) {
    val feed = s.macFeed
    macProblem(feed, s.now)?.let {
        Text(it, color = Desk.muted)
        return
    }
    val st = feed!!.stats ?: run {
        Text(feed.hub, color = Desk.muted)
        return
    }
    if (s.compact) {
        Text(
            listOfNotNull("CPU ${st.cpu}%", "RAM ${st.ram}%", st.battery?.let { "Battery $it%" + if (st.charging == true) " ⚡" else "" })
                .joinToString("  ·  "),
            color = Desk.clock, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
        )
        return
    }
    val g = s.glance
    Text(feed.hub, color = Desk.dim, fontSize = (13 * g).sp)
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = if (g > 1f) Arrangement.SpaceEvenly else Arrangement.spacedBy(18.dp),
    ) {
        Stat("CPU", "${st.cpu}%", st.cpu, g)
        Stat("Memory", "${st.ram}%", st.ram, g)
        st.battery?.let { Stat(if (st.charging == true) "Battery ⚡" else "Battery", "$it%", 100 - it, g) }
        st.diskFreeGb?.let { Stat("Disk free", "$it GB", null, g) }
    }
}

@Composable
private fun Stat(label: String, value: String, load: Int?, scale: Float = 1f) {
    val bar = 64 * scale
    Column {
        Text(value, color = Desk.clock, fontSize = (30 * scale).sp, fontWeight = FontWeight.Bold)
        Text(label, color = Desk.muted, fontSize = (13 * scale).sp)
        if (load != null) {
            Box(Modifier.padding(top = 4.dp).width(bar.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Desk.border)) {
                Box(
                    Modifier.width((bar * load.coerceIn(0, 100) / 100).dp).height(4.dp)
                        .background(if (load > 85) Color(0xFFEF4444) else Desk.accent),
                )
            }
        }
    }
}

@Composable
fun MacMusicCard(s: DashState, a: DashActions) {
    val feed = s.macFeed
    macProblem(feed, s.now)?.let {
        Text(it, color = Desk.muted)
        return
    }
    val m = feed!!.music
    if (m == null) {
        Text("Nothing playing", color = Desk.dim, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        DeskButton("⏯", onClick = { a.macMedia("playpause") })
        return
    }
    if (shortForTrack(s)) CompactTrack(m.title, m.artist, m.playing) { a.macMedia(it) }
    else TrackView(m.title, m.artist, m.app, m.playing) { a.macMedia(it) }
}

/**
 * The full track view (title, artist, app, three buttons) plus the card title and padding needs
 * about 230 dp, more than a one-row cell on most phones, so music cards go compact below that.
 */
internal fun shortForTrack(s: DashState): Boolean = s.inGrid && s.cellHeight < TRACK_VIEW_MIN_DP

internal const val TRACK_VIEW_MIN_DP = 230f

/** One row: title and artist, then play/pause and next. For short cells on the hub grid. */
@Composable
private fun CompactTrack(title: String, artist: String, playing: Boolean, onAction: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Desk.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist.isNotBlank()) Text(artist, color = Desk.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DeskButton(if (playing) "⏸" else "▶", small = true, onClick = { onAction("playpause") })
        DeskButton("⏭", small = true, onClick = { onAction("next") })
    }
}

@Composable
fun SessionsCard(s: DashState) {
    val feed = s.macFeed
    macProblem(feed, s.now)?.let {
        Text(it, color = Desk.muted)
        return
    }
    if (feed!!.sessions.isEmpty()) {
        Text("No Claude Code sessions in the last 2 hours.", color = Desk.dim)
        return
    }
    for (x in feed.sessions) {
        val color = when (x.status) {
            "working" -> Desk.ok
            "needs_you", "waiting" -> Color(0xFFF59E0B)
            else -> Desk.off
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(x.project + (x.branch?.let { "  ·  $it" } ?: ""), color = Desk.text, fontSize = (16 * s.glance).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val state = when (x.status) {
                    "working" -> "Working" + (x.detail?.let { ": $it" } ?: "")
                    "needs_you" -> "Needs you" + (x.detail?.let { ": $it" } ?: "")
                    "waiting" -> "Done, your turn"
                    else -> "Idle"
                }
                Text(
                    state + if (x.minutesAgo > 0) " · ${x.minutesAgo} min ago" else "",
                    color = Desk.muted, fontSize = (13 * s.glance).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeckCard(s: DashState, a: DashActions) {
    if (s.deck.isEmpty()) {
        Text("No buttons yet. Set them in LOY Studio on the Mac, under Screens.", color = Desk.muted, fontSize = if (s.inGrid) 13.sp else 15.sp)
        return
    }
    if (!s.hubListening) Text("The Mac is not connected.", color = Desk.dim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
    val gap = if (s.inGrid) 6.dp else 10.dp
    FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
        for (b in s.deck) DeskButton("${b.emoji} ${b.label}".trim(), enabled = s.hubListening, small = s.inGrid, onClick = { a.pressDeck(b) })
    }
}

@Composable
private fun TrackView(title: String, artist: String, app: String, playing: Boolean, onAction: (String) -> Unit) {
    Text(title, color = Desk.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (artist.isNotBlank()) Text(artist, color = Desk.muted, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(app, color = Desk.dim, fontSize = 13.sp)
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DeskButton("⏮", onClick = { onAction("previous") })
        DeskButton(if (playing) "⏸" else "▶", onClick = { onAction("playpause") })
        DeskButton("⏭", onClick = { onAction("next") })
    }
}
