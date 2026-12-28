package com.smartshop.ranker.intelligence

import com.smartshop.ranker.domain.RiskTier

data class ScamRule(val label: String, val regex: Regex, val riskPoints: Int, val hardBlock: Boolean = false)

object ScamRules {
    val rules = listOf(
        ScamRule("Decoy SKU (sample/deposit)", Regex("样品|定金|订金|补差价|专拍|邮费链接|1元拍|sample only|deposit only", RegexOption.IGNORE_CASE), 55, true),
        ScamRule("Counterfeit/replica", Regex("高仿|原单|A货|精仿|复刻|1:1|first copy|replica|aaa quality", RegexOption.IGNORE_CASE), 60, true),
        ScamRule("Off-platform scam", Regex("加微信|加V|微信号|私聊下单|whatsapp|telegram", RegexOption.IGNORE_CASE), 70, true),
        ScamRule("Accessory/SKU trap", Regex("鞋带|鞋垫|配件|单卖|壳|膜|shoelace only|insole only|case only", RegexOption.IGNORE_CASE), 45, false),
        ScamRule("Excluded HK shipping", Regex("不发香港|港澳台不包邮|香港需补运费|不发港澳台"), 25),
        ScamRule("No returns", Regex("不支持7天无理由|不支持退换|售出不退|non-returnable|no returns", RegexOption.IGNORE_CASE), 20),
        ScamRule("Sizing/defect risk", Regex("漏水|假货|尺码偏小|掉色|太薄|overheat|thin fabric|wrong size", RegexOption.IGNORE_CASE), 10)
    )

    fun evaluate(title: String, landedHkd: Double, medianHkd: Double, salesVolume: Int?, rating: Double?): Triple<RiskTier, Int, List<String>> {
        var score = 0
        val hits = mutableListOf<String>()
        var blocked = false
        for (r in rules) {
            if (r.regex.containsMatchIn(title)) {
                score += r.riskPoints; hits += r.label
                if (r.hardBlock) blocked = true
            }
        }
        if (medianHkd > 0 && landedHkd < medianHkd * 0.35) { score += 45; hits += "Bait price (<35% median)" }
        if (salesVolume != null && salesVolume < 10) { score += 15; hits += "Low sales (<10)" }
        if (rating != null && rating < 4.3) { score += 20; hits += "Low rating (<4.3★)" }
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
