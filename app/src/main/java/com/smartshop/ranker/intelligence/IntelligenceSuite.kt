package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.*
import kotlin.math.log10

object IntelligenceSuite {
    fun runPipeline(
        rawPool: List<ProductCandidate>,
        activeCards: List<CardPerk>,
        maxHkdBudget: Double? = null,
        onlyFastDelivery: Boolean = false
    ): PipelineResult {
        if (rawPool.isEmpty()) return PipelineResult(0, 0, emptyList(), emptyList(), 0.0)
        val prices = rawPool.map { it.landedCostHkd.takeIf { p -> p > 0 } ?: it.totalPrice }.sorted()
        val medianHkd = prices[prices.size / 2]
        val bestCashback = activeCards.maxOfOrNull { it.cashbackPercent } ?: 0.0

        var rejected = 0
        val valid = rawPool.mapNotNull { c ->
            val p = c.landedCostHkd.takeIf { it > 0 } ?: c.totalPrice
            val effective = p * (1.0 - bestCashback / 100.0)
            if (maxHkdBudget != null && effective > maxHkdBudget) {
                rejected++
                return@mapNotNull null
            }

            val (tier, risk, hits) = ScamRules.evaluate(c.title, p, medianHkd, c.salesVolume, c.rating)
            if (tier == RiskTier.BLOCK) {
                rejected++
                return@mapNotNull null
            }

            val light = when (tier) {
                RiskTier.LOW -> TrafficLight.GREEN
                RiskTier.MED -> TrafficLight.YELLOW
                RiskTier.HIGH, RiskTier.BLOCK -> TrafficLight.RED
            }

            val priceScore = (medianHkd / effective.coerceAtLeast(1.0)).coerceIn(0.15, 1.0).toFloat()
            val salesScore = c.salesVolume?.let { (log10(it + 1.0) / 4.0).coerceIn(0.15, 1.0).toFloat() } ?: 0.30f
            val trustScore = c.rating?.let { (it / 5.0).coerceIn(0.2, 1.0).toFloat() } ?: 0.68f
            val safetyScore = ((100 - risk) / 100.0).coerceIn(0.0, 1.0).toFloat()

            val speedBonus = if (onlyFastDelivery && (c.marketplace == Marketplace.AMAZON || c.marketplace == Marketplace.FLIPKART)) 8.0 else 0.0
            val finalScore = (((priceScore * 35f) + (salesScore * 30f) + (trustScore * 15f) + (safetyScore * 20f)).toDouble() + speedBonus).coerceIn(0.0, 100.0)

            val durability = when {
                c.title.contains("warranty", true) || c.title.contains("保修") || c.title.contains("heavyweight", true) || c.title.contains("300g", true) -> "Heavy-Duty"
                (c.salesVolume ?: 0) >= 2000 && (c.rating ?: 0.0) >= 4.7 -> "Proven Best"
                else -> "Verified"
            }

            c.copy(
                effectiveCostHkd = effective,
                finalScore = finalScore,
                priceScore = priceScore,
                salesScore = salesScore,
                trustScore = trustScore,
                safetyScore = safetyScore,
                riskTier = tier,
                trafficLight = light,
                redFlagReasons = hits,
                durabilityHint = durability
            )
        }.sortedByDescending { it.finalScore }

        val top20 = valid.take(20)
        val top3 = top20.take(3)
        return PipelineResult(rawPool.size, rejected, top20, top3, medianHkd)
    }

    fun askSellerZh(title: String, priceText: String): String =
        "你好，请问这款【${title.take(24)}】标价 $priceText 是整套主商品吗（非样品/定金）？有现货发香港吗，支持7天无理由退货吗？"

    fun draftDisputeMessage(title: String, issue: String, lang: String): String = when (lang) {
        "zh" -> "你好，我收到的【${title.take(24)}】有问题：$issue。请协助退货退款或补发，谢谢。"
        "te" -> "హలో, నేను తీసుకున్న '${title.take(24)}' లో సమస్య ఉంది: $issue. దయచేసి రీఫండ్ లేదా రీప్లేస్‌మెంట్ చేయండి."
        else -> "Hello, the item '${title.take(28)}' I received has an issue: $issue. Please assist with a return/refund or replacement."
    }

    fun buildProjectBom(goal: String): List<Pair<String, String>> {
        val g = goal.lowercase()
        return when {
            g.contains("esp32") && (g.contains("cam") || g.contains("camera")) -> listOf(
                "ESP32-S3-CAM Dev Board (OV2640)" to "~HK$48 (3.3V logic, check PSRAM)",
                "USB-C Data Sync Cable (1m)" to "~HK$12 (must support data lines)",
                "Dupont Jumper Wires (40pcs F-F)" to "~HK$8",
                "5V 2A Regulated Power Supply" to "~HK$18"
            )
            g.contains("esp32") || g.contains("arduino") -> listOf(
                "Microcontroller Dev Board (USB-C)" to "~HK$35 (3.3V GPIO)",
                "Breadboard 830-Point + Jumpers" to "~HK$16",
                "Sensor / Relay Starter Kit" to "~HK$42 (verify 3.3V compatibility)"
            )
            else -> listOf(
                goal.take(32) to "Primary item",
                "Protective Case / Carry Pouch" to "~HK$22",
                "Spare Cable / Maintenance Accessory" to "~HK$15"
            )
        }
    }
}
