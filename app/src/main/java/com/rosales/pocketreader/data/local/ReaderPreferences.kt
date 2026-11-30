package com.rosales.pocketreader.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "reader_settings")

class ReaderPreferences(private val context: Context) {

    companion object {
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val SHOW_CLOCK = booleanPreferencesKey("show_clock")
        val READING_DIRECTION = intPreferencesKey("reading_direction") // 0: L-R, 1: R-L, 2: Webtoon
        val BLUE_LIGHT_FILTER = booleanPreferencesKey("blue_light_filter")
        val BLUE_LIGHT_INTENSITY = floatPreferencesKey("blue_light_intensity")
        val TAP_TO_TURN = booleanPreferencesKey("tap_to_turn")
        val VOLUME_KEYS_TURN = booleanPreferencesKey("volume_keys_turn")
        val STRETCH_PAGE = booleanPreferencesKey("stretch_page")
        val BOOKMARKS = stringSetPreferencesKey("bookmarks")
    }

    val keepScreenOn: Flow<Boolean> = context.dataStore.data.map { it[KEEP_SCREEN_ON] ?: true }
    val showClock: Flow<Boolean> = context.dataStore.data.map { it[SHOW_CLOCK] ?: false }
    val readingDirection: Flow<Int> = context.dataStore.data.map { it[READING_DIRECTION] ?: 0 }
    val blueLightFilter: Flow<Boolean> = context.dataStore.data.map { it[BLUE_LIGHT_FILTER] ?: false }
    val blueLightIntensity: Flow<Float> = context.dataStore.data.map { it[BLUE_LIGHT_INTENSITY] ?: 0f }
    val tapToTurn: Flow<Boolean> = context.dataStore.data.map { it[TAP_TO_TURN] ?: true }
    val volumeKeysTurn: Flow<Boolean> = context.dataStore.data.map { it[VOLUME_KEYS_TURN] ?: false }
    val stretchPage: Flow<Boolean> = context.dataStore.data.map { it[STRETCH_PAGE] ?: false }
    val bookmarks: Flow<Set<String>> = context.dataStore.data.map { it[BOOKMARKS] ?: emptySet() }

    suspend fun saveKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[KEEP_SCREEN_ON] = enabled }
    }

    suspend fun saveReadingDirection(direction: Int) {
        context.dataStore.edit { it[READING_DIRECTION] = direction }
    }

    suspend fun saveVolumeKeysTurn(enabled: Boolean) {
        context.dataStore.edit { it[VOLUME_KEYS_TURN] = enabled }
    }

    suspend fun saveStretchPage(enabled: Boolean) {
        context.dataStore.edit { it[STRETCH_PAGE] = enabled }
    }

    suspend fun saveBlueLightFilter(enabled: Boolean) {
        context.dataStore.edit { it[BLUE_LIGHT_FILTER] = enabled }
    }

    suspend fun saveBlueLightIntensity(intensity: Float) {
        context.dataStore.edit { it[BLUE_LIGHT_INTENSITY] = intensity }
    }
    
    suspend fun saveBookmarks(newBookmarks: Set<String>) {
        context.dataStore.edit { it[BOOKMARKS] = newBookmarks }
    }
}
