package com.amc.discordpresence

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.amc.discordpresence.apps.AppOverrideStore
import com.amc.discordpresence.apps.AppsScreen
import com.amc.discordpresence.discord.DiscordScreen
import com.amc.discordpresence.discord.PresenceService
import com.amc.discordpresence.media.ActiveMediaSession
import com.amc.discordpresence.media.MediaSessionMonitor
import com.amc.discordpresence.media.isNotificationListenerEnabled
import com.amc.discordpresence.settings.SettingsStore
import com.discord.socialsdk.DiscordSocialSdkInit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Required by the Discord SDK's Java side even for RPC-only (no account linking) use -
        // without it, DiscordRpcClient crashes on a null Context when resolving Discord's app.
        DiscordSocialSdkInit.setEngineActivity(this)
        val overrideStore = AppOverrideStore(applicationContext)

        // The "Share to Discord" switch only starts the service on a real flip (false -> true);
        // a persisted "already on" setting needs this to actually (re)start it after every app
        // launch/process restart, since Android never remembers a service across process death.
        lifecycleScope.launch {
            if (SettingsStore(applicationContext).settings.first().masterEnabled) {
                ContextCompat.startForegroundService(
                    applicationContext,
                    Intent(applicationContext, PresenceService::class.java),
                )
            }
        }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RootScreen(overrideStore)
                }
            }
        }
    }
}

private val TAB_TITLES = listOf("Media", "Apps", "Discord")

@Composable
fun RootScreen(overrideStore: AppOverrideStore) {
    var tab by remember { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            "Discord Presence",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(16.dp),
        )
        TabRow(selectedTabIndex = tab) {
            TAB_TITLES.forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> MediaScreen()
            1 -> AppsScreen(overrideStore)
            2 -> DiscordScreen()
        }
    }
}

@Composable
fun MediaScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val monitor = remember { MediaSessionMonitor(context) }
    var permissionGranted by remember { mutableStateOf(isNotificationListenerEnabled(context)) }
    val sessions by monitor.sessions.collectAsState()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionGranted = isNotificationListenerEnabled(context)
                monitor.stop()
                if (permissionGranted) monitor.start()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            monitor.stop()
        }
    }

    Column(modifier = Modifier.padding(16.dp)) {
        Text(
            "Notification access: " + if (permissionGranted) "Granted" else "Not granted",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (!permissionGranted) {
            Text(
                "Required so this app can read active media sessions. " +
                    "It is only used as a permission gate - notification content is never read, stored, or logged.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text("Open notification access settings")
            }
        }

        if (permissionGranted && sessions.isEmpty()) {
            Text("No active media sessions detected. Start playing something.")
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sessions) { session -> SessionCard(session) }
        }
    }
}

@Composable
fun SessionCard(session: ActiveMediaSession) {
    // MediaController only reports a position snapshot on play/pause/seek, not every second, so
    // extrapolate locally from that snapshot while playing to make the bar/counter visibly tick.
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(session.isPlaying, session.positionCapturedAtMs) {
        while (session.isPlaying) {
            now = android.os.SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(1000)
        }
    }
    val displayPositionMs = if (session.isPlaying) {
        (session.positionMs + (now - session.positionCapturedAtMs))
            .coerceIn(0L, session.durationMs.coerceAtLeast(0L))
    } else {
        session.positionMs
    }

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(session.appLabel, style = MaterialTheme.typography.labelMedium)
            Text(session.title ?: "(no title)", style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(session.artist, session.album).joinToString(" — "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(if (session.isPlaying) "Playing" else "Paused", style = MaterialTheme.typography.bodySmall)
            if (session.durationMs > 0) {
                LinearProgressIndicator(
                    progress = { (displayPositionMs.toFloat() / session.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    "${formatMs(displayPositionMs)} / ${formatMs(session.durationMs)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(ms.coerceAtLeast(0))
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
