package com.iniquity.leantorrent.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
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
    val autoFilterJunkFiles: Boolean = true,
    val autoSortCompleted: Boolean = false,
    val accentThemeId: String = "emerald_cyan",
    val launcherIconId: String = "default",
    val isGloballyPaused: Boolean = false,
    val manuallyPausedHashes: Set<String> = emptySet(),
    val guardPausedHashes: Set<String> = emptySet(),
    val cachedIsPro: Boolean = false,
    val cachedIsPatron: Boolean = false
)

internal object EnginePreferences {

    private val KEY_OUTGOING_IFACES = stringPreferencesKey("outgoing_interfaces")
    private val KEY_SAF_TREE_URI = stringPreferencesKey("saf_tree_uri")
    private val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only")
    private val KEY_PAUSE_BELOW_BATTERY = intPreferencesKey("pause_below_battery_percent")
    private val KEY_AMOLED_THEME = booleanPreferencesKey("amoled_theme")
    private val KEY_AUTO_FILTER_JUNK = booleanPreferencesKey("auto_filter_junk_files")
    private val KEY_AUTO_SORT_COMPLETED = booleanPreferencesKey("auto_sort_completed")
    private val KEY_ACCENT_THEME = stringPreferencesKey("accent_theme_id")
    private val KEY_LAUNCHER_ICON = stringPreferencesKey("launcher_icon_id")
    private val KEY_GLOBALLY_PAUSED = booleanPreferencesKey("is_globally_paused")
    private val KEY_MANUALLY_PAUSED_HASHES = stringSetPreferencesKey("manually_paused_hashes")
    private val KEY_GUARD_PAUSED_HASHES = stringSetPreferencesKey("guard_paused_hashes")
    private val KEY_CACHED_IS_PRO = booleanPreferencesKey("cached_is_pro")
    private val KEY_CACHED_IS_PATRON = booleanPreferencesKey("cached_is_patron")

    suspend fun load(context: Context): PersistedSettings {
        val prefs = context.leanTorrentDataStore.data.first()
        return PersistedSettings(
            outgoingInterfaces = prefs[KEY_OUTGOING_IFACES]?.trim().orEmpty(),
            safTreeUri = prefs[KEY_SAF_TREE_URI],
            wifiOnly = prefs[KEY_WIFI_ONLY] ?: false,
            pauseBelowBatteryPercent = prefs[KEY_PAUSE_BELOW_BATTERY] ?: 20,
            amoledTheme = prefs[KEY_AMOLED_THEME] ?: false,
            autoFilterJunkFiles = prefs[KEY_AUTO_FILTER_JUNK] ?: true,
            autoSortCompleted = prefs[KEY_AUTO_SORT_COMPLETED] ?: false,
            accentThemeId = prefs[KEY_ACCENT_THEME] ?: "emerald_cyan",
            launcherIconId = prefs[KEY_LAUNCHER_ICON] ?: "default",
            isGloballyPaused = prefs[KEY_GLOBALLY_PAUSED] ?: false,
            manuallyPausedHashes = prefs[KEY_MANUALLY_PAUSED_HASHES].orEmpty(),
            guardPausedHashes = prefs[KEY_GUARD_PAUSED_HASHES].orEmpty(),
            cachedIsPro = prefs[KEY_CACHED_IS_PRO] ?: false,
            cachedIsPatron = prefs[KEY_CACHED_IS_PATRON] ?: false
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

    suspend fun setAutoSortCompleted(context: Context, enabled: Boolean) {
        context.leanTorrentDataStore.edit { it[KEY_AUTO_SORT_COMPLETED] = enabled }
    }

    suspend fun setAccentThemeId(context: Context, id: String) {
        context.leanTorrentDataStore.edit { it[KEY_ACCENT_THEME] = id }
    }

    suspend fun setLauncherIconId(context: Context, id: String) {
        context.leanTorrentDataStore.edit { it[KEY_LAUNCHER_ICON] = id }
    }

    suspend fun setPauseState(
        context: Context,
        isGloballyPaused: Boolean,
        manuallyPausedHashes: Set<String>,
        guardPausedHashes: Set<String>
    ) {
        context.leanTorrentDataStore.edit {
            it[KEY_GLOBALLY_PAUSED] = isGloballyPaused
            it[KEY_MANUALLY_PAUSED_HASHES] = manuallyPausedHashes.toSet()
            it[KEY_GUARD_PAUSED_HASHES] = guardPausedHashes.toSet()
        }
    }

    suspend fun setGloballyPaused(context: Context, paused: Boolean) {
        context.leanTorrentDataStore.edit { it[KEY_GLOBALLY_PAUSED] = paused }
    }

    suspend fun setManuallyPausedHashes(context: Context, hashes: Set<String>) {
        context.leanTorrentDataStore.edit { it[KEY_MANUALLY_PAUSED_HASHES] = hashes.toSet() }
    }

    suspend fun setGuardPausedHashes(context: Context, hashes: Set<String>) {
        context.leanTorrentDataStore.edit { it[KEY_GUARD_PAUSED_HASHES] = hashes.toSet() }
    }

    suspend fun setCachedEntitlements(context: Context, isPro: Boolean, isPatron: Boolean) {
        context.leanTorrentDataStore.edit {
            it[KEY_CACHED_IS_PRO] = isPro
            it[KEY_CACHED_IS_PATRON] = isPatron
        }
    }
}
