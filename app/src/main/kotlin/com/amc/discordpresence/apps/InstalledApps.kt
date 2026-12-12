package com.amc.discordpresence.apps

import android.content.Context
import android.content.Intent

data class InstalledAppInfo(val packageName: String, val label: String, val detectedGame: Boolean)

/** Launchable apps visible to us via the LAUNCHER <queries> declaration (not QUERY_ALL_PACKAGES). */
fun listLaunchableApps(context: Context): List<InstalledAppInfo> {
    val packageManager = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return packageManager.queryIntentActivities(intent, 0)
        .map { resolveInfo ->
            val appInfo = resolveInfo.activityInfo.applicationInfo
            InstalledAppInfo(
                packageName = appInfo.packageName,
                label = packageManager.getApplicationLabel(appInfo).toString(),
                detectedGame = isGameApp(appInfo),
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}
