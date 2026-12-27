package com.smartshop.ranker.domain

enum class Marketplace(val displayName: String, val defaultCurrency: String, val packageNames: List<String>) {
    TAOBAO("Taobao", "HK$", listOf("com.taobao.taobao", "com.taobao.htao.android")),
    AMAZON("Amazon", "$", listOf("com.amazon.mShop.android.shopping")),
    FLIPKART("Flipkart", "₹", listOf("com.flipkart.android"))
}

data class ProductCandidate(
    val id: Long = 0,
    val keyword: String,
    val marketplace: Marketplace,
    val title: String,
    val currencySymbol: String = "HK$",
    val totalPrice: Double,
    val minSkuPrice: Double? = null,
    val maxSkuPrice: Double? = null,
    val landedCostHkd: Double = 0.0,
    val rating: Double? = null,
    val salesVolume: Int? = null,
    val reviewCount: Int? = null,
    val sellerDsr: Double? = null,
    val sellerName: String? = null,
    val shippingHours: Double? = null,
    val refundProtection: Double? = null,
    val productUrl: String? = null,
    val itemId: String? = null,
    val specMatchPercent: Double = 100.0,
    val dataCoverage: Double = 0.0,
    val finalScore: Double = 0.0,
    val isBaitPriceSuspect: Boolean = false,
    val scamRiskScore: Int = 0,
    val failureWarnings: List<String> = emptyList(),
    val verdict: String = "",
    val capturedAt: Long = System.currentTimeMillis()
)

data class DeviceQueueItem(
    val id: Long = 0,
    val deviceName: String,
    val requiredSpecs: String = "",
    val maxPrice: Double? = null,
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
    val enableDarkPatternShield: Boolean = true,
    val enableRedTeamAudit: Boolean = true,
    val coveragePenaltyAlpha: Double = 0.35,
    val maxHkdBudget: Double? = null,
    val blockedSellers: Set<String> = emptySet()
)

data class IntelligenceReport(
    val candidate: ProductCandidate,
    val legitimacyStatus: String,
    val darkPatternsFound: List<String>,
    val sellerQuestionsZh: List<String>,
    val failurePatterns: List<String>,
    val plainEnglishVerdict: String,
    val counterfactualNote: String
)
