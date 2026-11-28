package io.github.wahdanz.deskpanel.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LaunchableApp(val label: String, val component: ComponentName, val icon: ImageBitmap)

/** The app drawer: every app with a launcher icon (except Desk Panel itself). */
class AppsRepo(private val context: Context) {

    suspend fun load(iconPx: Int = 128): List<LaunchableApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .mapNotNull { ri ->
                try {
                    val icon = ri.loadIcon(pm).toBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888).asImageBitmap()
                    LaunchableApp(
                        label = ri.loadLabel(pm).toString(),
                        component = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name),
                        icon = icon,
                    )
                } catch (_: Exception) {
                    null
                }
            }
            .sortedBy { it.label.lowercase() }
    }

    fun launch(app: LaunchableApp) {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(i)
    }

    fun openAppInfo(app: LaunchableApp) {
        val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(android.net.Uri.fromParts("package", app.component.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    }
}
