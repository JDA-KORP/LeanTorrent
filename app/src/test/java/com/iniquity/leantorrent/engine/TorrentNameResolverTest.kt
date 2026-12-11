package com.iniquity.leantorrent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TorrentNameResolverTest {

    private val hash = "27cd2898e9610000111122223333444455556666"

    @Test
    fun resolve_prefersTorrentInfoNameThenRootFolderThenStatusThenFallback() {
        assertEquals(
            "Ubuntu 24.04 LTS",
            TorrentNameResolver.resolve(
                infoHash = hash,
                torrentInfoName = "Ubuntu 24.04 LTS",
                firstFilePath = "IgnoredFolder/file.iso",
                statusName = "StatusName",
                fallbackName = "FallbackName"
            )
        )

        assertEquals(
            "Tony Hawk's Pro Skater 1 + 2 (Europe)",
            TorrentNameResolver.resolve(
                infoHash = hash,
                torrentInfoName = hash.take(12),
                firstFilePath = "Tony Hawk's Pro Skater 1 + 2 (Europe)/game.nsp",
                statusName = hash,
                fallbackName = "FallbackName"
            )
        )

        assertEquals(
            "Decoded Magnet Name",
            TorrentNameResolver.resolve(
                infoHash = hash,
                torrentInfoName = null,
                firstFilePath = null,
                statusName = hash.take(12),
                fallbackName = "Decoded Magnet Name"
            )
        )

        assertEquals(
            "Fetching metadata (27cd2898)...",
            TorrentNameResolver.resolve(
                infoHash = hash,
                torrentInfoName = null,
                firstFilePath = null,
                statusName = hash,
                fallbackName = "abcdef0123456789abcdef0123456789abcdef01"
            )
        )
    }

    @Test
    fun extractMagnetHashAndName_decodesDnAndBtih() {
        val magnet = "magnet:?xt=urn:btih:27CD2898E9610000111122223333444455556666&dn=My%20Release%20Pack"
        val (parsedHash, parsedName) = TorrentNameResolver.extractMagnetHashAndName(magnet)
        assertEquals(hash, parsedHash)
        assertEquals("My Release Pack", parsedName)
    }

    @Test
    fun splitFilePath_separatesLeafAndSubfolder() {
        val (leaf1, folder1) = TorrentNameResolver.splitFilePath("RootFolder/Sub/game.nsp")
        assertEquals("game.nsp", leaf1)
        assertEquals("RootFolder/Sub/", folder1)

        val (leaf2, folder2) = TorrentNameResolver.splitFilePath("single_file.mkv")
        assertEquals("single_file.mkv", leaf2)
        assertNull(folder2)
    }
}
