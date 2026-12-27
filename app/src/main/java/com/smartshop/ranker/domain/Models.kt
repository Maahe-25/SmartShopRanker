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
    val visualLabel: String? = null,
    val productUrl: String? = null,
    val itemId: String? = null,
    val specMatchPercent: Double = 100.0,
    val finalScore: Double = 0.0,
    val isBaitPriceSuspect: Boolean = false,
    val scamRiskScore: Int = 0,
    val riskTier: RiskTier = RiskTier.LOW,
    val confidence: ConfidenceLevel = ConfidenceLevel.LOW,
    val signalCount: Int = 0,
    val rejectionReasons: List<String> = emptyList(),
    val priceHistoryBadge: String? = null,
    val verdict: String = "",
    val capturedAt: Long = System.currentTimeMillis()
)

data class IntelligenceConfig(
    val requireSalesData: Boolean = true,
    val maxHkdBudget: Double? = null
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
