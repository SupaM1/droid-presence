package com.amc.discordpresence.apps

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val POLL_INTERVAL_MS = 4_000L
private val EVENT_LOOKBACK_MS = 60_000L

data class ForegroundAppState(
    val packageName: String,
    val label: String,
    val displayName: String,
    val detectedGame: Boolean,
    val mode: AppMode,
    val shouldShow: Boolean,
)

data class RecentApp(
    val packageName: String,
    val label: String,
    val detectedGame: Boolean,
    val lastSeenMillis: Long,
)

fun hasUsageAccess(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = appOps.unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName,
    )
    return mode == AppOpsManager.MODE_ALLOWED
}

@Suppress("DEPRECATION")
fun isGameApp(appInfo: ApplicationInfo): Boolean {
    if (appInfo.category == ApplicationInfo.CATEGORY_GAME) return true
    if (appInfo.category != ApplicationInfo.CATEGORY_UNDEFINED) return false
    return (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
}

/**
 * Polls UsageStatsManager for the current foreground app while running, applying the game flag
 * (or its deprecated fallback) plus any user override to decide what should be shown.
 */
class ForegroundAppMonitor(private val context: Context, private val overrideStore: AppOverrideStore) {

    private val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val packageManager = context.packageManager
    private var job: Job? = null

    private val _current = MutableStateFlow<ForegroundAppState?>(null)
    val current: StateFlow<ForegroundAppState?> = _current.asStateFlow()

    private val recentOrder = LinkedHashMap<String, RecentApp>()
    private val _recentApps = MutableStateFlow<List<RecentApp>>(emptyList())
    val recentApps: StateFlow<List<RecentApp>> = _recentApps.asStateFlow()

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                if (hasUsageAccess(context)) {
                    pollOnce()
                } else {
                    _current.value = null
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun pollOnce() {
        val packageName = queryForegroundPackage() ?: return
        if (packageName == context.packageName) return

        val appInfo = try {
            packageManager.getApplicationInfo(packageName, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        } ?: return

        val label = packageManager.getApplicationLabel(appInfo).toString()
        val detectedGame = isGameApp(appInfo)
        val override = overrideStore.overrides.first()[packageName]
        val mode = override?.mode ?: AppMode.AUTO
        val shouldShow = when (mode) {
            AppMode.ALWAYS -> true
            AppMode.NEVER -> false
            AppMode.AUTO -> detectedGame
        }
        val displayName = override?.customName ?: label

        android.util.Log.d(
            "ForegroundAppMonitor",
            "poll: pkg=$packageName label=\"$label\" displayName=\"$displayName\" " +
                "detectedGame=$detectedGame mode=$mode shouldShow=$shouldShow",
        )

        _current.value = ForegroundAppState(packageName, label, displayName, detectedGame, mode, shouldShow)

        recentOrder.remove(packageName)
        recentOrder[packageName] = RecentApp(packageName, label, detectedGame, System.currentTimeMillis())
        _recentApps.value = recentOrder.values.sortedByDescending { it.lastSeenMillis }
    }

    private fun queryForegroundPackage(): String? {
        val end = System.currentTimeMillis()
        val begin = end - EVENT_LOOKBACK_MS
        val events = usageStatsManager.queryEvents(begin, end)
        val event = UsageEvents.Event()
        var lastForegroundPackage: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                lastForegroundPackage = event.packageName
            }
        }
        return lastForegroundPackage
    }
}
