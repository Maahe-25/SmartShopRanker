package com.smartshop.ranker.domain

enum class Marketplace(val displayName: String, val defaultCurrency: String, val packageNames: List<String>) {
    TAOBAO("Taobao", "HK$", listOf("com.taobao.taobao", "com.taobao.htao.android")),
    AMAZON("Amazon", "$", listOf("com.amazon.mShop.android.shopping")),
    FLIPKART("Flipkart", "₹", listOf("com.flipkart.android"))
}

enum class RiskTier { LOW, MED, HIGH, BLOCK }

enum class ConfidenceLevel { HIGH, MED, LOW }

data class ProductCandidate(
    val id: Long = 0,
    val keyword: String,
    val category: String = "general",
    val marketplace: Marketplace,
    val title: String,
    val currencySymbol: String = "HK$",
    val totalPrice: Double,
    val landedCostHkd: Double = 0.0,
    val rating: Double? = null,
    val salesVolume: Int? = null,
    val reviewCount: Int? = null,
    val sellerDsr: Double? = null,
    val sellerAgeMonths: Int? = null,
    val sellerName: String? = null,
    val shippingHours: Double? = null,
    val refundProtection: Double? = null,
    val visualLabel: String? = null,
    val productUrl: String? = null,
    val itemId: String? = null,
    val specMatchPercent: Double = 100.0,
    val dataCoverage: Double = 0.0,
    val finalScore: Double = 0.0,
    val isBaitPriceSuspect: Boolean = false,
    val scamRiskScore: Int = 0,
    val riskTier: RiskTier = RiskTier.LOW,
    val confidence: ConfidenceLevel = ConfidenceLevel.LOW,
    val signalCount: Int = 0,
    val failureWarnings: List<String> = emptyList(),
    val rejectionReasons: List<String> = emptyList(),
    val priceHistoryBadge: String? = null,
    val alreadyBought: Boolean = false,
    val verdict: String = "",
    val capturedAt: Long = System.currentTimeMillis()
)

data class DeviceQueueItem(
    val id: Long = 0,
    val deviceName: String,
    val requiredSpecs: String = "",
    val maxPriceHkd: Double? = null,
    val minSales: Int? = null,
    val status: String = "PENDING"
) {
    fun specTokens(): List<String> {
        if (requiredSpecs.isBlank()) return emptyList()
        return requiredSpecs.split(Regex("[\\s,;/+|]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
    }

    fun searchQuery(): String {
        val topSpecs = specTokens().take(3).joinToString(" ")
        return if (topSpecs.isBlank()) deviceName.trim() else "${deviceName.trim()} $topSpecs"
    }
}

data class IntelligenceConfig(
    val requireSalesData: Boolean = true,
    val enableBaitPriceGuard: Boolean = true,
    val coveragePenaltyAlpha: Double = 0.35,
    val maxHkdBudget: Double? = null,
    val blockedSellers: Set<String> = emptySet(),
    val minSellerRating: Double? = null
)

data class IntelligenceReport(
    val candidate: ProductCandidate,
    val legitimacyStatus: String,
    val darkPatternsFound: List<String>,
    val sellerQuestionsZh: List<String>,
    val plainEnglishVerdict: String,
    val evidenceLines: List<String>
)

data class AuditSummary(
    val top20: List<IntelligenceReport>,
    val rejectedTotal: Int,
    val rejectedCountsByReason: Map<String, Int>,
    val medianHkd: Double,
    val categoryUsed: String,
    val replanSuggestion: String? = null
)

data class ChatMessage(
    val isUser: Boolean,
    val text: String,
    val isCloud: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)
