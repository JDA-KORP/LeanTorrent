package com.iniquity.leantorrent.engine

internal object TorrentFileFilter {

    private val BLOCKED_EXTENSIONS = setOf("exe", "url")

    fun shouldDeselect(relativePath: String): Boolean {
        val fileName = relativePath.substringAfterLast('/').substringAfterLast('\\').lowercase()
        if (fileName.isBlank()) return false
        val ext = fileName.substringAfterLast('.', "")
        if (ext in BLOCKED_EXTENSIONS) return true
        if (fileName.contains("sample")) return true
        return false
    }
}
