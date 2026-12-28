package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.*
import kotlin.math.log10

object IntelligenceSuite {
    private val packRegex = Regex("(?i)(\\d{1,2})\\s*(?:pcs|pc|pack|pairs|件|双|个|装)")

    fun detectPackCount(title: String): Int {
        if (title.contains("buy one, get one", true) || title.contains("buy 1 get 1", true) || title.contains("买一送一")) return 2
        val m = packRegex.find(title) ?: return 1
        return (m.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 20)
    }

    fun runPipeline(
        rawPool: List<ProductCandidate>,
        activeCards: List<CardPerk>,
        maxHkdBudget: Double? = null,
        priority: ShoppingPriority = ShoppingPriority.BALANCED,
        shippingBufferHkd: Double = 0.0
    ): PipelineResult {
        if (rawPool.isEmpty()) return PipelineResult(0, 0, emptyList(), emptyList(), 0.0, priority)
        val prices = rawPool.map { it.landedCostHkd.takeIf { p -> p > 0 } ?: it.totalPrice }.sorted()
        val medianHkd = prices[prices.size / 2]

        // Best net card adjustment = cashback - fx fee
        val bestNetDiscountPct = activeCards.maxOfOrNull { it.cashbackPercent - it.fxFeePercent } ?: 0.0

        val weights = when (priority) {
            ShoppingPriority.BALANCED -> listOf(22f, 20f, 12f, 18f, 10f, 9f, 9f)
            ShoppingPriority.LOWEST_COST -> listOf(42f, 12f, 8f, 12f, 16f, 5f, 5f)
            ShoppingPriority.FAST_DELIVERY -> listOf(14f, 12f, 10f, 14f, 8f, 8f, 34f)
            ShoppingPriority.MAX_SAFETY -> listOf(10f, 14f, 16f, 32f, 6f, 18f, 4f)
            ShoppingPriority.BEST_RATED -> listOf(10f, 30f, 28f, 12f, 8f, 7f, 5f)
        }
        val wPrice = weights[0]
        val wSales = weights[1]
        val wTrust = weights[2]
        val wSafety = weights[3]
        val wValue = weights[4]
        val wReturn = weights[5]
        val wSpeed = weights[6]

        var rejected = 0
        val valid = rawPool.mapNotNull { c ->
            val p = (c.landedCostHkd.takeIf { it > 0 } ?: c.totalPrice) + shippingBufferHkd
            val effective = (p * (1.0 - bestNetDiscountPct / 100.0)).coerceAtLeast(0.5)
            val packCount = detectPackCount(c.title)
            val unitPrice = effective / packCount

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

            val priceScore = (medianHkd / unitPrice.coerceAtLeast(1.0)).coerceIn(0.15, 1.0).toFloat()
            val salesScore = c.salesVolume?.let { (log10(it + 1.0) / 4.0).coerceIn(0.15, 1.0).toFloat() } ?: 0.30f
            val trustScore = c.rating?.let { (it / 5.0).coerceIn(0.2, 1.0).toFloat() } ?: 0.68f
            val safetyScore = ((100 - risk) / 100.0).coerceIn(0.0, 1.0).toFloat()
            val valueScore = ((salesScore * 0.60f) + (priceScore * 0.40f)).coerceIn(0.15f, 1.0f)
            val returnSafetyScore = if (hits.any { it.contains("No returns", true) }) 0.25f else 0.92f
            val shippingSpeedScore = when {
                c.marketplace == Marketplace.AMAZON || c.marketplace == Marketplace.FLIPKART -> 0.95f
                c.title.contains("香港") || c.title.contains("HK", true) || c.title.contains("包邮") -> 0.85f
                else -> 0.58f
            }

            val finalScore = (
                (priceScore * wPrice) +
                (salesScore * wSales) +
                (trustScore * wTrust) +
                (safetyScore * wSafety) +
                (valueScore * wValue) +
                (returnSafetyScore * wReturn) +
                (shippingSpeedScore * wSpeed)
            ).toDouble().coerceIn(0.0, 100.0)

            val durability = when {
                c.title.contains("warranty", true) || c.title.contains("保修") || c.title.contains("heavyweight", true) || c.title.contains("300g", true) -> "Heavy-Duty"
                (c.salesVolume ?: 0) >= 2000 && (c.rating ?: 0.0) >= 4.7 -> "Proven Best"
                else -> "Verified"
            }

            c.copy(
                effectiveCostHkd = effective,
                unitPriceHkd = unitPrice,
                packCount = packCount,
                hasDirectLink = !c.productUrl.isNullOrBlank() || !c.itemId.isNullOrBlank(),
                finalScore = finalScore,
                priceScore = priceScore,
                salesScore = salesScore,
                trustScore = trustScore,
                safetyScore = safetyScore,
                valueScore = valueScore,
                returnSafetyScore = returnSafetyScore,
                shippingSpeedScore = shippingSpeedScore,
                riskTier = tier,
                trafficLight = light,
                redFlagReasons = hits,
                durabilityHint = durability
            )
        }.sortedByDescending { it.finalScore }

        val top100 = valid.take(100)
        val top5 = top100.take(5)
        return PipelineResult(rawPool.size, rejected, top100, top5, medianHkd, priority)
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
            g.contains("drone") || g.contains("quadcopter") -> listOf(
                "Flight Controller (F405/F722)" to "~HK$180 (check gyro & BEC)",
                "4-in-1 Brushless ESC (35A-45A)" to "~HK$210 (match motor amps)",
                "Brushless Motors (4x 2306/1404)" to "~HK$260 (match battery S-rating)",
                "5-inch / 3-inch Carbon Frame" to "~HK$110",
                "LiPo Battery + Balance Charger" to "~HK$190"
            )
            g.contains("esp32") && (g.contains("cam") || g.contains("camera")) -> listOf(
                "ESP32-S3-CAM Dev Board (OV2640)" to "~HK$48 (3.3V logic, check PSRAM)",
                "USB-C Data Sync Cable (1m)" to "~HK$12 (must support data lines)",
                "Dupont Jumper Wires (40pcs F-F)" to "~HK$8",
                "5V 2A Regulated Power Supply" to "~HK$18"
            )
            g.contains("esp32") || g.contains("arduino") || g.contains("microcontroller") -> listOf(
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
```[cite: 59]

Replace the file contents, commit, and push to **`main`**. That clears the `compileDebugKotlin` error so GitHub Actions can continue through `testDebugUnitTest` and `assembleDebug`.
