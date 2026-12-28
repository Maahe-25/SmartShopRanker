package com.smartshop.ranker.extraction

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate

data class TextBlock(val text: String, val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

object ProductParser {
    private val selfNoise = listOf(
        "smartshop", "autonomous co-pilot", "top 100", "get brain", "command center",
        "assistant hub", "store chat wishlist", "add to cart", "free shipping to hk",
        "direct shipping to hong kong", "easy return", "invite friends", "you may also like",
        "best match", "top sales"
    )
    private val captchaTriggers = listOf("安全验证", "滑动验证", "拖动滑块", "verify you are human", "captcha", "robot check")
    private val promoNoiseRegex = Regex("(?i)\\b(YEAR END SALE|TMALL|FREE SHIPPING|FLASH SALE|SUPER DEAL|SPONSORED|AD)\\b|天猫|包邮|广告|热卖|限时")
    private val priceRegex = Regex("(HK\\$|RMB|[¥￥₹$])\\s*(\\d{1,6}(?:,\\d{3})*(?:\\.\\d{1,2})?)")
    private val salesCnRegex = Regex("(?:已售|月销|拼|售出)?\\s*(\\d+(?:\\.\\d+)?)\\s*(万|萬|千)?\\+?\\s*(?:人付款|人收货|件|笔|单)")
    private val salesEnRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*([KkMm])?\\+?\\s*(?:bought|sold|orders)", RegexOption.IGNORE_CASE)
    private val ratingRegex = Regex("(?<!\\d)([34]\\.\\d|5\\.0)\\s*(?:分|星|★|out of 5|/\\s*5)", RegexOption.IGNORE_CASE)
    private val taobaoItemIdRegex = Regex("(?:[?&]id=|item\\.htm\\?id=)(\\d{8,16})")
    private val urlRegex = Regex("https?://[^\\s\\u4e00-\\u9fa5]+")

    fun isSelfScreenText(lines: List<String>): Boolean =
        lines.joinToString(" ").lowercase().let { j -> selfNoise.any { j.contains(it) } }

    fun detectCaptchaOrLogin(lines: List<String>): String? =
        lines.joinToString(" ").lowercase().let { j -> captchaTriggers.firstOrNull { j.contains(it.lowercase()) } }

    fun cleanTitle(raw: String): String =
        raw.replace(promoNoiseRegex, " ").replace(Regex("\\s+"), " ").trim().take(120)

    fun parseScreenBlocks(blocks: List<TextBlock>, marketplace: Marketplace, keyword: String): List<ProductCandidate> {
        if (blocks.isEmpty() || isSelfScreenText(blocks.map { it.text })) return emptyList()
        val sorted = blocks.map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() }
            .sortedWith(compareBy<TextBlock>({ it.top / 70 }, { it.left }))

        val results = mutableListOf<ProductCandidate>()
        var current = mutableListOf<String>()
        var seenPrice = false
        for (b in sorted) {
            val isPrice = priceRegex.containsMatchIn(b.text)
            if (isPrice && seenPrice && current.size >= 2) {
                parseSingleCard(current, marketplace, keyword)?.let { results += it }
                current = mutableListOf()
                seenPrice = false
            }
            current += b.text
            if (isPrice) seenPrice = true
        }
        if (current.isNotEmpty()) parseSingleCard(current, marketplace, keyword)?.let { results += it }
        return results.distinctBy { it.itemId ?: "${it.title.take(28)}_${it.totalPrice}" }
    }

    internal fun parseSingleCard(lines: List<String>, marketplace: Marketplace, keyword: String): ProductCandidate? {
        if (isSelfScreenText(lines)) return null
        val joined = lines.joinToString("\n")
        val (currency, price) = parsePrice(joined) ?: return null
        if (price <= 0.0) return null

        // Isolate title by stripping prices, sales counts, and rating badges BEFORE length checks
        val title = lines.asSequence()
            .map { line ->
                cleanTitle(line)
                    .replace(priceRegex, " ")
                    .replace(salesEnRegex, " ")
                    .replace(salesCnRegex, " ")
                    .replace(ratingRegex, " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            .filter { it.length >= 6 && !isSelfScreenText(listOf(it)) }
            .filter { Regex("[A-Za-z\\u4e00-\\u9fa5]{4,}").containsMatchIn(it) }
            .maxByOrNull { it.length } ?: return null

        val hkd = estimateHkd(currency, price)
        return ProductCandidate(
            keyword = keyword,
            marketplace = marketplace,
            title = title,
            currencySymbol = currency.ifBlank { marketplace.defaultCurrency },
            totalPrice = price,
            landedCostHkd = hkd,
            effectiveCostHkd = hkd,
            rating = ratingRegex.find(joined)?.groupValues?.getOrNull(1)?.toDoubleOrNull(),
            salesVolume = parseSales(joined),
            productUrl = urlRegex.find(joined)?.value,
            itemId = taobaoItemIdRegex.find(joined)?.groupValues?.getOrNull(1)
        )
    }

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
        val hkd = estimateHkd(currency, price)
        return ProductCandidate(
            keyword = keyword,
            marketplace = mp,
            title = title.take(120),
            currencySymbol = currency,
            totalPrice = price,
            landedCostHkd = hkd,
            effectiveCostHkd = hkd,
            rating = ratingRegex.find(cleaned)?.groupValues?.getOrNull(1)?.toDoubleOrNull(),
            salesVolume = parseSales(cleaned),
            productUrl = urlRegex.find(cleaned)?.value,
            itemId = taobaoItemIdRegex.find(cleaned)?.groupValues?.getOrNull(1)
        )
    }

    fun estimateHkd(currency: String, price: Double): Double = when {
        currency.contains("HK", true) -> price
        currency.contains("¥") || currency.contains("￥") || currency.contains("RMB", true) -> price * 1.09
        currency.contains("₹") -> price * 0.093
        currency == "$" -> price * 7.78
        else -> price
    }

    fun parsePrice(text: String): Pair<String, Double>? {
        val m = priceRegex.find(text) ?: return null
        return m.groupValues[1] to (m.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null)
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
