package de.nova.player.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "nova_settings")

data class Settings(
    val track: String = "Deutsch",
    val hoster: String = "VOE",
    val autoplayNext: Boolean = true,
    val autoplayNextSeason: Boolean = true,
    val hideWatched: Boolean = false,
    val updateRepo: String = "multeam3dia/nova",
    val searches: List<String> = emptyList()
)

class SettingsStore(private val context: Context) {

    private val keyTrack = stringPreferencesKey("track")
    private val keyHoster = stringPreferencesKey("hoster")
    private val keyAutoplay = booleanPreferencesKey("autoplay_next")
    private val keyAutoplaySeason = booleanPreferencesKey("autoplay_next_season")
    private val keyHideWatched = booleanPreferencesKey("hide_watched")
    private val keyRepo = stringPreferencesKey("update_repo")
    private val keySearches = stringPreferencesKey("searches")

    val flow: Flow<Settings> = context.dataStore.data.map { prefs ->
        Settings(
            track = prefs[keyTrack] ?: "Deutsch",
            hoster = prefs[keyHoster] ?: "VOE",
            autoplayNext = prefs[keyAutoplay] ?: true,
            autoplayNextSeason = prefs[keyAutoplaySeason] ?: true,
            hideWatched = prefs[keyHideWatched] ?: false,
            updateRepo = prefs[keyRepo] ?: "multeam3dia/nova",
            searches = SearchHistory.decode(prefs[keySearches])
        )
    }

    suspend fun setTrack(value: String) {
        context.dataStore.edit { it[keyTrack] = value }
    }

    suspend fun setHoster(value: String) {
        context.dataStore.edit { it[keyHoster] = value }
    }

    suspend fun setAutoplayNext(value: Boolean) {
        context.dataStore.edit { it[keyAutoplay] = value }
    }

    suspend fun setAutoplayNextSeason(value: Boolean) {
        context.dataStore.edit { it[keyAutoplaySeason] = value }
    }

    suspend fun setHideWatched(value: Boolean) {
        context.dataStore.edit { it[keyHideWatched] = value }
    }

    suspend fun setUpdateRepo(value: String) {
        context.dataStore.edit { it[keyRepo] = value }
    }

    suspend fun addSearch(text: String) {
        context.dataStore.edit { prefs ->
            val old = SearchHistory.decode(prefs[keySearches])
            prefs[keySearches] = SearchHistory.encode(SearchHistory.add(old, text))
        }
    }

    suspend fun clearSearches() {
        context.dataStore.edit { it.remove(keySearches) }
    }
}
