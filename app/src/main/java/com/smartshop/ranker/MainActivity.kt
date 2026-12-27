package com.smartshop.ranker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
                SmartShopV32Screen()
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
fun SmartShopV32Screen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }

    val products by db.dao().observeProducts().collectAsState(initial = emptyList())
    val queueEntities by db.dao().observeQueue().collectAsState(initial = emptyList())
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isRunning by SmartShopAccessibilityService.isRunningQueue.collectAsState()

    var batchInput by remember { mutableStateOf("") }
    var selectedMarketplace by remember { mutableStateOf(Marketplace.TAOBAO) }
    var requireSales by remember { mutableStateOf(true) }
    var baitGuard by remember { mutableStateOf(true) }

    // File picker to import CSV or TXT list of products
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val parsed = text.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("device_name", ignoreCase = true) }
                .map { line ->
                    val parts = if (line.contains("|")) line.split("|", limit = 2) else line.split(",", limit = 2)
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
                    Toast.makeText(context, "Imported ${parsed.size} items!", Toast.LENGTH_SHORT).show()
                }
            }
        }.onFailure {
            Toast.makeText(context, "Could not read file", Toast.LENGTH_SHORT).show()
        }
    }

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

    val countsByKeyword = remember(products) {
        products.groupingBy { it.keyword }.eachCount()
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
                title = { Text("SmartShop Ranker v3.2", fontWeight = FontWeight.Bold) }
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
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(6.dp))

            // Marketplace selector
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Marketplace.entries.forEach { mp ->
                    FilterChip(
                        selected = selectedMarketplace == mp,
                        onClick = { selectedMarketplace = mp },
                        label = { Text(mp.displayName, maxLines = 1) }
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            OutlinedTextField(
                value = batchInput,
                onValueChange = { batchInput = it },
                label = { Text("1 item or list (one per line): Name | specs") },
                placeholder = { Text("ESP32-S3 | 16MB flash, USB-C\nMen's Jacket | waterproof, spring autumn") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4
            )

            Spacer(Modifier.height(8.dp))

            // Row 1: Save Queue + Import CSV/TXT
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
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
                                Toast.makeText(context, "Saved ${parsed.size} item(s) to queue", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text("Save Queue", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { importLauncher.launch(arrayOf("text/*")) }
                ) {
                    Text("Import List", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(6.dp))

            // Row 2: Start Auto-Scan (100 each)
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (isRunning) {
                        SmartShopAccessibilityService.stopAutonomousQueue()
                    } else {
                        SmartShopAccessibilityService.startAutonomousQueue(
                            items = queueItems,
                            marketplace = selectedMarketplace,
                            perItem = 100
                        )
                    }
                },
                enabled = bound && queueItems.isNotEmpty()
            ) {
                Text(
                    if (isRunning) "Stop Auto-Scan" else "Start Auto-Scan (100 items each in ${selectedMarketplace.displayName})",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(6.dp))

            // Row 3: Send Top 20 to Gemini + Export CSV File (fixed width so text never wraps weirdly)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.weight(1.3f),
                    onClick = { GeminiBridge.copyAndSendToGeminiApp(context, queueItems, groupedTop20) },
                    enabled = groupedTop20.isNotEmpty()
                ) {
                    Text("Send Top 20 to Gemini", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { GeminiBridge.shareCsvFile(context, groupedTop20) },
                    enabled = groupedTop20.isNotEmpty()
                ) {
                    Text("Export .CSV", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = requireSales, onClick = { requireSales = !requireSales }, label = { Text("Require Sales") })
                FilterChip(selected = baitGuard, onClick = { baitGuard = !baitGuard }, label = { Text("Bait-Price Guard") })
                TextButton(
                    onClick = {
                        val csv = GeminiBridge.buildBatchCsv(groupedTop20)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("SmartShopBatchCSV", csv))
                        Toast.makeText(context, "CSV copied!", Toast.LENGTH_SHORT).show()
                    },
                    enabled = groupedTop20.isNotEmpty()
                ) {
                    Text("Copy CSV", maxLines = 1)
                }
            }

            Spacer(Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(queueItems) { q ->
                    val scanned = countsByKeyword[q.deviceName] ?: 0
                    val topCount = groupedTop20[q.deviceName]?.size ?: 0
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${q.deviceName} — ${q.status}", fontWeight = FontWeight.Bold)
                            Text("Scanned: $scanned / 100 • Top shortlist: $topCount / 20", style = MaterialTheme.typography.bodySmall)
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
