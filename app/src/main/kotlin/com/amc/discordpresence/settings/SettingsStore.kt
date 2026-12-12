package com.amc.discordpresence.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class PresencePriority { MUSIC_FIRST, GAME_FIRST }

data class AppSettings(val masterEnabled: Boolean, val priority: PresencePriority)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")
private val MASTER_ENABLED_KEY = booleanPreferencesKey("master_enabled")
private val PRIORITY_KEY = stringPreferencesKey("priority")

/** Master on/off switch and the music-vs-game priority rule, shared across the app. */
class SettingsStore(private val context: Context) {

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            masterEnabled = prefs[MASTER_ENABLED_KEY] ?: true,
            priority = runCatching {
                PresencePriority.valueOf(prefs[PRIORITY_KEY] ?: PresencePriority.MUSIC_FIRST.name)
            }.getOrDefault(PresencePriority.MUSIC_FIRST),
        )
    }

    suspend fun setMasterEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[MASTER_ENABLED_KEY] = enabled }
    }

    suspend fun setPriority(priority: PresencePriority) {
        context.settingsDataStore.edit { it[PRIORITY_KEY] = priority.name }
    }
}
