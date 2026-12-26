package com.smartshop.ranker.extraction

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate

data class TextBlock(
    val text: String,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
)

object ProductParser {

    private val captchaTriggers = listOf(
        "安全验证", "滑动验证", "拖动滑块", "请按住滑块", "操作异常",
        "baxia", "verify you are human", "enter the characters",
        "captcha", "robot check", "立即登录", "短信验证码登录"
    )

    private val promoNoiseRegex = Regex(
        """(?i)\b(YEAR END SALE|TMALL|FREE SHIPPING|FLASH SALE|SUPER DEAL|SPONSORED|AD)\b|天猫|包邮|广告|热卖|限时"""
    )

    private val priceRegex = Regex("""(HK\$|RMB|[¥￥₹$])\s*(\d{1,6}(?:,\d{3})*(?:\.\d{1,2})?)""")
    private val salesCnRegex = Regex("""(?:已售|月销|付款人数|售出)?\s*(\d+(?:\.\d+)?)\s*(万|萬|千)?\+?\s*(?:人付款|人收货|件|笔)""")
    private val salesCnPrefixRegex = Regex("""(?:已售|月销)\s*(\d+(?:\.\d+)?)\s*(万|萬|千)?\+?""")
    private val salesEnRegex = Regex("""(\d+(?:\.\d+)?)\s*([KkMm])?\+?\s*(?:bought|sold|orders)""", RegexOption.IGNORE_CASE)

    private val ratingScoreRegex = Regex("""(?<!\d)([34]\.\d|5\.0)\s*(?:分|星|★|out of 5|/\s*5)""", RegexOption.IGNORE_CASE)
    private val ratingPercentRegex = Regex("""(?:好评率?|positive)\s*(\d{2,3}(?:\.\d+)?)\s*%""", RegexOption.IGNORE_CASE)
    private val reviewCountRegex = Regex("""(\d+(?:\.\d+)?)\s*(万|萬|[Kk])?\+?\s*(?:条评价|条评论|评价|ratings|reviews)""", RegexOption.IGNORE_CASE)
    private val dsrRegex = Regex("""(?:店铺评分|综合体验|宝贝描述|卖家服务|物流服务|DSR)[^\d]{0,6}([34]\.\d|5\.0)""", RegexOption.IGNORE_CASE)
    private val shipHoursRegex = Regex("""(\d{1,3})\s*(?:小时内?发货|h内?发货|hours?\s*dispatch)""", RegexOption.IGNORE_CASE)
    private val shipDaysRegex = Regex("""(\d{1,2})\s*(?:天内?发货|days?\s*(?:delivery|dispatch))""", RegexOption.IGNORE_CASE)
    private val taobaoItemIdRegex = Regex("""(?:[?&]id=|item\.htm\?id=)(\d{8,16})""")
    private val urlRegex = Regex("""https?://[^\s\u4e00-\u9fa5]+""")

    fun detectCaptchaOrLogin(lines: List<String>): String? {
        val joined = lines.joinToString(" ").lowercase()
        return captchaTriggers.firstOrNull { joined.contains(it.lowercase()) }
    }

    fun cleanTitle(rawTitle: String): String {
        return rawTitle
            .replace(promoNoiseRegex, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(120)
    }

    fun parseScreenBlocks(
        blocks: List<TextBlock>,
        marketplace: Marketplace,
        keyword: String
    ): List<ProductCandidate> {
        if (blocks.isEmpty()) return emptyList()

        val cleaned = blocks
            .map { it.copy(text = it.text.trim()) }
            .filter { it.text.isNotEmpty() }
            .sortedWith(compareBy<TextBlock>({ it.top / 60 }, { it.left }))

        val clusters = clusterIntoCards(cleaned)
        val results = mutableListOf<ProductCandidate>()

        for (cluster in clusters) {
            val candidate = parseSingleCard(cluster.map { it.text }, marketplace, keyword)
            if (candidate != null) {
                results += candidate
            }
        }

        if (results.isEmpty()) {
            parseSingleCard(cleaned.map { it.text }, marketplace, keyword)?.let { results += it }
        }

        return results.distinctBy { "${it.title.take(32)}_${it.totalPrice}" }
    }

    private fun clusterIntoCards(sorted: List<TextBlock>): List<List<TextBlock>> {
        val hasCoordinates = sorted.any { it.bottom > 0 && it.right > 0 }
        if (!hasCoordinates) {
            return splitByPriceAnchors(sorted)
        }

        val screenMaxRight = sorted.maxOf { it.right }.coerceAtLeast(1)
        val midX = screenMaxRight / 2
        val leftCol = sorted.filter { (it.left + it.right) / 2 < midX }
        val rightCol = sorted.filter { (it.left + it.right) / 2 >= midX }

        val cards = mutableListOf<List<TextBlock>>()
        for (col in listOf(leftCol, rightCol)) {
            if (col.isEmpty()) continue
            var current = mutableListOf<TextBlock>()
            var lastBottom = col.first().bottom
            for (b in col) {
                if (current.isNotEmpty() && (b.top - lastBottom) > 140) {
                    cards += current
                    current = mutableListOf()
                }
                current += b
                lastBottom = maxOf(lastBottom, b.bottom)
            }
            if (current.isNotEmpty()) cards += current
        }
        return cards
    }

    private fun splitByPriceAnchors(blocks: List<TextBlock>): List<List<TextBlock>> {
        val groups = mutableListOf<MutableList<TextBlock>>()
        var current = mutableListOf<TextBlock>()
        var seenPrice = false
        for (b in blocks) {
            val isPrice = priceRegex.containsMatchIn(b.text)
            if (isPrice && seenPrice && current.size >= 2) {
                groups += current
                current = mutableListOf()
                seenPrice = false
            }
            current += b
            if (isPrice) seenPrice = true
        }
        if (current.isNotEmpty()) groups += current
        return groups
    }

    fun parseSingleCard(
        lines: List<String>,
        marketplace: Marketplace,
        keyword: String
    ): ProductCandidate? {
        val joined = lines.joinToString("\n")
        val (currency, price) = parsePrice(joined) ?: return null
        if (price <= 0.0) return null

        val title = extractBestTitle(lines) ?: return null
        val sales = parseSales(joined)
        val rating = parseRating(joined)
        val reviews = parseReviewCount(joined)
        val dsr = parseDsr(joined)
        val shippingHours = parseShippingHours(joined)
        val refund = parseRefundProtection(joined)
        val url = urlRegex.find(joined)?.value
        val itemId = taobaoItemIdRegex.find(joined)?.groupValues?.getOrNull(1)

        return ProductCandidate(
            keyword = keyword,
            marketplace = marketplace,
            title = title,
            currencySymbol = currency.ifBlank { marketplace.defaultCurrency },
            totalPrice = price,
            rating = rating,
            salesVolume = sales,
            reviewCount = reviews,
            sellerDsr = dsr,
            shippingHours = shippingHours,
            refundProtection = refund,
            productUrl = url,
            itemId = itemId
        )
    }

    fun parseSharedText(rawText: String, defaultKeyword: String): ProductCandidate? {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return null

        val marketplace = when {
            cleaned.contains("taobao", ignoreCase = true) ||
                cleaned.contains("tmall", ignoreCase = true) ||
                cleaned.contains("tb.cn", ignoreCase = true) ||
                cleaned.contains("淘口令") -> Marketplace.TAOBAO
            cleaned.contains("flipkart", ignoreCase = true) ||
                cleaned.contains("fkrt", ignoreCase = true) -> Marketplace.FLIPKART
            cleaned.contains("amazon", ignoreCase = true) ||
                cleaned.contains("amzn", ignoreCase = true) -> Marketplace.AMAZON
            else -> Marketplace.TAOBAO
        }

        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val (currency, price) = parsePrice(cleaned) ?: return null
        val title = extractBestTitle(lines) ?: cleanTitle(cleaned.take(60))
        val url = urlRegex.find(cleaned)?.value
        val itemId = taobaoItemIdRegex.find(cleaned)?.groupValues?.getOrNull(1)

        return ProductCandidate(
            keyword = defaultKeyword.ifBlank { "Shared" },
            marketplace = marketplace,
            title = title,
            currencySymbol = currency,
            totalPrice = price,
            rating = parseRating(cleaned),
            salesVolume = parseSales(cleaned),
            reviewCount = parseReviewCount(cleaned),
            sellerDsr = parseDsr(cleaned),
            shippingHours = parseShippingHours(cleaned),
            refundProtection = parseRefundProtection(cleaned),
            productUrl = url,
            itemId = itemId
        )
    }

    fun parsePrice(text: String): Pair<String, Double>? {
        val match = priceRegex.find(text) ?: return null
        val symbol = match.groupValues[1]
        val value = match.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null
        return symbol to value
    }

    fun parseSales(text: String): Int? {
        val m1 = salesCnPrefixRegex.find(text) ?: salesCnRegex.find(text)
        if (m1 != null) {
            val base = m1.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m1.groupValues[2]) {
                "万", "萬" -> 10_000.0
                "千" -> 1_000.0
                else -> 1.0
            }
            return (base * mult).toInt()
        }
        val m2 = salesEnRegex.find(text)
        if (m2 != null) {
            val base = m2.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m2.groupValues[2].uppercase()) {
                "K" -> 1_000.0
                "M" -> 1_000_000.0
                else -> 1.0
            }
            return (base * mult).toInt()
        }
        return null
    }

    fun parseRating(text: String): Double? {
        ratingScoreRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { score ->
            if (score in 0.0..5.0) return score
        }
        ratingPercentRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { pct ->
            if (pct in 0.0..100.0) return pct / 20.0
        }
        return null
    }

    fun parseReviewCount(text: String): Int? {
        val m = reviewCountRegex.find(text) ?: return null
        val base = m.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2].uppercase()) {
            "万", "萬" -> 10_000.0
            "K" -> 1_000.0
            else -> 1.0
        }
        return (base * mult).toInt()
    }

    fun parseDsr(text: String): Double? {
        val value = dsrRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return null
        return value.takeIf { it in 0.0..5.0 }
    }

    fun parseShippingHours(text: String): Double? {
        shipHoursRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { return it }
        shipDaysRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { return it * 24.0 }
        if (text.contains("次日达") || text.contains("Same-day", ignoreCase = true) || text.contains("Tomorrow", ignoreCase = true)) {
            return 24.0
        }
        return null
    }

    fun parseRefundProtection(text: String): Double? {
        val hasSevenDay = text.contains("7天无理由") || text.contains("七天无理由") ||
            text.contains("7天退") || text.contains("Free Returns", ignoreCase = true) ||
            text.contains("7 Days Return", ignoreCase = true)
        val hasInsurance = text.contains("运费险") || text.contains("退货包运费") ||
            text.contains("Free Return Shipping", ignoreCase = true)

        return when {
            hasSevenDay && hasInsurance -> 1.0
            hasSevenDay || hasInsurance -> 0.5
            text.contains("不支持7天无理由") || text.contains("Non-returnable", ignoreCase = true) -> 0.0
            else -> null
        }
    }

    private fun extractBestTitle(lines: List<String>): String? {
        return lines
            .asSequence()
            .map { cleanTitle(it) }
            .filter { line ->
                line.length >= 6 &&
                    !priceRegex.matches(line) &&
                    !salesCnRegex.matches(line) &&
                    !salesEnRegex.matches(line) &&
                    !line.startsWith("http", ignoreCase = true) &&
                    !line.contains("人付款") &&
                    !line.contains("已售") &&
                    !line.contains("Buy 2 get", ignoreCase = true)
            }
            .maxByOrNull { it.length }
            ?.take(120)
    }
}
