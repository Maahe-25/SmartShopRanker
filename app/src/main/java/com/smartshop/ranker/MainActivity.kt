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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.smartshop.ranker.data.AppDatabase
import com.smartshop.ranker.data.DeviceQueueEntity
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
                SmartShopV31Screen()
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
            val kw = SmartShopAccessibilityService.currentKeyword.ifBlank { "Shared" }
            val candidate = ProductParser.parseSharedText(sharedText, kw) ?: return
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
fun SmartShopV31Screen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }

    val products by db.dao().observeProducts().collectAsState(initial = emptyList())
    val queueEntities by db.dao().observeQueue().collectAsState(initial = emptyList())
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isRunning by SmartShopAccessibilityService.isRunningQueue.collectAsState()

    var batchInput by remember { mutableStateOf("") }
    var requireSales by remember { mutableStateOf(true) }
    var baitGuard by remember { mutableStateOf(true) }

    val queueItems = remember(queueEntities) {
        queueEntities.map {
            DeviceQueueItem(
                id = it.id,
                deviceName = it.deviceName,
                requiredSpecs = it.requiredSpecs,
                maxPrice = it.maxPrice,
                minSales = it.minSales,
                status = it.status
            )
        }
    }

    val groupedTop20 = remember(products, queueItems, requireSales, baitGuard) {
        val domainProducts = products.map { e ->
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
        val byKeyword = domainProducts.groupBy { it.keyword }
        byKeyword.mapValues { (kw, list) ->
            val specTokens = queueItems.firstOrNull { it.deviceName.equals(kw, ignoreCase = true) }?.specTokens().orEmpty()
            IntelligenceSuite.rankAndAuditTop20(
                candidates = list,
                specTokens = specTokens,
                config = IntelligenceConfig(
                    requireSalesData = requireSales,
                    enableBaitPriceGuard = baitGuard
                )
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop Ranker v3.1 (Auto-Agent)") }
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
                text = if (bound) "Co-Pilot Bound & Ready — $statusText" else "Accessibility Service Off — Enable in Settings",
                color = if (bound) Color(0xFF1B5E20) else Color(0xFFB71C1C),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyMedium
            )

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = batchInput,
                onValueChange = { batchInput = it },
                label = { Text("Enter products (one per line): Name | specs") },
                placeholder = { Text("ESP32-S3 | 16MB flash, USB-C\nMen's Jacket | waterproof, spring autumn") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 5
            )

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val parsed = batchInput.lines()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .map { line ->
                                val parts = line.split("|", limit = 2)
                                DeviceQueueEntity(
                                    deviceName = parts[0].trim(),
                                    requiredSpecs = parts.getOrNull(1)?.trim().orEmpty(),
                                    maxPrice = null,
                                    minSales = null,
                                    status = "PENDING"
                                )
                            }
                        if (parsed.isNotEmpty()) {
                            scope.launch {
                                db.dao().clearQueue()
                                db.dao().insertQueueItems(parsed)
                                batchInput = ""
                                Toast.makeText(context, "Added ${parsed.size} items to queue", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text("Save Queue")
                }

                Button(
                    onClick = {
                        if (isRunning) {
                            SmartShopAccessibilityService.stopAutonomousQueue()
                        } else {
                            SmartShopAccessibilityService.startAutonomousQueue(queueItems, perItem = 20)
                        }
                    },
                    enabled = bound && queueItems.isNotEmpty()
                ) {
                    Text(if (isRunning) "Stop Auto-Scan" else "Start Auto-Scan (20 each)")
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { GeminiBridge.copyAndSendToGeminiApp(context, queueItems, groupedTop20) },
                    enabled = groupedTop20.isNotEmpty()
                ) {
                    Text("Send Batch to Gemini (Top 3/item)")
                }
                OutlinedButton(
                    onClick = {
                        val csv = GeminiBridge.buildBatchCsv(groupedTop20)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("SmartShopBatchCSV", csv))
                        Toast.makeText(context, "Batch CSV copied!", Toast.LENGTH_SHORT).show()
                    },
                    enabled = groupedTop20.isNotEmpty()
                ) {
                    Text("Copy CSV")
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = requireSales, onClick = { requireSales = !requireSales }, label = { Text("Require Sales") })
                FilterChip(selected = baitGuard, onClick = { baitGuard = !baitGuard }, label = { Text("Bait-Price Guard") })
            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(queueItems) { q ->
                    val count = groupedTop20[q.deviceName]?.size ?: 0
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${q.deviceName}  —  ${q.status} ($count/20 ready)", fontWeight = FontWeight.Bold)
                            if (q.requiredSpecs.isNotBlank()) {
                                Text("Specs: ${q.requiredSpecs}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
