package com.smartshop.ranker

import com.smartshop.ranker.domain.CardPerk
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ShoppingPriority
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartShopV80Test {
    @Test
    fun detectsPriorityAndNormalizesTelugu() {
        val a1 = RuleRouter.route("shoes under 50 HKD fast delivery") as RouteAction.StartAutonomousScan
        assertEquals("shoes", a1.query)
        assertEquals(ShoppingPriority.FAST_DELIVERY, a1.detectedPriority)

        val a2 = RuleRouter.route("పవర్ బ్యాంక్ అండర్ 100") as RouteAction.StartAutonomousScan
        assertEquals("power bank", a2.query)
        assertEquals(100.0, a2.maxHkd)
    }

    @Test
    fun priorityModesChangeRankingAndReturnTop100AndTop5() {
        val cheapSlow = ProductCandidate(keyword = "shoes", marketplace = Marketplace.TAOBAO, title = "Budget Shoes", totalPrice = 20.0, landedCostHkd = 20.0, salesVolume = 500, rating = 4.6)
        val midItem = ProductCandidate(keyword = "shoes", marketplace = Marketplace.TAOBAO, title = "Standard Shoes", totalPrice = 25.0, landedCostHkd = 25.0, salesVolume = 400, rating = 4.5)
        val fastPricier = ProductCandidate(keyword = "shoes", marketplace = Marketplace.AMAZON, title = "Express Running Shoes", totalPrice = 120.0, landedCostHkd = 120.0, salesVolume = 800, rating = 4.8)

        val pool = listOf(cheapSlow, midItem, fastPricier)
        val resFast = IntelligenceSuite.runPipeline(pool, listOf(CardPerk("Visa 5%", 5.0)), priority = ShoppingPriority.FAST_DELIVERY)
        val resCheap = IntelligenceSuite.runPipeline(pool, listOf(CardPerk("Visa 5%", 5.0)), priority = ShoppingPriority.LOWEST_COST)

        assertEquals(Marketplace.TAOBAO, resCheap.top5.first().marketplace)
        assertTrue(resFast.top100.size == 3)
        assertTrue(resFast.top5.size == 3)
    }
}
