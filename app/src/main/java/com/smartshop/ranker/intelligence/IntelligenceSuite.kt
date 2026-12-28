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
        riskTolerance: Float = 0.5f, // 0f = strict safety, 1f = aggressive lowest price
        shippingBufferHkd: Double = 0.0,
        dutyPercent: Double = 0.0
    ): PipelineResult {
        if (rawPool.isEmpty()) return PipelineResult(0, 0, emptyList(), emptyList(), 0.0, priority, "No items scanned yet.")
        val prices = rawPool.map { it.landedCostHkd.takeIf { p -> p > 0 } ?: it.totalPrice }.sorted()
        val medianHkd = prices[prices.size / 2]

        val bestNetDiscountPct = activeCards.maxOfOrNull { it.cashbackPercent - it.fxFeePercent } ?: 0.0

        val baseWeights = when (priority) {
            ShoppingPriority.BALANCED -> floatArrayOf(22f, 20f, 12f, 18f, 10f, 9f, 9f)
            ShoppingPriority.LOWEST_COST -> floatArrayOf(42f, 12f, 8f, 12f, 16f, 5f, 5f)
            ShoppingPriority.FAST_DELIVERY -> floatArrayOf(14f, 12f, 10f, 14f, 8f, 8f, 34f)
            ShoppingPriority.MAX_SAFETY -> floatArrayOf(10f, 14f, 16f, 32f, 6f, 18f, 4f)
            ShoppingPriority.BEST_RATED -> floatArrayOf(10f, 30f, 28f, 12f, 8f, 7f, 5f)
        }
        // Apply Risk Tolerance Slider shift
        val safetyShift = (0.5f - riskTolerance) * 16f
        val wPrice = (baseWeights[0] - safetyShift).coerceAtLeast(5f)
        val wSales = baseWeights[1]
        val wTrust = baseWeights[2]
        val wSafety = (baseWeights[3] + safetyShift).coerceAtLeast(5f)
        val wValue = baseWeights[4]
        val wReturn = baseWeights[5]
        val wSpeed = baseWeights[6]

        var rejected = 0
        val valid = rawPool.mapNotNull { c ->
            val basePrice = (c.landedCostHkd.takeIf { it > 0 } ?: c.totalPrice) + shippingBufferHkd
            val taxed = basePrice * (1.0 + dutyPercent / 100.0)
            val effective = (taxed * (1.0 - bestNetDiscountPct / 100.0)).coerceAtLeast(0.5)
            val packCount = detectPackCount(c.title)
            val unitPrice = effective / packCount

            if (maxHkdBudget != null && effective > maxHkdBudget) {
                rejected++
                return@mapNotNull null
            }

            val (tier, risk, hits) = ScamRules.evaluate(c.title, basePrice, medianHkd, c.salesVolume, c.rating)
            if (tier == RiskTier.BLOCK || (riskTolerance < 0.25f && tier == RiskTier.HIGH)) {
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

            // Forensic Seller Score (dropship/fake-volume heuristic)
            val forensicScore = when {
                hits.isNotEmpty() -> 0.48f
                (c.salesVolume ?: 0) >= 1000 && c.rating == null -> 0.72f
                (c.salesVolume ?: 0) >= 500 -> 0.91f
                else -> 0.76f
            }

            // Product Lifecycle & Sustainability Index
            val sustainabilityScore = when {
                c.title.contains("heavyweight", true) || c.title.contains("cotton", true) || c.title.contains("300g", true) || c.title.contains("pure", true) -> 0.88f
                c.title.contains("disposable", true) || c.title.contains("thin", true) -> 0.42f
                else -> 0.70f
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
                sustainabilityScore >= 0.85f -> "Heavy-Duty"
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
                forensicScore = forensicScore,
                sustainabilityScore = sustainabilityScore,
                riskTier = tier,
                trafficLight = light,
                redFlagReasons = hits,
                durabilityHint = durability
            )
        }.sortedByDescending { it.finalScore }

        val top100 = valid.take(100)
        val top5 = top100.take(5)
        val report = "Layer 4 Report: ${rawPool.size} scanned, $rejected blocked/over-budget, median HK$${medianHkd.toInt()}, net card discount ${"%.1f".format(bestNetDiscountPct)}%."
        return PipelineResult(rawPool.size, rejected, top100, top5, medianHkd, priority, report)
    }

    fun askSellerZh(title: String, priceText: String): String =
        "你好，请问这款【${title.take(24)}】标价 $priceText 是整套主商品吗（非样品/定金）？有现货发香港吗，支持7天无理由退货吗？"

    fun draftDisputeMessage(title: String, issue: String, lang: String): String = when (lang) {
        "zh" -> "你好，我收到的【${title.take(24)}】有问题：$issue。请协助退货退款或补发，谢谢。"
        "te" -> "హలో, నేను తీసుకున్న '${title.take(24)}' లో సమస్య ఉంది: $issue. దయచేసి రీఫండ్ లేదా రీప్లేస్‌మెంట్ చేయండి."
        else -> "Hello, the item '${title.take(28)}' I received has an issue: $issue. Please assist with a return/refund or replacement."
    }

    fun suggestBargainMessage(title: String): String =
        "你好，我想买这款【${title.take(20)}】，请问有店铺优惠券或包邮折扣吗？谢谢！"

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
