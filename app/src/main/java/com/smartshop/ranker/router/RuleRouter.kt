package com.smartshop.ranker.router

import com.smartshop.ranker.domain.AppFolder
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ShoppingPriority

sealed class RouteAction {
    object StopScan : RouteAction()
    data class OpenFolder(val folder: AppFolder) : RouteAction()
    data class BuildBom(val goal: String) : RouteAction()
    data class StartAutonomousScan(
        val query: String,
        val maxHkd: Double?,
        val explicitMarketplaces: List<Marketplace>?,
        val detectedPriority: ShoppingPriority? = null
    ) : RouteAction()
    data class GeneralChat(val raw: String) : RouteAction()
}

object RuleRouter {
    private val multiLangMap = listOf(
        "పవర్ బ్యాంక్" to "power bank", "స్మార్ట్ వాచ్" to "smartwatch", "టీ షర్ట్" to "t-shirt",
        "అండర్" to "under", "లోపు" to "under", "బిలో" to "under", "తక్కువ" to "under",
        "రుపీస్" to "rupees", "రూపాయలు" to "rupees", "డాలర్స్" to "dollars",
        "చూడు" to "", "చూపించు" to "", "కావాలి" to "", "కొనాలి" to "", "వెతుకు" to "",
        "షర్ట్" to "shirt", "షూస్" to "shoes", "ఫోన్" to "phone", "చార్జర్" to "charger",
        "హెడ్‌ఫోన్స్" to "headphones", "ఇయర్‌బడ్స్" to "earbuds", "బ్యాగ్" to "bag",
        "帮我找" to "find", "找一下" to "find", "低于" to "under", "以下" to "under", "不超过" to "under",
        "衬衫" to "shirt", "T恤" to "t-shirt", "鞋子" to "shoes", "充电宝" to "power bank", "耳机" to "earbuds",
        "finde" to "find", "suche" to "find", "unter" to "under", "bitte" to "", "kannst du" to "",
        "hemd" to "shirt", "schuhe" to "shoes", "kopfhörer" to "headphones", "günstig" to "cheap", "schnell" to "fast"
    )

    fun normalizeToEnglish(input: String): String {
        var out = input.trim()
        for ((src, en) in multiLangMap) out = out.replace(src, en, ignoreCase = true)
        return out.replace(Regex("\\s+"), " ").trim()
    }

    private val budgetRegex = Regex("(?i)(?:under|below|max|<=|<|lopu)\\s*(?:hk\\$|hkd|rs\\.?|inr|₹|usd|\\$|eur|€)?\\s*(\\d{1,6}(?:\\.\\d{1,2})?)\\s*(?:rupees|rs|inr|₹|hkd|hk\\$|dollars|usd|eur|€)?")
    private val conversational = setOf("hi", "hello", "hey", "ok", "okay", "sure", "yes", "avunu", "no", "thanks", "cool", "nice", "good")

    fun route(input: String): RouteAction {
        val text = normalizeToEnglish(input)
        val lower = text.lowercase()
        if (lower.isEmpty()) return RouteAction.GeneralChat(text)
        return when {
            lower == "stop" || lower == "cancel" -> RouteAction.StopScan
            lower == "feed" -> RouteAction.OpenFolder(AppFolder.FEED)
            lower == "ideas" -> RouteAction.OpenFolder(AppFolder.IDEAS)
            lower == "approvals" -> RouteAction.OpenFolder(AppFolder.APPROVALS)
            lower == "compare" || lower == "open compare" -> RouteAction.OpenFolder(AppFolder.COMPARE)
            lower == "cart" || lower == "open cart" -> RouteAction.OpenFolder(AppFolder.CART)
            lower == "security" -> RouteAction.OpenFolder(AppFolder.SECURITY)
            lower == "chat" || lower == "debate" || lower == "chatbot" -> RouteAction.OpenFolder(AppFolder.CHATBOT)
            lower == "vault" || lower == "receipts" -> RouteAction.OpenFolder(AppFolder.VAULT)
            lower == "alerts" -> RouteAction.OpenFolder(AppFolder.ALERTS)
            lower == "top 100" || lower == "pool" -> RouteAction.OpenFolder(AppFolder.TOP_100)
            lower.contains("design a drone") || lower.contains("bom") || lower.contains("project parts") -> RouteAction.BuildBom(text)
            lower in conversational || lower.startsWith("why ") -> RouteAction.GeneralChat(text)
            else -> {
                val m = budgetRegex.find(lower)
                val rawNum = m?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                val matchStr = m?.value ?: ""
                val maxHkd = when {
                    rawNum == null -> null
                    matchStr.contains("rupee") || matchStr.contains("rs") || matchStr.contains("inr") || matchStr.contains("₹") -> rawNum * 0.093
                    matchStr.contains("eur") || matchStr.contains("€") -> rawNum * 8.40
                    matchStr.contains("$") && !matchStr.contains("hk") -> rawNum * 7.78
                    else -> rawNum
                }
                val detectedPriority = when {
                    lower.contains("fast") || lower.contains("urgent") || lower.contains("express") -> ShoppingPriority.FAST_DELIVERY
                    lower.contains("cheap") || lower.contains("low cost") || lower.contains("lowest") || lower.contains("budget") -> ShoppingPriority.LOWEST_COST
                    lower.contains("safe") || lower.contains("authentic") || lower.contains("warranty") || lower.contains("return") -> ShoppingPriority.MAX_SAFETY
                    lower.contains("best rated") || lower.contains("top rated") || lower.contains("popular") -> ShoppingPriority.BEST_RATED
                    else -> null
                }
                val explicit = buildList {
                    if (lower.contains("taobao")) add(Marketplace.TAOBAO)
                    if (lower.contains("amazon")) add(Marketplace.AMAZON)
                    if (lower.contains("flipkart")) add(Marketplace.FLIPKART)
                    if (lower.contains("pinduoduo") || lower.contains("pdd")) add(Marketplace.PINDUODUO)
                }.takeIf { it.isNotEmpty() }

                val cleaned = text
                    .replace(Regex("(?i)^(?:hey|hi|bro|please|kindly|can you|could you|would you|i want to|i need to|help me|go and)\\s+"), "")
                    .replace(Regex("(?i)^(?:please|kindly|can you|could you|find|search|look for|buy|get|show|i want|need)\\s+(?:me\\s+)?(?:a\\s+|an\\s+|some\\s+|good\\s+|best\\s+)?"), "")
                    .replace(budgetRegex, "")
                    .replace(Regex("(?i)\\b(can|you|could|would|please|kindly|bro|find|search|buy|get|show|fast delivery|low cost|cheapest|safest|best rated|urgent|express|in|on|from|for|me|a|an|lo|and|only|taobao|amazon|flipkart|pinduoduo|pdd|chudu|kavali)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim { it.isWhitespace() || it == '.' || it == ',' || it == '?' || it == '!' }
                if (cleaned.length >= 2) RouteAction.StartAutonomousScan(cleaned, maxHkd, explicit, detectedPriority) else RouteAction.GeneralChat(text)
            }
        }
    }
}
