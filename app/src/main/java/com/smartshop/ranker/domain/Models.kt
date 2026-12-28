package com.smartshop.ranker.domain

enum class Marketplace(val displayName: String, val defaultCurrency: String, val packageNames: List<String>) {
    TAOBAO("Taobao", "HK$", listOf("com.taobao.taobao", "com.taobao.htao.android")),
    AMAZON("Amazon", "$", listOf("com.amazon.mShop.android.shopping")),
    FLIPKART("Flipkart", "₹", listOf("com.flipkart.android")),
    PINDUODUO("Pinduoduo", "¥", listOf("com.xunmeng.pinduoduo"))
}

enum class RiskTier { LOW, MED, HIGH, BLOCK }
enum class TrafficLight { GREEN, YELLOW, RED }

data class ProductCandidate(
    val id: Long = 0,
    val keyword: String,
    val category: String = "general",
    val marketplace: Marketplace,
    val title: String,
    val currencySymbol: String = "HK$",
    val totalPrice: Double,
    val landedCostHkd: Double = 0.0,
    val effectiveCostHkd: Double = 0.0,
    val rating: Double? = null,
    val salesVolume: Int? = null,
    val productUrl: String? = null,
    val itemId: String? = null,
    val finalScore: Double = 0.0,
    val priceScore: Float = 0f,
    val salesScore: Float = 0f,
    val trustScore: Float = 0f,
    val safetyScore: Float = 0f,
    val riskTier: RiskTier = RiskTier.LOW,
    val trafficLight: TrafficLight = TrafficLight.GREEN,
    val redFlagReasons: List<String> = emptyList(),
    val durabilityHint: String = "Standard",
    val capturedAt: Long = System.currentTimeMillis()
)

data class CardPerk(val name: String, val cashbackPercent: Double)

data class PipelineResult(
    val totalScanned: Int,
    val rejectedCount: Int,
    val top20: List<ProductCandidate>,
    val top3: List<ProductCandidate>,
    val medianHkd: Double
)

data class ChatMessage(val isUser: Boolean, val text: String, val timestamp: Long = System.currentTimeMillis())
