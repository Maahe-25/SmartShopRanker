package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import kotlin.math.log10

object IntelligenceSuite {

    private val darkPatternPhrases = listOf(
        "only 2 left", "only 1 left", "flash sale", "limited time",
        "仅剩", "最后一天", "限时", "秒杀", "疯抢", "手慢无"
    )

    fun generateSellerQuestionsZh(candidate: ProductCandidate): List<String> = listOf(
        "你好，请问这款【${candidate.title.take(24)}】标价 ${candidate.currencySymbol}${candidate.totalPrice} 是主商品吗，还是样品/定金？",
        "有现货吗，多久发货？可以发香港吗，运费多少？",
        "是正品吗，支持7天无理由退货和运费险吗？"
    )

    fun auditPool(
        candidates: List<ProductCandidate>,
        keyword: String,
        specTokens: List<String> = emptyList(),
        config: IntelligenceConfig = IntelligenceConfig()
    ): AuditSummary {
        val category = ProductParser.inferCategory(keyword)
        if (candidates.isEmpty()) {
            return AuditSummary(emptyList(), 0, emptyMap(), 0.0, category, "No items scanned yet. Start a scan or broaden your query.")
        }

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

            val specPct = if (specTokens.isEmpty()) 100.0 else {
                (specTokens.count { c.title.contains(it, ignoreCase = true) }.toDouble() / specTokens.size) * 100.0
            }

            val signals = listOfNotNull(
                c.salesVolume?.takeIf { it >= 50 },
                c.rating?.takeIf { it >= 4.4 },
                c.sellerAgeMonths?.takeIf { it >= 6 },
                c.visualLabel,
                c.priceHistoryBadge
            ).size
            val confidence = when {
                signals >= 3 -> ConfidenceLevel.HIGH
                signals == 2 -> ConfidenceLevel.MED
                else -> ConfidenceLevel.LOW
            }

            val priceScore = (100.0 * (medianHkd / p.coerceAtLeast(1.0))).coerceIn(0.0, 100.0)
            val salesScore = c.salesVolume?.let { (log10(it + 1.0) / 4.0 * 100.0).coerceIn(0.0, 100.0) } ?: 0.0
            val ratingScore = c.rating?.let { (it / 5.0) * 100.0 } ?: 0.0
            val rawScore = (priceScore * 0.30) + (salesScore * 0.35) + (ratingScore * 0.20) + (specPct * 0.15)
            val missingSalesPenalty = if (config.requireSalesData && c.salesVolume == null) 30.0 else 0.0
            val riskPenalty = scamRisk * 0.3
            val finalScore = (rawScore - missingSalesPenalty - riskPenalty).coerceIn(0.0, 100.0)

            val legitimacy = when (riskTier) {
                RiskTier.LOW -> "LEGITIMATE SHORTLIST"
                RiskTier.MED -> "VERIFY BEFORE BUYING"
                else -> "SKIP - HIGH RISK / BAIT"
            }

            val devPct = if (medianHkd > 0) (((p - medianHkd) / medianHkd) * 100).toInt() else 0
            val devText = if (devPct <= 0) "${-devPct}% below median" else "${devPct}% above median"

            val evidence = buildList {
                c.rating?.let { add("Rating: ${"%.1f".format(it)}★") }
                c.salesVolume?.let { add("Sales: $it+") }
                add("Landed: HK$${p.toInt()} ($devText HK$${medianHkd.toInt()})")
                add("Spec match: ${specPct.toInt()}%")
                c.priceHistoryBadge?.let { add("History: $it") }
                add("Confidence: $confidence ($signals signals agree)")
            }

            val verdict = "HK$${p.toInt()} landed ($devText), ${c.salesVolume ?: "N/A"} sales, Risk $riskTier."
            val darkPatterns = darkPatternPhrases.filter { c.title.contains(it, ignoreCase = true) }

            kept += IntelligenceReport(
                candidate = c.copy(
                    category = category,
                    specMatchPercent = specPct,
                    finalScore = finalScore,
                    isBaitPriceSuspect = p < medianHkd * 0.40,
                    scamRiskScore = scamRisk,
                    riskTier = riskTier,
                    confidence = confidence,
                    signalCount = signals,
                    rejectionReasons = reasons,
                    verdict = verdict
                ),
                legitimacyStatus = legitimacy,
                darkPatternsFound = darkPatterns,
                sellerQuestionsZh = generateSellerQuestionsZh(c),
                plainEnglishVerdict = verdict,
                evidenceLines = evidence
            )
        }

        val top20 = kept.sortedByDescending { it.candidate.finalScore }.take(20)
        val replan = if (top20.isEmpty()) {
            val relax = config.maxHkdBudget?.let { "Try raising budget +15% to HK$${(it * 1.15).toInt()}, " } ?: "Try "
            "${relax}dropping a strict spec, or scanning another marketplace."
        } else null

        return AuditSummary(
            top20 = top20,
            rejectedTotal = rejectionCounts.values.sum(),
            rejectedCountsByReason = rejectionCounts,
            medianHkd = medianHkd,
            categoryUsed = category,
            replanSuggestion = replan
        )
    }

    fun compareDeltaSummary(a: IntelligenceReport, b: IntelligenceReport): String {
        val pa = a.candidate.landedCostHkd
        val pb = b.candidate.landedCostHkd
        val diff = pa - pb
        val ratingDiff = (a.candidate.rating ?: 0.0) - (b.candidate.rating ?: 0.0)
        val salesDiff = (a.candidate.salesVolume ?: 0) - (b.candidate.salesVolume ?: 0)
        return "Delta #1 vs #2: ${if (diff >= 0) "+" else ""}HK$${"%.0f".format(diff)} → " +
            "${if (ratingDiff >= 0) "+" else ""}${"%.1f".format(ratingDiff)}★ rating, " +
            "${if (salesDiff >= 0) "+" else ""}$salesDiff sales."
    }
}
