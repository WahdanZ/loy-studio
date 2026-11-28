package io.github.wahdanz.loystudio

import android.app.Application
import io.github.wahdanz.deskpanel.displays.DeskLedRegistry
import io.github.wahdanz.loystudio.display.AppDeskLed
import io.github.wahdanz.loystudio.display.DisplayHub

class LoyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DisplayHub.init(this)
        DeskLedRegistry.led = AppDeskLed(this)
    }
}
