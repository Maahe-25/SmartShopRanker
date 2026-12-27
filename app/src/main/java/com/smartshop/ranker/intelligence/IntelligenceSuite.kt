package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import kotlin.math.log10

object IntelligenceSuite {
    private val darkPatternPhrases = listOf("only 2 left", "only 1 left", "flash sale", "limited time", "仅剩", "最后一天", "限时", "秒杀", "疯抢")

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
            val signals = listOfNotNull(c.salesVolume?.takeIf { it >= 50 }, c.rating?.takeIf { it >= 4.4 }, c.sellerAgeMonths?.takeIf { it >= 6 }, c.visualLabel).size
            val conf = when { signals >= 3 -> ConfidenceLevel.HIGH; signals == 2 -> ConfidenceLevel.MED; else -> ConfidenceLevel.LOW }
            val priceScore = (100.0 * (medianHkd / p.coerceAtLeast(1.0))).coerceIn(0.0, 100.0)
            val salesScore = c.salesVolume?.let { (log10(it + 1.0) / 4.0 * 100.0).coerceIn(0.0, 100.0) } ?: 0.0
            val ratingScore = c.rating?.let { (it / 5.0) * 100.0 } ?: 0.0
            val finalScore = ((priceScore * 0.35) + (salesScore * 0.40) + (ratingScore * 0.25) - (if (config.requireSalesData && c.salesVolume == null) 30.0 else 0.0) - scamRisk * 0.3).coerceIn(0.0, 100.0)

            val devPct = if (medianHkd > 0) (((p - medianHkd) / medianHkd) * 100).toInt() else 0
            val devText = if (devPct <= 0) "${-devPct}% below median" else "${devPct}% above median"
            val evidence = buildList {
                c.rating?.let { add("Rating: ${"%.1f".format(it)}★") }
                c.salesVolume?.let { add("Sales: $it+") }
                add("Landed: HK$${p.toInt()} ($devText HK$${medianHkd.toInt()})")
                add("Confidence: $conf ($signals signals)")
            }
            kept += IntelligenceReport(
                candidate = c.copy(category = category, finalScore = finalScore, scamRiskScore = scamRisk, riskTier = riskTier, confidence = conf, signalCount = signals, rejectionReasons = reasons),
                legitimacyStatus = if (riskTier == RiskTier.LOW) "LEGITIMATE SHORTLIST" else "VERIFY BEFORE BUYING",
                darkPatternsFound = darkPatternPhrases.filter { c.title.contains(it, true) },
                sellerQuestionsZh = generateSellerQuestionsZh(c),
                plainEnglishVerdict = "HK$${p.toInt()} landed ($devText), ${c.salesVolume ?: "N/A"} sales, Risk $riskTier.",
                evidenceLines = evidence
            )
        }
        val top20 = kept.sortedByDescending { it.candidate.finalScore }.take(20)
        val replan = if (top20.isEmpty()) "All items were filtered out. Try raising your budget +15% or scanning another marketplace." else null
        return AuditSummary(top20, rejectionCounts.values.sum(), rejectionCounts, medianHkd, category, replan)
    }

    fun compareDeltaSummary(a: IntelligenceReport, b: IntelligenceReport): String {
        val diff = a.candidate.landedCostHkd - b.candidate.landedCostHkd
        val rDiff = (a.candidate.rating ?: 0.0) - (b.candidate.rating ?: 0.0)
        val sDiff = (a.candidate.salesVolume ?: 0) - (b.candidate.salesVolume ?: 0)
        return "Delta #1 vs #2: ${if (diff >= 0) "+" else ""}HK$${"%.0f".format(diff)} → ${if (rDiff >= 0) "+" else ""}${"%.1f".format(rDiff)}★, ${if (sDiff >= 0) "+" else ""}$sDiff sales"
    }
}
