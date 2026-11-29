package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.data.Pomodoro
import io.github.wahdanz.deskpanel.displays.LedStatus
import io.github.wahdanz.deskpanel.logic.CalEvent
import io.github.wahdanz.deskpanel.logic.DeskMode
import org.json.JSONObject

/** The desk state from the hub, as the phone shows it. */
data class HubDesk(
    val hub: String,
    val scene: String?,
    val mode: DeskMode?,
    val scenes: List<HubScene>,
    val timer: Pomodoro,
    val displays: List<HubDisplay>,
    /** Why the scene is on, when a rule set it ("Standup in the Mac calendar"). */
    val autoReason: String? = null,
    val meeting: HubMeeting? = null,
    /** Today's meetings from the Mac calendar (titles cut to 24 characters); merged with the phone's. */
    val agenda: List<CalEvent> = emptyList(),
    val alerts: List<HubAlert> = emptyList(),
    /** Vibrate on new alerts (set on the Mac). */
    val buzz: Boolean = false,
    /** This display as seen by the hub (id, name, role). */
    val you: HubYou? = null,
    /** Live status of the LED panel connected to the Mac hub (if any). */
    val led: LedStatus? = null,
    /** Weather shared from the Mac hub (cached reading or configured city). */
    val weather: HubWeather? = null,
) {
    companion object {
        fun parse(j: JSONObject): HubDesk {
            val t = j.optJSONObject("timer") ?: JSONObject()
            val phase = when (t.optString("phase")) {
                "focus" -> Pomodoro.Phase.FOCUS
                "break" -> Pomodoro.Phase.BREAK
                else -> Pomodoro.Phase.IDLE
            }
            val scenes = j.optJSONArray("scenes")
            val displays = j.optJSONArray("displays")
            return HubDesk(
                hub = j.optString("hub").ifBlank { "Mac" },
                scene = if (j.isNull("scene")) null else j.optString("scene").ifBlank { null },
                mode = if (j.isNull("mode")) null else DeskMode.fromId(j.optString("mode")),
                scenes = (0 until (scenes?.length() ?: 0)).mapNotNull { scenes!!.optJSONObject(it) }.map {
                    HubScene(it.optString("id"), it.optString("label"), parseColor(it.optString("color")))
                },
                timer = Pomodoro(phase, t.optLong("endsAt")),
                displays = (0 until (displays?.length() ?: 0)).mapNotNull { displays!!.optJSONObject(it) }.map {
                    HubDisplay(it.optString("name"), it.optString("kind"), if (it.isNull("online")) null else it.optBoolean("online"))
                },
                autoReason = j.optJSONObject("auto")?.let { a -> if (a.isNull("reason")) null else a.optString("reason").ifBlank { null } },
                meeting = j.optJSONObject("meeting")?.let { m ->
                    HubMeeting(if (m.isNull("title")) "" else m.optString("title"), m.optLong("endsAt"), m.optString("source"))
                },
                agenda = j.optJSONArray("agenda").let { a ->
                    (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.mapNotNull {
                        val title = if (it.isNull("title")) "" else it.optString("title").trim()
                        val begin = it.optLong("startsAt")
                        val end = it.optLong("endsAt")
                        if (title.isBlank() || end <= begin) null else CalEvent(title, begin, end)
                    }
                },
                buzz = j.optBoolean("buzz"),
                alerts = j.optJSONArray("alerts").let { a ->
                    (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map { HubAlert(it.optString("id"), it.optString("text")) }
                },
                you = j.optJSONObject("you")?.let { y ->
                    HubYou(
                        id = y.optString("id"),
                        name = y.optString("name"),
                        role = y.optString("role").ifBlank { "display" },
                    )
                },
                led = j.optJSONObject("led")?.let { l ->
                    val prev = if (l.isNull("preview")) null else l.optString("preview").ifBlank { null }
                    LedStatus(
                        connected = l.optBoolean("connected", false),
                        powerOn = l.optBoolean("powerOn", true),
                        brightness = if (l.has("brightness") && !l.isNull("brightness")) l.optInt("brightness") else null,
                        name = if (l.isNull("name")) null else l.optString("name").ifBlank { null },
                        nowPlaying = if (l.isNull("nowPlaying")) null else l.optString("nowPlaying").ifBlank { null },
                        nowPlayingGif = prev?.substringAfterLast('/')?.takeIf { it.endsWith(".gif") },
                        preview = prev,
                    )
                },
                weather = j.optJSONObject("weather")?.let { w ->
                    val city = if (w.isNull("city")) "" else w.optString("city").trim()
                    if (city.isBlank()) null else HubWeather(
                        city = city,
                        tempC = if (w.has("tempC") && !w.isNull("tempC")) w.optInt("tempC") else null,
                        code = if (w.has("code") && !w.isNull("code")) w.optInt("code") else null,
                        isDay = w.optBoolean("isDay", true),
                    )
                },
            )
        }

        private fun parseColor(hex: String): Long =
            hex.removePrefix("#").toLongOrNull(16)?.let { 0xFF000000 or it } ?: 0xFF64748B
    }
}

data class HubScene(val id: String, val label: String, val color: Long)

/** online = null: the hub doesn't know (the LED panel's link is on the Mac). */
data class HubDisplay(val name: String, val kind: String, val online: Boolean?)

data class HubMeeting(val title: String, val endsAt: Long, val source: String)

data class HubAlert(val id: String, val text: String)

data class HubYou(val id: String, val name: String, val role: String)

data class HubWeather(val city: String, val tempC: Int? = null, val code: Int? = null, val isDay: Boolean = true)
