package com.smartshop.ranker.extraction

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate

data class TextBlock(val text: String, val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

object ProductParser {
    private val captchaTriggers = listOf("安全验证", "滑动验证", "拖动滑块", "操作异常", "baxia", "verify you are human", "captcha", "robot check", "立即登录")
    private val selfNoise = listOf("smartshop", "final pick", "why this one?", "export csv", "get brain", "accessibility:")
    private val promoNoiseRegex = Regex("(?i)\\b(YEAR END SALE|TMALL|FREE SHIPPING|FLASH SALE|SUPER DEAL|SPONSORED|AD)\\b|天猫|包邮|广告|热卖|限时")
    private val priceRegex = Regex("(HK\\$|RMB|[¥￥₹$])\\s*(\\d{1,6}(?:,\\d{3})*(?:\\.\\d{1,2})?)")
    private val salesCnRegex = Regex("(?:已售|月销|付款人数|售出)?\\s*(\\d+(?:\\.\\d+)?)\\s*(万|萬|千)?\\+?\\s*(?:人付款|人收货|件|笔)")
    private val salesEnRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*([KkMm])?\\+?\\s*(?:bought|sold|orders)", RegexOption.IGNORE_CASE)
    private val ratingScoreRegex = Regex("(?<!\\d)([34]\\.\\d|5\\.0)\\s*(?:分|星|★|out of 5|/\\s*5)", RegexOption.IGNORE_CASE)

    fun isSelfScreenText(lines: List<String>): Boolean = lines.joinToString(" ").lowercase().let { j -> selfNoise.any { j.contains(it) } }
    fun detectCaptchaOrLogin(lines: List<String>): String? = lines.joinToString(" ").lowercase().let { j -> captchaTriggers.firstOrNull { j.contains(it.lowercase()) } }

    fun inferCategory(query: String): String {
        val q = query.lowercase()
        return when {
            q.contains("esp32") || q.contains("arduino") || q.contains("stm32") || q.contains("sensor") || q.contains("module") || q.contains("camera") -> "electronics/mcu"
            q.contains("earbud") || q.contains("headphone") || q.contains("speaker") -> "audio/tech"
            q.contains("jacket") || q.contains("coat") || q.contains("hoodie") || q.contains("冲锋衣") -> "apparel/outerwear"
            else -> "general"
        }
    }

    fun cleanTitle(raw: String): String = raw.replace(promoNoiseRegex, " ").replace(Regex("\\s+"), " ").trim().take(120)

    fun parseScreenBlocks(blocks: List<TextBlock>, marketplace: Marketplace, keyword: String): List<ProductCandidate> {
        if (blocks.isEmpty() || isSelfScreenText(blocks.map { it.text })) return emptyList()
        val sorted = blocks.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() }
            .sortedWith(compareBy<TextBlock>({ it.top / 70 }, { it.left }))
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
        return results.distinctBy { "${it.title.take(28)}_${it.totalPrice}" }
    }

    internal fun parseSingleCard(lines: List<String>, marketplace: Marketplace, keyword: String): ProductCandidate? {
        if (isSelfScreenText(lines)) return null
        val joined = lines.joinToString("\n")
        val (currency, price) = parsePrice(joined) ?: return null
        if (price <= 0.0) return null
        val title = lines.asSequence().map { cleanTitle(it) }
            .filter { it.length >= 6 && !priceRegex.matches(it) && !salesEnRegex.matches(it) && !salesCnRegex.matches(it) }
            .maxByOrNull { it.length } ?: return null
        return ProductCandidate(
            keyword = keyword,
            category = inferCategory(keyword),
            marketplace = marketplace,
            title = title,
            currencySymbol = currency.ifBlank { marketplace.defaultCurrency },
            totalPrice = price,
            landedCostHkd = estimateLandedHkd(currency, price),
            rating = ratingScoreRegex.find(joined)?.groupValues?.getOrNull(1)?.toDoubleOrNull(),
            salesVolume = parseSales(joined)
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
        salesCnRegex.find(text)?.let { m ->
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
}
