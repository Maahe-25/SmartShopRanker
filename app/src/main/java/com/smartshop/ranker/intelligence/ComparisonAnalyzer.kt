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
        val lower = question.lowercase().trim()

        // 1. Always answer general conversation, greetings, and buying discussions even with 0 scanned items
        if (lower.contains("only for comparison") || lower.contains("can you talk") || lower.contains("discuss") || lower.contains("what can you do")) {
            return "I'm here for a real two-way chat—not just comparisons. Ask me about budgets, trade-offs, durability, or tell me what you're planning to buy (like \"shoes under 30 HKD\"). For full offline open-ended AI replies, download the Qwen2.5-0.5B Brain via the ⬇ icon in the top bar."
        }
        if (lower.matches(Regex(".*\\b(hi|hello|hey|good morning|good evening)\\b.*")) && !lower.contains("why") && !lower.contains("under")) {
            return "Hey! What are you thinking of buying today? Share the item and your budget—we can talk through options or I can scan Taobao, Amazon, Flipkart, or Pinduoduo for you."
        }
        if (lower.contains("planning") || lower.contains("thinking of buying") || lower.contains("should i buy") || lower.contains("what do you think")) {
            return if (top5.isEmpty()) {
                "Good plan. Tell me your target item and budget (for example, \"shoes under 30 HKD\"), and I'll filter out low-rating or decoy listings, check landed cost, and shortlist the top 5 so we can discuss them here."
            } else {
                "From your current scan, #1 (${top5[0].title.take(28)}) is the strongest overall pick at HK$${top5[0].effectiveCostHkd.toInt()} (${top5[0].finalScore.toInt()}/100). Want to weigh it against #2 or adjust your priority?"
            }
        }

        // 2. Compare/defend rankings once items are scanned
        if (top5.size < 2) {
            return "I don't have 2 scanned items yet to compare side-by-side. Tell me what to hunt (like \"shoes under 30 HKD\"), or download the Brain in Settings (⬇) for open-ended offline chat."
        }
        val a = top5[0]; val b = top5[1]
        val priceDiff = (b.effectiveCostHkd - a.effectiveCostHkd).toInt()
        return when {
            lower.contains("why") ->
                "I ranked #1 (${a.title.take(26)}, ${a.finalScore.toInt()}/100) ahead of #2 (${b.title.take(26)}, ${b.finalScore.toInt()}/100) because #1 has ${a.salesVolume ?: 0} sold vs ${b.salesVolume ?: 0}, forensic trust ${(a.forensicScore * 100).toInt()}%, and a price difference of HK$$priceDiff."
            lower.contains("cheap") ->
                "Cheapest unit price in Top 5 is HK$${top5.minOf { it.unitPriceHkd }.toInt()}/unit."
            lower.contains("safe") ->
                "Safest pick is #${top5.indexOfFirst { it.id == top5.maxByOrNull { x -> x.safetyScore * 0.6f + x.forensicScore * 0.4f }?.id } + 1} with ${(top5.maxOf { it.forensicScore } * 100).toInt()}% forensic confidence."
            else ->
                "Current #1 (${a.marketplace.displayName}) scores ${a.finalScore.toInt()}/100 at HK$${a.effectiveCostHkd.toInt()}${if (a.hasDirectLink) " with a direct product link" else ""}. Ask \"why #1 over #2?\", \"cheapest?\", or tell me a new budget to search."
        }
    }
}
