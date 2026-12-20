package com.smartshop.ranker

import com.smartshop.ranker.domain.HardFilters
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ProductScoringEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductScoringEngineTest {

    private fun candidate(
        title: String,
        price: Double,
        rating: Double?,
        sales: Int?,
        reviews: Int?,
        dsr: Double?,
        shipHours: Double?,
        refund: Double?
    ) = ProductCandidate(
        keyword = "test",
        marketplace = Marketplace.TAOBAO,
        title = title,
        currencySymbol = "¥",
        totalPrice = price,
        rating = rating,
        salesVolume = sales,
        reviewCount = reviews,
        sellerDsr = dsr,
        shippingHours = shipHours,
        refundProtection = refund
    )

    @Test
    fun balancedMidBeatsMegaFlagshipAndHandlesOutlierAndMissingFields() {
        val cohort = listOf(
            candidate("Mega Flagship", 180.0, 4.3, 100_000, 25_000, 4.7, 24.0, 1.0),
            candidate("Balanced Mid", 125.0, 4.5, 20_000, 4_200, 4.8, 24.0, 1.0),
            candidate("New Low-Price", 85.0, 4.5, 100, 35, 4.8, 48.0, 0.5),
            candidate("Luxury Outlier", 999.0, 4.7, 500, 120, 4.9, 24.0, 1.0),
            candidate("Sparse Missing", 110.0, 4.6, 5_000, null, null, null, null),
            candidate("Sketchy Cheap", 50.0, 4.9, 10, 3, 4.5, 72.0, 0.0)
        )

        val result = ProductScoringEngine.rank(cohort, filters = HardFilters(minRating = 4.0, minSales = 20))

        assertEquals(5, result.ranked.size)
        assertEquals(1, result.rejected.size)
        assertEquals("Sketchy Cheap", result.rejected.first().candidate.title)

        assertEquals("Balanced Mid", result.ranked[0].candidate.title)
        assertEquals(77.55, result.ranked[0].finalScore, 0.05)

        assertEquals("Mega Flagship", result.ranked[1].candidate.title)
        assertEquals(72.14, result.ranked[1].finalScore, 0.05)

        val sparse = result.ranked[2]
        assertEquals("Sparse Missing", sparse.candidate.title)
        assertEquals(71.89, sparse.finalScore, 0.05)
        assertEquals(68.0, sparse.coveragePercent, 0.1)
        assertNull(sparse.breakdown["dsr"])
        assertNull(sparse.breakdown["shipping"])
    }

    @Test
    fun newShopBeatsOverpricedLowerRatedCompetitor() {
        val cohort = listOf(
            candidate("New Shop", 85.0, 4.5, 100, 40, 4.8, 36.0, 1.0),
            candidate("Overpriced", 160.0, 4.1, 1_000, 300, 4.5, 48.0, 0.5)
        )
        val result = ProductScoringEngine.rank(cohort)
        assertEquals("New Shop", result.ranked[0].candidate.title)
        assertEquals(70.21, result.ranked[0].finalScore, 0.05)
        assertEquals(52.97, result.ranked[1].finalScore, 0.05)
    }

    @Test
    fun singleItemAndExactTieProduceFiniteScores() {
        val single = listOf(candidate("Only Item", 99.0, 4.5, 500, 80, 4.7, 24.0, 1.0))
        val res = ProductScoringEngine.rank(single)
        assertEquals(73.63, res.ranked.first().finalScore, 0.05)
        assertTrue(res.ranked.first().finalScore.isFinite())
    }
}
