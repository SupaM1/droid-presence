package com.amc.discordpresence.media

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveMediaSession(
    val packageName: String,
    val appLabel: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    /** SystemClock.elapsedRealtime() when positionMs was captured - lets a UI extrapolate forward. */
    val positionCapturedAtMs: Long,
)

fun isNotificationListenerEnabled(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

/**
 * Watches the device's active media sessions and republishes their metadata/playback state.
 * Must be started/stopped on the main thread (Compose's DisposableEffect runs there).
 */
class MediaSessionMonitor(private val context: Context) {

    private val sessionManager =
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val listenerComponent = ComponentName(context, PresenceNotificationListenerService::class.java)

    private val _sessions = MutableStateFlow<List<ActiveMediaSession>>(emptyList())
    val sessions: StateFlow<List<ActiveMediaSession>> = _sessions.asStateFlow()

    private val controllerCallbacks = mutableMapOf<MediaController, MediaController.Callback>()

    private val activeSessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers -> rebuild(controllers.orEmpty()) }

    fun start() {
        if (!isNotificationListenerEnabled(context)) {
            _sessions.value = emptyList()
            return
        }
        try {
            rebuild(sessionManager.getActiveSessions(listenerComponent))
            sessionManager.addOnActiveSessionsChangedListener(activeSessionsListener, listenerComponent)
        } catch (e: SecurityException) {
            // Permission toggle hasn't fully propagated yet; next start() (e.g. on resume) retries.
            _sessions.value = emptyList()
        }
    }

    fun stop() {
        sessionManager.removeOnActiveSessionsChangedListener(activeSessionsListener)
        controllerCallbacks.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        controllerCallbacks.clear()
        _sessions.value = emptyList()
    }

    private fun rebuild(controllers: List<MediaController>) {
        controllerCallbacks.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        controllerCallbacks.clear()

        controllers.forEach { controller ->
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = refresh(controllers)
                override fun onPlaybackStateChanged(state: PlaybackState?) = refresh(controllers)
                override fun onSessionDestroyed() = refresh(controllers)
            }
            controller.registerCallback(callback)
            controllerCallbacks[controller] = callback
        }
        refresh(controllers)
    }

    private fun refresh(controllers: List<MediaController>) {
        _sessions.value = controllers.mapNotNull { toSessionInfo(it) }
    }

    private fun toSessionInfo(controller: MediaController): ActiveMediaSession? {
        val metadata = controller.metadata ?: return null
        val state = controller.playbackState
        val label = try {
            val appInfo = context.packageManager.getApplicationInfo(controller.packageName, 0)
            context.packageManager.getApplicationLabel(appInfo).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            controller.packageName
        }
        return ActiveMediaSession(
            packageName = controller.packageName,
            appLabel = label,
            title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
            album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
            durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
            positionMs = state?.position ?: 0L,
            isPlaying = state?.state == PlaybackState.STATE_PLAYING,
            positionCapturedAtMs = state?.lastPositionUpdateTime ?: android.os.SystemClock.elapsedRealtime(),
        )
    }
}
