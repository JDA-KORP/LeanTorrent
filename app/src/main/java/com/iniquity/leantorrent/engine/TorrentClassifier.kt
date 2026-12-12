package com.iniquity.leantorrent.engine

import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo

enum class TorrentCategory(val folderName: String) {
    VIDEO("Video"),
    AUDIO("Audio"),
    GAMES("Games"),
    BOOKS("Books"),
    OTHER("Other");

    companion object {
        val allFolderNames: List<String> = entries.map { it.folderName }
    }
}

object TorrentClassifier {

    private val clutterExtensions = setOf(
        "nfo", "txt", "url", "jpg", "jpeg", "png", "srt", "sub", "idx", "sfv", "md5"
    )

    private val gameExtensions = setOf(
        "nsp", "xci", "nsz", "pkg", "rom", "gba", "nds", "3ds", "cia",
        "cso", "chd", "rvz", "wbfs", "exe", "msi", "apk", "xapk", "dmg", "appimage"
    )

    private val discImageExtensions = setOf("iso", "bin")

    private val gameCueRegex = Regex(
        "(?i)(?:^|[^a-z0-9])(setup\\.exe|repack|codex|fitgirl|dodi)(?:[^a-z0-9]|$)|\\[switch]|\\((usa|europe)\\)"
    )

    private val videoExtensions = setOf(
        "mkv", "mp4", "avi", "mov", "wmv", "webm", "m4v", "ts", "m2ts", "vob"
    )

    private val audioExtensions = setOf(
        "mp3", "flac", "m4a", "m4b", "aac", "ogg", "opus", "wav", "wma", "alac", "aiff"
    )

    private val bookExtensions = setOf(
        "epub", "pdf", "mobi", "azw", "azw3", "cbz", "cbr", "cb7", "djvu", "fb2"
    )

    fun classify(info: TorrentInfo, handle: TorrentHandle? = null): TorrentCategory {
        val storage = info.files()
        val count = storage.numFiles()
        val priorities = if (handle != null && handle.isValid) {
            runCatching { handle.filePriorities() }.getOrNull()
        } else {
            null
        }
        val files = ArrayList<Pair<String, Long>>(count)
        for (i in 0 until count) {
            if (priorities?.getOrNull(i) == Priority.IGNORE) continue
            files.add(storage.filePath(i) to storage.fileSize(i).coerceAtLeast(0L))
        }
        return classify(info.name().orEmpty(), files)
    }

    fun classify(torrentName: String, files: List<Pair<String, Long>>): TorrentCategory {
        if (files.isEmpty()) return TorrentCategory.OTHER

        val primary = files.filter { (path, _) ->
            extensionOf(path) !in clutterExtensions
        }
        val candidates = primary.ifEmpty { files }
        val totalBytes = candidates.sumOf { it.second.coerceAtLeast(1L) }.coerceAtLeast(1L)

        var gameBytes = 0L
        var discBytes = 0L
        var videoBytes = 0L
        var audioBytes = 0L
        var bookBytes = 0L
        var hasVideoTsFolder = false

        for ((rawPath, rawSize) in candidates) {
            val weight = rawSize.coerceAtLeast(1L)
            val normalizedPath = rawPath.replace('\\', '/')
            if (normalizedPath.split('/').any { it.equals("VIDEO_TS", ignoreCase = true) }) {
                hasVideoTsFolder = true
            }
            when (extensionOf(normalizedPath)) {
                in gameExtensions -> gameBytes += weight
                in discImageExtensions -> discBytes += weight
                in videoExtensions -> videoBytes += weight
                in audioExtensions -> audioBytes += weight
                in bookExtensions -> bookBytes += weight
            }
        }

        val hasGameCues = hasGameStructuralCues(torrentName, files)
        val effectiveGameBytes = gameBytes + if (discBytes > 0L && hasGameCues) discBytes else 0L

        if (effectiveGameBytes * 2 > totalBytes) return TorrentCategory.GAMES
        if (hasVideoTsFolder || videoBytes * 2 > totalBytes) return TorrentCategory.VIDEO
        if (audioBytes * 2 > totalBytes) return TorrentCategory.AUDIO
        if (bookBytes * 2 > totalBytes) return TorrentCategory.BOOKS

        return TorrentCategory.OTHER
    }

    private fun hasGameStructuralCues(
        torrentName: String,
        files: List<Pair<String, Long>>
    ): Boolean {
        if (gameCueRegex.containsMatchIn(torrentName)) return true
        return files.any { (path, _) -> gameCueRegex.containsMatchIn(path) }
    }

    private fun extensionOf(path: String): String {
        val leaf = path.substringAfterLast('/').substringAfterLast('\\')
        val dot = leaf.lastIndexOf('.')
        if (dot <= 0 || dot == leaf.length - 1) return ""
        return leaf.substring(dot + 1).lowercase()
    }
}
