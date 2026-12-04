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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.MeetingNotesUiState
import io.github.wahdanz.deskpanel.WeatherState
import io.github.wahdanz.deskpanel.data.DeckButton
import io.github.wahdanz.deskpanel.data.DeskSettings
import io.github.wahdanz.deskpanel.data.MacFeed
import io.github.wahdanz.deskpanel.data.NoteItem
import io.github.wahdanz.deskpanel.data.PhoneTrack
import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.displays.Display
import io.github.wahdanz.deskpanel.displays.DisplayKind
import io.github.wahdanz.deskpanel.displays.DisplayStatus
import io.github.wahdanz.deskpanel.displays.LedStatus
import io.github.wahdanz.deskpanel.hub.HubDesk
import io.github.wahdanz.deskpanel.logic.Agenda
import io.github.wahdanz.deskpanel.logic.AgendaItem
import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.logic.DeskMode
import io.github.wahdanz.deskpanel.logic.Meeting
import io.github.wahdanz.deskpanel.standby.DisplayRole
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
    val meetingNotes: MeetingNotesUiState = MeetingNotesUiState(),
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
    /** Today's meetings from this phone and the Mac, merged (see Agenda). */
    val agenda: List<AgendaItem> = emptyList(),
    val ledStatus: LedStatus? = null,
    val hubUrl: String? = null,
    val clockSize: Float,
    /** Height of the card's cell in dp on the hub grid; 0 = not on a grid. Short cells get compact cards. */
    val cellHeight: Float = 0f,
    /** The LED card (live mirror) is on this page too, so the Screens card leaves out its own LED picture. */
    val ledMirrorShown: Boolean = false,
) {
    val inGrid: Boolean get() = cellHeight > 0f
    val compact: Boolean get() = cellHeight in 1f..150f

    /** Text scale for tall grid cells (up to 1.6x), so a big card reads from across the desk. */
    val glance: Float get() = if (cellHeight <= 0f) 1f else (cellHeight / 200f).coerceIn(1f, 1.6f)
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
    val setCity: (String) -> Unit = {},
    val pickCity: () -> Unit = {},
    val openMeetingNotes: () -> Unit = {},
    val openLiveCaptions: () -> Unit = {},
    val startMeetingRecording: (String?) -> Unit = {},
    val stopMeetingRecording: () -> Unit = {},
)

enum class CardArea { MAIN, SIDE, BOTTOM }

/** Dashboard pages, swiped (or volume keys). A page with no cards turned on is left out. */
enum class DeskPage(val title: String) { HOME("Home"), FOCUS("Focus"), MAC("Mac") }

/**
 * The phone's own Home page (no Mac grid) follows the display preset: a Display leads with the
 * clock, today and the meeting line; a Controller leads with the scene and LED buttons so a small
 * screen needs no scrolling. Every card stays on its page either way.
 */
object PresetHome {
    fun controlsFirst(role: DisplayRole): Boolean = role == DisplayRole.CONTROLLER
}

/**
 * One section of the dashboard. To add a feature: write a DashCard and put it in [DashCards.all].
 * On the HOME page, MAIN is the big left column (top in portrait), SIDE the right column and
 * BOTTOM the full-width row. Other pages show their cards as panels. The id is what the Mac hub
 * turns on or off; add new ids to Cards.IDS too.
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
        DashCard("mode", DeskPage.HOME, CardArea.MAIN) { s, _ -> s.hubDesk?.let { HubSceneBanner(s, it) } ?: ModeBanner(s.phoneMode, s.inGrid, s.compact) },
        DashCard("meeting", DeskPage.HOME, CardArea.MAIN) { s, a -> MeetingLine(s, a) },
        DashCard("agenda", DeskPage.HOME, CardArea.SIDE, title = "Today") { s, a -> AgendaCard(s, a) },
        DashCard("weather", DeskPage.HOME, CardArea.MAIN) { s, a -> WeatherLine(s, a) },
        DashCard("displays", DeskPage.HOME, CardArea.SIDE) { s, a -> DisplaysCard(s, a) },
        DashCard("led", DeskPage.HOME, CardArea.SIDE, title = "LED panel") { s, _ ->
            // Room for the cell padding, the card title (not when compact) and the label under the picture.
            val max = if (s.inGrid) (s.cellHeight - (if (s.compact) 44f else 78f)).coerceIn(48f, 220f).dp else 150.dp
            LedMirror(s.ledStatus, s.hubUrl, maxSize = max)
        },
        DashCard("controls", DeskPage.HOME, CardArea.BOTTOM) { s, a -> ControlsRow(s, a) },

        DashCard("pomodoro", DeskPage.FOCUS, title = "Focus timer") { s, a -> PomodoroCard(s, a) },
        DashCard("notes", DeskPage.FOCUS, title = "Notes") { s, a -> NotesCard(s, a) },
        DashCard("meeting_notes", DeskPage.FOCUS, title = "Meeting notes") { s, a -> MeetingNotesCard(s, a) },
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
    val dateStr = SimpleDateFormat(dateSkeleton(), Locale.getDefault()).format(Date(s.now))
    if (Desk.pixel) {
        val dot = (s.clockSize / 12f).coerceIn(3f, 11f).dp
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixelText(text = time, dot = dot, color = Desk.clock)
            if (suffix.isNotEmpty()) {
                PixelText(text = suffix, dot = (dot.value * 0.4f).coerceAtLeast(2f).dp, color = Desk.dim)
            }
        }
        Text(
            dateStr.uppercase(Locale.getDefault()),
            fontSize = if (s.inGrid) (s.clockSize * 0.18f).coerceIn(11f, 18f).sp else (s.clockSize * 0.15f).coerceIn(14f, 24f).sp,
            fontFamily = FontFamily.Monospace,
            color = Desk.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (s.inGrid) 6.dp else 10.dp),
        )
        return
    }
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
        dateStr,
        fontSize = if (s.inGrid) (s.clockSize * 0.2f).coerceIn(13f, 22f).sp else (s.clockSize * 0.17f).coerceIn(18f, 30f).sp,
        color = Desk.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = if (s.inGrid) 2.dp else 6.dp),
    )
}

private fun dateSkeleton(): String =
    android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
        ?: (DateFormat.getDateInstance(DateFormat.FULL) as? SimpleDateFormat)?.toPattern() ?: "EEEE d MMMM"

@Composable
private fun ModeBanner(mode: DeskMode?, inGrid: Boolean = false, compact: Boolean = false) {
    if (mode == null) return
    val c = Color(mode.color)
    val shape = RoundedCornerShape(if (Desk.pixel) Desk.corner else if (compact) 12.dp else 16.dp)
    Row(
        Modifier
            .padding(top = if (inGrid) 0.dp else 18.dp)
            .clip(shape)
            .background(c.copy(alpha = 0.16f))
            .border(1.dp, c.copy(alpha = 0.6f), shape)
            .padding(horizontal = if (compact) 12.dp else 18.dp, vertical = if (compact) 5.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(mode.emoji, fontSize = if (compact) 18.sp else 26.sp)
        Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
        Text(
            if (Desk.pixel) mode.label.uppercase(Locale.ROOT) else mode.label,
            fontSize = if (compact) 18.sp else 26.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = if (Desk.pixel) FontFamily.Monospace else null,
            color = c,
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoLine(
    icon: String,
    text: String,
    sub: String? = null,
    color: Color = Desk.clock,
    inGrid: Boolean = false,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .padding(top = if (inGrid) 0.dp else 18.dp)
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickableNoRipple(onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = if (compact) 19.sp else 26.sp)
        Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = color)) { append(text) }
                if (sub != null) withStyle(SpanStyle(color = Desk.dim, fontSize = if (compact) 13.sp else 17.sp)) { append("  $sub") }
            },
            fontSize = if (compact) 16.sp else 21.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Today's meetings from this phone and the Mac, merged (same meeting in both shows once).
 * Fits as many rows as the cell holds, then "+N more".
 */
@Composable
private fun AgendaCard(s: DashState, a: DashActions) {
    val items = Agenda.today(s.agenda, s.now)
    val phoneOff = s.calendarOff
    if (items.isEmpty()) {
        Text("No more meetings today", color = Desk.dim, fontSize = 18.sp)
    } else {
        val room = if (s.inGrid) ((s.cellHeight - AGENDA_FRAME_DP - (if (phoneOff) 22f else 0f)) / AGENDA_ROW_DP).toInt().coerceAtLeast(1) else 6
        val shown = if (items.size > room) items.take((room - 1).coerceAtLeast(1)) else items
        for (it in shown) AgendaRow(it, s)
        if (items.size > shown.size) Text("+${items.size - shown.size} more today", color = Desk.dim, fontSize = 13.sp)
    }
    if (phoneOff) {
        Text(
            "Phone calendar is off · tap to allow",
            color = Desk.muted, fontSize = 13.sp,
            modifier = Modifier.padding(top = 6.dp).clickableNoRipple(a.allowCalendar),
        )
    }
}

// Measured: card title and padding take about 60 dp; a row (two tight lines + 4 dp) about 41 dp.
private const val AGENDA_FRAME_DP = 60f
private const val AGENDA_ROW_DP = 44f

@Composable
private fun AgendaRow(it: AgendaItem, s: DashState) {
    val running = it.begin <= s.now
    val color = if (running) Desk.now else Desk.text
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(
            if (running) "now" else hm(it.begin, s.settings.hour12),
            color = if (running) Desk.now else Desk.muted, fontSize = 15.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(64.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(it.title, color = color, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${if (running) "ends" else "until"} ${hm(it.end, s.settings.hour12)} · ${it.source}",
                color = Desk.dim, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun hm(ms: Long, hour12: Boolean): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val (t, ampm) = DashLogic.clockParts(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), hour12)
    return if (ampm.isBlank()) t else "$t $ampm"
}

@Composable
private fun MeetingLine(s: DashState, a: DashActions) {
    // s.meeting comes from both calendars (this phone's and the Mac's), merged.
    if (s.calendarOff && s.hubDesk?.meeting == null && s.agenda.isEmpty()) {
        InfoLine("📅", "Calendar is off", "tap to allow", inGrid = s.inGrid, compact = s.compact, onClick = a.allowCalendar)
        return
    }
    // A meeting running on the Mac that the agenda doesn't have (an older hub sends no agenda).
    val hubMeeting = s.hubDesk?.meeting?.takeIf { it.source == "mac" && it.title.isNotBlank() }
    if (s.meeting !is Meeting.Now && hubMeeting != null) {
        val left = ((hubMeeting.endsAt - s.now) / 60_000).toInt().coerceAtLeast(0)
        InfoLine("🔴", hubMeeting.title, "ends ${DashLogic.inMinutes(left)}", color = Desk.now, inGrid = s.inGrid, compact = s.compact)
        return
    }
    when (val m = s.meeting) {
        is Meeting.Now -> InfoLine("🔴", m.event.title, "ends ${DashLogic.inMinutes(m.minutesLeft)}", color = Desk.now, inGrid = s.inGrid, compact = s.compact)
        is Meeting.Next -> InfoLine("📅", m.event.title, DashLogic.inMinutes(m.minutesUntil), inGrid = s.inGrid, compact = s.compact)
        Meeting.Free -> InfoLine("📅", "No more meetings today", inGrid = s.inGrid, compact = s.compact)
    }
}

@Composable
private fun WeatherLine(s: DashState, a: DashActions) {
    when (val w = s.weather) {
        WeatherState.Off -> InfoLine("🌤️", "Set weather city", "tap to add", color = Desk.muted, inGrid = s.inGrid, compact = s.compact, onClick = a.pickCity)
        WeatherState.Loading -> InfoLine("☁️", "Loading weather…", color = Desk.dim, inGrid = s.inGrid, compact = s.compact)
        is WeatherState.Failed -> InfoLine("☁️", w.message, "tap to edit", color = Desk.dim, inGrid = s.inGrid, compact = s.compact, onClick = a.pickCity)
        is WeatherState.Ok -> InfoLine(w.weather.kind.icon, "${w.weather.tempC}°C · ${w.weather.kind.label}", w.weather.city, inGrid = s.inGrid, compact = s.compact, onClick = a.pickCity)
    }
}

@Composable
private fun DisplaysCard(s: DashState, a: DashActions) {
    s.hubDesk?.let { desk ->
        HubDisplaysCard(s, a, desk)
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        val led = s.displays.firstOrNull { it.first.kind == DisplayKind.LED }
        // One LED picture per page: the live mirror when it is shown, else this stand-in.
        if (led != null && !s.ledMirrorShown) {
            LedBezel(led.second)
            Spacer(Modifier.size(14.dp))
        }
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Screens", color = Desk.dim, fontSize = 14.sp)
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
            DeskButton("Open Studio", onClick = a.openLoyStudio, small = true)
        }
    }
}

/** Connected to LOY Studio: the desk's scene (Away and Night have no mode) and why it is on. */
@Composable
private fun HubSceneBanner(s: DashState, desk: HubDesk) {
    val scene = desk.scenes.firstOrNull { it.id == desk.scene } ?: return
    val c = Color(scene.color)
    val shape = RoundedCornerShape(if (Desk.pixel) Desk.corner else if (s.compact) 10.dp else 14.dp)
    Row(
        Modifier.padding(top = if (s.inGrid) 0.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (Desk.pixel) scene.label.uppercase(Locale.ROOT) else scene.label,
            fontSize = if (s.compact) 17.sp else 24.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = if (Desk.pixel) FontFamily.Monospace else null,
            color = c,
            maxLines = 1,
            modifier = Modifier
                .clip(shape)
                .background(c.copy(alpha = 0.16f))
                .border(1.dp, c.copy(alpha = 0.6f), shape)
                .padding(horizontal = if (s.compact) 12.dp else 16.dp, vertical = if (s.compact) 4.dp else 8.dp),
        )
        desk.autoReason?.let {
            Text(
                "Auto: $it",
                color = Desk.muted,
                fontSize = if (s.compact) 12.sp else 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Connected to LOY Studio: the whole desk, every display the hub knows, with live LED status & controls. */
@Composable
private fun HubDisplaysCard(s: DashState, a: DashActions, desk: HubDesk) {
    val scene = desk.scenes.firstOrNull { it.id == desk.scene }
    val led = desk.led
    val ledDisplay = s.displays.firstOrNull { it.first.kind == DisplayKind.LED }?.first
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (s.inGrid) 6.dp else 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Desk · ${desk.hub}",
                color = Desk.dim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                scene?.label ?: "No scene",
                color = scene?.let { Color(it.color) } ?: Desk.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        desk.autoReason?.let {
            Text("Automatic: $it", color = Desk.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // Live Mac LED panel row with direct power & brightness controls
        val ledOnline = led?.connected == true
        val ledSub = when {
            led == null -> "on the Mac"
            !led.connected -> "not connected"
            !led.powerOn -> "screen off"
            !led.nowPlaying.isNullOrBlank() -> led.nowPlaying + (led.brightness?.let { " · $it/15" } ?: "")
            led.brightness != null -> "on · ${led.brightness}/15"
            else -> "connected"
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (ledOnline) Desk.ok else Desk.off))
            Column(Modifier.weight(1f)) {
                Text(
                    "💡 " + (led?.name ?: "LED panel"),
                    color = Desk.text,
                    fontSize = if (s.inGrid) 14.sp else 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(ledSub, color = Desk.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (ledDisplay != null && ledOnline) {
                DeskButton(if (led?.powerOn == false) "Off" else "On", active = led?.powerOn != false, small = true, onClick = { a.togglePower(ledDisplay) })
                DeskButton("☀−", small = true, onClick = { a.brightness(ledDisplay, -2) })
                DeskButton("☀+", small = true, onClick = { a.brightness(ledDisplay, 2) })
            }
        }
        for (d in desk.displays.filter { it.kind != "led" }) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (d.online != false) Desk.ok else Desk.off))
                Spacer(Modifier.width(8.dp))
                Text(
                    (when (d.kind) { "android" -> "📱 "; else -> "🖥️ " }) + d.name,
                    color = Desk.text, fontSize = if (s.inGrid) 14.sp else 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(
                    when (d.online) { true -> "connected"; false -> "offline"; null -> "" },
                    color = Desk.muted, fontSize = 12.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsRow(s: DashState, a: DashActions) {
    val gap = if (s.inGrid) 6.dp else 10.dp
    s.hubDesk?.let { desk ->
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            for (sc in desk.scenes) {
                DeskButton(sc.label, active = desk.scene == sc.id, small = s.inGrid, onClick = { a.chooseScene(if (desk.scene == sc.id) null else sc.id) })
            }
        }
        return
    }
    val led = s.displays.firstOrNull { it.first.kind == DisplayKind.LED }
    val ledOnline = led?.second?.online == true
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        for (m in DeskMode.entries) {
            DeskButton("${m.emoji} ${m.label}", active = s.phoneMode == m, small = s.inGrid, onClick = { a.setMode(if (s.phoneMode == m) null else m) })
        }
        if (s.phoneMode != null) DeskButton("Clear", small = s.inGrid, onClick = { a.setMode(null) })
        if (led != null) {
            DeskButton("💡 LED on/off", enabled = ledOnline, small = s.inGrid, onClick = { a.togglePower(led.first) })
            DeskButton("☀ −", enabled = ledOnline, small = s.inGrid, onClick = { a.brightness(led.first, -2) })
            DeskButton("☀ +", enabled = ledOnline, small = s.inGrid, onClick = { a.brightness(led.first, 2) })
        }
    }
}
