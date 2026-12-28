package com.smartshop.ranker.domain

enum class Marketplace(val displayName: String, val defaultCurrency: String, val packageNames: List<String>) {
    TAOBAO("Taobao", "HK$", listOf("com.taobao.taobao", "com.taobao.htao.android")),
    AMAZON("Amazon", "$", listOf("com.amazon.mShop.android.shopping")),
    FLIPKART("Flipkart", "₹", listOf("com.flipkart.android")),
    PINDUODUO("Pinduoduo", "¥", listOf("com.xunmeng.pinduoduo"))
}

enum class ShoppingPriority(val label: String, val shortTag: String) {
    BALANCED("Balanced", "Balanced"),
    LOWEST_COST("Lowest Cost", "Low $"),
    FAST_DELIVERY("Fast Delivery", "Fast"),
    MAX_SAFETY("Max Safety", "Safe"),
    BEST_RATED("Best Rated", "Top ★")
}

enum class AgentPhase(val label: String) {
    IDLE("Ready"),
    LISTENING("Listening..."),
    PERCEPTION("Layer 1: Parsing Intent..."),
    STRATEGY("Layer 2: Planning Search..."),
    EXECUTING("Layer 3: Scanning & Capturing Links..."),
    SYNTHESIS("Layer 4: Adversarial Trust Check...")
}

enum class RiskTier { LOW, MED, HIGH, BLOCK }
enum class TrafficLight { GREEN, YELLOW, RED }

enum class AppFolder(val title: String, val icon: String) {
    HOME("Assistant Hub", "🏠"),
    CHATBOT("Co-Pilot Debate", "💬"),
    TOP_100("Top 100 Pool", "📊"),
    COMPARE("AI Compare", "⚖️"),
    BOM("Project Planner", "🔧"),
    VAULT("Receipt & Disputes", "🧾"),
    ALERTS("Price Sentinel", "🔔"),
    SETTINGS("Settings & Risk", "⚙️")
}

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
    val unitPriceHkd: Double = 0.0,
    val packCount: Int = 1,
    val rating: Double? = null,
    val salesVolume: Int? = null,
    val productUrl: String? = null,
    val itemId: String? = null,
    val finalScore: Double = 0.0,
    val priceScore: Float = 0f,
    val salesScore: Float = 0f,
    val trustScore: Float = 0f,
    val safetyScore: Float = 0f,
    val valueScore: Float = 0f,
    val returnSafetyScore: Float = 0f,
    val shippingSpeedScore: Float = 0f,
    val forensicScore: Float = 0.85f,
    val sustainabilityScore: Float = 0.72f,
    val riskTier: RiskTier = RiskTier.LOW,
    val trafficLight: TrafficLight = TrafficLight.GREEN,
    val redFlagReasons: List<String> = emptyList(),
    val durabilityHint: String = "Verified",
    val hasDirectLink: Boolean = false,
    val capturedAt: Long = System.currentTimeMillis()
)

data class CardPerk(val name: String, val cashbackPercent: Double, val fxFeePercent: Double = 0.0)

data class PipelineResult(
    val totalScanned: Int,
    val rejectedCount: Int,
    val top100: List<ProductCandidate>,
    val top5: List<ProductCandidate>,
    val medianHkd: Double,
    val priorityUsed: ShoppingPriority = ShoppingPriority.BALANCED,
    val transparencyReport: String = ""
)

data class ChatMessage(val isUser: Boolean, val text: String, val timestamp: Long = System.currentTimeMillis())
