package io.github.wahdanz.deskpanel.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Android side of [AppBackup]: reads and writes this app's stores and files. */
object BackupIo {
    private const val MEETINGS_FILE = "meeting_notes.json"

    fun fileName(now: Long = System.currentTimeMillis()) =
        "loy-backup-${SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(now))}.json"

    fun export(context: Context, appVersion: String): String {
        val pkg = context.packageName
        val prefs = AppBackup.PREF_STORES.associateWith { store ->
            context.getSharedPreferences(AppChannel.prefsName(store, pkg), Context.MODE_PRIVATE).all
        }
        val meetings = File(context.filesDir, MEETINGS_FILE).takeIf { it.isFile }?.readText(Charsets.UTF_8)
        return AppBackup.encode(pkg, appVersion, System.currentTimeMillis(), prefs, meetings)
    }

    fun read(context: Context, uri: Uri): AppBackup.Backup {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > AppBackup.MAX_BYTES) throw AppBackup.Invalid("The file is too large to be a LOY backup")
            }
            out.toByteArray()
        } ?: throw AppBackup.Invalid("Can't open that file")
        return AppBackup.decode(String(bytes, Charsets.UTF_8))
    }

    fun write(context: Context, uri: Uri, text: String) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            ?: throw java.io.IOException("Can't write that file")
    }

    /** Writes the backup into this app. Settings are replaced, meetings are added. Then restart the app. */
    fun restore(context: Context, backup: AppBackup.Backup) {
        val pkg = context.packageName
        for ((store, values) in backup.prefs) {
            val sp = context.getSharedPreferences(AppChannel.prefsName(store, pkg), Context.MODE_PRIVATE)
            val next = AppBackup.restoredStore(sp.all, values)
            val e = sp.edit().clear()
            for ((k, v) in next) {
                @Suppress("UNCHECKED_CAST")
                when (v) {
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Float -> e.putFloat(k, v)
                    is String -> e.putString(k, v)
                    is Set<*> -> e.putStringSet(k, v as Set<String>)
                }
            }
            e.commit()
        }
        val file = File(context.filesDir, MEETINGS_FILE)
        val merged = AppBackup.mergeMeetings(file.takeIf { it.isFile }?.readText(Charsets.UTF_8), backup.meetings)
        val tmp = File(context.filesDir, "$MEETINGS_FILE.tmp")
        tmp.writeText(merged, Charsets.UTF_8)
        if (!tmp.renameTo(file)) file.writeText(merged, Charsets.UTF_8)
    }

    /** Starts the app again so every screen reads the restored data. */
    fun restartApp(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(launch)
        Runtime.getRuntime().exit(0)
    }
}
