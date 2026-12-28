package com.smartshop.ranker.router

import com.smartshop.ranker.domain.Marketplace

sealed class RouteAction {
    object ExportCsv : RouteAction()
    object CompareTop3 : RouteAction()
    object ShowCheapest : RouteAction()
    object ShowFiltered : RouteAction()
    object StopScan : RouteAction()
    data class StartScan(
        val query: String,
        val maxHkd: Double?,
        val explicitMarketplaces: List<Marketplace>? = null,
        val rawBudgetText: String? = null
    ) : RouteAction()
    data class GeneralChat(val raw: String) : RouteAction()
}

object RuleRouter {
    private val budgetRegex = Regex("(?i)(?:under|below|max|<=|<|lopu|లోపు)\\s*(?:hk\\$|hkd|rs\\.?|inr|₹|usd|\\$)?\\s*(\\d{1,6}(?:\\.\\d{1,2})?)\\s*(?:rupees|rs|inr|₹|hkd|hk\\$|dollars|usd)?")
    private val conversational = setOf("hi", "hello", "hey", "ok", "okay", "sure", "yes", "avunu", "అవును", "no", "thanks", "cool", "nice", "good")

    fun route(input: String): RouteAction {
        val text = input.trim()
        val lower = text.lowercase()
        if (lower.isEmpty()) return RouteAction.GeneralChat(text)

        return when {
            lower == "csv" || lower.contains("export csv") -> RouteAction.ExportCsv
            lower.contains("compare") -> RouteAction.CompareTop3
            lower.contains("cheapest") -> RouteAction.ShowCheapest
            lower.contains("filtered") || lower.contains("scam") || lower.contains("bait") -> RouteAction.ShowFiltered
            lower == "stop" || lower == "cancel" -> RouteAction.StopScan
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
                }.takeIf { it.isNotEmpty() }

                val cleaned = text
                    .replace(Regex("(?i)^(find|search|scan|buy|get|show|i want|need)\\s+(me\\s+)?(a\\s+|an\\s+)?"), "")
                    .replace(budgetRegex, "")
                    .replace(Regex("(?i)\\b(in|on|from|lo)?\\s*(only)?\\s*(taobao|amazon|flipkart|chudu|kavali)\\b"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()

                if (cleaned.length >= 2) RouteAction.StartScan(cleaned, maxHkd, explicit, m?.value?.trim())
                else RouteAction.GeneralChat(text)
            }
        }
    }
}
