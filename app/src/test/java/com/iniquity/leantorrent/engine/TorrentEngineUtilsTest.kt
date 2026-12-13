package com.iniquity.leantorrent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentEngineUtilsTest {

    @Test
    fun clampRateLimitBytesPerSec_preventsNegativeAndOverflow() {
        assertEquals(0, TorrentEngineHelpers.clampRateLimitBytesPerSec(-500))
        assertEquals(0, TorrentEngineHelpers.clampRateLimitBytesPerSec(0))
        assertEquals(1024 * 1024, TorrentEngineHelpers.clampRateLimitBytesPerSec(1024))
        assertEquals(
            TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS * 1024,
            TorrentEngineHelpers.clampRateLimitBytesPerSec(TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS)
        )
        assertEquals(
            TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS * 1024,
            TorrentEngineHelpers.clampRateLimitBytesPerSec(Int.MAX_VALUE)
        )
    }

    @Test
    fun filterExportableRelativePaths_skipsIgnoredAndBlankEntries() {
        val paths = listOf(
            "Release/movie.mkv",
            "Release/sample.mkv",
            "Release/setup.exe",
            "  ",
            null,
            "Release/subtitles.srt"
        )
        val ignoredIndices = setOf(1, 2)

        val filtered = TorrentEngineHelpers.filterExportableRelativePaths(paths, ignoredIndices)
        assertEquals(listOf("Release/movie.mkv", "Release/subtitles.srt"), filtered)

        val allNonBlank = TorrentEngineHelpers.filterExportableRelativePaths(paths, emptySet())
        assertEquals(
            listOf("Release/movie.mkv", "Release/sample.mkv", "Release/setup.exe", "Release/subtitles.srt"),
            allNonBlank
        )
    }

    @Test
    fun mapEncryptionMode_mapsPoliciesAndLevelsCorrectly() {
        assertEquals(EncryptionMode.PREFER, EncryptionMode.fromId("unknown"))
        assertEquals(EncryptionMode.FORCE, EncryptionMode.fromId("force"))
        assertEquals(EncryptionMode.DISABLE, EncryptionMode.fromId("disable"))

        assertEquals(
            EncryptionSpec(EncPolicyType.ENABLED, EncLevelType.BOTH, preferRc4 = false),
            TorrentEngineHelpers.mapEncryptionMode(EncryptionMode.PREFER)
        )
        assertEquals(
            EncryptionSpec(EncPolicyType.FORCED, EncLevelType.RC4, preferRc4 = true),
            TorrentEngineHelpers.mapEncryptionMode(EncryptionMode.FORCE)
        )
        assertEquals(
            EncryptionSpec(EncPolicyType.DISABLED, EncLevelType.PLAINTEXT, preferRc4 = false),
            TorrentEngineHelpers.mapEncryptionMode(EncryptionMode.DISABLE)
        )
    }

    @Test
    fun evaluateGuardState_transitionsForVpnWifiAndBattery() {
        val vpnDown = TorrentEngineHelpers.evaluateGuardState(
            vpnOnly = true,
            isVpnActive = false,
            isPro = false,
            wifiOnly = false,
            isUnmeteredWifi = false,
            pauseBelowBatteryPercent = 20,
            isCharging = false,
            batteryPercent = 10
        )
        assertTrue(vpnDown.pausedByVpnGuard)
        assertEquals("Paused — Waiting for VPN", vpnDown.blockReason)

        val vpnRecovered = TorrentEngineHelpers.evaluateGuardState(
            vpnOnly = true,
            isVpnActive = true,
            isPro = false,
            wifiOnly = true,
            isUnmeteredWifi = false,
            pauseBelowBatteryPercent = 20,
            isCharging = false,
            batteryPercent = 10
        )
        assertFalse(vpnRecovered.pausedByVpnGuard)
        assertNull(vpnRecovered.blockReason)

        val proWifiBlocked = TorrentEngineHelpers.evaluateGuardState(
            vpnOnly = true,
            isVpnActive = true,
            isPro = true,
            wifiOnly = true,
            isUnmeteredWifi = false,
            pauseBelowBatteryPercent = 20,
            isCharging = true,
            batteryPercent = 10
        )
        assertFalse(proWifiBlocked.pausedByVpnGuard)
        assertEquals("Waiting for unmetered Wi-Fi", proWifiBlocked.blockReason)
    }
}
