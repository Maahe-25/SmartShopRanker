package com.smartshop.ranker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.smartshop.ranker.data.AppDatabase
import com.smartshop.ranker.data.ProductEntity
import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.gemini.GeminiBridge
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.service.SmartShopAccessibilityService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)

        setContent {
            MaterialTheme {
                SmartShopV3Screen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val candidate = ProductParser.parseSharedText(sharedText, SmartShopAccessibilityService.currentKeyword) ?: return
            val dao = AppDatabase.getInstance(applicationContext).dao()
            lifecycleScope.launch {
                dao.insertProduct(
                    ProductEntity(
                        keyword = candidate.keyword,
                        marketplace = candidate.marketplace.name,
                        title = candidate.title,
                        currencySymbol = candidate.currencySymbol,
                        totalPrice = candidate.totalPrice,
                        landedCostHkd = candidate.landedCostHkd,
                        rating = candidate.rating,
                        salesVolume = candidate.salesVolume,
                        reviewCount = candidate.reviewCount,
                        sellerDsr = candidate.sellerDsr,
                        shippingHours = candidate.shippingHours,
                        refundProtection = candidate.refundProtection,
                        productUrl = candidate.productUrl,
                        itemId = candidate.itemId,
                        capturedAt = candidate.capturedAt
                    )
                )
            }
            Toast.makeText(this, "Captured exact product link!", Toast.LENGTH_SHORT).show()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopV3Screen() {
    val context = LocalContext.current
    val db = remember { AppDatabase.getInstance(context) }
    val products by db.dao().observeProducts().collectAsState(initial = emptyList())

    var keyword by remember { mutableStateOf(SmartShopAccessibilityService.currentKeyword) }
    var requireSales by remember { mutableStateOf(true) }
    var baitGuard by remember { mutableStateOf(true) }

    val candidates = remember(products) {
        products.map { e ->
            ProductCandidate(
                id = e.id,
                keyword = e.keyword,
                marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO),
                title = e.title,
                currencySymbol = e.currencySymbol,
                totalPrice = e.totalPrice,
                landedCostHkd = e.landedCostHkd,
                rating = e.rating,
                salesVolume = e.salesVolume,
                reviewCount = e.reviewCount,
                sellerDsr = e.sellerDsr,
                shippingHours = e.shippingHours,
                refundProtection = e.refundProtection,
                productUrl = e.productUrl,
                itemId = e.itemId,
                capturedAt = e.capturedAt
            )
        }
    }

    val top20Reports = remember(candidates, requireSales, baitGuard) {
        IntelligenceSuite.rankAndAuditTop20(
            candidates = candidates,
            config = IntelligenceConfig(
                requireSalesData = requireSales,
                enableBaitPriceGuard = baitGuard
            )
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop Ranker v3.0 (AI Suite)") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp)
        ) {
            val bound = SmartShopAccessibilityService.isBound
            Text(
                text = if (bound) "Co-Pilot Bound & Ready" else "Accessibility Service Off — Enable in Settings",
                color = if (bound) Color(0xFF1B5E20) else Color(0xFFB71C1C),
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = requireSales,
                    onClick = { requireSales = !requireSales },
                    label = { Text("Require Sales") }
                )
                FilterChip(
                    selected = baitGuard,
                    onClick = { baitGuard = !baitGuard },
                    label = { Text("Bait-Price Guard") }
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { GeminiBridge.sendToGeminiApp(context, top20Reports, keyword) },
                    enabled = top20Reports.isNotEmpty()
                ) {
                    Text("Audit Top 20 in Gemini")
                }
                OutlinedButton(
                    onClick = {
                        val csv = GeminiBridge.buildTop20Csv(top20Reports)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Top20CSV", csv))
                        Toast.makeText(context, "Top 20 CSV copied to clipboard!", Toast.LENGTH_SHORT).show()
                    },
                    enabled = top20Reports.isNotEmpty()
                ) {
                    Text("Copy CSV")
                }
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = "Top ${top20Reports.size} Audited Shortlist (of ${candidates.size} scanned)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(top20Reports) { idx, report ->
                    val c = report.candidate
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "#${idx + 1} • ${report.legitimacyStatus} • Score ${"%.1f".format(c.finalScore)}",
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    c.scamRiskScore >= 60 -> Color(0xFFB71C1C)
                                    c.scamRiskScore >= 35 -> Color(0xFFE65100)
                                    else -> Color(0xFF1B5E20)
                                }
                            )
                            Text(c.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${c.currencySymbol}${"%.2f".format(c.totalPrice)} (Est. HK$${"%.0f".format(c.landedCostHkd)}) • Sales: ${c.salesVolume ?: "N/A"} • Coverage: ${"%.0f".format(c.dataCoverage)}%",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(report.plainEnglishVerdict, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val target = c.productUrl
                                        ?: c.itemId?.let { "https://item.taobao.com/item.htm?id=$it" }
                                        ?: "https://s.taobao.com/search?q=${Uri.encode(c.title.take(32))}"
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                                }) {
                                    Text(if (c.productUrl != null || c.itemId != null) "Open Exact Page" else "Search in Taobao")
                                }
                                TextButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("SellerMsg", report.sellerQuestionsZh.first()))
                                    Toast.makeText(context, "Chinese verification message copied!", Toast.LENGTH_SHORT).show()
                                }) {
                                    Text("Ask Seller (ZH)")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
