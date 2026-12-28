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
    fun analyze(
        items: List<ProductCandidate>,
        priority: ShoppingPriority
    ): ComparisonInsight? {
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
                "Pay HK$${abs(fastest.effectiveCostHkd - cheapest.effectiveCostHkd).toInt()} extra on ${fastest.marketplace.displayName} for faster delivery over ${cheapest.marketplace.displayName}."
            priceSpread >= 15.0 ->
                "${overall.marketplace.displayName} wins overall, but ${cheapest.marketplace.displayName} saves HK$${priceSpread.toInt()} if budget comes first."
            else ->
                "Close match (within HK$${priceSpread.toInt()}) — ${overall.marketplace.displayName} leads on ${priority.label} (${overall.finalScore.toInt()}/100)."
        }

        val diffs = buildList {
            add("True landed cost gap: HK$${items.minOf { it.effectiveCostHkd }.toInt()} vs HK$${items.maxOf { it.effectiveCostHkd }.toInt()} (HK$${priceSpread.toInt()} spread after cashback & FX fee).")
            if (maxSales > 0) add("Social proof: highest has $maxSales sold vs $minSales sold on the lowest.")
            if (fastest.shippingSpeedScore > items.minOf { it.shippingSpeedScore } + 0.15f) {
                add("Shipping edge: ${fastest.marketplace.displayName} scores ${(fastest.shippingSpeedScore * 100).toInt()}% on speed vs ${(items.minOf { it.shippingSpeedScore } * 100).toInt()}%.")
            }
            val flagged = items.filter { it.redFlagReasons.isNotEmpty() }
            if (flagged.isNotEmpty()) {
                add("Risk note: ${flagged.joinToString { "${it.marketplace.displayName} (${it.redFlagReasons.first()})" }}.")
            } else {
                add("Safety check: no decoy, replica, or SKU-trap red flags detected.")
            }
        }

        val tradeoffs = items.associate { c ->
            val pro = when {
                c.id == cheapest.id -> "Best effective unit price (HK$${(c.unitPriceHkd.takeIf { it > 0 } ?: c.effectiveCostHkd).toInt()})"
                c.id == fastest.id -> "Fastest expected shipping (${(c.shippingSpeedScore * 100).toInt()}%)"
                (c.salesVolume ?: 0) == maxSales && maxSales > 0 -> "Strongest sales proof ($maxSales sold)"
                else -> "Balanced score (${c.finalScore.toInt()}/100)"
            }
            val con = when {
                c.redFlagReasons.isNotEmpty() -> c.redFlagReasons.first()
                c.effectiveCostHkd > items.minOf { it.effectiveCostHkd } + 10.0 -> "Costs HK$${(c.effectiveCostHkd - items.minOf { it.effectiveCostHkd }).toInt()} more than lowest"
                (c.salesVolume ?: 0) < 100 -> "Lower sales history than top rival"
                c.shippingSpeedScore < 0.70f -> "Slower cross-border shipping"
                else -> "No major downside detected"
            }
            c.id to (pro to con)
        }

        return ComparisonInsight(overall, cheapest, fastest, safest, headline, diffs, tradeoffs)
    }
}
