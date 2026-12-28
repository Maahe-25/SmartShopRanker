package com.smartshop.ranker.extraction

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate

object ProductParser {
    private val priceRegex = Regex("(HK\\$|RMB|[¥￥₹$])\\s*(\\d{1,6}(?:,\\d{3})*(?:\\.\\d{1,2})?)")
    private val salesCnRegex = Regex("(?:已售|月销|拼|售出)?\\s*(\\d+(?:\\.\\d+)?)\\s*(万|萬|千)?\\+?\\s*(?:人付款|件|笔|单)")
    private val salesEnRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*([KkMm])?\\+?\\s*(?:bought|sold|orders)", RegexOption.IGNORE_CASE)
    private val ratingRegex = Regex("(?<!\\d)([34]\\.\\d|5\\.0)\\s*(?:分|星|★|out of 5|/\\s*5)", RegexOption.IGNORE_CASE)
    private val urlRegex = Regex("https?://[^\\s\\u4e00-\\u9fa5]+")

    fun parseSharedText(rawText: String, keyword: String = "Shared", fallbackMarketplace: Marketplace = Marketplace.TAOBAO): ProductCandidate? {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return null
        val mp = when {
            cleaned.contains("pinduoduo", true) || cleaned.contains("yangkeduo", true) || cleaned.contains("拼多多") -> Marketplace.PINDUODUO
            cleaned.contains("taobao", true) || cleaned.contains("tmall", true) || cleaned.contains("tb.cn", true) || cleaned.contains("淘宝") -> Marketplace.TAOBAO
            cleaned.contains("flipkart", true) -> Marketplace.FLIPKART
            cleaned.contains("amazon", true) || cleaned.contains("amzn", true) -> Marketplace.AMAZON
            else -> fallbackMarketplace
        }
        val m = priceRegex.find(cleaned)
        val currency = m?.groupValues?.getOrNull(1) ?: mp.defaultCurrency
        val price = m?.groupValues?.getOrNull(2)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
        val title = cleaned.lines().map { it.trim() }.filter { it.length >= 6 && !it.startsWith("http", true) }.maxByOrNull { it.length } ?: cleaned.take(80)
        return ProductCandidate(
            keyword = keyword,
            marketplace = mp,
            title = title.take(120),
            currencySymbol = currency,
            totalPrice = price,
            landedCostHkd = estimateHkd(currency, price),
            effectiveCostHkd = estimateHkd(currency, price),
            rating = ratingRegex.find(cleaned)?.groupValues?.getOrNull(1)?.toDoubleOrNull(),
            salesVolume = parseSales(cleaned),
            productUrl = urlRegex.find(cleaned)?.value
        )
    }

    fun estimateHkd(currency: String, price: Double): Double = when {
        currency.contains("HK", true) -> price
        currency.contains("¥") || currency.contains("￥") || currency.contains("RMB", true) -> price * 1.09
        currency.contains("₹") -> price * 0.093
        currency == "$" -> price * 7.78
        else -> price
    }

    fun parseSales(text: String): Int? {
        salesCnRegex.find(text)?.let { m ->
            val b = m.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m.groupValues[2]) { "万", "萬" -> 10_000.0; "千" -> 1_000.0; else -> 1.0 }
            return (b * mult).toInt()
        }
        salesEnRegex.find(text)?.let { m ->
            val b = m.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m.groupValues[2].uppercase()) { "K" -> 1_000.0; "M" -> 1_000_000.0; else -> 1.0 }
            return (b * mult).toInt()
        }
        return null
    }
}
