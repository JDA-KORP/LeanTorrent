package com.iniquity.leantorrent.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TorrentClassifierTest {

    @Test
    fun ignoresClutterWhenScoringSingleVideo() {
        val files = listOf(
            "Movie.2025/movie.mkv" to 2_000_000_000L,
            "Movie.2025/movie.nfo" to 4_000L,
            "Movie.2025/poster.jpg" to 250_000L,
            "Movie.2025/subs.srt" to 80_000L,
            "Movie.2025/readme.txt" to 1_200L
        )
        assertEquals(TorrentCategory.VIDEO, TorrentClassifier.classify("Movie.2025", files))
    }

    @Test
    fun detectsGamesByExtensionAndIsoCues() {
        val nspFiles = listOf(
            "Game/title.nsp" to 4_500_000_000L,
            "Game/info.txt" to 1_000L
        )
        assertEquals(TorrentCategory.GAMES, TorrentClassifier.classify("Game", nspFiles))

        val repackIso = listOf(
            "Repack/game-data.iso" to 8_000_000_000L,
            "Repack/setup.exe" to 5_000_000L
        )
        assertEquals(
            TorrentCategory.GAMES,
            TorrentClassifier.classify("Cool Game [FitGirl Repack]", repackIso)
        )
    }

    @Test
    fun detectsVideoTsAudioBooksAndOtherFallback() {
        val dvdFiles = listOf(
            "DVD/VIDEO_TS/VTS_01_1.VOB" to 1_000_000_000L,
            "DVD/VIDEO_TS/VIDEO_TS.IFO" to 12_000L
        )
        assertEquals(TorrentCategory.VIDEO, TorrentClassifier.classify("DVD", dvdFiles))

        val albumFiles = listOf(
            "Album/01.flac" to 35_000_000L,
            "Album/02.flac" to 38_000_000L,
            "Album/cover.jpg" to 500_000L
        )
        assertEquals(TorrentCategory.AUDIO, TorrentClassifier.classify("Album", albumFiles))

        val bookFiles = listOf(
            "Docs/manual.epub" to 5_000_000L,
            "Docs/notes.txt" to 1_000L
        )
        assertEquals(TorrentCategory.BOOKS, TorrentClassifier.classify("Docs", bookFiles))

        val plainIso = listOf(
            "ubuntu-24.04-desktop-amd64.iso" to 5_000_000_000L
        )
        assertEquals(TorrentCategory.OTHER, TorrentClassifier.classify("ubuntu-24.04", plainIso))
    }
}
