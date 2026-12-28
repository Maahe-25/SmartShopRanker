package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.*
import kotlin.math.log10

object IntelligenceSuite {
    fun scoreList(
        candidates: List<ProductCandidate>,
        activeCards: List<CardPerk>,
        maxHkdBudget: Double? = null,
        onlyFastDelivery: Boolean = false
    ): List<ProductCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val prices = candidates.map { it.landedCostHkd.takeIf { p -> p > 0 } ?: it.totalPrice }.sorted()
        val medianHkd = prices[prices.size / 2]
        val bestCashback = activeCards.maxOfOrNull { it.cashbackPercent } ?: 0.0

        return candidates.mapNotNull { c ->
            val p = c.landedCostHkd.takeIf { it > 0 } ?: c.totalPrice
            val effective = p * (1.0 - bestCashback / 100.0)
            if (maxHkdBudget != null && effective > maxHkdBudget) return@mapNotNull null

            val (tier, risk, hits) = ScamRules.evaluate(c.title, p, medianHkd, c.salesVolume, c.rating)
            val light = when (tier) {
                RiskTier.LOW -> TrafficLight.GREEN
                RiskTier.MED -> TrafficLight.YELLOW
                RiskTier.HIGH, RiskTier.BLOCK -> TrafficLight.RED
            }

            val priceScore = (medianHkd / effective.coerceAtLeast(1.0)).coerceIn(0.15, 1.0).toFloat()
            val salesScore = c.salesVolume?.let { (log10(it + 1.0) / 4.0).coerceIn(0.15, 1.0).toFloat() } ?: 0.25f
            val trustScore = c.rating?.let { (it / 5.0).coerceIn(0.2, 1.0).toFloat() } ?: 0.65f
            val safetyScore = ((100 - risk) / 100.0).coerceIn(0.0, 1.0).toFloat()

            val speedBonus = if (onlyFastDelivery && c.marketplace != Marketplace.TAOBAO) 8.0 else 0.0
            val finalScore = (((priceScore * 35f) + (salesScore * 30f) + (trustScore * 15f) + (safetyScore * 20f)).toDouble() + speedBonus).coerceIn(0.0, 100.0)

            c.copy(
                effectiveCostHkd = effective,
                finalScore = finalScore,
                priceScore = priceScore,
                salesScore = salesScore,
                trustScore = trustScore,
                safetyScore = safetyScore,
                riskTier = tier,
                trafficLight = light,
                redFlagReasons = hits
            )
        }.sortedByDescending { it.finalScore }
    }

    fun draftDisputeMessage(title: String, issue: String, lang: String): String = when (lang) {
        "zh" -> "你好，我收到的【${title.take(24)}】有问题：$issue。请协助退货退款或补发，谢谢。"
        "te" -> "హలో, నేను తీసుకున్న '${title.take(24)}' లో సమస్య ఉంది: $issue. దయచేసి రీఫండ్ లేదా రీప్లేస్‌మెంట్ చేయండి."
        else -> "Hello, the item '${title.take(28)}' I received has an issue: $issue. Please assist with a return/refund or replacement."
    }
}
