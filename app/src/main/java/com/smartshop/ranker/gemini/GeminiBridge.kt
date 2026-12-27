package com.smartshop.ranker.gemini

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.smartshop.ranker.domain.IntelligenceReport
import java.io.File

object GeminiBridge {
    const val CSV_SCHEMA_VERSION = "4.0"

    fun buildCsv(reports: List<IntelligenceReport>): String {
        val header = "schema_version,Rank,Source,Legitimacy,Risk,Confidence,Score,Title,Currency,Price,Landed_HKD,Sales,Rating,Spec_Match_Pct,Verdict,Direct_URL"
        fun esc(s: String) = "\"${s.replace("\"", "\"\"")}\""
        val rows = reports.take(20).mapIndexed { idx, r ->
            val c = r.candidate
            listOf(
                CSV_SCHEMA_VERSION,
                (idx + 1).toString(),
                c.marketplace.name,
                esc(r.legitimacyStatus),
                c.riskTier.name,
                c.confidence.name,
                "%.2f".format(c.finalScore),
                esc(c.title),
                esc(c.currencySymbol),
                "%.2f".format(c.totalPrice),
                "%.2f".format(c.landedCostHkd),
                c.salesVolume?.toString() ?: "N/A",
                c.rating?.toString() ?: "N/A",
                "%.0f".format(c.specMatchPercent),
                esc(r.plainEnglishVerdict),
                esc(c.productUrl ?: "")
            ).joinToString(",")
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    fun exportAndShareCsv(context: Context, reports: List<IntelligenceReport>) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "smartshop_v4_top20_${System.currentTimeMillis()}.csv")
        file.writeText(buildCsv(reports), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Export SmartShop v4.0 CSV").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    fun sendSingleQueryToCloudGemini(context: Context, query: String, reports: List<IntelligenceReport>) {
        val prompt = """
Cloud deep-reasoning request (opt-in from SmartShop Ranker v4.0):
Query: $query

Top shortlisted candidates (CSV):
${buildCsv(reports.take(10))}

Pick the best 3 legitimate options, flag any subtle decoy SKU, and explain why in 1 blunt sentence each.
""".trimIndent()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("SmartShopCloudPrompt", prompt))
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, prompt)
            setPackage("com.google.android.apps.bard")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            context.startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, prompt); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
                "Send to Gemini"
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }
    }
}
