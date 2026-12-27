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
        assertTrue(summary.top20.first().candidate.title.contains("Waterproof"))
    }

    @Test
    fun ruleRouterParsesFindWithBudget() {
        val action = RuleRouter.route("find waterproof jacket under HK$120 on Taobao")
        assertTrue(action is RouteAction.StartScan)
        val scan = action as RouteAction.StartScan
        assertEquals(120.0, scan.maxHkd)
    }
}
