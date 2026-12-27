package com.smartshop.ranker

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.intelligence.IntelligenceSuite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntelligenceSuiteTest {
    @Test
    fun demotesPartialBaitListingBelowVerifiedSeller() {
        val bait = ProductCandidate(
            keyword = "jacket",
            marketplace = Marketplace.TAOBAO,
            title = "Outdoor Jacket",
            totalPrice = 15.05,
            landedCostHkd = 15.05,
            salesVolume = null
        )
        val legit = ProductCandidate(
            keyword = "jacket",
            marketplace = Marketplace.TAOBAO,
            title = "Windproof Waterproof Jacket Spring Autumn",
            totalPrice = 36.51,
            landedCostHkd = 36.51,
            salesVolume = 9000,
            rating = 4.9,
            refundProtection = 1.0
        )
        val ranked = IntelligenceSuite.rankAndAuditTop20(listOf(bait, legit))
        assertEquals(2, ranked.size)
        assertTrue(ranked.first().candidate.title.contains("Windproof"))
    }
}
