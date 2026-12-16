package com.amc.discordpresence.discord

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.amc.discordpresence.BuildConfig
import com.amc.discordpresence.settings.AppSettings
import com.amc.discordpresence.settings.MusicMinimizedDisplay
import com.amc.discordpresence.settings.PresencePriority
import com.amc.discordpresence.settings.SettingsStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DiscordScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val settingsStore = remember { SettingsStore(context) }
    val settings by settingsStore.settings.collectAsState(
        initial = AppSettings(
            masterEnabled = true,
            priority = PresencePriority.MUSIC_FIRST,
            showAndroidTagMaximized = true,
            showAndroidTagMinimized = false,
            musicMinimizedDisplay = MusicMinimizedDisplay.PLATFORM,
        ),
    )
    var musicDropdownExpanded by remember { mutableStateOf(false) }
    var nativeLibLoaded by remember { mutableStateOf(false) }
    var lastHelloResult by remember { mutableStateOf("(not called yet)") }

    val lastSend by DiscordPresenceManager.lastSend.collectAsState()
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1000)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* notification just won't show if denied; the service still runs */ }

    fun startPresenceService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ContextCompat.startForegroundService(context, Intent(context, PresenceService::class.java))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DiscordPresenceManager.start(scope, BuildConfig.DISCORD_APPLICATION_ID)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier = Modifier.padding(16.dp)) {
        Text("Automatic presence", style = MaterialTheme.typography.titleMedium)
        Text(
            "Application ID configured: " + if (BuildConfig.DISCORD_APPLICATION_ID != 0L) "yes" else "no (set discord.applicationId in local.properties)",
            style = MaterialTheme.typography.bodySmall,
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Share to Discord", modifier = Modifier.padding(end = 12.dp))
            Switch(
                checked = settings.masterEnabled,
                onCheckedChange = { enabled ->
                    scope.launch { settingsStore.setMasterEnabled(enabled) }
                    if (enabled) {
                        startPresenceService()
                    } else {
                        context.stopService(Intent(context, PresenceService::class.java))
                    }
                },
            )
        }

        Text(
            text = lastSend?.let {
                val secondsAgo = ((nowMillis - it.atMillis) / 1000).coerceAtLeast(0)
                "Last sent to Discord ${secondsAgo}s ago: ${it.summary}"
            } ?: "Last sent to Discord: nothing yet this app session",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )

        Text("If both a song and a game qualify:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.priority == PresencePriority.MUSIC_FIRST,
                onClick = { scope.launch { settingsStore.setPriority(PresencePriority.MUSIC_FIRST) } },
            )
            Text("Music wins", modifier = Modifier.padding(end = 16.dp))
            RadioButton(
                selected = settings.priority == PresencePriority.GAME_FIRST,
                onClick = { scope.launch { settingsStore.setPriority(PresencePriority.GAME_FIRST) } },
            )
            Text("Game wins")
        }

        Text("Media", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Minimised view shows:", modifier = Modifier.padding(end = 12.dp))
            Box {
                Text(
                    "${settings.musicMinimizedDisplay.label} ▾",
                    modifier = Modifier.clickable { musicDropdownExpanded = true },
                    style = MaterialTheme.typography.bodyMedium,
                )
                DropdownMenu(
                    expanded = musicDropdownExpanded,
                    onDismissRequest = { musicDropdownExpanded = false },
                ) {
                    MusicMinimizedDisplay.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                musicDropdownExpanded = false
                                scope.launch { settingsStore.setMusicMinimizedDisplay(option) }
                            },
                        )
                    }
                }
            }
        }

        Text("Apps", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Show \"On Android\" in maximised view", modifier = Modifier.padding(end = 12.dp))
            Switch(
                checked = settings.showAndroidTagMaximized,
                onCheckedChange = { show -> scope.launch { settingsStore.setShowAndroidTagMaximized(show) } },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Show \"On Android\" in minimised view", modifier = Modifier.padding(end = 12.dp))
            Switch(
                checked = settings.showAndroidTagMinimized,
                onCheckedChange = { show -> scope.launch { settingsStore.setShowAndroidTagMinimized(show) } },
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

        Text("Manual test", style = MaterialTheme.typography.titleMedium)

        Button(
            onClick = {
                lastHelloResult = try {
                    DiscordBridge.nativeHello()
                } catch (e: UnsatisfiedLinkError) {
                    nativeLibLoaded = false
                    "Failed to load native library: ${e.message}"
                }
                nativeLibLoaded = true
            },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Text("Test native library load")
        }
        Text(lastHelloResult, style = MaterialTheme.typography.bodySmall)

        if (settings.masterEnabled) {
            Text(
                "Manual sends are disabled while automatic mode is on - they'd fight with the " +
                    "background service over the same Discord activity.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Button(
            enabled = !settings.masterEnabled,
            onClick = {
                val now = System.currentTimeMillis() / 1000
                DiscordPresenceManager.updatePresence(
                    type = PresenceActivityType.LISTENING,
                    name = "Discord Presence (test)",
                    details = "Sweet Child O' Mine",
                    state = "Guns N' Roses",
                    startTimestampSec = now,
                )
            },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Text("Send test music presence")
        }

        Button(
            enabled = !settings.masterEnabled,
            onClick = {
                DiscordPresenceManager.updatePresence(
                    type = PresenceActivityType.PLAYING,
                    name = "Discord Presence (test)",
                    details = "Test Game",
                )
            },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Text("Send test game presence")
        }

        Button(
            enabled = !settings.masterEnabled,
            onClick = { DiscordPresenceManager.clearPresence() },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Text("Clear presence")
        }
    }
}
