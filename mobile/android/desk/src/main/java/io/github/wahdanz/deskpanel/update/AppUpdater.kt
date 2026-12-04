package io.github.wahdanz.deskpanel.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * In-app updates from GitHub Releases. Checks only when asked (or once a day, notify only, when
 * turned on). Installing always goes through Android's own confirm screen, after the APK matched the
 * signed SHA256SUMS ([ReleaseCheck.verify]) and carries the same signing key as this app. Android
 * checks the key again on install.
 */
class AppUpdater private constructor(private val context: Context) {
    enum class Phase { IDLE, CHECKING, READY, DOWNLOADING, VERIFYING, INSTALLING, UP_TO_DATE, ERROR }

    data class State(
        val phase: Phase = Phase.IDLE,
        val latest: ReleaseCheck.Release? = null,
        val apk: ReleaseCheck.Asset? = null,
        val message: String? = null,
        val progress: Int = 0,
        val checkedAt: Long = 0,
    )

    private val _state = MutableStateFlow(State(checkedAt = prefs.getLong(K_LAST_CHECK, 0)))
    val state: StateFlow<State> = _state

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val currentVersion: String = packageInfo()?.versionName ?: "?"

    /** A development build: signed with a debug key, so a release APK can't install over it. */
    val isDevBuild: Boolean = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** The dev build ("LOY Dev") never takes release updates: releases only carry the main app. */
    val isDevChannel: Boolean = io.github.wahdanz.deskpanel.data.AppChannel.isDev(context.packageName)

    var dailyCheck: Boolean
        get() = prefs.getBoolean(K_DAILY, false)
        set(v) = prefs.edit().putBoolean(K_DAILY, v).apply()

    suspend fun check(): State = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(phase = Phase.CHECKING, message = null)
        val next = try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/${ReleaseCheck.REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "LOY-Studio-Android/$currentVersion")
                .build()
            http.newCall(req).execute().use { r ->
                when {
                    r.code == 404 -> State(Phase.UP_TO_DATE, message = "No release published yet")
                    !r.isSuccessful -> State(Phase.ERROR, message = "GitHub answered ${r.code}. Try again later.")
                    else -> {
                        val body = r.body?.string() ?: ""
                        val rel = ReleaseCheck.parseRelease(body)
                        val (apk, err) = ReleaseCheck.pickApk(rel.assets, ReleaseCheck.APP_PREFIX, Build.SUPPORTED_ABIS.toList())
                        when {
                            !ReleaseCheck.isNewer(rel.version, currentVersion) ->
                                State(Phase.UP_TO_DATE, latest = rel, message = "You have the latest version")
                            apk == null -> State(Phase.ERROR, latest = rel, message = err)
                            else -> State(Phase.READY, latest = rel, apk = apk)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            State(Phase.ERROR, message = "Can't reach GitHub. Check the internet connection and try again.")
        } catch (e: org.json.JSONException) {
            State(Phase.ERROR, message = "GitHub sent an answer this version can't read")
        }
        val now = System.currentTimeMillis()
        prefs.edit().putLong(K_LAST_CHECK, now).apply()
        next.copy(checkedAt = now).also { _state.value = it }
    }

    /** True when Android lets this app ask to install packages. If not, opens the switch for it. */
    fun ensureInstallAllowed(): Boolean {
        if (context.packageManager.canRequestPackageInstalls()) return true
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }
        return false
    }

    /** Download, verify and hand the APK to Android's installer. Android shows its own confirm screen. */
    suspend fun downloadAndInstall() = withContext(Dispatchers.IO) {
        val s = _state.value
        val rel = s.latest
        val apk = s.apk
        if (rel == null || apk == null) return@withContext
        if (isDevChannel) {
            fail("LOY Dev doesn't take release updates. Install LOY Studio for those.")
            return@withContext
        }
        if (isDevBuild) {
            fail("This is a development build. Release updates can't install over it; install the release app once by hand.")
            return@withContext
        }
        if (!ensureInstallAllowed()) {
            _state.value = s.copy(message = "Allow LOY to install updates, then tap Install again")
            return@withContext
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, File(apk.name).name)
        try {
            val sums = rel.asset("SHA256SUMS") ?: throw ReleaseCheck.Untrusted("The release has no checksum list")
            val sig = rel.asset("SHA256SUMS.sig")
            val sumsBytes = fetchSmall(sums.url)
            val sigBytes = sig?.let { fetchSmall(it.url) }
            _state.value = s.copy(phase = Phase.DOWNLOADING, progress = 0, message = null)
            val sha = download(apk, file)
            _state.value = _state.value.copy(phase = Phase.VERIFYING)
            ReleaseCheck.verify(sumsBytes, sigBytes, apk.name, sha)
            checkSameSigner(file)
            _state.value = _state.value.copy(phase = Phase.INSTALLING, message = "Confirm the update on the next screen")
            install(file)
        } catch (e: ReleaseCheck.Untrusted) {
            file.delete()
            fail("Not installed: ${e.message}")
        } catch (e: IOException) {
            file.delete()
            fail("Download failed: ${e.message ?: "network error"}")
        }
    }

    private fun fail(msg: String) {
        _state.value = _state.value.copy(phase = Phase.ERROR, message = msg)
    }

    private fun fetchSmall(url: String): ByteArray {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty answer")
            if (body.contentLength() > ReleaseCheck.MAX_MANIFEST_BYTES) throw IOException("checksum list too large")
            val b = body.byteStream().readNBytesCompat(ReleaseCheck.MAX_MANIFEST_BYTES + 1)
            if (b.size > ReleaseCheck.MAX_MANIFEST_BYTES) throw IOException("checksum list too large")
            return b
        }
    }

    private fun download(apk: ReleaseCheck.Asset, file: File): String {
        http.newCall(Request.Builder().url(apk.url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty answer")
            val total = body.contentLength().takeIf { it > 0 } ?: apk.size
            if (total > ReleaseCheck.MAX_APK_BYTES) throw IOException("the app file is too large")
            val md = MessageDigest.getInstance("SHA-256")
            var done = 0L
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > ReleaseCheck.MAX_APK_BYTES) throw IOException("the app file is too large")
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                        if (total > 0) _state.value = _state.value.copy(progress = (done * 100 / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            return ReleaseCheck.toHex(md.digest())
        }
    }

    /** The downloaded APK must be the same app, signed with the same key as the installed one. */
    private fun checkSameSigner(file: File) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: throw ReleaseCheck.Untrusted("The download is not a valid app")
        if (archive.packageName != context.packageName) throw ReleaseCheck.Untrusted("The download is a different app")
        val mine = packageInfo(flags) ?: throw ReleaseCheck.Untrusted("Can't read this app's signature")
        if (signerDigests(archive).isEmpty() || signerDigests(archive) != signerDigests(mine)) {
            throw ReleaseCheck.Untrusted("The update is signed with a different key")
        }
    }

    private fun signerDigests(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            @Suppress("DEPRECATION") p.signatures
        } ?: return emptySet()
        return sigs.map { ReleaseCheck.sha256(it.toByteArray()) }.toSet()
    }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // Never silent: Android always shows its confirm screen.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        if (status == PackageInstaller.STATUS_SUCCESS) return // the app restarts as the new version
        val text = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Update cancelled"
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Android refused the update (different signing key or older version)"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage for the update"
            else -> "Update failed${message?.let { ": $it" } ?: ""}"
        }
        _state.value = _state.value.copy(phase = Phase.ERROR, message = text)
    }

    /** Once a day at most, when turned on: check, and only notify. Never downloads or installs. */
    suspend fun maybeDailyCheck() {
        if (!dailyCheck) return
        val last = prefs.getLong(K_LAST_CHECK, 0)
        if (System.currentTimeMillis() - last < DAY_MS) return
        val s = check()
        val v = s.latest?.version ?: return
        if (s.phase != Phase.READY || prefs.getString(K_NOTIFIED, null) == v) return
        prefs.edit().putString(K_NOTIFIED, v).apply()
        notifyUpdate(v)
    }

    private fun notifyUpdate(version: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pi = open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("LOY $version is available")
            .setContentText("Open Settings › About to update.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }

    private fun packageInfo(flags: Int = 0): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, flags)
        }
    }.getOrNull()

    companion object {
        private const val PREFS = "loy_updater"
        private const val K_DAILY = "dailyCheck"
        private const val K_LAST_CHECK = "lastCheck"
        private const val K_NOTIFIED = "notifiedVersion"
        private const val CHANNEL = "loy_updates"
        private const val NOTIFICATION_ID = 4120
        private const val DAY_MS = 24L * 60 * 60 * 1000

        @Volatile private var instance: AppUpdater? = null

        fun get(context: Context): AppUpdater =
            instance ?: synchronized(this) { instance ?: AppUpdater(context.applicationContext).also { instance = it } }
    }
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Android's answer to a commit: asks the user to confirm, or reports the result. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { runCatching { context.startActivity(it) } }
            return
        }
        AppUpdater.get(context).onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
