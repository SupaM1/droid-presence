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

/** What the compact one-line status (next to your name elsewhere) shows for music. */
enum class MusicMinimizedDisplay(val label: String) {
    PLATFORM("Platform (e.g. Deezer)"),
    SONG("Song title"),
    SONG_AND_ARTIST("Song – Artist"),
}

data class AppSettings(
    val masterEnabled: Boolean,
    val priority: PresencePriority,
    // The expanded "Current Activity" card - the subtitle line under the game name.
    val showAndroidTagMaximized: Boolean,
    // The compact one-line status shown next to your name elsewhere (member list, friends list) -
    // replaces the game name there with "On Android" instead of leaving it alongside it.
    val showAndroidTagMinimized: Boolean,
    // Same compact status, but for music.
    val musicMinimizedDisplay: MusicMinimizedDisplay,
)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")
private val MASTER_ENABLED_KEY = booleanPreferencesKey("master_enabled")
private val PRIORITY_KEY = stringPreferencesKey("priority")
private val SHOW_ANDROID_TAG_MAXIMIZED_KEY = booleanPreferencesKey("show_android_tag")
private val SHOW_ANDROID_TAG_MINIMIZED_KEY = booleanPreferencesKey("show_android_tag_minimized")
private val MUSIC_MINIMIZED_DISPLAY_KEY = stringPreferencesKey("music_minimized_display")

/** Master on/off switch and the music-vs-game priority rule, shared across the app. */
class SettingsStore(private val context: Context) {

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            masterEnabled = prefs[MASTER_ENABLED_KEY] ?: true,
            priority = runCatching {
                PresencePriority.valueOf(prefs[PRIORITY_KEY] ?: PresencePriority.MUSIC_FIRST.name)
            }.getOrDefault(PresencePriority.MUSIC_FIRST),
            showAndroidTagMaximized = prefs[SHOW_ANDROID_TAG_MAXIMIZED_KEY] ?: true,
            showAndroidTagMinimized = prefs[SHOW_ANDROID_TAG_MINIMIZED_KEY] ?: false,
            musicMinimizedDisplay = runCatching {
                MusicMinimizedDisplay.valueOf(prefs[MUSIC_MINIMIZED_DISPLAY_KEY] ?: MusicMinimizedDisplay.PLATFORM.name)
            }.getOrDefault(MusicMinimizedDisplay.PLATFORM),
        )
    }

    suspend fun setMasterEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[MASTER_ENABLED_KEY] = enabled }
    }

    suspend fun setPriority(priority: PresencePriority) {
        context.settingsDataStore.edit { it[PRIORITY_KEY] = priority.name }
    }

    suspend fun setShowAndroidTagMaximized(show: Boolean) {
        context.settingsDataStore.edit { it[SHOW_ANDROID_TAG_MAXIMIZED_KEY] = show }
    }

    suspend fun setShowAndroidTagMinimized(show: Boolean) {
        context.settingsDataStore.edit { it[SHOW_ANDROID_TAG_MINIMIZED_KEY] = show }
    }

    suspend fun setMusicMinimizedDisplay(display: MusicMinimizedDisplay) {
        context.settingsDataStore.edit { it[MUSIC_MINIMIZED_DISPLAY_KEY] = display.name }
    }
}
