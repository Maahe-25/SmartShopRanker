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
    private val teluguMap = listOf(
        "పవర్ బ్యాంక్" to "power bank",
        "స్మార్ట్ వాచ్" to "smartwatch",
        "టీ షర్ట్" to "t-shirt",
        "అండర్" to "under", "లోపు" to "under", "బిలో" to "under", "తక్కువ" to "under",
        "రుపీస్" to "rupees", "రూపాయలు" to "rupees", "డాలర్స్" to "dollars",
        "చూడు" to "", "చూపించు" to "", "కావాలి" to "", "కొనాలి" to "", "వెతుకు" to "",
        "మంచి" to "best", "చౌక" to "cheap", "అవును" to "yes", "వద్దు" to "no",
        "టావోబావో" to "taobao", "అమెజాన్" to "amazon", "ఫ్లిప్‌కార్ట్" to "flipkart", "పిన్‌డుయోడుయో" to "pinduoduo",
        "ఫోన్" to "phone", "మొబైల్" to "mobile", "లాప్‌టాప్" to "laptop", "టాబ్లెట్" to "tablet",
        "చార్జర్" to "charger", "కేబుల్" to "cable",
        "హెడ్‌ఫోన్స్" to "headphones", "ఇయర్‌బడ్స్" to "earbuds", "స్పీకర్" to "speaker",
        "వాచ్" to "watch", "కెమెరా" to "camera",
        "మౌస్" to "mouse", "కీబోర్డ్" to "keyboard", "టీవీ" to "tv",
        "జాకెట్" to "jacket", "షూస్" to "shoes", "చెప్పులు" to "slippers", "సాక్స్" to "socks",
        "షర్ట్" to "shirt", "ప్యాంట్" to "pant", "జీన్స్" to "jeans",
        "బ్యాగ్" to "bag", "పర్స్" to "wallet", "కళ్ళద్దాలు" to "sunglasses", "గొడుగు" to "umbrella",
        "బట్టలు" to "clothes", "టోపీ" to "cap",
        "బాటిల్" to "bottle", "కుర్చీ" to "chair", "టేబుల్" to "table", "లైట్" to "light",
        "ఫ్యాన్" to "fan", "దిండు" to "pillow", "దుప్పటి" to "blanket", "కవర్" to "cover"
    )

    fun normalizeToEnglish(input: String): String {
        var out = input.trim()
        for ((te, en) in teluguMap) out = out.replace(te, en, ignoreCase = true)
        return out.replace(Regex("\\s+"), " ").trim()
    }

    private val budgetRegex = Regex("(?i)(?:under|below|max|<=|<|lopu)\\s*(?:hk\\$|hkd|rs\\.?|inr|₹|usd|\\$)?\\s*(\\d{1,6}(?:\\.\\d{1,2})?)\\s*(?:rupees|rs|inr|₹|hkd|hk\\$|dollars|usd)?")
    private val conversational = setOf("hi", "hello", "hey", "ok", "okay", "sure", "yes", "avunu", "no", "thanks", "cool", "nice", "good")

    fun route(input: String): RouteAction {
        val text = normalizeToEnglish(input)
        val lower = text.lowercase()
        if (lower.isEmpty()) return RouteAction.GeneralChat(text)
        return when {
            lower == "stop" || lower == "cancel" -> RouteAction.StopScan
            lower == "compare" || lower == "open compare" -> RouteAction.OpenFolder(AppFolder.COMPARE)
            lower == "chat" || lower == "debate" || lower == "chatbot" -> RouteAction.OpenFolder(AppFolder.CHATBOT)
            lower == "vault" || lower == "receipts" -> RouteAction.OpenFolder(AppFolder.VAULT)
            lower == "alerts" -> RouteAction.OpenFolder(AppFolder.ALERTS)
            lower == "top 100" || lower == "pool" -> RouteAction.OpenFolder(AppFolder.TOP_100)
            lower.contains("design a drone") || lower.contains("bom") || lower.contains("project parts") -> RouteAction.BuildBom(text)
            lower in conversational -> RouteAction.GeneralChat(text)
            lower.startsWith("why ") -> RouteAction.GeneralChat(text)
            else -> {
                val m = budgetRegex.find(lower)
                val rawNum = m?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                val matchStr = m?.value ?: ""
                val maxHkd = when {
                    rawNum == null -> null
                    matchStr.contains("rupee") || matchStr.contains("rs") || matchStr.contains("inr") || matchStr.contains("₹") -> rawNum * 0.093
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
