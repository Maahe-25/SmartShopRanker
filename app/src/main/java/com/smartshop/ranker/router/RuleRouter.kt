package com.smartshop.ranker.router

import com.smartshop.ranker.domain.Marketplace

sealed class RouteAction {
    object ExportCsv : RouteAction()
    data class OpenPick(val rank: Int) : RouteAction()
    object CompareTop3 : RouteAction()
    object ShowCheapest : RouteAction()
    object ShowFiltered : RouteAction()
    data class WhyNot(val rank: Int) : RouteAction()
    data class AskSeller(val rank: Int) : RouteAction()
    object StopScan : RouteAction()
    data class WatchItem(val rank: Int) : RouteAction()
    data class StartScan(
        val query: String,
        val maxHkd: Double?,
        val explicitMarketplaces: List<Marketplace>? = null
    ) : RouteAction()
    data class GeneralChat(val raw: String) : RouteAction()
}

object RuleRouter {
    private val openRegex = Regex("(?i)open\\s*#?([1-9])")
    private val whyRegex = Regex("(?i)why\\s*(?:not)?\\s*#?([1-9])")
    private val watchRegex = Regex("(?i)watch\\s*(?:this|#?([1-9]))?")
    private val budgetRegex = Regex("(?i)(?:under|below|max|<=|<)\\s*(?:hk\\$|hkd|\\$)?\\s*(\\d{1,5}(?:\\.\\d{1,2})?)")

    private val conversationalReplies = setOf(
        "hi", "hello", "hey", "ok", "okay", "sure", "yes", "yeah", "yep",
        "no", "nope", "thanks", "thank you", "cool", "nice", "good", "great", "what", "how"
    )

    fun route(input: String): RouteAction {
        val text = input.trim()
        val lower = text.lowercase()

        if (lower.isEmpty()) return RouteAction.GeneralChat(text)

        return when {
            lower == "csv" || lower.contains("export csv") || lower.contains("save csv") -> RouteAction.ExportCsv
            lower.contains("compare") -> RouteAction.CompareTop3
            lower.contains("cheapest") || lower.contains("lowest price") -> RouteAction.ShowCheapest
            lower.contains("filtered") || lower.contains("rejected") || lower.contains("scam") || lower.contains("bait") -> RouteAction.ShowFiltered
            lower == "stop" || lower == "cancel" || lower.contains("stop scan") -> RouteAction.StopScan
            lower.contains("ask seller") -> RouteAction.AskSeller(1)
            openRegex.containsMatchIn(lower) -> RouteAction.OpenPick(openRegex.find(lower)!!.groupValues[1].toIntOrNull() ?: 1)
            whyRegex.containsMatchIn(lower) -> RouteAction.WhyNot(whyRegex.find(lower)!!.groupValues[1].toIntOrNull() ?: 1)
            watchRegex.containsMatchIn(lower) -> RouteAction.WatchItem(watchRegex.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1)
            lower in conversationalReplies || lower.endsWith("?") -> RouteAction.GeneralChat(text)
            else -> {
                val maxHkd = budgetRegex.find(lower)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                val explicit = buildList {
                    if (lower.contains("taobao")) add(Marketplace.TAOBAO)
                    if (lower.contains("amazon")) add(Marketplace.AMAZON)
                    if (lower.contains("flipkart")) add(Marketplace.FLIPKART)
                }.takeIf { it.isNotEmpty() }

                val cleaned = text
                    .replace(Regex("(?i)^(find|search|scan|buy|get|show|i want|need)\\s+(me\\s+)?(a\\s+|an\\s+)?"), "")
                    .replace(budgetRegex, "")
                    .replace(Regex("(?i)\\b(in|on|from)?\\s*(only)?\\s*(taobao|amazon|flipkart)\\b"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()

                if (cleaned.length >= 2) {
                    RouteAction.StartScan(cleaned, maxHkd, explicit)
                } else {
                    RouteAction.GeneralChat(text)
                }
            }
        }
    }
}
