package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.data.Pomodoro
import org.json.JSONObject

/** Live admin view sent by the Mac hub to connected remotes (no deck commands). */
data class AdminState(
    val hub: String,
    val scene: String?,
    val scenes: List<HubScene>,
    val timer: Pomodoro,
    val autoReason: String?,
    val displayList: List<AdminDisplay>,
    val catalog: List<CatalogCard>,
    val joins: List<AdminJoin>,
    val rules: AdminRules,
    val ruleList: List<RuleDef>,
) {
    companion object {
        fun parse(j: JSONObject): AdminState {
            val base = HubDesk.parse(j)
            val displaysArr = j.optJSONArray("displayList")
            val displayList = (0 until (displaysArr?.length() ?: 0))
                .mapNotNull { displaysArr!!.optJSONObject(it) }
                .map { d ->
                    val layoutsObj = d.optJSONObject("layouts")
                    val layouts = mutableMapOf<String, List<LayoutItem>>()
                    if (layoutsObj != null) {
                        val keys = layoutsObj.keys()
                        while (keys.hasNext()) {
                            val sid = keys.next()
                            layouts[sid] = DeskGrid.parse(layoutsObj.optJSONArray(sid))
                        }
                    }
                    val customArr = d.optJSONArray("custom")
                    val custom = (0 until (customArr?.length() ?: 0)).map { customArr!!.optString(it) }.toSet()
                    AdminDisplay(
                        id = d.optString("id"),
                        name = d.optString("name"),
                        kind = d.optString("kind").ifBlank { "browser" },
                        role = d.optString("role").ifBlank { "display" },
                        online = d.optBoolean("online"),
                        alerts = d.optBoolean("alerts"),
                        layouts = layouts,
                        custom = custom,
                    )
                }

            val catArr = j.optJSONArray("catalog")
            val catalog = (0 until (catArr?.length() ?: 0))
                .mapNotNull { catArr!!.optJSONObject(it) }
                .map { c ->
                    val kindsArr = c.optJSONArray("kinds")
                    val kinds = (0 until (kindsArr?.length() ?: 0)).map { kindsArr!!.optString(it) }.toSet()
                    CatalogCard(
                        id = c.optString("id"),
                        label = c.optString("label").ifBlank { c.optString("id") },
                        kinds = kinds,
                        w = c.optInt("w", 2).coerceIn(1, 4),
                        h = c.optInt("h", 1).coerceIn(1, 3),
                    )
                }

            val joinsArr = j.optJSONArray("joins")
            val joins = (0 until (joinsArr?.length() ?: 0))
                .mapNotNull { joinsArr!!.optJSONObject(it) }
                .map { x ->
                    AdminJoin(
                        id = x.optString("id"),
                        name = x.optString("name"),
                        kind = x.optString("kind"),
                        code = x.optString("code"),
                        ip = x.optString("ip"),
                    )
                }

            val rObj = j.optJSONObject("rules") ?: JSONObject()
            val rMapObj = rObj.optJSONObject("rules") ?: JSONObject()
            val rMap = mutableMapOf<String, Boolean>()
            val rKeys = rMapObj.keys()
            while (rKeys.hasNext()) {
                val k = rKeys.next()
                rMap[k] = rMapObj.optBoolean(k)
            }
            val rules = AdminRules(
                enabled = rObj.optBoolean("enabled"),
                rules = rMap,
                alertLed = rObj.optBoolean("alertLed"),
                alertBuzz = rObj.optBoolean("alertBuzz"),
            )

            val rlArr = j.optJSONArray("ruleList")
            val ruleList = (0 until (rlArr?.length() ?: 0))
                .mapNotNull { rlArr!!.optJSONObject(it) }
                .map { r ->
                    RuleDef(
                        id = r.optString("id"),
                        label = r.optString("label"),
                        detail = r.optString("detail"),
                    )
                }

            return AdminState(
                hub = base.hub,
                scene = base.scene,
                scenes = base.scenes,
                timer = base.timer,
                autoReason = base.autoReason,
                displayList = displayList,
                catalog = catalog,
                joins = joins,
                rules = rules,
                ruleList = ruleList,
            )
        }
    }
}

data class AdminDisplay(
    val id: String,
    val name: String,
    val kind: String,
    val role: String,
    val online: Boolean,
    val alerts: Boolean,
    val layouts: Map<String, List<LayoutItem>>,
    val custom: Set<String>,
)

data class CatalogCard(
    val id: String,
    val label: String,
    val kinds: Set<String>,
    val w: Int,
    val h: Int,
)

data class AdminJoin(
    val id: String,
    val name: String,
    val kind: String,
    val code: String,
    val ip: String,
)

data class AdminRules(
    val enabled: Boolean,
    val rules: Map<String, Boolean>,
    val alertLed: Boolean,
    val alertBuzz: Boolean,
)

data class RuleDef(
    val id: String,
    val label: String,
    val detail: String,
)
