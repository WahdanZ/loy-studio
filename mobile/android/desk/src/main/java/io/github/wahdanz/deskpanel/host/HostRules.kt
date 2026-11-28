package io.github.wahdanz.deskpanel.host

import io.github.wahdanz.deskpanel.logic.DashLogic
import org.json.JSONArray
import org.json.JSONObject

/**
 * Port of app/desk_rules.py for a phone-hosted desk:
 * Meeting (host phone calendar + other phones' signals), Night hours, and Meeting soon alert.
 */
object HostRules {
    data class RuleDef(
        val id: String,
        val scene: String?,
        val priority: Int,
        val defaultOn: Boolean,
        val label: String,
        val detail: String,
    )

    val RULES: List<RuleDef> = listOf(
        RuleDef(
            id = "meeting",
            scene = "meeting",
            priority = 10,
            defaultOn = true,
            label = "Meeting in a calendar",
            detail = "From this phone's calendar or another phone's calendar. Ends with the meeting.",
        ),
        RuleDef(
            id = "night",
            scene = "night",
            priority = 4,
            defaultOn = true,
            label = "Night",
            detail = "During the night hours. The LED panel turns off.",
        ),
    )

    val ALERT_RULES: List<RuleDef> = listOf(
        RuleDef(
            id = "meeting_soon",
            scene = null,
            priority = 0,
            defaultOn = true,
            label = "Meeting soon",
            detail = "Alert 5 minutes before a meeting.",
        ),
    )

    val ALL_RULES: List<RuleDef> = RULES + ALERT_RULES

    data class Settings(
        val enabled: Boolean = false,
        val rules: Map<String, Boolean> = ALL_RULES.associate { it.id to it.defaultOn },
        val nightFrom: String = "22:00",
        val nightTo: String = "07:00",
        val alertLed: Boolean = true,
        val alertBuzz: Boolean = true,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("enabled", enabled)
            .put("rules", JSONObject().apply { rules.forEach { (k, v) -> put(k, v) } })
            .put("nightFrom", nightFrom)
            .put("nightTo", nightTo)
            .put("alertLed", alertLed)
            .put("alertBuzz", alertBuzz)
    }

    data class Signals(
        val minuteOfDay: Int = -1,
        val phoneMeetings: List<String> = emptyList(),
        val phoneNext: List<Long> = emptyList(),
    )

    data class Alert(
        val id: String,
        val kind: String,
        val level: String,
        val text: String,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("text", text)
            .put("level", level)
    }

    fun cleanSettings(raw: JSONObject?): Settings {
        val base = Settings()
        if (raw == null) return base
        val enabled = if (raw.has("enabled") && raw.get("enabled") is Boolean) raw.getBoolean("enabled") else base.enabled
        val rulesMap = base.rules.toMutableMap()
        val rawRules = raw.optJSONObject("rules")
        if (rawRules != null) {
            val keys = rawRules.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k in rulesMap && rawRules.get(k) is Boolean) {
                    rulesMap[k] = rawRules.getBoolean(k)
                }
            }
        }
        val nightFrom = raw.optString("nightFrom").trim().takeIf { DashLogic.minutesOf(it) != null } ?: base.nightFrom
        val nightTo = raw.optString("nightTo").trim().takeIf { DashLogic.minutesOf(it) != null } ?: base.nightTo
        val alertLed = if (raw.has("alertLed") && raw.get("alertLed") is Boolean) raw.getBoolean("alertLed") else base.alertLed
        val alertBuzz = if (raw.has("alertBuzz") && raw.get("alertBuzz") is Boolean) raw.getBoolean("alertBuzz") else base.alertBuzz
        return Settings(enabled, rulesMap, nightFrom, nightTo, alertLed, alertBuzz)
    }

    fun activeRule(signals: Signals, settings: Settings): Pair<RuleDef, String>? {
        if (!settings.enabled) return null
        val matched = mutableListOf<Pair<RuleDef, String>>()
        for (rule in RULES) {
            if (settings.rules[rule.id] != true) continue
            val reason = reasonFor(rule.id, signals, settings) ?: continue
            matched.add(rule to reason)
        }
        return matched.maxByOrNull { it.first.priority }
    }

    private fun reasonFor(rid: String, signals: Signals, settings: Settings): String? = when (rid) {
        "meeting" -> signals.phoneMeetings.firstOrNull()?.let { "A meeting in $it's calendar" }
        "night" -> if (signals.minuteOfDay >= 0 && DashLogic.inWindow(settings.nightFrom, settings.nightTo, signals.minuteOfDay)) {
            "Night hours (${settings.nightFrom}–${settings.nightTo})"
        } else null
        else -> null
    }

    fun meetingSoonAlerts(signals: Signals, settings: Settings, nowMs: Long): List<Alert> {
        if (!settings.enabled || settings.rules["meeting_soon"] != true) return emptyList()
        if (signals.phoneMeetings.isNotEmpty()) return emptyList()
        for (startsAt in signals.phoneNext) {
            val mins = ((startsAt - nowMs + 59_999L) / 60_000L).toInt()
            if (mins in 0..5) {
                val text = if (mins > 0) "A meeting in $mins min" else "A meeting starts now"
                return listOf(Alert("meeting_soon:phone:A meeting", "meeting_soon", "info", text))
            }
        }
        return emptyList()
    }

    fun ruleListJson(): JSONArray {
        val arr = JSONArray()
        for (r in ALL_RULES) {
            arr.put(JSONObject().put("id", r.id).put("label", r.label).put("detail", r.detail))
        }
        return arr
    }
}
