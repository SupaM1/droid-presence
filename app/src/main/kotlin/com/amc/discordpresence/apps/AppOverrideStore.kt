package com.amc.discordpresence.apps

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

enum class AppMode { AUTO, ALWAYS, NEVER }

data class AppOverride(val mode: AppMode, val customName: String? = null)

private val Context.appOverridesDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_overrides")
private val OVERRIDES_KEY = stringPreferencesKey("overrides_json")

/** Per-app overrides (mode + optional custom display name), keyed by package name. */
class AppOverrideStore(private val context: Context) {

    val overrides: Flow<Map<String, AppOverride>> =
        context.appOverridesDataStore.data.map { prefs -> parse(prefs[OVERRIDES_KEY] ?: "{}") }

    suspend fun setOverride(packageName: String, mode: AppMode, customName: String?) {
        context.appOverridesDataStore.edit { prefs ->
            val current = parse(prefs[OVERRIDES_KEY] ?: "{}").toMutableMap()
            val trimmedName = customName?.trim()?.takeIf { it.isNotEmpty() }
            if (mode == AppMode.AUTO && trimmedName == null) {
                current.remove(packageName)
            } else {
                current[packageName] = AppOverride(mode, trimmedName)
            }
            prefs[OVERRIDES_KEY] = serialize(current)
        }
    }

    private fun parse(json: String): Map<String, AppOverride> {
        val root = JSONObject(json)
        val result = mutableMapOf<String, AppOverride>()
        root.keys().forEach { packageName ->
            val entry = root.getJSONObject(packageName)
            val mode = runCatching { AppMode.valueOf(entry.optString("mode", "AUTO")) }.getOrDefault(AppMode.AUTO)
            val customName = entry.optString("customName", "").ifBlank { null }
            result[packageName] = AppOverride(mode, customName)
        }
        return result
    }

    private fun serialize(overrides: Map<String, AppOverride>): String {
        val root = JSONObject()
        overrides.forEach { (packageName, override) ->
            val entry = JSONObject()
            entry.put("mode", override.mode.name)
            override.customName?.let { entry.put("customName", it) }
            root.put(packageName, entry)
        }
        return root.toString()
    }
}
