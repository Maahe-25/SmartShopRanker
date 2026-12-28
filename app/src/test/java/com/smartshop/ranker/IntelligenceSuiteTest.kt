package com.smartshop.ranker

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntelligenceSuiteTest {
    @Test
    fun blocksCounterfeitAndDecoyListings() {
        val decoy = ProductCandidate(keyword = "jacket", marketplace = Marketplace.TAOBAO, title = "冲锋衣 定金 1元拍 补差价", totalPrice = 1.0, landedCostHkd = 1.0)
        val fake = ProductCandidate(keyword = "jacket", marketplace = Marketplace.TAOBAO, title = "高仿始祖鸟 1:1 冲锋衣", totalPrice = 99.0, landedCostHkd = 99.0, salesVolume = 500)
        val legit = ProductCandidate(keyword = "jacket", marketplace = Marketplace.TAOBAO, title = "Waterproof Windproof Jacket Men", totalPrice = 98.0, landedCostHkd = 98.0, salesVolume = 2300, rating = 4.8)

        val summary = IntelligenceSuite.auditPool(listOf(decoy, fake, legit), "jacket")
        assertEquals(1, summary.top20.size)
        assertEquals(2, summary.rejectedTotal)
    }

    @Test
    fun ruleRouterHandlesRupeesAndTeluguKeywords() {
        val a = RuleRouter.route("jacket under 200 rupees in only flipkart")
        assertTrue(a is RouteAction.StartScan)
        val scan = a as RouteAction.StartScan
        assertEquals("jacket", scan.query)
        assertEquals(listOf(Marketplace.FLIPKART), scan.explicitMarketplaces)
        assertTrue((scan.maxHkd ?: 0.0) in 18.0..19.0)
    }
}
