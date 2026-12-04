package io.github.wahdanz.deskpanel

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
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
import io.github.wahdanz.deskpanel.standby.NightHysteresis
import io.github.wahdanz.deskpanel.standby.NightHysteresisState
import io.github.wahdanz.deskpanel.ui.AppearanceMode
import io.github.wahdanz.deskpanel.ui.Desk as DeskPalette
import io.github.wahdanz.deskpanel.ui.DeskPanelApp
import io.github.wahdanz.deskpanel.ui.DeskTheme
import io.github.wahdanz.deskpanel.ui.Palettes
import io.github.wahdanz.deskpanel.ui.SettingsActions
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The home screen. Chosen as the home app, it is what the phone shows after Home. */
class DeskActivity : ComponentActivity() {
    private val ctl get() = Desk.controller(this)
    private var charging = false
    private var sensorManager: SensorManager? = null
    private var lightSensor: Sensor? = null
    private var hysteresis = NightHysteresisState()

    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val lux = event.values.firstOrNull() ?: return
            hysteresis = NightHysteresis.update(hysteresis, lux, System.currentTimeMillis())
            ctl.setSensorDark(hysteresis.isDark)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val calendarPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) openAppSettings()
        ctl.loadEvents()
    }

    private var pendingMicAction: (() -> Unit)? = null
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingMicAction
        pendingMicAction = null
        if (granted) {
            action?.invoke()
        } else {
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) openAppSettings()
            ctl.hub.say("Microphone permission is needed to transcribe meetings")
        }
    }

    private fun requestMicAndRun(onGranted: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onGranted()
        } else {
            pendingMicAction = onGranted
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            ctl.setCharging(charging)
            applyKeepAwake()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        hideSystemBars()
        ctl.start()
        DeskPalette.palette = Palettes.resolve(
            mode = AppearanceMode.fromKey(ctl.settings.value.appearance),
            isNight = ctl.night.value,
            pixelLook = ctl.settings.value.pixelLook,
        )

        val settingsActions = SettingsActions(
            allowCalendar = { calendarPermission.launch(Manifest.permission.READ_CALENDAR) },
            allowMusic = { tryStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            openHomeSettings = ::openHomeSettings,
            isDefaultHome = ::isDefaultHome,
            requestMic = ::requestMicAndRun,
        )
        setContent { DeskTheme { DeskPanelApp(ctl, settingsActions) } }

        ContextCompat.registerReceiver(this, battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)

        // Screen care: keep awake (always, or while charging) and dim / Red Night when dark.
        lifecycleScope.launch {
            combine(ctl.settings, ctl.night, ctl.sensorDark) { s, schedNight, luxDark ->
                Triple(s, schedNight, luxDark)
            }.collect { (s, schedNight, luxDark) ->
                val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
                val effectiveNight = schedNight || luxDark
                DeskPalette.palette = Palettes.resolve(
                    mode = AppearanceMode.fromKey(s.appearance),
                    isNight = effectiveNight,
                    systemDark = systemDark,
                    pixelLook = s.pixelLook,
                )
                applyKeepAwake()
                applyOrientationPreference(s.orientationMode)
                window.attributes = window.attributes.apply {
                    screenBrightness = when {
                        s.screenBrightnessPct in 10..100 -> s.screenBrightnessPct / 100f
                        schedNight && s.nightDim -> 0.08f
                        else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        ctl.onResume()
        lifecycleScope.launch { io.github.wahdanz.deskpanel.update.AppUpdater.get(this@DeskActivity).maybeDailyCheck() }
        lightSensor?.let { sensorManager?.registerListener(lightListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while we are in front: back to the dashboard.
        ctl.homePressed()
    }

    /** Volume keys move between pages (Settings can turn this off). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> 1
            KeyEvent.KEYCODE_VOLUME_UP -> -1
            else -> 0
        }
        if (step != 0 && ctl.settings.value.volumeKeysPages) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) ctl.stepPage(step)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(lightListener)
        ctl.updateFinder(false)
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

    private fun applyOrientationPreference(mode: String) {
        val desired = when (mode) {
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
        if (requestedOrientation != desired) {
            requestedOrientation = desired
        }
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

    private fun tryStart(i: Intent) {
        try {
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: Exception) {
        }
    }
}
