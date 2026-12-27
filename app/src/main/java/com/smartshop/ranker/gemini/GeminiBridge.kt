package com.smartshop.ranker.gemini

import android.content.Context
import android.content.Intent
import com.smartshop.ranker.domain.IntelligenceReport

object GeminiBridge {

    /**
     * Generates a clean CSV string of the Top 20 audited & legitimate products.
     */
    fun buildTop20Csv(reports: List<IntelligenceReport>): String {
        val header = "Rank,Legitimacy,Score,Title,Currency,Price,Landed_HKD,Sales,Rating,Spec_Match_Pct,Coverage_Pct,Scam_Risk,Dark_Patterns,Verdict,Direct_URL"
        val rows = reports.mapIndexed { idx, r ->
            val c = r.candidate
            fun esc(s: String) = "\"${s.replace("\"", "\"\"")}\""
            listOf(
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
        return (listOf(header) + rows).joinToString("\n")
    }

    /**
     * Formats a concise prompt for the basic Gemini app (free tier / no API key required).
     * Opens the Android Share sheet directly targeting Gemini so you get a clean Top 20 audit & summary.
     */
    fun buildGeminiPrompt(reports: List<IntelligenceReport>, mission: String = "Best legitimate value products"): String {
        val csv = buildTop20Csv(reports)
        return """
Act as my fiduciary buying auditor. Review these Top ${reports.size} shortlisted candidates for: "$mission".
1. Flag any remaining bait-price or decoy SKU traps.
2. Give me the final Top 5 legitimate picks with a 1-sentence reason each.
3. Return the cleaned final Top 20 summary as a CSV block.

DATA (CSV):
$csv
""".trimIndent()
    }

    fun sendToGeminiApp(context: Context, reports: List<IntelligenceReport>, mission: String = "Best legitimate value products") {
        val prompt = buildGeminiPrompt(reports, mission)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, prompt)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Send Top 20 Shortlist to Gemini App").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
