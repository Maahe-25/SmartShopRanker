package com.smartshop.ranker.extraction

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate

data class TextBlock(val text: String, val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

object ProductParser {
    private val captchaTriggers = listOf("安全验证", "滑动验证", "拖动滑块", "请按住滑块", "操作异常", "baxia", "verify you are human", "captcha", "robot check", "立即登录", "短信验证码登录")
    private val selfNoise = listOf("tell me what to find", "smartshop", "final pick", "why this one?", "export csv", "scanning taobao")
    private val promoNoiseRegex = Regex("(?i)\\b(YEAR END SALE|TMALL|FREE SHIPPING|FLASH SALE|SUPER DEAL|SPONSORED|AD)\\b|天猫|包邮|广告|热卖|限时")
    private val priceRegex = Regex("(HK\\$|RMB|[¥￥₹$])\\s*(\\d{1,6}(?:,\\d{3})*(?:\\.\\d{1,2})?)")
    private val salesCnRegex = Regex("(?:已售|月销|付款人数|售出)?\\s*(\\d+(?:\\.\\d+)?)\\s*(万|萬|千)?\\+?\\s*(?:人付款|人收货|件|笔)")
    private val salesCnPrefixRegex = Regex("(?:已售|月销)\\s*(\\d+(?:\\.\\d+)?)\\s*(万|萬|千)?\\+?")
    private val salesEnRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*([KkMm])?\\+?\\s*(?:bought|sold|orders)", RegexOption.IGNORE_CASE)
    private val ratingScoreRegex = Regex("(?<!\\d)([34]\\.\\d|5\\.0)\\s*(?:分|星|★|out of 5|/\\s*5)", RegexOption.IGNORE_CASE)
    private val reviewCountRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*(万|萬|[Kk])?\\+?\\s*(?:条评价|条评论|评价|ratings|reviews)", RegexOption.IGNORE_CASE)
    private val taobaoItemIdRegex = Regex("(?:[?&]id=|item\\.htm\\?id=)(\\d{8,16})")
    private val urlRegex = Regex("https?://[^\\s\\u4e00-\\u9fa5]+")

    fun isSelfScreenText(lines: List<String>): Boolean {
        val joined = lines.joinToString(" ").lowercase()
        return selfNoise.any { joined.contains(it) }
    }

    fun detectCaptchaOrLogin(lines: List<String>): String? {
        val joined = lines.joinToString(" ").lowercase()
        return captchaTriggers.firstOrNull { joined.contains(it.lowercase()) }
    }

    fun inferCategory(query: String): String {
        val q = query.lowercase()
        return when {
            q.contains("jacket") || q.contains("coat") || q.contains("冲锋衣") || q.contains("外套") -> "apparel/outerwear"
            q.contains("esp32") || q.contains("arduino") || q.contains("stm32") || q.contains("sensor") -> "electronics/mcu"
            q.contains("earbud") || q.contains("headphone") || q.contains("耳机") -> "audio/earbuds"
            q.contains("shoe") || q.contains("sneaker") || q.contains("boot") || q.contains("鞋") -> "apparel/footwear"
            else -> "general"
        }
    }

    fun cleanTitle(rawTitle: String): String = rawTitle.replace(promoNoiseRegex, " ").replace(Regex("\\s+"), " ").trim().take(120)

    fun parseSharedText(rawText: String, defaultKeyword: String): ProductCandidate? {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return null
        val mp = when {
            cleaned.contains("taobao", true) || cleaned.contains("tmall", true) || cleaned.contains("tb.cn", true) -> Marketplace.TAOBAO
            cleaned.contains("flipkart", true) -> Marketplace.FLIPKART
            cleaned.contains("amazon", true) -> Marketplace.AMAZON
            else -> Marketplace.TAOBAO
        }
        val (currency, price) = parsePrice(cleaned) ?: return null
        val title = extractBestTitle(cleaned.lines()) ?: cleanTitle(cleaned.take(80))
        return ProductCandidate(
            keyword = defaultKeyword.ifBlank { "Shared" },
            category = inferCategory(defaultKeyword),
            marketplace = mp,
            title = title,
            currencySymbol = currency,
            totalPrice = price,
            landedCostHkd = estimateLandedHkd(currency, price),
            rating = parseRating(cleaned),
            salesVolume = parseSales(cleaned),
            reviewCount = parseReviewCount(cleaned),
            productUrl = urlRegex.find(cleaned)?.value,
            itemId = taobaoItemIdRegex.find(cleaned)?.groupValues?.getOrNull(1)
        )
    }

    fun parseScreenBlocks(blocks: List<TextBlock>, marketplace: Marketplace, keyword: String): List<ProductCandidate> {
        if (blocks.isEmpty() || isSelfScreenText(blocks.map { it.text })) return emptyList()
        val sorted = blocks.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() }
            .sortedWith(compareBy<TextBlock>({ it.top / 60 }, { it.left }))
        val results = mutableListOf<ProductCandidate>()
        var current = mutableListOf<String>()
        var seenPrice = false
        for (b in sorted) {
            val isPrice = priceRegex.containsMatchIn(b.text)
            if (isPrice && seenPrice && current.size >= 2) {
                parseSingleCard(current, marketplace, keyword)?.let { results += it }
                current = mutableListOf(); seenPrice = false
            }
            current += b.text
            if (isPrice) seenPrice = true
        }
        if (current.isNotEmpty()) parseSingleCard(current, marketplace, keyword)?.let { results += it }
        return results.distinctBy { it.itemId ?: "${it.title.take(32)}_${it.totalPrice}" }
    }

    internal fun parseSingleCard(lines: List<String>, marketplace: Marketplace, keyword: String): ProductCandidate? {
        if (isSelfScreenText(lines)) return null
        val joined = lines.joinToString("\n")
        val (currency, price) = parsePrice(joined) ?: return null
        if (price <= 0.0) return null
        val title = extractBestTitle(lines) ?: return null
        return ProductCandidate(
            keyword = keyword,
            category = inferCategory(keyword),
            marketplace = marketplace,
            title = title,
            currencySymbol = currency.ifBlank { marketplace.defaultCurrency },
            totalPrice = price,
            landedCostHkd = estimateLandedHkd(currency, price),
            rating = parseRating(joined),
            salesVolume = parseSales(joined),
            reviewCount = parseReviewCount(joined),
            productUrl = urlRegex.find(joined)?.value,
            itemId = taobaoItemIdRegex.find(joined)?.groupValues?.getOrNull(1)
        )
    }

    fun estimateLandedHkd(currency: String, price: Double): Double = when {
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
        (salesCnPrefixRegex.find(text) ?: salesCnRegex.find(text))?.let { m ->
            val base = m.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m.groupValues[2]) { "万", "萬" -> 10_000.0; "千" -> 1_000.0; else -> 1.0 }
            return (base * mult).toInt()
        }
        salesEnRegex.find(text)?.let { m ->
            val base = m.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m.groupValues[2].uppercase()) { "K" -> 1_000.0; "M" -> 1_000_000.0; else -> 1.0 }
            return (base * mult).toInt()
        }
        return null
    }

    fun parseRating(text: String): Double? = ratingScoreRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it in 0.0..5.0 }

    fun parseReviewCount(text: String): Int? {
        val m = reviewCountRegex.find(text) ?: return null
        val base = m.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2].uppercase()) { "万", "萬" -> 10_000.0; "K" -> 1_000.0; else -> 1.0 }
        return (base * mult).toInt()
    }

    private fun extractBestTitle(lines: List<String>): String? = lines.asSequence()
        .map { cleanTitle(it) }
        .filter { it.length >= 6 && !priceRegex.matches(it) && !salesCnRegex.matches(it) && !salesEnRegex.matches(it) && !it.startsWith("http", true) }
        .maxByOrNull { it.length }
        ?.take(120)
}
