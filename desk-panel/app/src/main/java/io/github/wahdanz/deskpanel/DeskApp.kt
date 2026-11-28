package io.github.wahdanz.deskpanel

import android.app.Application

class DeskApp : Application() {
    lateinit var controller: DeskController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = DeskController(this)
    }
}
