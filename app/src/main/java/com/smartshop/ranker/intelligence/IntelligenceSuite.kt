package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import kotlin.math.log10

object IntelligenceSuite {
    fun generateSellerQuestionsZh(c: ProductCandidate): List<String> = listOf(
        "你好，请问这款【${c.title.take(24)}】标价 ${c.currencySymbol}${c.totalPrice} 是主商品吗，还是样品/定金？",
        "有现货吗，多久发货？可以发香港吗，运费多少？",
        "是正品吗，支持7天无理由退货和运费险吗？"
    )

    fun auditPool(candidates: List<ProductCandidate>, keyword: String, config: IntelligenceConfig = IntelligenceConfig()): AuditSummary {
        val category = ProductParser.inferCategory(keyword)
        if (candidates.isEmpty()) return AuditSummary(emptyList(), 0, emptyMap(), 0.0, category, "No items scanned yet.")

        val prices = candidates.map { it.landedCostHkd.takeIf { p -> p > 0 } ?: it.totalPrice }.sorted()
        val medianHkd = prices[prices.size / 2]
        val rejectionCounts = mutableMapOf<String, Int>()
        val kept = mutableListOf<IntelligenceReport>()

        for (c in candidates) {
            val p = c.landedCostHkd.takeIf { it > 0 } ?: c.totalPrice
            val (riskTier, scamRisk, reasons) = ScamRules.evaluate(c.title, p, medianHkd, c.salesVolume, c.sellerDsr ?: c.rating)
            if (riskTier == RiskTier.BLOCK || (config.maxHkdBudget != null && p > config.maxHkdBudget)) {
                val label = if (config.maxHkdBudget != null && p > config.maxHkdBudget) "Over budget" else reasons.firstOrNull() ?: "Blocked"
                rejectionCounts[label] = (rejectionCounts[label] ?: 0) + 1
                continue
            }
            val priceScore = (medianHkd / p.coerceAtLeast(1.0)).coerceIn(0.15, 1.0).toFloat()
            val salesScore = c.salesVolume?.let { (log10(it + 1.0) / 4.0).coerceIn(0.15, 1.0).toFloat() } ?: 0.25f
            val trustScore = c.rating?.let { (it / 5.0).coerceIn(0.2, 1.0).toFloat() } ?: 0.60f
            val safetyScore = ((100 - scamRisk) / 100.0).coerceIn(0.0, 1.0).toFloat()

            val finalScore = ((priceScore * 35f) + (salesScore * 35f) + (trustScore * 15f) + (safetyScore * 15f)).toDouble().coerceIn(0.0, 100.0)
            val signals = listOfNotNull(c.salesVolume?.takeIf { it >= 50 }, c.rating?.takeIf { it >= 4.4 }, c.sellerAgeMonths?.takeIf { it >= 6 }, c.visualLabel).size
            val conf = when { signals >= 3 -> ConfidenceLevel.HIGH; signals == 2 -> ConfidenceLevel.MED; else -> ConfidenceLevel.LOW }

            val devPct = if (medianHkd > 0) (((p - medianHkd) / medianHkd) * 100).toInt() else 0
            val devText = if (devPct <= 0) "${-devPct}% below median" else "${devPct}% above median"
            val evidence = buildList {
                c.rating?.let { add("Rating: ${"%.1f".format(it)}★") }
                c.salesVolume?.let { add("Sales: $it+") }
                add("Landed: HK$${p.toInt()} ($devText)")
                add("Safety: ${(safetyScore * 100).toInt()}% • Risk $riskTier")
                add("Confidence: $conf")
            }
            kept += IntelligenceReport(
                candidate = c.copy(
                    category = category,
                    finalScore = finalScore,
                    priceScore = priceScore,
                    salesScore = salesScore,
                    trustScore = trustScore,
                    safetyScore = safetyScore,
                    scamRiskScore = scamRisk,
                    riskTier = riskTier,
                    confidence = conf,
                    signalCount = signals,
                    rejectionReasons = reasons
                ),
                legitimacyStatus = if (riskTier == RiskTier.LOW) "LEGITIMATE PICK" else "VERIFY FIRST",
                sellerQuestionsZh = generateSellerQuestionsZh(c),
                plainEnglishVerdict = "HK$${p.toInt()} landed ($devText) • ${c.salesVolume ?: "N/A"} sold • Score ${finalScore.toInt()}/100",
                evidenceLines = evidence
            )
        }
        val top20 = kept.sortedByDescending { it.candidate.finalScore }.take(20)
        val replan = if (top20.isEmpty()) "All items were filtered out. Try raising your budget +15% or scanning another marketplace." else null
        return AuditSummary(top20, rejectionCounts.values.sum(), rejectionCounts, medianHkd, category, replan)
    }

    fun whyWinnerBeatsRunnerUp(winner: IntelligenceReport, runner: IntelligenceReport): String {
        val scoreGap = (winner.candidate.finalScore - runner.candidate.finalScore).toInt()
        val salesGap = (winner.candidate.salesVolume ?: 0) - (runner.candidate.salesVolume ?: 0)
        val priceGap = winner.candidate.landedCostHkd - runner.candidate.landedCostHkd
        return "+$scoreGap pts vs #2 • ${if (salesGap >= 0) "+" else ""}$salesGap sales • ${if (priceGap <= 0) "${(-priceGap).toInt()} HK$ cheaper" else "+${priceGap.toInt()} HK$"}"
    }
}
