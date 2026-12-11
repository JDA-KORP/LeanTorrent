package com.iniquity.leantorrent.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentFileFilterTest {

    @Test
    fun shouldDeselect_matchesExeUrlAndSampleCaseInsensitively() {
        assertTrue(TorrentFileFilter.shouldDeselect("installer.EXE"))
        assertTrue(TorrentFileFilter.shouldDeselect("folder/VisitSite.url"))
        assertTrue(TorrentFileFilter.shouldDeselect("Movie/Sample/movie.sample.mkv"))
        assertTrue(TorrentFileFilter.shouldDeselect("SAMPLE.mp4"))

        assertFalse(TorrentFileFilter.shouldDeselect("Movie/FeatureFilm.1080p.mkv"))
        assertFalse(TorrentFileFilter.shouldDeselect("ubuntu-24.04-desktop-amd64.iso"))
    }
}
