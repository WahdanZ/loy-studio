package io.github.wahdanz.deskpanel

import android.content.Context

object Desk {
    @Volatile
    private var instance: DeskController? = null

    fun controller(context: Context): DeskController =
        instance ?: synchronized(this) {
            instance ?: DeskController(context.applicationContext).also { instance = it }
        }
}
