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
    fun normalizesTeluguVoiceToEnglish() {
        val action = RuleRouter.route("జాకెట్ అండర్ 300")
        assertTrue(action is RouteAction.OpenSearch)
        val s = action as RouteAction.OpenSearch
        assertEquals("jacket", s.query)
        assertEquals(300.0, s.maxHkd)
    }

    @Test
    fun stripsTrailingPunctuationFromQuery() {
        val action = RuleRouter.route("shoes under 50 HKD.")
        assertTrue(action is RouteAction.OpenSearch)
        val s = action as RouteAction.OpenSearch
        assertEquals("shoes", s.query)
        assertEquals(50.0, s.maxHkd)
    }

    @Test
    fun trafficLightXRayAndCardCashbackWork() {
        val legit = ProductCandidate(keyword = "jacket", marketplace = Marketplace.TAOBAO, title = "Waterproof Windbreaker", totalPrice = 100.0, landedCostHkd = 100.0, salesVolume = 500, rating = 4.8)
        val fake = ProductCandidate(keyword = "jacket", marketplace = Marketplace.TAOBAO, title = "高仿 1:1 冲锋衣", totalPrice = 99.0, landedCostHkd = 99.0, salesVolume = 100)
        val scored = IntelligenceSuite.scoreList(listOf(legit, fake), listOf(CardPerk("Visa 5%", 5.0)))
        assertEquals(TrafficLight.GREEN, scored.first().trafficLight)
        assertEquals(95.0, scored.first().effectiveCostHkd, 0.01)
        assertEquals(TrafficLight.RED, scored.last().trafficLight)
    }
}
