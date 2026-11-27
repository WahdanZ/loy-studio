package io.github.wahdanz.loystudio.display

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Phone-alert settings (edited in the app's Phone alerts card, LoyDisplayPlugin get/setAlertSettings).
 *
 * {
 *   notify:     { enabled, allApps, apps: [package], durationS, showSender, quietEnabled, quietFrom, quietTo },
 *   hydration:  { enabled, everyMin, from, to, flashPanel },
 *   disconnectAlert: true,
 *   seenApps:   [{ pkg, label, ts }]   apps that posted notifications lately (to pick from)
 * }
 * Everything stays on the phone.
 */
class AlertSettings(context: Context) {
    private val prefs = context.getSharedPreferences("loy_alerts", Context.MODE_PRIVATE)

    @Synchronized
    fun get(): JSONObject {
        val saved = runCatching { JSONObject(prefs.getString("settings", "{}") ?: "{}") }.getOrElse { JSONObject() }
        return merge(defaults(), saved)
    }

    /** Merge a partial update from the app (only known keys). */
    @Synchronized
    fun update(patch: JSONObject): JSONObject {
        val cur = get()
        for (key in listOf("notify", "hydration")) {
            val p = patch.optJSONObject(key) ?: continue
            val c = cur.getJSONObject(key)
            for (k in p.keys()) if (c.has(k)) c.put(k, p.get(k))
        }
        if (patch.has("disconnectAlert")) cur.put("disconnectAlert", patch.getBoolean("disconnectAlert"))
        save(cur)
        return cur
    }

    /** Remember an app that posted a notification, so the user can pick it (last 40, newest first). */
    @Synchronized
    fun recordSeen(pkg: String, label: String) {
        val cur = get()
        val old = cur.getJSONArray("seenApps")
        val list = JSONArray().put(JSONObject().put("pkg", pkg).put("label", label).put("ts", System.currentTimeMillis()))
        for (i in 0 until old.length()) {
            val o = old.getJSONObject(i)
            if (o.optString("pkg") != pkg && list.length() < 40) list.put(o)
        }
        cur.put("seenApps", list)
        save(cur)
    }

    private fun save(o: JSONObject) = prefs.edit().putString("settings", o.toString()).apply()

    companion object {
        /** Messaging and call apps picked by default, so the panel only shows what matters. */
        val DEFAULT_APPS = listOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
            "com.google.android.apps.messaging", "com.samsung.android.messaging",
            "com.google.android.dialer", "com.samsung.android.dialer", "com.android.server.telecom",
            "com.facebook.orca", "com.microsoft.teams", "com.Slack", "com.discord",
        )

        fun defaults(): JSONObject = JSONObject()
            .put(
                "notify",
                JSONObject().put("enabled", false).put("allApps", false).put("apps", JSONArray(DEFAULT_APPS))
                    .put("durationS", 8).put("showSender", true)
                    .put("quietEnabled", true).put("quietFrom", "22:00").put("quietTo", "07:00"),
            )
            .put(
                "hydration",
                JSONObject().put("enabled", false).put("everyMin", 60).put("from", "09:00").put("to", "18:00").put("flashPanel", true),
            )
            .put("disconnectAlert", true)
            .put("seenApps", JSONArray())

        private fun merge(base: JSONObject, saved: JSONObject): JSONObject {
            for (k in saved.keys()) {
                val b = base.opt(k)
                val v = saved.get(k)
                if (b is JSONObject && v is JSONObject) merge(b, v) else if (base.has(k)) base.put(k, v)
            }
            return base
        }

        /** Minutes since midnight for "HH:MM" (bad input -> null). */
        fun minutes(hhmm: String): Int? {
            val m = Regex("^(\\d{1,2}):(\\d{2})$").find(hhmm.trim()) ?: return null
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            return if (h in 0..23 && min in 0..59) h * 60 + min else null
        }

        /** True when `now` is inside from..to (a window past midnight such as 22:00-07:00 works too). */
        fun inWindow(from: String, to: String, now: Calendar = Calendar.getInstance()): Boolean {
            val f = minutes(from) ?: return false
            val t = minutes(to) ?: return false
            val n = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            return if (f <= t) n in f until t else n >= f || n < t
        }
    }
}
