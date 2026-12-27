package com.smartshop.ranker.gemini

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.smartshop.ranker.domain.DeviceQueueItem
import com.smartshop.ranker.domain.IntelligenceReport

object GeminiBridge {

    fun buildBatchCsv(grouped: Map<String, List<IntelligenceReport>>): String {
        val header = "Product_Group,Rank,Legitimacy,Score,Title,Currency,Price,Landed_HKD,Sales,Rating,Spec_Match_Pct,Coverage_Pct,Scam_Risk,Dark_Patterns,Verdict,Direct_URL"
        val rows = mutableListOf<String>()
        fun esc(s: String) = "\"${s.replace("\"", "\"\"")}\""
        for ((group, reports) in grouped) {
            reports.take(20).forEachIndexed { idx, r ->
                val c = r.candidate
                rows += listOf(
                    esc(group),
                    (idx + 1).toString(),
                    esc(r.legitimacyStatus),
                    "%.2f".format(c.finalScore),
                    esc(c.title),
                    esc(c.currencySymbol),
                    "%.2f".format(c.totalPrice),
                    "%.2f".format(c.landedCostHkd),
                    c.salesVolume?.toString() ?: "N/A",
                    c.rating?.toString() ?: "N/A",
                    "%.0f".format(c.specMatchPercent),
                    "%.0f".format(c.dataCoverage),
                    c.scamRiskScore.toString(),
                    esc(r.darkPatternsFound.joinToString("; ")),
                    esc(r.plainEnglishVerdict),
                    esc(c.productUrl ?: "")
                ).joinToString(",")
            }
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    fun buildBatchGeminiPrompt(
        queue: List<DeviceQueueItem>,
        grouped: Map<String, List<IntelligenceReport>>
    ): String {
        val specsSection = if (queue.isEmpty()) "" else {
            "REQUESTED PRODUCTS & SPECS:\n" + queue.joinToString("\n") {
                "- ${it.deviceName}" + if (it.requiredSpecs.isNotBlank()) " | Specs: ${it.requiredSpecs}" else ""
            } + "\n\n"
        }
        val csv = buildBatchCsv(grouped)
        return """
Act as my dedicated SmartShop fiduciary buying auditor.
$specsSection
For EACH product group below (up to 20 candidates per product):
1. Flag and drop bait-price, decoy SKU, or missing-sales traps.
2. Give me the TOP 3 legitimate picks per product with a blunt 1-sentence reason each.
3. Return the cleaned final Top 3 per product summary as a CSV block.

CANDIDATE DATA (CSV):
$csv
""".trimIndent()
    }

    fun copyAndSendToGeminiApp(
        context: Context,
        queue: List<DeviceQueueItem>,
        grouped: Map<String, List<IntelligenceReport>>
    ) {
        val prompt = buildBatchGeminiPrompt(queue, grouped)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("SmartShopBatchPrompt", prompt))

        val directIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, prompt)
            setPackage("com.google.android.apps.bard")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(directIntent)
        } catch (_: Exception) {
            val chooser = Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, prompt)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                "Send Batch to Gemini App (also copied to clipboard)"
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }
}
