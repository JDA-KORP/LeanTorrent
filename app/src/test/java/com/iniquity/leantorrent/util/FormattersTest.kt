package com.iniquity.leantorrent.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {

    @Test
    fun formatBytes_formatsZeroAndUnits() {
        assertEquals("0 B", formatBytes(0L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("1.0 KB", formatBytes(1024L))
        assertEquals("1.5 MB", formatBytes(1572864L))
    }

    @Test
    fun formatSpeed_formatsZeroAndPositiveRates() {
        assertEquals("0 B/s", formatSpeed(0))
        assertEquals("2.0 KB/s", formatSpeed(2048))
    }

    @Test
    fun computeShareRatio_handlesZeroAndPositiveTotals() {
        assertEquals(0f, computeShareRatio(1000L, 0L), 0.0001f)
        assertEquals(0f, computeShareRatio(0L, 1000L), 0.0001f)
        assertEquals(1.5f, computeShareRatio(1500L, 1000L), 0.0001f)
    }

    @Test
    fun formatEta_formatsSecondsMinutesHoursAndUnknown() {
        assertEquals("--", formatEta(1024L, 0))
        assertEquals("--", formatEta(0L, 1024))
        assertEquals("45s", formatEta(45_000L, 1000))
        assertEquals("4m 12s", formatEta(252_000L, 1000))
        assertEquals("2h 5m", formatEta(7_500_000L, 1000))
    }
}
