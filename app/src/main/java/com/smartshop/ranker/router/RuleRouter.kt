package com.smartshop.ranker.router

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
    data class StartScan(val query: String, val maxHkd: Double?) : RouteAction()
    data class GeneralChat(val raw: String) : RouteAction()
}

object RuleRouter {
    private val openRegex = Regex("(?i)open\\s*#?([1-9])")
    private val whyRegex = Regex("(?i)why\\s*(?:not)?\\s*#?([1-9])")
    private val watchRegex = Regex("(?i)watch\\s*(?:this|#?([1-9]))?")
    private val budgetRegex = Regex("(?i)(?:under|below|max|<=)\\s*(?:hk\\$|hkd|\\$)?\\s*(\\d{1,5}(?:\\.\\d{1,2})?)")

    fun route(input: String): RouteAction {
        val text = input.trim()
        val lower = text.lowercase()

        return when {
            lower.contains("export csv") || lower == "csv" -> RouteAction.ExportCsv
            lower.contains("compare") -> RouteAction.CompareTop3
            lower.contains("cheapest") || lower.contains("lowest price") -> RouteAction.ShowCheapest
            lower.contains("filtered") || lower.contains("rejected") || lower.contains("bait") -> RouteAction.ShowFiltered
            lower == "stop" || lower == "cancel" || lower.contains("stop scan") -> RouteAction.StopScan
            lower.contains("ask seller") -> RouteAction.AskSeller(1)
            openRegex.containsMatchIn(lower) -> {
                val rank = openRegex.find(lower)!!.groupValues[1].toIntOrNull() ?: 1
                RouteAction.OpenPick(rank)
            }
            whyRegex.containsMatchIn(lower) -> {
                val rank = whyRegex.find(lower)!!.groupValues[1].toIntOrNull() ?: 1
                RouteAction.WhyNot(rank)
            }
            watchRegex.containsMatchIn(lower) -> {
                val rank = watchRegex.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
                RouteAction.WatchItem(rank)
            }
            lower.startsWith("find ") || lower.startsWith("search ") || lower.startsWith("scan ") -> {
                val maxHkd = budgetRegex.find(lower)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                val cleaned = text.replace(Regex("(?i)^(find|search|scan)\\s+(me\\s+)?"), "")
                    .replace(budgetRegex, "")
                    .replace(Regex("(?i)\\bon\\s+(taobao|amazon|flipkart)\\b"), "")
                    .trim()
                RouteAction.StartScan(cleaned.ifBlank { text }, maxHkd)
            }
            else -> RouteAction.GeneralChat(text)
        }
    }
}
