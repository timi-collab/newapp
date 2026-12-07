package com.example.otcsignal.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "otc_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val HORIZON = intPreferencesKey("horizon_sec")
        val SOURCE = stringPreferencesKey("source")
        val WS_URL = stringPreferencesKey("ws_url")
        val API_KEY = stringPreferencesKey("api_key")
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map { p ->
        AppSettings(
            horizonSec = (p[Keys.HORIZON] ?: 5).coerceIn(5, 10),
            source = runCatching { FeedSource.valueOf(p[Keys.SOURCE] ?: "SIMULATED") }
                .getOrDefault(FeedSource.SIMULATED),
            wsUrl = p[Keys.WS_URL] ?: "",
            apiKey = p[Keys.API_KEY] ?: ""
        )
    }

    suspend fun setHorizon(v: Int) {
        context.settingsStore.edit { it[Keys.HORIZON] = v.coerceIn(5, 10) }
    }

    suspend fun setSource(s: FeedSource) {
        context.settingsStore.edit { it[Keys.SOURCE] = s.name }
    }

    suspend fun setWsUrl(v: String) {
        context.settingsStore.edit { it[Keys.WS_URL] = v.trim() }
    }

    suspend fun setApiKey(v: String) {
        context.settingsStore.edit { it[Keys.API_KEY] = v.trim() }
    }
}
