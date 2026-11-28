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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.WeatherState
import io.github.wahdanz.deskpanel.data.DeckButton
import io.github.wahdanz.deskpanel.hub.HubDesk
import io.github.wahdanz.deskpanel.data.MacFeed
import io.github.wahdanz.deskpanel.data.NoteItem
import io.github.wahdanz.deskpanel.data.PhoneTrack
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.data.DeskSettings
import io.github.wahdanz.deskpanel.displays.Display
import io.github.wahdanz.deskpanel.displays.DisplayKind
import io.github.wahdanz.deskpanel.displays.DisplayStatus
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.logic.DeskMode
import io.github.wahdanz.deskpanel.logic.Meeting
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Everything a dashboard card may show, read once per frame from DeskController. */
data class DashState(
    val now: Long,
    val macFeed: MacFeed? = null,
    val hubListening: Boolean = false,
    val deck: List<DeckButton> = emptyList(),
    val notes: List<NoteItem> = emptyList(),
    val pomodoro: Pomodoro = Pomodoro(),
    val phoneTrack: PhoneTrack? = null,
    val musicAccess: Boolean = false,
    /** The desk from LOY Studio on the Mac; null when not connected. */
    val hubDesk: HubDesk? = null,
    val settings: DeskSettings,
    val meeting: Meeting,
    val calendarOff: Boolean,
    val weather: WeatherState,
    val phoneMode: DeskMode?,
    val displays: List<Pair<Display, DisplayStatus>>,
    val clockSize: Float,
    /** Height of the card's cell in dp on the hub grid; 0 = not on a grid. Short cells get compact cards. */
    val cellHeight: Float = 0f,
) {
    val compact: Boolean get() = cellHeight in 1f..150f
}

/** What a card can do. */
class DashActions(
    val setMode: (DeskMode?) -> Unit,
    val togglePower: (Display) -> Unit,
    val brightness: (Display, Int) -> Unit,
    val openLoyStudio: () -> Unit,
    val allowCalendar: () -> Unit,
    val openSettings: () -> Unit,
    val pressDeck: (DeckButton) -> Unit = {},
    val macMedia: (String) -> Unit = {},
    val startPomodoro: () -> Unit = {},
    val stopPomodoro: () -> Unit = {},
    val addNote: (String) -> Unit = {},
    val toggleNote: (Long) -> Unit = {},
    val removeNote: (Long) -> Unit = {},
    val clearDoneNotes: () -> Unit = {},
    val phoneMusic: (String) -> Unit = {},
    val allowMusic: () -> Unit = {},
    val chooseScene: (String?) -> Unit = {},
)

enum class CardArea { MAIN, SIDE, BOTTOM }

/** Dashboard pages, swiped (or volume keys). A page with no cards turned on is left out. */
enum class DeskPage(val title: String) { HOME("Home"), FOCUS("Focus"), MAC("Mac") }

/**
 * One section of the dashboard. To add a feature: write a DashCard and put it in [DashCards.all].
 * On the HOME page, MAIN is the big left column (top in portrait), SIDE the right column and
 * BOTTOM the full-width row. Other pages show their cards as panels. The id is what the Mac hub
 * turns on or off (POST /api/v1/layout); add new ids to DisplayApiServer.CARD_IDS too.
 */
class DashCard(
    val id: String,
    val page: DeskPage,
    val area: CardArea = CardArea.MAIN,
    val title: String? = null,
    val content: @Composable (DashState, DashActions) -> Unit,
)

object DashCards {
    val all: List<DashCard> = listOf(
        DashCard("clock", DeskPage.HOME, CardArea.MAIN) { s, _ -> ClockCard(s) },
        DashCard("mode", DeskPage.HOME, CardArea.MAIN) { s, _ -> s.hubDesk?.let { HubSceneBanner(it) } ?: ModeBanner(s.phoneMode) },
        DashCard("meeting", DeskPage.HOME, CardArea.MAIN) { s, a -> MeetingLine(s, a) },
        DashCard("weather", DeskPage.HOME, CardArea.MAIN) { s, a -> WeatherLine(s, a) },
        DashCard("displays", DeskPage.HOME, CardArea.SIDE) { s, a -> DisplaysCard(s, a) },
        DashCard("controls", DeskPage.HOME, CardArea.BOTTOM) { s, a -> ControlsRow(s, a) },

        DashCard("pomodoro", DeskPage.FOCUS, title = "Focus timer") { s, a -> PomodoroCard(s, a) },
        DashCard("notes", DeskPage.FOCUS, title = "Notes") { s, a -> NotesCard(s, a) },
        DashCard("music", DeskPage.FOCUS, title = "Playing on this phone") { s, a -> PhoneMusicCard(s, a) },

        DashCard("mac_stats", DeskPage.MAC, title = "Mac") { s, _ -> MacStatsCard(s) },
        DashCard("mac_music", DeskPage.MAC, title = "Playing on the Mac") { s, a -> MacMusicCard(s, a) },
        DashCard("mac_sessions", DeskPage.MAC, title = "Claude Code") { s, _ -> SessionsCard(s) },
        DashCard("deck", DeskPage.MAC, title = "Control deck") { s, a -> DeckCard(s, a) },
    )
}

// --- cards -----------------------------------------------------------------------------------

@Composable
private fun ClockCard(s: DashState) {
    val cal = Calendar.getInstance().apply { timeInMillis = s.now }
    val (time, suffix) = DashLogic.clockParts(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), s.settings.hour12)
    Text(
        buildAnnotatedString {
            append(time)
            if (suffix.isNotEmpty()) withStyle(SpanStyle(fontSize = (s.clockSize * 0.28f).sp, color = Desk.dim, fontWeight = FontWeight.SemiBold)) { append(" $suffix") }
        },
        fontSize = s.clockSize.sp,
        lineHeight = (s.clockSize * 1.0f).sp,
        fontWeight = FontWeight.Bold,
        color = Desk.clock,
        letterSpacing = (-0.04f * s.clockSize).sp,
        maxLines = 1,
    )
    Text(
        SimpleDateFormat(dateSkeleton(), Locale.getDefault()).format(Date(s.now)),
        fontSize = (s.clockSize * 0.17f).coerceIn(18f, 30f).sp,
        color = Desk.muted,
        modifier = Modifier.padding(top = 6.dp),
    )
}

private fun dateSkeleton(): String =
    android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
        ?: (DateFormat.getDateInstance(DateFormat.FULL) as? SimpleDateFormat)?.toPattern() ?: "EEEE d MMMM"

@Composable
private fun ModeBanner(mode: DeskMode?) {
    if (mode == null) return
    val c = Color(mode.color)
    Row(
        Modifier
            .padding(top = 18.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(c.copy(alpha = 0.16f))
            .border(1.dp, c.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(mode.emoji, fontSize = 26.sp)
        Spacer(Modifier.width(10.dp))
        Text(mode.label, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = c)
    }
}

@Composable
private fun InfoLine(icon: String, text: String, sub: String? = null, color: Color = Desk.clock, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .padding(top = 18.dp)
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickableNoRipple(onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 26.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = color)) { append(text) }
                if (sub != null) withStyle(SpanStyle(color = Desk.dim, fontSize = 17.sp)) { append("  $sub") }
            },
            fontSize = 21.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MeetingLine(s: DashState, a: DashActions) {
    if (s.calendarOff && s.hubDesk?.meeting == null) {
        InfoLine("📅", "Calendar is off", "tap to allow", onClick = a.allowCalendar)
        return
    }
    // A meeting the Mac calendar knows about, when this phone's calendar has none running.
    val hubMeeting = s.hubDesk?.meeting?.takeIf { it.source == "mac" && it.title.isNotBlank() }
    if (s.meeting !is Meeting.Now && hubMeeting != null) {
        val left = ((hubMeeting.endsAt - s.now) / 60_000).toInt().coerceAtLeast(0)
        InfoLine("🔴", hubMeeting.title, "ends ${DashLogic.inMinutes(left)}", color = Desk.now)
        return
    }
    if (s.calendarOff) return
    when (val m = s.meeting) {
        is Meeting.Now -> InfoLine("🔴", m.event.title, "ends ${DashLogic.inMinutes(m.minutesLeft)}", color = Desk.now)
        is Meeting.Next -> InfoLine("📅", m.event.title, DashLogic.inMinutes(m.minutesUntil))
        Meeting.Free -> InfoLine("📅", "No more meetings today")
    }
}

@Composable
private fun WeatherLine(s: DashState, a: DashActions) {
    when (val w = s.weather) {
        WeatherState.Off -> InfoLine("🌤️", "Add a city for weather", color = Desk.dim, onClick = a.openSettings)
        WeatherState.Loading -> InfoLine("☁️", "Weather…", color = Desk.dim)
        is WeatherState.Failed -> InfoLine("☁️", w.message, color = Desk.dim)
        is WeatherState.Ok -> InfoLine(w.weather.kind.icon, "${w.weather.tempC}°C ${w.weather.kind.label}", w.weather.city)
    }
}

@Composable
private fun DisplaysCard(s: DashState, a: DashActions) {
    s.hubDesk?.let { desk ->
        HubDisplaysCard(desk)
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        val led = s.displays.firstOrNull { it.first.kind == DisplayKind.LED }
        if (led != null) LedBezel(led.second)
        Spacer(Modifier.size(14.dp))
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Displays", color = Desk.dim, fontSize = 14.sp)
            for ((d, st) in s.displays) DisplayRow(d, st, a)
        }
    }
}

/** A stand-in for the 64×64 panel: the mode's emoji and colour, like the LED shows it. */
@Composable
private fun LedBezel(st: DisplayStatus) {
    val c = st.mode?.let { Color(it.color) } ?: Desk.border
    Box(
        Modifier
            .widthIn(max = 200.dp)
            .fillMaxWidth(0.55f)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xFF0B0F1A))
            .border(1.dp, if (st.online) c else Desk.border, RoundedCornerShape(22.dp))
            .padding(12.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                !st.online -> Text("LED", color = Desk.off, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                st.powerOn == false -> Text("Off", color = Desk.off, fontSize = 22.sp)
                st.mode != null -> {
                    Text(st.mode.emoji, fontSize = 48.sp)
                    Text(st.mode.label, color = c, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                else -> Text("▶", color = Desk.muted, fontSize = 40.sp)
            }
        }
    }
}

@Composable
private fun DisplayRow(d: Display, st: DisplayStatus, a: DashActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (st.online) Desk.ok else Desk.off))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, color = Desk.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(st.summary, color = Desk.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (st.needsLoyStudio) {
            Spacer(Modifier.width(8.dp))
            DeskButton("Open LOY Studio", onClick = a.openLoyStudio, small = true)
        }
    }
}

/** Connected to LOY Studio: the desk's scene (Away and Night have no mode) and why it is on. */
@Composable
private fun HubSceneBanner(desk: HubDesk) {
    val scene = desk.scenes.firstOrNull { it.id == desk.scene } ?: return
    val c = Color(scene.color)
    Column(Modifier.padding(top = 18.dp)) {
        Text(
            scene.label,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = c,
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(c.copy(alpha = 0.16f))
                .border(1.dp, c.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
        desk.autoReason?.let { Text("Automatic: $it", color = Desk.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

/** Connected to LOY Studio: the whole desk, every display the hub knows. */
@Composable
private fun HubDisplaysCard(desk: HubDesk) {
    val scene = desk.scenes.firstOrNull { it.id == desk.scene }
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Desk · ${desk.hub}", color = Desk.dim, fontSize = 14.sp)
        Text(
            scene?.label ?: "No scene",
            color = scene?.let { Color(it.color) } ?: Desk.muted,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        desk.autoReason?.let { Text("Automatic: $it", color = Desk.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        for (d in desk.displays) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(if (d.online != false) Desk.ok else Desk.off))
                Spacer(Modifier.width(10.dp))
                Text(
                    (when (d.kind) { "led" -> "💡 "; "android" -> "📱 "; else -> "🖥️ " }) + d.name,
                    color = Desk.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(
                    when (d.online) { null -> "on the Mac"; true -> "connected"; false -> "offline" },
                    color = Desk.muted, fontSize = 13.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsRow(s: DashState, a: DashActions) {
    s.hubDesk?.let { desk ->
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (sc in desk.scenes) {
                DeskButton(sc.label, active = desk.scene == sc.id, onClick = { a.chooseScene(if (desk.scene == sc.id) null else sc.id) })
            }
        }
        return
    }
    val led = s.displays.firstOrNull { it.first.kind == DisplayKind.LED }
    val ledOnline = led?.second?.online == true
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (m in DeskMode.entries) {
            DeskButton("${m.emoji} ${m.label}", active = s.phoneMode == m, onClick = { a.setMode(if (s.phoneMode == m) null else m) })
        }
        if (s.phoneMode != null) DeskButton("Clear", onClick = { a.setMode(null) })
        if (led != null) {
            DeskButton("💡 LED on/off", enabled = ledOnline, onClick = { a.togglePower(led.first) })
            DeskButton("☀ −", enabled = ledOnline, onClick = { a.brightness(led.first, -2) })
            DeskButton("☀ +", enabled = ledOnline, onClick = { a.brightness(led.first, 2) })
        }
    }
}
