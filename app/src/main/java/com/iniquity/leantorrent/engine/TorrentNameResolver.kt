package com.iniquity.leantorrent.engine

import java.net.URLDecoder

internal object TorrentNameResolver {

    private val HEX_HASH_REGEX = Regex("^[0-9a-fA-F]{12,64}$")

    fun resolve(
        infoHash: String,
        torrentInfoName: String?,
        firstFilePath: String?,
        statusName: String?,
        fallbackName: String?
    ): String {
        val normalizedHash = infoHash.trim().lowercase()

        torrentInfoName?.trim()?.takeIf { it.isNotBlank() && !isHashLike(it, normalizedHash) }?.let {
            return it
        }

        extractRootOrLeafFromPath(firstFilePath)
            ?.takeIf { !isHashLike(it, normalizedHash) }
            ?.let { return it }

        statusName?.trim()?.takeIf { it.isNotBlank() && !isHashLike(it, normalizedHash) }?.let {
            return it
        }

        fallbackName?.trim()?.takeIf { it.isNotBlank() && !isHashLike(it, normalizedHash) }?.let {
            return it
        }

        return "Fetching metadata (${normalizedHash.take(8)})..."
    }

    fun extractRootOrLeafFromPath(firstFilePath: String?): String? {
        val normalized = firstFilePath
            ?.replace('\\', '/')
            ?.trim()
            ?.trimStart('/')
            ?: return null
        if (normalized.isBlank()) return null
        return normalized.substringBefore('/').trim().takeIf { it.isNotBlank() }
    }

    fun isHashLike(candidate: String, infoHash: String): Boolean {
        val trimmed = candidate.trim().lowercase()
        if (trimmed.isBlank()) return true
        if (infoHash.isNotBlank() && (trimmed == infoHash || infoHash.startsWith(trimmed))) {
            return true
        }
        return HEX_HASH_REGEX.matches(trimmed) &&
            (trimmed.length == 32 || trimmed.length == 40 || trimmed.length == 64)
    }

    fun extractMagnetHashAndName(magnetUri: String): Pair<String?, String?> {
        val query = magnetUri.substringAfter("magnet:?", "")
        if (query.isBlank()) return null to null
        var hash: String? = null
        var displayName: String? = null
        for (part in query.split('&')) {
            val key = part.substringBefore('=').lowercase()
            val rawValue = part.substringAfter('=', "")
            if (rawValue.isBlank()) continue
            when (key) {
                "xt" -> {
                    val decoded = runCatching { URLDecoder.decode(rawValue, "UTF-8") }.getOrDefault(rawValue)
                    if (decoded.startsWith("urn:btih:", ignoreCase = true)) {
                        hash = decoded.substringAfter("urn:btih:").lowercase().takeIf { it.isNotBlank() }
                    }
                }
                "dn" -> {
                    displayName = runCatching { URLDecoder.decode(rawValue, "UTF-8") }
                        .getOrNull()
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                }
            }
        }
        return hash to displayName
    }

    fun splitFilePath(path: String): Pair<String, String?> {
        val normalized = path.replace('\\', '/').trimStart('/')
        val leaf = normalized.substringAfterLast('/')
        val folder = normalized.substringBeforeLast('/', "")
            .takeIf { it.isNotBlank() }
            ?.let { "$it/" }
        return leaf to folder
    }
}
