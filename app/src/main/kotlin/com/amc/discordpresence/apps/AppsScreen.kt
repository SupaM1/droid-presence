package com.amc.discordpresence.apps

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch

data class EditTarget(val packageName: String, val label: String, val detectedGame: Boolean)

fun modeLabel(mode: AppMode): String = when (mode) {
    AppMode.AUTO -> "Auto (use detected game flag)"
    AppMode.ALWAYS -> "Always show"
    AppMode.NEVER -> "Never show"
}

@Composable
fun AppsScreen(overrideStore: AppOverrideStore) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val monitor = remember { ForegroundAppMonitor(context, overrideStore) }

    var usageGranted by remember { mutableStateOf(hasUsageAccess(context)) }
    val current by monitor.current.collectAsState()
    val recentApps by monitor.recentApps.collectAsState()
    val overrides by overrideStore.overrides.collectAsState(initial = emptyMap())
    var editTarget by remember { mutableStateOf<EditTarget?>(null) }
    var showInstalledPicker by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                usageGranted = hasUsageAccess(context)
                monitor.stop()
                if (usageGranted) monitor.start(scope)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            monitor.stop()
        }
    }

    Column(modifier = Modifier.padding(16.dp).fillMaxSize()) {
        Text(
            "Usage access: " + if (usageGranted) "Granted" else "Not granted",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (!usageGranted) {
            Text(
                "Required to detect the foreground app.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text("Open usage access settings")
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Current foreground app", style = MaterialTheme.typography.titleMedium)
        val currentState = current
        if (currentState == null) {
            Text("No foreground app detected yet.", style = MaterialTheme.typography.bodySmall)
        } else {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable {
                        editTarget = EditTarget(currentState.packageName, currentState.label, currentState.detectedGame)
                    },
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(currentState.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(currentState.packageName, style = MaterialTheme.typography.labelSmall)
                    Text(
                        "Detected: " + (if (currentState.detectedGame) "game" else "not a game") +
                            " · Mode: " + modeLabel(currentState.mode) +
                            " · " + (if (currentState.shouldShow) "Would show" else "Hidden"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Recently seen apps", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { showInstalledPicker = true }) { Text("Pick installed app") }
        }
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(recentApps) { app ->
                RecentAppRow(app, overrides[app.packageName]) {
                    editTarget = EditTarget(app.packageName, app.label, app.detectedGame)
                }
            }
        }
    }

    editTarget?.let { target ->
        OverrideEditorDialog(
            target = target,
            initialOverride = overrides[target.packageName],
            onDismiss = { editTarget = null },
            onSave = { mode, customName ->
                scope.launch { overrideStore.setOverride(target.packageName, mode, customName) }
            },
        )
    }

    if (showInstalledPicker) {
        InstalledAppsPickerDialog(
            onDismiss = { showInstalledPicker = false },
            onPick = { app ->
                showInstalledPicker = false
                editTarget = EditTarget(app.packageName, app.label, app.detectedGame)
            },
        )
    }
}

@Composable
private fun RecentAppRow(app: RecentApp, override: AppOverride?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(override?.customName ?: app.label, style = MaterialTheme.typography.bodyLarge)
            Text(app.packageName, style = MaterialTheme.typography.labelSmall)
        }
        Text(
            (if (app.detectedGame) "game" else "app") + (override?.let { " · " + modeLabel(it.mode) } ?: ""),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun OverrideEditorDialog(
    target: EditTarget,
    initialOverride: AppOverride?,
    onDismiss: () -> Unit,
    onSave: (AppMode, String?) -> Unit,
) {
    var mode by remember { mutableStateOf(initialOverride?.mode ?: AppMode.AUTO) }
    var customName by remember { mutableStateOf(initialOverride?.customName ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(target.label) },
        text = {
            Column {
                Text(
                    "Detected as: " + if (target.detectedGame) "game" else "not a game",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                AppMode.entries.forEach { candidate ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { mode = candidate },
                    ) {
                        RadioButton(selected = mode == candidate, onClick = { mode = candidate })
                        Text(modeLabel(candidate))
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text("Custom display name (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(mode, customName); onDismiss() }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun InstalledAppsPickerDialog(onDismiss: () -> Unit, onPick: (InstalledAppInfo) -> Unit) {
    val context = LocalContext.current
    val apps = remember { listLaunchableApps(context) }
    var filter by remember { mutableStateOf("") }
    val filtered = remember(filter, apps) {
        if (filter.isBlank()) apps else apps.filter { it.label.contains(filter, ignoreCase = true) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Pick an app", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Search") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                )
                LazyColumn {
                    items(filtered) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(app) }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label)
                                Text(app.packageName, style = MaterialTheme.typography.labelSmall)
                            }
                            if (app.detectedGame) {
                                Text("game", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
