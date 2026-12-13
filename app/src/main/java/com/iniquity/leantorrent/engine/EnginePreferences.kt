package com.iniquity.leantorrent.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.leanTorrentDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "leantorrent_settings"
)

enum class EncryptionMode(val id: String, val label: String) {
    PREFER("prefer", "Preferred"),
    FORCE("force", "Forced"),
    DISABLE("disable", "Disabled");

    companion object {
        fun fromId(id: String?): EncryptionMode =
            entries.firstOrNull { it.id == id } ?: PREFER
    }
}

data class PersistedSettings(
    val outgoingInterfaces: String = "",
    val safTreeUri: String? = null,
    val vpnOnly: Boolean = false,
    val wifiOnly: Boolean = false,
    val pauseBelowBatteryPercent: Int = 20,
    val globalDownloadLimitKBps: Int = 0,
    val globalUploadLimitKBps: Int = 0,
    val encryptionMode: EncryptionMode = EncryptionMode.PREFER,
    val dhtEnabled: Boolean = true,
    val pexEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val amoledTheme: Boolean = false,
    val autoFilterJunkFiles: Boolean = true,
    val autoSortCompleted: Boolean = false,
    val accentThemeId: String = "emerald_cyan",
    val launcherIconId: String = "default",
    val isGloballyPaused: Boolean = false,
    val manuallyPausedHashes: Set<String> = emptySet(),
    val guardPausedHashes: Set<String> = emptySet(),
    val cachedIsPro: Boolean = false,
    val cachedIsPatron: Boolean = false,
    val ipBlocklistEnabled: Boolean = false,
    val ipBlocklistUrl: String = IpBlocklistManager.DEFAULT_BLOCKLIST_URL,
    val ipBlocklistAutoUpdateWeekly: Boolean = false,
    val ipBlocklistRuleCount: Int = 0,
    val ipBlocklistLastUpdated: Long = 0L,
    val ipBlocklistFileName: String? = null,
    val reviewerPatronUnlocked: Boolean = false
)

internal object EnginePreferences {

    val KEY_OUTGOING_IFACES = stringPreferencesKey("outgoing_interfaces")
    private val KEY_SAF_TREE_URI = stringPreferencesKey("saf_tree_uri")
    val KEY_VPN_ONLY = booleanPreferencesKey("vpn_only")
    val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only")
    private val KEY_PAUSE_BELOW_BATTERY = intPreferencesKey("pause_below_battery_percent")
    private val KEY_GLOBAL_DL_LIMIT_KBPS = intPreferencesKey("global_download_limit_kbps")
    private val KEY_GLOBAL_UL_LIMIT_KBPS = intPreferencesKey("global_upload_limit_kbps")
    private val KEY_ENCRYPTION_MODE = stringPreferencesKey("encryption_mode")
    val KEY_DHT_ENABLED = booleanPreferencesKey("dht_enabled")
    val KEY_PEX_ENABLED = booleanPreferencesKey("pex_enabled")
    val KEY_LSD_ENABLED = booleanPreferencesKey("lsd_enabled")
    val KEY_AMOLED_THEME = booleanPreferencesKey("amoled_theme")
    val KEY_AUTO_FILTER_JUNK = booleanPreferencesKey("auto_filter_junk_files")
    val KEY_AUTO_SORT_COMPLETED = booleanPreferencesKey("auto_sort_completed")
    val KEY_ACCENT_THEME = stringPreferencesKey("accent_theme_id")
    val KEY_LAUNCHER_ICON = stringPreferencesKey("launcher_icon_id")
    private val KEY_GLOBALLY_PAUSED = booleanPreferencesKey("is_globally_paused")
    private val KEY_MANUALLY_PAUSED_HASHES = stringSetPreferencesKey("manually_paused_hashes")
    private val KEY_GUARD_PAUSED_HASHES = stringSetPreferencesKey("guard_paused_hashes")
    private val KEY_CACHED_IS_PRO = booleanPreferencesKey("cached_is_pro")
    private val KEY_CACHED_IS_PATRON = booleanPreferencesKey("cached_is_patron")
    val KEY_IP_BLOCKLIST_ENABLED = booleanPreferencesKey("ip_blocklist_enabled")
    val KEY_IP_BLOCKLIST_URL = stringPreferencesKey("ip_blocklist_url")
    val KEY_IP_BLOCKLIST_AUTO_UPDATE_WEEKLY = booleanPreferencesKey("ip_blocklist_auto_update_weekly")
    private val KEY_IP_BLOCKLIST_RULE_COUNT = intPreferencesKey("ip_blocklist_rule_count")
    private val KEY_IP_BLOCKLIST_LAST_UPDATED = longPreferencesKey("ip_blocklist_last_updated")
    private val KEY_IP_BLOCKLIST_FILE_NAME = stringPreferencesKey("ip_blocklist_file_name")
    val KEY_REVIEWER_PATRON_UNLOCKED = booleanPreferencesKey("reviewer_patron_unlocked")

    suspend fun load(context: Context): PersistedSettings {
        val prefs = context.leanTorrentDataStore.data.first()
        return PersistedSettings(
            outgoingInterfaces = prefs[KEY_OUTGOING_IFACES]?.trim().orEmpty(),
            safTreeUri = prefs[KEY_SAF_TREE_URI],
            vpnOnly = prefs[KEY_VPN_ONLY] ?: false,
            wifiOnly = prefs[KEY_WIFI_ONLY] ?: false,
            pauseBelowBatteryPercent = prefs[KEY_PAUSE_BELOW_BATTERY] ?: 20,
            globalDownloadLimitKBps = (prefs[KEY_GLOBAL_DL_LIMIT_KBPS] ?: 0)
                .coerceIn(0, TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS),
            globalUploadLimitKBps = (prefs[KEY_GLOBAL_UL_LIMIT_KBPS] ?: 0)
                .coerceIn(0, TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS),
            encryptionMode = EncryptionMode.fromId(prefs[KEY_ENCRYPTION_MODE]),
            dhtEnabled = prefs[KEY_DHT_ENABLED] ?: true,
            pexEnabled = prefs[KEY_PEX_ENABLED] ?: true,
            lsdEnabled = prefs[KEY_LSD_ENABLED] ?: true,
            amoledTheme = prefs[KEY_AMOLED_THEME] ?: false,
            autoFilterJunkFiles = prefs[KEY_AUTO_FILTER_JUNK] ?: true,
            autoSortCompleted = prefs[KEY_AUTO_SORT_COMPLETED] ?: false,
            accentThemeId = prefs[KEY_ACCENT_THEME] ?: "emerald_cyan",
            launcherIconId = prefs[KEY_LAUNCHER_ICON] ?: "default",
            isGloballyPaused = prefs[KEY_GLOBALLY_PAUSED] ?: false,
            manuallyPausedHashes = prefs[KEY_MANUALLY_PAUSED_HASHES].orEmpty(),
            guardPausedHashes = prefs[KEY_GUARD_PAUSED_HASHES].orEmpty(),
            cachedIsPro = prefs[KEY_CACHED_IS_PRO] ?: false,
            cachedIsPatron = prefs[KEY_CACHED_IS_PATRON] ?: false,
            ipBlocklistEnabled = prefs[KEY_IP_BLOCKLIST_ENABLED] ?: false,
            ipBlocklistUrl = prefs[KEY_IP_BLOCKLIST_URL]?.takeIf { it.isNotBlank() }
                ?: IpBlocklistManager.DEFAULT_BLOCKLIST_URL,
            ipBlocklistAutoUpdateWeekly = prefs[KEY_IP_BLOCKLIST_AUTO_UPDATE_WEEKLY] ?: false,
            ipBlocklistRuleCount = prefs[KEY_IP_BLOCKLIST_RULE_COUNT] ?: 0,
            ipBlocklistLastUpdated = prefs[KEY_IP_BLOCKLIST_LAST_UPDATED] ?: 0L,
            ipBlocklistFileName = prefs[KEY_IP_BLOCKLIST_FILE_NAME],
            reviewerPatronUnlocked = prefs[KEY_REVIEWER_PATRON_UNLOCKED] ?: false
        )
    }

    suspend fun <T> set(context: Context, key: Preferences.Key<T>, value: T) {
        context.leanTorrentDataStore.edit { it[key] = value }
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

    suspend fun setGlobalRateLimits(
        context: Context,
        downloadLimitKBps: Int,
        uploadLimitKBps: Int
    ) {
        context.leanTorrentDataStore.edit {
            it[KEY_GLOBAL_DL_LIMIT_KBPS] =
                downloadLimitKBps.coerceIn(0, TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS)
            it[KEY_GLOBAL_UL_LIMIT_KBPS] =
                uploadLimitKBps.coerceIn(0, TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS)
        }
    }

    suspend fun setEncryptionMode(context: Context, mode: EncryptionMode) {
        context.leanTorrentDataStore.edit { it[KEY_ENCRYPTION_MODE] = mode.id }
    }

    suspend fun setPauseBelowBatteryPercent(context: Context, percent: Int) {
        context.leanTorrentDataStore.edit { it[KEY_PAUSE_BELOW_BATTERY] = percent.coerceIn(0, 100) }
    }

    suspend fun setPauseState(
        context: Context,
        isGloballyPaused: Boolean,
        manuallyPausedHashes: Set<String>,
        guardPausedHashes: Set<String>
    ) {
        context.leanTorrentDataStore.edit {
            it[KEY_GLOBALLY_PAUSED] = isGloballyPaused
            it[KEY_MANUALLY_PAUSED_HASHES] = manuallyPausedHashes
            it[KEY_GUARD_PAUSED_HASHES] = guardPausedHashes
        }
    }

    suspend fun setCachedEntitlements(context: Context, isPro: Boolean, isPatron: Boolean) {
        context.leanTorrentDataStore.edit {
            it[KEY_CACHED_IS_PRO] = isPro
            it[KEY_CACHED_IS_PATRON] = isPatron
        }
    }

    suspend fun setIpBlocklistMetadata(
        context: Context,
        ruleCount: Int,
        fileName: String?,
        lastUpdated: Long
    ) {
        context.leanTorrentDataStore.edit { prefs ->
            prefs[KEY_IP_BLOCKLIST_RULE_COUNT] = ruleCount.coerceAtLeast(0)
            prefs[KEY_IP_BLOCKLIST_LAST_UPDATED] = lastUpdated.coerceAtLeast(0L)
            if (fileName.isNullOrBlank()) {
                prefs.remove(KEY_IP_BLOCKLIST_FILE_NAME)
            } else {
                prefs[KEY_IP_BLOCKLIST_FILE_NAME] = fileName
            }
        }
    }
}
