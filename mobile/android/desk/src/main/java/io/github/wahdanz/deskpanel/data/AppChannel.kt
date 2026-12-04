package io.github.wahdanz.deskpanel.data

/**
 * Which build this is. Users install one app, LOY Studio. "LOY Dev" (package suffix `.dev`) is a
 * development build that installs beside it, keeps its own data and never takes release updates.
 */
object AppChannel {
    fun isDev(packageName: String) = packageName.endsWith(".dev")

    /** SharedPreferences file of each [AppBackup.PREF_STORES] store. */
    fun prefsName(store: String, packageName: String): String = when (store) {
        AppBackup.DESK -> if (isDev(packageName)) "desk_panel_dev" else "desk_panel"
        "alerts" -> "loy_alerts"
        "display" -> "loy_display"
        "updater" -> "loy_updater"
        else -> throw IllegalArgumentException(store)
    }
}
