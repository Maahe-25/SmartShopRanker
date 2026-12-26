package com.smartshop.ranker.domain

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

enum class Marketplace(
    val displayName: String,
    val packageName: String,
    val defaultCurrency: String
) {
    TAOBAO("Taobao", "com.taobao.taobao", "¥"),
    AMAZON("Amazon", "com.amazon.mShop.android.shopping", "$"),
    FLIPKART("Flipkart", "com.flipkart.android", "₹")
}

data class ProductCandidate(
    val id: Long = 0L,
    val keyword: String,
    val marketplace: Marketplace,
    val title: String,
    val currencySymbol: String,
    val totalPrice: Double,                 // Required real observed price (> 0)
    val rating: Double? = null,             // 0.0..5.0 (nullable: never faked)
    val salesVolume: Int? = null,           // >= 0
    val reviewCount: Int? = null,           // >= 0
    val sellerDsr: Double? = null,          // 0.0..5.0
    val shippingHours: Double? = null,      // Estimated dispatch/delivery hours
    val refundProtection: Double? = null,   // 0.0..1.0 (1.0 = 7-day + return insurance)
    val productUrl: String? = null,
    val itemId: String? = null,
    val capturedAtMillis: Long = System.currentTimeMillis()
)

data class ScoringWeights(
    val price: Double = 0.25,
    val rating: Double = 0.25,
    val sales: Double = 0.18,
    val reviews: Double = 0.10,
    val sellerDsr: Double = 0.10,
    val shipping: Double = 0.06,
    val refundPolicy: Double = 0.06
) {
    fun totalWeight(): Double =
        max(0.0, price) + max(0.0, rating) + max(0.0, sales) +
            max(0.0, reviews) + max(0.0, sellerDsr) + max(0.0, shipping) + max(0.0, refundPolicy)
}

data class HardFilters(
    val maxPrice: Double? = null,
    val minRating: Double = 4.0,
    val minSales: Int = 20,
    val enableBaitPriceFilter: Boolean = true
)

data class ScoredProduct(
    val candidate: ProductCandidate,
    val finalScore: Double,
    val coveragePercent: Double,
    val breakdown: Map<String, Double?>,
    val isBaitPriceSuspect: Boolean = false,
    val specMatchPercent: Int? = null
)

data class RejectedProduct(
    val candidate: ProductCandidate,
    val reasons: List<String>
)

data class RankingResult(
    val ranked: List<ScoredProduct>,
    val rejected: List<RejectedProduct>
)

object ProductScoringEngine {

    private fun clamp01(value: Double): Double = max(0.0, min(1.0, value))

    private fun roundTo(value: Double, decimals: Int): Double {
        val factor = when (decimals) {
            1 -> 10.0
            2 -> 100.0
            3 -> 1000.0
            else -> 100.0
        }
        return round(value * factor) / factor
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }

    fun computeSpecMatchPercent(title: String, requiredSpecTokens: List<String>): Int? {
        if (requiredSpecTokens.isEmpty()) return null
        val lowerTitle = title.lowercase()
        val hits = requiredSpecTokens.count { lowerTitle.contains(it) }
        return ((hits.toDouble() / requiredSpecTokens.size) * 100.0).toInt()
    }

    fun rank(
        candidates: List<ProductCandidate>,
        weights: ScoringWeights = ScoringWeights(),
        filters: HardFilters = HardFilters(),
        requiredSpecTokens: List<String> = emptyList(),
        priorRating: Double = 4.2,
        priorStrength: Double = 25.0,
        salesAnchor: Double = 100_000.0,
        reviewsAnchor: Double = 20_000.0,
        coveragePenaltyAlpha: Double = 0.12
    ): RankingResult {
        val eligible = mutableListOf<ProductCandidate>()
        val rejected = mutableListOf<RejectedProduct>()

        for (c in candidates) {
            val reasons = mutableListOf<String>()
            if (!c.totalPrice.isFinite() || c.totalPrice <= 0.0) {
                reasons += "Invalid price"
            }
            if (filters.maxPrice != null && c.totalPrice > filters.maxPrice) {
                reasons += "Price > ${filters.maxPrice}"
            }
            if (c.rating != null && c.rating < filters.minRating) {
                reasons += "Rating ${c.rating} < ${filters.minRating}"
            }
            if (c.salesVolume != null && c.salesVolume < filters.minSales) {
                reasons += "Sales ${c.salesVolume} < ${filters.minSales}"
            }

            if (reasons.isNotEmpty()) {
                rejected += RejectedProduct(c, reasons)
            } else {
                eligible += c
            }
        }

        if (eligible.isEmpty()) {
            return RankingResult(emptyList(), rejected)
        }

        val medianPrice = median(eligible.map { it.totalPrice })
        val baitFloor = if (filters.enableBaitPriceFilter && eligible.size >= 4) medianPrice * 0.40 else 0.0

        val nonBaitMinPrice = eligible
            .filter { it.totalPrice >= baitFloor }
            .minOfOrNull { it.totalPrice }
            ?: eligible.minOf { it.totalPrice }

        val logSalesAnchor = log10(1.0 + salesAnchor)
        val logReviewsAnchor = log10(1.0 + reviewsAnchor)
        val totalPossibleWeight = weights.totalWeight()

        val scored = eligible.map { c ->
            val isBait = filters.enableBaitPriceFilter && eligible.size >= 4 && c.totalPrice < baitFloor
            val sPrice = clamp01(nonBaitMinPrice / c.totalPrice)

            val sRating = c.rating?.let { r ->
                val nConf = c.reviewCount
                    ?: c.salesVolume?.let { (it * 0.25).toInt() }
                    ?: 10
                val bayesR = (nConf * r + priorStrength * priorRating) / (nConf + priorStrength)
                clamp01((bayesR - 3.5) / 1.5)
            }

            val sSales = c.salesVolume?.let { sales ->
                clamp01(log10(1.0 + max(0, sales)) / logSalesAnchor)
            }

            val sReviews = c.reviewCount?.let { rev ->
                clamp01(log10(1.0 + max(0, rev)) / logReviewsAnchor)
            }

            val sDsr = c.sellerDsr?.let { dsr ->
                clamp01((dsr - 4.0) / 1.0)
            }

            val sShipping = c.shippingHours?.let { hrs ->
                clamp01((168.0 - hrs) / (168.0 - 24.0))
            }

            val sRefund = c.refundProtection?.let { clamp01(it) }

            val metricEntries = listOf(
                Triple("price", max(0.0, weights.price), sPrice),
                Triple("rating", max(0.0, weights.rating), sRating),
                Triple("sales", max(0.0, weights.sales), sSales),
                Triple("reviews", max(0.0, weights.reviews), sReviews),
                Triple("dsr", max(0.0, weights.sellerDsr), sDsr),
                Triple("shipping", max(0.0, weights.shipping), sShipping),
                Triple("refund", max(0.0, weights.refundPolicy), sRefund)
            )

            var weightedSum = 0.0
            var activeWeight = 0.0
            val breakdown = linkedMapOf<String, Double?>()

            for ((key, weight, score) in metricEntries) {
                if (score != null && weight > 0.0) {
                    weightedSum += weight * score
                    activeWeight += weight
                    breakdown[key] = roundTo(score, 3)
                } else {
                    breakdown[key] = null
                }
            }

            val coverage = if (totalPossibleWeight > 0.0) activeWeight / totalPossibleWeight else 0.0
            val base = if (activeWeight > 0.0) weightedSum / activeWeight else 0.0
            var finalScore = base * (1.0 - coveragePenaltyAlpha * (1.0 - coverage)) * 100.0

            val specMatchPct = computeSpecMatchPercent(c.title, requiredSpecTokens)
            if (isBait) {
                finalScore *= 0.70 // Demote suspected bait-price/accessory SKUs
            }

            ScoredProduct(
                candidate = c,
                finalScore = roundTo(finalScore, 2),
                coveragePercent = roundTo(coverage * 100.0, 1),
                breakdown = breakdown,
                isBaitPriceSuspect = isBait,
                specMatchPercent = specMatchPct
            )
        }.sortedWith(
            compareByDescending<ScoredProduct> { it.finalScore }
                .thenByDescending { it.specMatchPercent ?: -1 }
                .thenByDescending { it.coveragePercent }
                .thenBy { it.candidate.totalPrice }
        )

        return RankingResult(ranked = scored, rejected = rejected)
    }
}
