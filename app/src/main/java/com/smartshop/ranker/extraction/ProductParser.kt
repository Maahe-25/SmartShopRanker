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
        val title = lines.asSequence().map { cleanTitle(it) }
            .filter { it.length >= 6 && !priceRegex.matches(it) && !salesEnRegex.matches(it) && !salesCnRegex.matches(it) && !isSelfScreenText(listOf(it)) }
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
```[cite: 95]

### 2. `app/src/main/java/com/smartshop/ranker/router/RuleRouter.kt`

```kotlin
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
            lower == "vault" || lower == "receipts" -> RouteAction.OpenFolder(AppFolder.VAULT)
            lower == "alerts" -> RouteAction.OpenFolder(AppFolder.ALERTS)
            lower == "top 100" || lower == "pool" -> RouteAction.OpenFolder(AppFolder.TOP_100)
            lower.contains("design a drone") || lower.contains("bom") || lower.contains("project parts") -> RouteAction.BuildBom(text)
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
                    .replace(Regex("(?i)^(find|search|buy|get|show|i want|need)\\s+(me\\s+)?(a\\s+|an\\s+)?"), "")
                    .replace(budgetRegex, "")
                    .replace(Regex("(?i)\\b(fast delivery|low cost|cheapest|safest|best rated|urgent|express|in|on|from|lo|and|only|taobao|amazon|flipkart|pinduoduo|pdd|chudu|kavali)\\b"), "")
                    .replace(Regex("\\s+"), " ")
                    .trim { it.isWhitespace() || it == '.' || it == ',' || it == '?' || it == '!' }
                if (cleaned.length >= 2) RouteAction.StartAutonomousScan(cleaned, maxHkd, explicit, detectedPriority) else RouteAction.GeneralChat(text)
            }
        }
    }
}
```[cite: 94]

Replace both files, commit, and push to **`main`** to run the **SmartShop AI v9.0** build.
