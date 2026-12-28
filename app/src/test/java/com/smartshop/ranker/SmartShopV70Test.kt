package com.smartshop.ranker

import com.smartshop.ranker.domain.CardPerk
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartShopV70Test {
    @Test
    fun normalizesMultiWordTeluguAndPhoneKavali() {
        val a1 = RuleRouter.route("పవర్ బ్యాంక్ అండర్ 100") as RouteAction.StartAutonomousScan
        assertEquals("power bank", a1.query)
        assertEquals(100.0, a1.maxHkd)

        val a2 = RuleRouter.route("phone kavali") as RouteAction.StartAutonomousScan
        assertEquals("phone", a2.query)
    }

    @Test
    fun pipelineProducesTop100AndTop5WithSevenFactors() {
        val pool = (1..110).map { idx ->
            ProductCandidate(
                keyword = "shoes",
                marketplace = Marketplace.TAOBAO,
                title = "Running Shoes Model $idx",
                totalPrice = 20.0 + (idx % 40),
                landedCostHkd = 20.0 + (idx % 40),
                salesVolume = 500 * idx,
                rating = 4.7
            )
        }
        val res = IntelligenceSuite.runPipeline(pool, listOf(CardPerk("Visa 5%", 5.0)), maxHkdBudget = 80.0)
        assertEquals(110, res.totalScanned)
        assertEquals(100, res.top100.size)
        assertEquals(5, res.top5.size)
        assertTrue(res.top5.first().valueScore > 0f)
        assertTrue(res.top5.first().returnSafetyScore > 0f)
        assertTrue(res.top5.first().shippingSpeedScore > 0f)
    }
}
