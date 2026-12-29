package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ShoppingPriority
import kotlin.math.abs

data class ComparisonInsight(
    val overallWinner: ProductCandidate,
    val cheapest: ProductCandidate,
    val fastest: ProductCandidate,
    val safest: ProductCandidate,
    val headline: String,
    val keyDifferences: List<String>,
    val perItemTradeoffs: Map<Long, Pair<String, String>>
)

object ComparisonAnalyzer {
    fun analyze(items: List<ProductCandidate>, priority: ShoppingPriority): ComparisonInsight? {
        if (items.size < 2) return null
        val overall = items.maxByOrNull { it.finalScore } ?: return null
        val cheapest = items.minByOrNull { it.unitPriceHkd.takeIf { u -> u > 0 } ?: it.effectiveCostHkd } ?: overall
        val fastest = items.maxByOrNull { it.shippingSpeedScore } ?: overall
        val safest = items.maxByOrNull { (it.safetyScore * 0.6f) + (it.returnSafetyScore * 0.4f) } ?: overall
        val priceSpread = items.maxOf { it.effectiveCostHkd } - items.minOf { it.effectiveCostHkd }
        val maxSales = items.maxOf { it.salesVolume ?: 0 }
        val minSales = items.minOf { it.salesVolume ?: 0 }

        val headline = when {
            overall.id == cheapest.id && overall.id == safest.id ->
                "Clear win: ${overall.marketplace.displayName} #1 is both best unit value (HK$${overall.effectiveCostHkd.toInt()}) and safest."
            priority == ShoppingPriority.FAST_DELIVERY && fastest.id != cheapest.id ->
                "Pay HK$${abs(fastest.effectiveCostHkd - cheapest.effectiveCostHkd).toInt()} extra on ${fastest.marketplace.displayName} for faster delivery."
            priceSpread >= 15.0 ->
                "${overall.marketplace.displayName} wins overall, but ${cheapest.marketplace.displayName} saves HK$${priceSpread.toInt()}."
            else ->
                "Close match (within HK$${priceSpread.toInt()}) — ${overall.marketplace.displayName} leads (${overall.finalScore.toInt()}/100)."
        }

        val diffs = listOf(
            "True landed cost gap: HK$${items.minOf { it.effectiveCostHkd }.toInt()} vs HK$${items.maxOf { it.effectiveCostHkd }.toInt()}.",
            "Sales volume: $maxSales sold vs $minSales sold."
        )

        val tradeoffs = items.associate { c ->
            val pro = if (c.id == cheapest.id) "Best unit price" else "Strong score (${c.finalScore.toInt()}/100)"
            val con = if (c.redFlagReasons.isNotEmpty()) c.redFlagReasons.first() else "No major downside"
            c.id to (pro to con)
        }
        return ComparisonInsight(overall, cheapest, fastest, safest, headline, diffs, tradeoffs)
    }

    fun defendRanking(top5: List<ProductCandidate>, question: String): String {
        if (top5.size < 2) return "Scan at least 2 items so I can compare and defend the ranking."
        val a = top5[0]; val b = top5[1]
        val lower = question.lowercase()
        val priceDiff = (b.effectiveCostHkd - a.effectiveCostHkd).toInt()
        return when {
            lower.contains("why") ->
                "I ranked #1 (${a.title.take(26)}, ${a.finalScore.toInt()}/100) ahead of #2 (${b.title.take(26)}, ${b.finalScore.toInt()}/100) because #1 has ${a.salesVolume ?: 0} sold vs ${b.salesVolume ?: 0}, forensic trust ${(a.forensicScore * 100).toInt()}%, and price diff HK$$priceDiff."
            lower.contains("cheap") ->
                "Cheapest unit price in Top 5 is HK$${top5.minOf { it.unitPriceHkd }.toInt()}/unit."
            else ->
                "Current #1 (${a.marketplace.displayName}) scores ${a.finalScore.toInt()}/100 at HK$${a.effectiveCostHkd.toInt()}${if (a.hasDirectLink) " with direct link" else ""}."
        }
    }
}
