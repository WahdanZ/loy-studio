package io.github.wahdanz.deskpanel.data

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Android only shares "what is playing" with apps that have Notification access. Desk Panel
 * never reads notifications: this service exists so the user can allow music info.
 */
class MediaAccessService : NotificationListenerService()

data class PhoneTrack(val app: String, val title: String, val artist: String, val playing: Boolean)

/** Music playing on this phone, with play/pause/next/previous. */
class PhoneMusic(private val context: Context) {
    private val _track = MutableStateFlow<PhoneTrack?>(null)
    val track: StateFlow<PhoneTrack?> = _track

    private val component = ComponentName(context, MediaAccessService::class.java)
    private val msm = context.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var listening = false

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = pick(msm?.getActiveSessions(component).orEmpty())
    }
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it.orEmpty()) }

    fun hasAccess(): Boolean =
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.contains(component.flattenToString()) == true

    /** Start listening if the user allowed it; safe to call again. */
    fun start() {
        if (listening || !hasAccess() || msm == null) return
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component, main)
            listening = true
            pick(msm.getActiveSessions(component))
        } catch (_: SecurityException) {
            listening = false
        }
    }

    private fun pick(sessions: List<MediaController>) {
        controller?.unregisterCallback(callback)
        val c = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        controller = c
        c?.registerCallback(callback, main)
        publish()
    }

    private fun publish() {
        val c = controller
        val meta = c?.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        _track.value = if (c == null || title.isBlank()) null else PhoneTrack(
            app = appLabel(c.packageName),
            title = title,
            artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            playing = c.playbackState?.state == PlaybackState.STATE_PLAYING,
        )
    }

    fun playPause() {
        val c = controller ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() = controller?.transportControls?.skipToNext()
    fun previous() = controller?.transportControls?.skipToPrevious()

    private fun appLabel(pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }
}
