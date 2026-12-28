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

class SmartShopV60Test {
    @Test
    fun normalizesTeluguAndMultiMarketplaceScan() {
        val action = RuleRouter.route("జాకెట్ అండర్ 100 taobao and pinduoduo")
        assertTrue(action is RouteAction.StartAutonomousScan)
        val scan = action as RouteAction.StartAutonomousScan
        assertEquals("jacket", scan.query)
        assertEquals(100.0, scan.maxHkd)
        assertEquals(listOf(Marketplace.TAOBAO, Marketplace.PINDUODUO), scan.explicitMarketplaces)
    }

    @Test
    fun pipelineFiltersScamsAndProducesTop20AndTop3() {
        val validItems = (1..25).map { idx ->
            ProductCandidate(
                keyword = "shoes",
                marketplace = Marketplace.TAOBAO,
                title = "Men Running Shoes Model $idx",
                totalPrice = 30.0 + idx,
                landedCostHkd = 30.0 + idx,
                salesVolume = 1000 * idx,
                rating = 4.8
            )
        }
        val scamItem = ProductCandidate(
            keyword = "shoes",
            marketplace = Marketplace.TAOBAO,
            title = "高仿 1:1 样品 补差价",
            totalPrice = 5.0,
            landedCostHkd = 5.0
        )
        val result = IntelligenceSuite.runPipeline(validItems + scamItem, listOf(CardPerk("Visa 5%", 5.0)), maxHkdBudget = 60.0)
        assertEquals(26, result.totalScanned)
        assertEquals(1, result.rejectedCount)
        assertEquals(20, result.top20.size)
        assertEquals(3, result.top3.size)
    }
}
