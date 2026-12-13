package com.iniquity.leantorrent.billing

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BillingManagerReviewerTest {

    @Before
    fun setUp() {
        BillingManager.resetForTest()
    }

    @After
    fun tearDown() {
        BillingManager.resetForTest()
    }

    @Test
    fun reviewerPatronUnlock_grantsProAndPatron_andSurvivesEmptyPurchaseQuery() {
        assertFalse(BillingManager.isPro.value)
        assertFalse(BillingManager.isPatron.value)
        assertFalse(BillingManager.hasResolvedRealPurchasesFlow.value)

        assertTrue(BillingManager.unlockReviewerPatron(BillingManager.REVIEWER_PATRON_CODE))
        assertTrue(BillingManager.reviewerPatronUnlockedFlow.value)
        assertTrue(BillingManager.isPro.value)
        assertTrue(BillingManager.isPatron.value)
        assertTrue(BillingManager.hasResolvedRealPurchasesFlow.value)

        // Simulate Play Billing queryPurchasesAsync returning no owned products
        BillingManager.applyQueriedOwnedProducts(emptySet())

        assertTrue(BillingManager.isPro.value)
        assertTrue(BillingManager.isPatron.value)
        assertTrue(BillingManager.hasResolvedRealPurchasesFlow.value)

        // Toggling off restores locked state when no real purchase exists
        BillingManager.clearReviewerPatronUnlock()
        assertFalse(BillingManager.reviewerPatronUnlockedFlow.value)
        assertFalse(BillingManager.isPro.value)
        assertFalse(BillingManager.isPatron.value)
        assertTrue(BillingManager.hasResolvedRealPurchasesFlow.value)
    }

    @Test
    fun reviewerPatronUnlock_rejectsInvalidCode() {
        assertFalse(BillingManager.unlockReviewerPatron("WRONG_CODE"))
        assertFalse(BillingManager.isPro.value)
        assertFalse(BillingManager.isPatron.value)
        assertFalse(BillingManager.hasResolvedRealPurchasesFlow.value)
    }
}
