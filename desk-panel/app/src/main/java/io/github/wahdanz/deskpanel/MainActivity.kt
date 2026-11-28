package io.github.wahdanz.deskpanel

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.wahdanz.deskpanel.ui.DeskPanelApp
import io.github.wahdanz.deskpanel.ui.DeskTheme
import io.github.wahdanz.deskpanel.ui.SettingsActions
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The home screen. Chosen as the home app, it is what the phone shows after Home. */
class MainActivity : ComponentActivity() {
    private val ctl get() = (application as DeskApp).controller
    private var charging = false

    private val calendarPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) openAppSettings()
        ctl.loadEvents()
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            applyKeepAwake()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        hideSystemBars()
        ctl.start()

        val settingsActions = SettingsActions(
            allowCalendar = { calendarPermission.launch(Manifest.permission.READ_CALENDAR) },
            openHomeSettings = ::openHomeSettings,
            isDefaultHome = ::isDefaultHome,
        )
        setContent { DeskTheme { DeskPanelApp(ctl, settingsActions) } }

        ContextCompat.registerReceiver(this, battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)

        // Screen care: keep awake (always, or while charging) and dim the backlight at night.
        lifecycleScope.launch {
            ctl.settings.combine(ctl.night) { s, night -> s to night }.collect { (_, night) ->
                applyKeepAwake()
                window.attributes = window.attributes.apply {
                    screenBrightness = if (night) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        ctl.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while we are already in front: back to the dashboard.
        ctl.homePressed()
    }

    override fun onDestroy() {
        unregisterReceiver(battery)
        super.onDestroy()
    }

    private fun applyKeepAwake() {
        val on = ctl.settings.value.keepAwake == "always" || charging
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun isDefaultHome(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val ri = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == packageName
    }

    private fun openHomeSettings() {
        for (action in listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) {
            try {
                startActivity(Intent(action))
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: Exception) {
        }
    }
}
