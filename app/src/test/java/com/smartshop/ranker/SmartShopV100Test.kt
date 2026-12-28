package com.smartshop.ranker

import com.smartshop.ranker.domain.AppFolder
import com.smartshop.ranker.domain.CardPerk
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ShoppingPriority
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.intelligence.ComparisonAnalyzer
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartShopV100Test {
    @Test
    fun blocksTaobaoToolbarChromeNoise() {
        assertTrue(ProductParser.isSelfScreenText(listOf("Store Chat Wishlist")))
    }

    @Test
    fun detectsPackCountsAndNormalizesUnitPrice() {
        assertEquals(2, IntelligenceSuite.detectPackCount("[Buy One, Get One Free] Summer Shoes"))
        assertEquals(3, IntelligenceSuite.detectPackCount("USB-C Cable 3 pcs Fast Charge"))
    }

    @Test
    fun routesVoiceCommandsAndTeluguCorrectly() {
        val cmp = RuleRouter.route("compare")
        assertTrue(cmp is RouteAction.OpenFolder && cmp.folder == AppFolder.COMPARE)

        val a1 = RuleRouter.route("shoes under 50 HKD fast delivery") as RouteAction.StartAutonomousScan
        assertEquals("shoes", a1.query)
        assertEquals(ShoppingPriority.FAST_DELIVERY, a1.detectedPriority)

        val a2 = RuleRouter.route("పవర్ బ్యాంక్ అండర్ 100") as RouteAction.StartAutonomousScan
        assertEquals("power bank", a2.query)
        assertEquals(100.0, a2.maxHkd)
    }

    @Test
    fun priorityModesAndComparisonAnalyzerWork() {
        val cheapSlow = ProductCandidate(id = 1, keyword = "shoes", marketplace = Marketplace.TAOBAO, title = "Budget Shoes", totalPrice = 20.0, landedCostHkd = 20.0, salesVolume = 500, rating = 4.6)
        val midItem = ProductCandidate(id = 2, keyword = "shoes", marketplace = Marketplace.TAOBAO, title = "Standard Shoes", totalPrice = 25.0, landedCostHkd = 25.0, salesVolume = 400, rating = 4.5)
        val fastPricier = ProductCandidate(id = 3, keyword = "shoes", marketplace = Marketplace.AMAZON, title = "Express Running Shoes", totalPrice = 120.0, landedCostHkd = 120.0, salesVolume = 800, rating = 4.8)

        val pool = listOf(cheapSlow, midItem, fastPricier)
        val resCheap = IntelligenceSuite.runPipeline(pool, listOf(CardPerk("Visa 5%", 5.0, fxFeePercent = 1.95)), priority = ShoppingPriority.LOWEST_COST)
        assertEquals(Marketplace.TAOBAO, resCheap.top5.first().marketplace)

        val insight = ComparisonAnalyzer.analyze(resCheap.top5, ShoppingPriority.LOWEST_COST)
        assertNotNull(insight)
        assertTrue(insight!!.keyDifferences.isNotEmpty())
        assertTrue(insight.perItemTradeoffs.containsKey(1L))
    }
}
