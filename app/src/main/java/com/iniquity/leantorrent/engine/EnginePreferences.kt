package com.iniquity.leantorrent.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.leanTorrentDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "leantorrent_settings"
)

data class PersistedSettings(
    val outgoingInterfaces: String = "",
    val safTreeUri: String? = null,
    val wifiOnly: Boolean = false,
    val pauseBelowBatteryPercent: Int = 20,
    val amoledTheme: Boolean = false,
    val autoFilterJunkFiles: Boolean = true
)

internal object EnginePreferences {

    private val KEY_OUTGOING_IFACES = stringPreferencesKey("outgoing_interfaces")
    private val KEY_SAF_TREE_URI = stringPreferencesKey("saf_tree_uri")
    private val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only")
    private val KEY_PAUSE_BELOW_BATTERY = intPreferencesKey("pause_below_battery_percent")
    private val KEY_AMOLED_THEME = booleanPreferencesKey("amoled_theme")
    private val KEY_AUTO_FILTER_JUNK = booleanPreferencesKey("auto_filter_junk_files")

    suspend fun load(context: Context): PersistedSettings {
        val prefs = context.leanTorrentDataStore.data.first()
        return PersistedSettings(
            outgoingInterfaces = prefs[KEY_OUTGOING_IFACES]?.trim().orEmpty(),
            safTreeUri = prefs[KEY_SAF_TREE_URI],
            wifiOnly = prefs[KEY_WIFI_ONLY] ?: false,
            pauseBelowBatteryPercent = prefs[KEY_PAUSE_BELOW_BATTERY] ?: 20,
            amoledTheme = prefs[KEY_AMOLED_THEME] ?: false,
            autoFilterJunkFiles = prefs[KEY_AUTO_FILTER_JUNK] ?: true
        )
    }

    suspend fun setOutgoingInterfaces(context: Context, value: String) {
        context.leanTorrentDataStore.edit { it[KEY_OUTGOING_IFACES] = value }
    }

    suspend fun setSafTreeUri(context: Context, value: String?) {
        context.leanTorrentDataStore.edit { prefs ->
            if (value == null) {
                prefs.remove(KEY_SAF_TREE_URI)
            } else {
                prefs[KEY_SAF_TREE_URI] = value
            }
        }
    }

    suspend fun setWifiOnly(context: Context, enabled: Boolean) {
        context.leanTorrentDataStore.edit { it[KEY_WIFI_ONLY] = enabled }
    }

    suspend fun setPauseBelowBatteryPercent(context: Context, percent: Int) {
        context.leanTorrentDataStore.edit { it[KEY_PAUSE_BELOW_BATTERY] = percent.coerceIn(0, 100) }
    }

    suspend fun setAmoledTheme(context: Context, enabled: Boolean) {
        context.leanTorrentDataStore.edit { it[KEY_AMOLED_THEME] = enabled }
    }

    suspend fun setAutoFilterJunkFiles(context: Context, enabled: Boolean) {
        context.leanTorrentDataStore.edit { it[KEY_AUTO_FILTER_JUNK] = enabled }
    }
}
