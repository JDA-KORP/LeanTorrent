package com.iniquity.leantorrent.engine

import org.libtorrent4j.Priority

enum class TorrentTransferState {
    METADATA,
    CHECKING,
    DOWNLOADING,
    SEEDING,
    PAUSED,
    ERROR,
    QUEUED
}

data class TorrentStatusItem(
    val infoHash: String,
    val name: String,
    val progress: Float,
    val downloadRateBytes: Int,
    val uploadRateBytes: Int,
    val numPeers: Int,
    val numSeeds: Int,
    val totalWantedBytes: Long,
    val totalDoneBytes: Long,
    val state: TorrentTransferState,
    val isPaused: Boolean,
    val isSequential: Boolean = false,
    val playableVideoPath: String? = null,
    val savePath: String,
    val errorMessage: String? = null
)

data class TorrentFileItem(
    val index: Int,
    val path: String,
    val sizeBytes: Long,
    val downloadedBytes: Long,
    val priority: Priority
) {
    val isEnabled: Boolean get() = priority != Priority.IGNORE
    val progress: Float
        get() = if (sizeBytes <= 0L) 1f else (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f)
}

data class TorrentTrackerItem(
    val url: String,
    val tier: Int,
    val status: String,
    val isWorking: Boolean
)

data class TorrentDetails(
    val infoHash: String,
    val name: String,
    val state: TorrentTransferState,
    val isPaused: Boolean,
    val isSequential: Boolean,
    val progress: Float,
    val downloadRateBytes: Int,
    val uploadRateBytes: Int,
    val connectedSeeds: Int,
    val swarmSeeds: Int,
    val connectedPeers: Int,
    val swarmPeers: Int,
    val totalDownloadedBytes: Long,
    val totalUploadedBytes: Long,
    val shareRatio: Float,
    val savePath: String,
    val magnetUri: String?,
    val downloadLimitKBps: Int = 0,
    val uploadLimitKBps: Int = 0,
    val files: List<TorrentFileItem>,
    val trackers: List<TorrentTrackerItem>
)

data class EngineSettings(
    val outgoingInterfaces: String = "",
    val safTreeUri: String? = null,
    val defaultSavePath: String = "",
    val vpnOnly: Boolean = false,
    val wifiOnly: Boolean = false,
    val pauseBelowBatteryPercent: Int = 20,
    val globalDownloadLimitKBps: Int = 0,
    val globalUploadLimitKBps: Int = 0,
    val encryptionMode: EncryptionMode = EncryptionMode.PREFER,
    val amoledTheme: Boolean = false,
    val autoFilterJunkFiles: Boolean = true,
    val autoSortCompleted: Boolean = false,
    val accentThemeId: String = "emerald_cyan",
    val launcherIconId: String = "default",
    val dhtEnabled: Boolean = true,
    val lsdEnabled: Boolean = true,
    val pexEnabled: Boolean = true,
    val ipBlocklistEnabled: Boolean = false,
    val ipBlocklistUrl: String = IpBlocklistManager.DEFAULT_BLOCKLIST_URL,
    val ipBlocklistAutoUpdateWeekly: Boolean = false,
    val ipBlocklistRuleCount: Int = 0,
    val ipBlocklistLastUpdated: Long = 0L,
    val ipBlocklistFileName: String? = null
)

internal enum class EncPolicyType { ENABLED, FORCED, DISABLED }
internal enum class EncLevelType { BOTH, RC4, PLAINTEXT }

internal data class EncryptionSpec(
    val policy: EncPolicyType,
    val level: EncLevelType,
    val preferRc4: Boolean
)

internal data class GuardEvaluationResult(
    val blockReason: String?,
    val pausedByVpnGuard: Boolean
)

internal object TorrentEngineHelpers {
    const val MAX_RATE_LIMIT_KBPS = 1_048_576

    private val ENCRYPTION_SPEC_MAP = mapOf(
        EncryptionMode.PREFER to EncryptionSpec(EncPolicyType.ENABLED, EncLevelType.BOTH, preferRc4 = false),
        EncryptionMode.FORCE to EncryptionSpec(EncPolicyType.FORCED, EncLevelType.RC4, preferRc4 = true),
        EncryptionMode.DISABLE to EncryptionSpec(EncPolicyType.DISABLED, EncLevelType.PLAINTEXT, preferRc4 = false)
    )

    fun clampRateLimitBytesPerSec(limitKBps: Int): Int {
        val clampedKBps = limitKBps.coerceIn(0, MAX_RATE_LIMIT_KBPS).toLong()
        return (clampedKBps * 1024L).toInt()
    }

    fun mapEncryptionMode(mode: EncryptionMode): EncryptionSpec =
        ENCRYPTION_SPEC_MAP.getValue(mode)

    fun evaluateGuardState(
        vpnOnly: Boolean,
        isVpnActive: Boolean,
        isPro: Boolean,
        wifiOnly: Boolean,
        isUnmeteredWifi: Boolean,
        pauseBelowBatteryPercent: Int,
        isCharging: Boolean,
        batteryPercent: Int
    ): GuardEvaluationResult {
        val vpnBlocked = vpnOnly && !isVpnActive
        val wifiBlocked = isPro && wifiOnly && !isUnmeteredWifi
        val batteryBlocked = isPro &&
            pauseBelowBatteryPercent > 0 &&
            !isCharging &&
            batteryPercent < pauseBelowBatteryPercent
        val reason = when {
            vpnBlocked -> "Paused — Waiting for VPN"
            wifiBlocked -> "Waiting for unmetered Wi-Fi"
            batteryBlocked -> "Paused: battery below ${pauseBelowBatteryPercent}%"
            else -> null
        }
        return GuardEvaluationResult(
            blockReason = reason,
            pausedByVpnGuard = vpnBlocked
        )
    }

    fun filterExportableRelativePaths(
        relativePaths: List<String?>,
        ignoredIndices: Set<Int>
    ): List<String> {
        return relativePaths.mapIndexedNotNull { idx, rel ->
            if (idx in ignoredIndices) return@mapIndexedNotNull null
            rel?.takeIf { it.isNotBlank() }
        }
    }
}
