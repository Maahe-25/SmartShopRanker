package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.RiskTier

data class ScamRule(
    val id: String,
    val reasonLabel: String,
    val regex: Regex,
    val riskPoints: Int,
    val hardBlock: Boolean = false
)

object ScamRules {
    val rules: List<ScamRule> = listOf(
        ScamRule(
            id = "decoy_sample",
            reasonLabel = "Decoy SKU (sample / deposit / price-diff)",
            regex = Regex("样品|定金|订金|补差价|专拍|邮费链接|1元拍|测试链接|非卖品|sample only|deposit only", RegexOption.IGNORE_CASE),
            riskPoints = 55,
            hardBlock = true
        ),
        ScamRule(
            id = "counterfeit_kw",
            reasonLabel = "Counterfeit / replica keyword",
            regex = Regex("高仿|原单|A货|精仿|复刻|1:1|尾单|同款平替|first copy|replica|aaa quality", RegexOption.IGNORE_CASE),
            riskPoints = 60,
            hardBlock = true
        ),
        ScamRule(
            id = "off_platform",
            reasonLabel = "Off-platform contact (WeChat/WhatsApp)",
            regex = Regex("加微信|加V|微信号|私聊下单|走线下|whatsapp|telegram", RegexOption.IGNORE_CASE),
            riskPoints = 70,
            hardBlock = true
        ),
        ScamRule(
            id = "hk_shipping_excl",
            reasonLabel = "Excluded / extra shipping to HK",
            regex = Regex("不发香港|港澳台不包邮|偏远地区不包邮|香港需补运费|不发港澳台"),
            riskPoints = 25
        ),
        ScamRule(
            id = "no_returns",
            reasonLabel = "No returns / non-returnable",
            regex = Regex("不支持7天无理由|不支持退换|售出不退|non-returnable|no returns", RegexOption.IGNORE_CASE),
            riskPoints = 20
        ),
        ScamRule(
            id = "defect_signal",
            reasonLabel = "Defect / sizing risk",
            regex = Regex("漏水|假货|尺码偏小|发货慢|掉色|太薄|overheat|thin fabric|wrong size", RegexOption.IGNORE_CASE),
            riskPoints = 10
        )
    )

    fun evaluate(
        titleAndText: String,
        landedHkd: Double,
        medianHkd: Double,
        salesVolume: Int?,
        sellerRating: Double?
    ): Triple<RiskTier, Int, List<String>> {
        var score = 0
        val hits = mutableListOf<String>()
        var blocked = false

        for (r in rules) {
            if (r.regex.containsMatchIn(titleAndText)) {
                score += r.riskPoints
                hits += r.reasonLabel
                if (r.hardBlock) blocked = true
            }
        }
        if (medianHkd > 0 && landedHkd < medianHkd * 0.40) {
            score += 45
            hits += "Bait price (< 40% median)"
        }
        if (salesVolume == null || salesVolume < 10) {
            score += 20
            hits += "Low or missing sales"
        }
        if (sellerRating != null && sellerRating < 4.3) {
            score += 20
            hits += "Low seller rating (< 4.3★)"
        }

        val clamped = score.coerceIn(0, 100)
        val tier = when {
            blocked || clamped >= 70 -> RiskTier.BLOCK
            clamped >= 50 -> RiskTier.HIGH
            clamped >= 25 -> RiskTier.MED
            else -> RiskTier.LOW
        }
        return Triple(tier, clamped, hits.distinct())
    }
}
