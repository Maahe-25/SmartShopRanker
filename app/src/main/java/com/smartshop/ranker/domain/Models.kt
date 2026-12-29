package com.smartshop.ranker.domain

enum class Marketplace(val displayName: String, val defaultCurrency: String, val packageNames: List<String>) {
    TAOBAO("Taobao", "HK$", listOf("com.taobao.taobao", "com.taobao.htao.android")),
    AMAZON("Amazon", "$", listOf("com.amazon.mShop.android.shopping")),
    FLIPKART("Flipkart", "₹", listOf("com.flipkart.android")),
    PINDUODUO("Pinduoduo", "¥", listOf("com.xunmeng.pinduoduo"))
}

enum class VoiceLanguage(val label: String, val shortCode: String, val bcp47: String) {
    ENGLISH("English (EN)", "EN", "en-IN"),
    TELUGU("Telugu (తె)", "TE", "te-IN"),
    CHINESE("Chinese (中文)", "ZH", "zh-HK"),
    GERMAN("German (DE)", "DE", "de-DE")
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
    STRATEGY("Layer 2: Multi-Agent Planning..."),
    EXECUTING("Layer 3: Scanning & Deep-Links..."),
    SYNTHESIS("Layer 4: Zero-Trust Audit...")
}

enum class RiskTier { LOW, MED, HIGH, BLOCK }
enum class TrafficLight { GREEN, YELLOW, RED }

enum class AppFolder(val title: String, val icon: String) {
    HOME("Assistant Hub", "🏠"),
    FEED("Proactive Feed", "⚡"),
    IDEAS("10 Life Upgrades", "💡"),
    APPROVALS("Approvals Queue", "✅"),
    CHATBOT("Co-Pilot Debate", "💬"),
    CART("Universal Cart", "🛒"),
    HK_LOCAL("HK Local Hub", "🇭🇰"),
    TOP_100("Top 100 Pool", "📊"),
    COMPARE("AI Compare", "⚖️"),
    BOM("Project Planner", "🔧"),
    VAULT("Vault & Disputes", "🧾"),
    ALERTS("Price Sentinel", "🔔"),
    SECURITY("Security & Guardrails", "🛡️"),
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

data class ShadowCheckoutPlan(
    val itemCount: Int,
    val subtotalHkd: Double,
    val estimatedDiscountHkd: Double,
    val totalHkd: Double,
    val virtualCardToken: String,
    val requiresHitlApproval: Boolean,
    val approvalReason: String,
    val confirmationCode: String,
    val payloadSummary: String
)

data class LifeUpgradeItem(
    val oldHabit: String,
    val upgradeName: String,
    val searchQuery: String,
    val targetHkd: Double,
    val whyBetter: String
)

data class ProactiveFeedCard(
    val id: String,
    val category: String,
    val title: String,
    val detail: String,
    val actionLabel: String,
    val actionQuery: String
)

data class ApprovalRequest(
    val id: String,
    val type: String,
    val summary: String,
    val riskLevel: String,
    val status: String = "PENDING"
)

data class HkLocalConnector(
    val name: String,
    val category: String,
    val description: String,
    val url: String
)
