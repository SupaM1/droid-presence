package com.amc.discordpresence.discord

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.amc.discordpresence.BuildConfig
import com.amc.discordpresence.MainActivity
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val NOTIFICATION_CHANNEL_ID = "presence_service"
private const val NOTIFICATION_ID = 1

// Discord's client continuously recomputes the progress bar from wall-clock time versus whatever
// start/end was last sent - there's no "freeze the clock" flag. To make a paused song's position
// look frozen (instead of either climbing, per the old bug, or vanishing) we re-send a recalculated
// start/end on this interval so the displayed position keeps landing back on the pause point. At
// 15s the correction itself worked, but the visible climb-then-snap-back between corrections was
// too obvious (confirmed on-device: the in-app "last sent" readout resets on schedule, so the loop
// is running - it's purely a matter of how long a drift window looks acceptable). Discord has no
// documented rate limit for this call, so this value is a guess to be tuned by eye, not a known-safe
// number - if sends start failing (visible as gaps in the in-app "last sent" readout, or the activity
// disappearing), raise it.
private const val PAUSED_REFRESH_INTERVAL_MS = 3_000L

// Purely cosmetic refresh of the notification's own progress bar (not a Discord send) so it keeps
// visibly advancing while a song plays. This doesn't need to be a precise, live-scrubbing cadence -
// it's just a status indicator ("is this working, what is it showing Discord right now"), so a
// longer interval than the Discord-facing one above is fine and cheaper battery-wise.
private const val NOTIFICATION_PROGRESS_REFRESH_INTERVAL_MS = 15_000L

private fun formatMinSec(totalSec: Int): String = "%d:%02d".format(totalSec / 60, totalSec % 60)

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
    private var pausedRefreshJob: Job? = null
    private var notificationTickerJob: Job? = null
    private lateinit var notificationManager: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        overrideStore = AppOverrideStore(applicationContext)
        settingsStore = SettingsStore(applicationContext)
        mediaMonitor = MediaSessionMonitor(applicationContext)
        foregroundMonitor = ForegroundAppMonitor(applicationContext, overrideStore)
        notificationManager = getSystemService(NotificationManager::class.java)

        startForeground(NOTIFICATION_ID, buildNotification("Waiting for a song or game…"))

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
        pausedRefreshJob?.cancel()
        pausedRefreshJob = null
        notificationTickerJob?.cancel()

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

        val statusDisplayType = when (minimizedDisplay) {
            MusicMinimizedDisplay.PLATFORM -> StatusDisplayType.NAME
            MusicMinimizedDisplay.SONG -> StatusDisplayType.DETAILS
            MusicMinimizedDisplay.SONG_AND_ARTIST -> StatusDisplayType.STATE
        }

        // Mirrors whichever field statusDisplayType picks, so the notification's collapsed line
        // matches what Discord itself shows in its own minimised/compact status.
        val collapsedText = when (minimizedDisplay) {
            MusicMinimizedDisplay.PLATFORM -> listOfNotNull(session.appLabel, pausedSuffix).joinToString(" ")
            MusicMinimizedDisplay.SONG -> listOfNotNull(title, pausedSuffix).joinToString(" ")
            MusicMinimizedDisplay.SONG_AND_ARTIST -> effectiveState
        }
        val expandedText = "Listening: $title" +
            (artistAlbum?.let { " — $it" } ?: "") +
            (pausedSuffix?.let { " $it" } ?: "")
        val durationSec = if (session.durationMs > 0) (session.durationMs / 1000).toInt() else null
        fun currentPositionSec(): Int {
            val elapsedMs = if (session.isPlaying) SystemClock.elapsedRealtime() - session.positionCapturedAtMs else 0L
            val positionSec = ((session.positionMs + elapsedMs) / 1000).toInt().coerceAtLeast(0)
            return durationSec?.let { positionSec.coerceAtMost(it) } ?: positionSec
        }
        updateNotification(collapsedText, expandedText, durationSec, currentPositionSec())
        notificationTickerJob = scope.launch {
            while (isActive) {
                delay(NOTIFICATION_PROGRESS_REFRESH_INTERVAL_MS)
                updateNotification(collapsedText, expandedText, durationSec, currentPositionSec())
            }
        }

        val coverUrl = if (session.title != null && session.artist != null) {
            DeezerCoverArt.lookup(session.title, session.artist)
        } else {
            null
        }

        fun sendWithTimestamps(startSec: Long, endSec: Long) {
            DiscordPresenceManager.updatePresence(
                type = PresenceActivityType.LISTENING,
                name = session.appLabel,
                details = title,
                state = effectiveState,
                largeImageUrl = coverUrl,
                largeImageText = session.album,
                startTimestampSec = startSec,
                endTimestampSec = endSec,
                statusDisplayType = statusDisplayType,
            )
        }

        if (session.isPlaying) {
            val nowSec = System.currentTimeMillis() / 1000
            val startSec = nowSec - (session.positionMs / 1000)
            val endSec = if (session.durationMs > 0) startSec + (session.durationMs / 1000) else 0L
            sendWithTimestamps(startSec, endSec)
        } else {
            // Paused: a single send with a real start/end would just climb like the old bug, since
            // Discord recomputes elapsed from wall-clock time regardless of how it was derived. So
            // this keeps re-sending on an interval, each time recalculating start from the *same*
            // frozen pause position, so the displayed position keeps landing back where it paused.
            val positionSec = session.positionMs / 1000
            val durationSecLong = if (session.durationMs > 0) session.durationMs / 1000 else 0L
            fun sendFrozen() {
                val nowSec = System.currentTimeMillis() / 1000
                val frozenStart = nowSec - positionSec
                val frozenEnd = if (durationSecLong > 0) frozenStart + durationSecLong else 0L
                sendWithTimestamps(frozenStart, frozenEnd)
            }
            sendFrozen()
            pausedRefreshJob = scope.launch {
                while (isActive) {
                    delay(PAUSED_REFRESH_INTERVAL_MS)
                    sendFrozen()
                }
            }
        }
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
        pausedRefreshJob?.cancel()
        pausedRefreshJob = null
        notificationTickerJob?.cancel()
        notificationTickerJob = null

        updateNotification("Playing: ${foreground.displayName}")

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
        pausedRefreshJob?.cancel()
        pausedRefreshJob = null
        notificationTickerJob?.cancel()
        notificationTickerJob = null
        if (lastSentKey == null) return
        lastSentKey = null
        updateNotification("Waiting for a song or game…")
        DiscordPresenceManager.clearPresence()
    }

    private fun updateNotification(
        collapsedText: String,
        expandedText: String? = null,
        progressMaxSec: Int? = null,
        progressCurrentSec: Int = 0,
    ) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(collapsedText, expandedText, progressMaxSec, progressCurrentSec))
    }

    private fun buildNotification(
        collapsedText: String,
        expandedText: String? = null,
        progressMaxSec: Int? = null,
        progressCurrentSec: Int = 0,
    ): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Discord Presence",
                NotificationManager.IMPORTANCE_MIN,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Discord Presence active")
            .setContentText(collapsedText)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentIntent)
        // BigTextStyle's base text (above) is what shows collapsed - matching Discord's own
        // minimised status line - while bigText replaces it with the fuller detail once expanded.
        if (expandedText != null) {
            val timestamp = if (progressMaxSec != null) {
                " (${formatMinSec(progressCurrentSec)} / ${formatMinSec(progressMaxSec)})"
            } else {
                ""
            }
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(expandedText + timestamp))
        }
        return builder.build()
    }
}
