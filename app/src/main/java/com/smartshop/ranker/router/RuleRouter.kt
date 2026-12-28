package com.smartshop.ranker.router

import com.smartshop.ranker.domain.Marketplace

sealed class RouteAction {
    object StopScan : RouteAction()
    data class BuildBom(val goal: String) : RouteAction()
    data class StartAutonomousScan(val query: String, val maxHkd: Double?, val explicitMarketplaces: List<Marketplace>?) : RouteAction()
    data class GeneralChat(val raw: String) : RouteAction()
}

object RuleRouter {
    private val teluguMap = listOf(
        "జాకెట్" to "jacket",
        "అండర్" to "under",
        "లోపు" to "under",
        "రుపీస్" to "rupees",
        "రూపాయలు" to "rupees",
        "డాలర్స్" to "dollars",
        "షూస్" to "shoes",
        "వాచ్" to "watch",
        "హెడ్‌ఫోన్స్" to "headphones",
        "ఇయర్‌బడ్స్" to "earbuds",
        "ఫోన్" to "phone",
        "బ్యాగ్" to "bag",
        "షర్ట్" to "shirt",
        "ప్యాంట్" to "pant",
        "టావోబావో" to "taobao",
        "అమెజాన్" to "amazon",
        "ఫ్లిప్‌కార్ట్" to "flipkart",
        "పిన్‌డుయోడుయో" to "pinduoduo",
        "చూడు" to "",
        "కావాలి" to ""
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
            lower.contains("bom") || lower.contains("project parts") || lower.contains("build me an") -> RouteAction.BuildBom(text)
            lower in conversational || lower.endsWith("?") -> RouteAction.GeneralChat(text)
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
                val explicit = buildList {
                    if (lower.contains("taobao")) add(Marketplace.TAOBAO)
                    if (lower.contains("amazon")) add(Marketplace.AMAZON)
                    if (lower.contains("flipkart")) add(Marketplace.FLIPKART)
                    if (lower.contains("pinduoduo") || lower.contains("pdd")) add(Marketplace.PINDUODUO)
                }.takeIf { it.isNotEmpty() }

                val cleaned = text
                    .replace(Regex("(?i)^(find|search|buy|get|show|i want|need)\\s+(me\\s+)?(a\\s+|an\\s+)?"), "")
                    .replace(budgetRegex, "")
                    .replace(Regex("(?i)\\b(in|on|from|lo|and)?\\s*(only)?\\s*(taobao|amazon|flipkart|pinduoduo|pdd|chudu|kavali)\\b"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim { it.isWhitespace() || it == '.' || it == ',' || it == '?' || it == '!' }
                if (cleaned.length >= 2) RouteAction.StartAutonomousScan(cleaned, maxHkd, explicit) else RouteAction.GeneralChat(text)
            }
        }
    }
}
