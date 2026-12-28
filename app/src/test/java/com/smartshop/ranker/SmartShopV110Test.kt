package com.smartshop.ranker

import com.smartshop.ranker.domain.AppFolder
import com.smartshop.ranker.domain.CardPerk
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ShoppingPriority
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.extraction.TextBlock
import com.smartshop.ranker.intelligence.ComparisonAnalyzer
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartShopV110Test {
    @Test
    fun stripsConversationalFillerFromVoiceQueries() {
        val a1 = RuleRouter.route("can you find a shirt under 150 HKD?") as RouteAction.StartAutonomousScan
        assertEquals("shirt", a1.query)
        assertEquals(150.0, a1.maxHkd)

        val a2 = RuleRouter.route("bro please get me shoes under 50 HKD fast delivery") as RouteAction.StartAutonomousScan
        assertEquals("shoes", a2.query)
        assertEquals(ShoppingPriority.FAST_DELIVERY, a2.detectedPriority)
    }

    @Test
    fun blocksPriceBadgeLinesFromBecomingProductTitles() {
        val badCard = ProductParser.parseSingleCard(
            listOf("HK$4.64 20K+ sold"),
            Marketplace.TAOBAO,
            "shirt"
        )
        assertNull(badCard)
    }

    @Test
    fun detectsPackCountsAndDefendsRanking() {
        assertEquals(2, IntelligenceSuite.detectPackCount("[Buy One, Get One Free] Summer Shoes"))
        val p1 = ProductCandidate(id = 1, keyword = "shirt", marketplace = Marketplace.TAOBAO, title = "Heavyweight Cotton Shirt", totalPrice = 30.0, landedCostHkd = 30.0, salesVolume = 5000, rating = 4.8)
        val p2 = ProductCandidate(id = 2, keyword = "shirt", marketplace = Marketplace.TAOBAO, title = "Standard Shirt", totalPrice = 25.0, landedCostHkd = 25.0, salesVolume = 400, rating = 4.5)
        val res = IntelligenceSuite.runPipeline(listOf(p1, p2), listOf(CardPerk("Visa 5%", 5.0, fxFeePercent = 1.95)), riskTolerance = 0.5f)
        val defense = ComparisonAnalyzer.defendRanking(res.top5, "Why #1 over #2?")
        assertTrue(defense.contains("#1"))
    }
}
