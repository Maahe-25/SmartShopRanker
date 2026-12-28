package com.smartshop.ranker

import com.smartshop.ranker.domain.CardPerk
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.TrafficLight
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayStoreSuiteTest {
    @Test
    fun normalizesTeluguVoiceAndMultiStoreIntent() {
        val action = RuleRouter.route("జాకెట్ అండర్ 300 taobao and pinduoduo")
        assertTrue(action is RouteAction.OpenSearch)
        val s = action as RouteAction.OpenSearch
        assertEquals("jacket", s.query)
        assertEquals(300.0, s.maxHkd)
        assertEquals(listOf(Marketplace.TAOBAO, Marketplace.PINDUODUO), s.explicitMarketplaces)
    }

    @Test
    fun buildsElectronicsBomAndScoresDurability() {
        val bom = IntelligenceSuite.buildProjectBom("ESP32-S3 camera BOM")
        assertTrue(bom.size >= 3)

        val legit = ProductCandidate(keyword = "shirt", marketplace = Marketplace.TAOBAO, title = "300g Heavyweight Cotton Tee", totalPrice = 100.0, landedCostHkd = 100.0, salesVolume = 5000, rating = 4.9)
        val fake = ProductCandidate(keyword = "shirt", marketplace = Marketplace.PINDUODUO, title = "高仿 1:1 样品", totalPrice = 20.0, landedCostHkd = 20.0, salesVolume = 10)
        val scored = IntelligenceSuite.scoreList(listOf(legit, fake), listOf(CardPerk("Visa 5%", 5.0)))
        assertEquals(TrafficLight.GREEN, scored.first().trafficLight)
        assertEquals("High Durability", scored.first().durabilityHint)
        assertEquals(TrafficLight.RED, scored.last().trafficLight)
    }
}
