package com.iniquity.leantorrent.util

import com.iniquity.leantorrent.engine.TorrentEngineHelpers
import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun formatSpeed(bytesPerSec: Int): String = formatSpeed(bytesPerSec.toLong())

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 B/s"
    return "${formatBytes(bytesPerSec)}/s"
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return if (unitIndex == 0) {
        "${value.toLong()} ${units[unitIndex]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }
}

fun computeShareRatio(uploadedBytes: Long, downloadedBytes: Long): Float {
    if (uploadedBytes <= 0L || downloadedBytes <= 0L) return 0f
    return (uploadedBytes.toFloat() / downloadedBytes.toFloat()).coerceAtLeast(0f)
}

fun formatEta(remainingBytes: Long, downloadRateBytes: Int): String =
    formatEta(remainingBytes, downloadRateBytes.toLong())

fun formatEta(remainingBytes: Long, downloadRateBytes: Long): String {
    if (remainingBytes <= 0L || downloadRateBytes <= 0L) return "--"
    val totalSeconds = remainingBytes / downloadRateBytes
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 99 -> ">99h"
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

fun parseRateLimitKBps(
    raw: String,
    maxKBps: Int = TorrentEngineHelpers.MAX_RATE_LIMIT_KBPS
): Int = (raw.toIntOrNull() ?: 0).coerceIn(0, maxKBps)

fun formatTimestamp(epochMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))
