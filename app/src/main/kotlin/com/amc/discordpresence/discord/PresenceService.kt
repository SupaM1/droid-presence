package com.amc.discordpresence.discord

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.amc.discordpresence.BuildConfig
import com.amc.discordpresence.apps.AppOverrideStore
import com.amc.discordpresence.apps.ForegroundAppMonitor
import com.amc.discordpresence.apps.ForegroundAppState
import com.amc.discordpresence.media.ActiveMediaSession
import com.amc.discordpresence.media.MediaSessionMonitor
import com.amc.discordpresence.settings.AppSettings
import com.amc.discordpresence.settings.MusicMinimizedDisplay
import com.amc.discordpresence.settings.PresencePriority
import com.amc.discordpresence.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val NOTIFICATION_CHANNEL_ID = "presence_service"
private const val NOTIFICATION_ID = 1

/**
 * Keeps media/app detection running and Discord Rich Presence in sync while the master switch is
 * on, independent of whether any screen is visible. Self-stops when the switch flips off; the
 * Settings screen is what starts it (calling startForegroundService) when the switch flips on.
 */
class PresenceService : Service() {

    private lateinit var scope: CoroutineScope
    private lateinit var overrideStore: AppOverrideStore
    private lateinit var settingsStore: SettingsStore
    private lateinit var mediaMonitor: MediaSessionMonitor
    private lateinit var foregroundMonitor: ForegroundAppMonitor

    private var lastSentKey: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        overrideStore = AppOverrideStore(applicationContext)
        settingsStore = SettingsStore(applicationContext)
        mediaMonitor = MediaSessionMonitor(applicationContext)
        foregroundMonitor = ForegroundAppMonitor(applicationContext, overrideStore)

        startForeground(NOTIFICATION_ID, buildNotification())

        DiscordPresenceManager.start(scope, BuildConfig.DISCORD_APPLICATION_ID)
        mediaMonitor.start()
        foregroundMonitor.start(scope)

        scope.launch {
            combine(
                settingsStore.settings,
                mediaMonitor.sessions,
                foregroundMonitor.current,
            ) { settings, sessions, foreground -> Triple(settings, sessions, foreground) }
                .collectLatest { (settings, sessions, foreground) ->
                    if (!settings.masterEnabled) {
                        stopSelf()
                        return@collectLatest
                    }
                    applyPresence(settings, sessions, foreground)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        mediaMonitor.stop()
        foregroundMonitor.stop()
        DiscordPresenceManager.clearPresence()
        DiscordPresenceManager.stop()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun applyPresence(
        settings: AppSettings,
        sessions: List<ActiveMediaSession>,
        foreground: ForegroundAppState?,
    ) {
        val musicCandidate = sessions.firstOrNull { it.isPlaying } ?: sessions.firstOrNull()
        val gameCandidate = foreground?.takeIf { it.shouldShow }

        android.util.Log.d(
            "PresenceService",
            "applyPresence: musicCandidate=${musicCandidate?.packageName}/${musicCandidate?.title} " +
                "foreground=${foreground?.packageName}/\"${foreground?.displayName}\" shouldShow=${foreground?.shouldShow} " +
                "gameCandidate=${gameCandidate?.packageName}/\"${gameCandidate?.displayName}\" priority=${settings.priority}",
        )

        val useMusic: ActiveMediaSession?
        val useGame: ForegroundAppState?
        if (musicCandidate != null && gameCandidate != null) {
            when (settings.priority) {
                PresencePriority.MUSIC_FIRST -> {
                    useMusic = musicCandidate
                    useGame = null
                }
                PresencePriority.GAME_FIRST -> {
                    useMusic = null
                    useGame = gameCandidate
                }
            }
        } else {
            useMusic = musicCandidate
            useGame = gameCandidate
        }

        when {
            useMusic != null -> sendMusicPresence(useMusic, settings.musicMinimizedDisplay)
            useGame != null -> sendGamePresence(
                useGame,
                showMaximized = settings.showAndroidTagMaximized,
                showMinimized = settings.showAndroidTagMinimized,
            )
            else -> clearIfNeeded()
        }
    }

    private suspend fun sendMusicPresence(session: ActiveMediaSession, minimizedDisplay: MusicMinimizedDisplay) {
        val title = session.title ?: session.appLabel
        val artistAlbum = listOfNotNull(session.artist, session.album).joinToString(" — ").ifBlank { null }
        val pausedSuffix = if (session.isPlaying) null else "(paused)"
        val state = listOfNotNull(artistAlbum, pausedSuffix).joinToString(" ")

        val key = "music|${session.packageName}|$title|$state|${session.isPlaying}|$minimizedDisplay"
        if (key == lastSentKey) return
        lastSentKey = key

        var startSec = 0L
        var endSec = 0L
        if (session.isPlaying) {
            val nowSec = System.currentTimeMillis() / 1000
            startSec = nowSec - (session.positionMs / 1000)
            if (session.durationMs > 0) {
                endSec = startSec + (session.durationMs / 1000)
            }
        }

        val coverUrl = if (session.title != null && session.artist != null) {
            DeezerCoverArt.lookup(session.title, session.artist)
        } else {
            null
        }

        // SONG_AND_ARTIST needs its own "song - artist" text, which doesn't match anything already
        // in name/details/state - Discord's compact status can only echo an *existing* field's
        // value (via statusDisplayType), so this mode repurposes `state` to hold it instead of the
        // usual artist/album combo. That also changes the maximized card's second line while this
        // mode is selected - a real tradeoff, not a bug, given there's no fourth field to use.
        val effectiveState = if (minimizedDisplay == MusicMinimizedDisplay.SONG_AND_ARTIST) {
            listOfNotNull(listOfNotNull(session.title, session.artist).joinToString(" - ").ifBlank { null }, pausedSuffix)
                .joinToString(" ")
        } else {
            state
        }

        DiscordPresenceManager.updatePresence(
            type = PresenceActivityType.LISTENING,
            name = session.appLabel,
            details = title,
            state = effectiveState,
            largeImageUrl = coverUrl,
            largeImageText = session.album,
            startTimestampSec = startSec,
            endTimestampSec = endSec,
            statusDisplayType = when (minimizedDisplay) {
                MusicMinimizedDisplay.PLATFORM -> StatusDisplayType.NAME
                MusicMinimizedDisplay.SONG -> StatusDisplayType.DETAILS
                MusicMinimizedDisplay.SONG_AND_ARTIST -> StatusDisplayType.STATE
            },
        )
    }

    private suspend fun sendGamePresence(
        foreground: ForegroundAppState,
        showMaximized: Boolean,
        showMinimized: Boolean,
    ) {
        val key = "game|${foreground.packageName}|${foreground.displayName}|$showMaximized|$showMinimized"
        android.util.Log.d("PresenceService", "sendGamePresence: key=$key (previous=$lastSentKey)")
        if (key == lastSentKey) return
        lastSentKey = key

        val iconUrl = GameCoverArt.lookup(foreground.packageName)

        // Separate fields for each toggle, not just one shared with a different display mode: the
        // compact status (StatusDisplayType) only lets us pick which *existing* field's value gets
        // echoed there, so "On Android" needs its own field (state) to show in the compact status
        // independently of whether the maximized card's subtitle (details) is also turned on.
        DiscordPresenceManager.updatePresence(
            type = PresenceActivityType.PLAYING,
            name = foreground.displayName,
            details = if (showMaximized) "On Android" else null,
            state = if (showMinimized) "On Android" else null,
            largeImageUrl = iconUrl,
            largeImageText = foreground.displayName,
            startTimestampSec = System.currentTimeMillis() / 1000,
            statusDisplayType = if (showMinimized) StatusDisplayType.STATE else StatusDisplayType.NAME,
        )
    }

    private fun clearIfNeeded() {
        if (lastSentKey == null) return
        lastSentKey = null
        DiscordPresenceManager.clearPresence()
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Discord Presence",
                NotificationManager.IMPORTANCE_MIN,
            )
            manager.createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Discord Presence active")
            .setContentText("Sharing your current song or game to Discord.")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }
}
