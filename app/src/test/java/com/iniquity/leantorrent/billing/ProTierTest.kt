package com.iniquity.leantorrent.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProTierTest {

    @Test
    fun proTiers_mapExpectedProductIdsAndPatronFlags() {
        assertEquals(4, ProTier.entries.size)
        assertTrue(ProTier.SUPPORTER.productId == "leantorrent_pro_supporter")
        assertTrue(ProTier.PRO.productId == "leantorrent_pro")
        assertTrue(ProTier.BACKER.productId == "leantorrent_pro_backer")
        assertTrue(ProTier.PATRON.productId == "leantorrent_pro_patron")

        assertFalse(ProTier.SUPPORTER.isPatronTier)
        assertFalse(ProTier.PRO.isPatronTier)
        assertTrue(ProTier.BACKER.isPatronTier)
        assertTrue(ProTier.PATRON.isPatronTier)
    }
}
