package com.iniquity.leantorrent.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProTierTest {

    @Test
    fun proTiers_mapExpectedProductIdsAndPatronFlags() {
        assertEquals(2, ProTier.entries.size)
        assertTrue(ProTier.PRO.productId == "leantorrent_pro")
        assertTrue(ProTier.PATRON.productId == "leantorrent_pro_patron")

        assertFalse(ProTier.PRO.isPatronTier)
        assertTrue(ProTier.PATRON.isPatronTier)
    }
}
