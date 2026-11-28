package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.data.Pomodoro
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
            )
        }

        private fun parseColor(hex: String): Long =
            hex.removePrefix("#").toLongOrNull(16)?.let { 0xFF000000 or it } ?: 0xFF64748B
    }
}

data class HubScene(val id: String, val label: String, val color: Long)

/** online = null: the hub doesn't know (the LED panel's link is on the Mac). */
data class HubDisplay(val name: String, val kind: String, val online: Boolean?)
