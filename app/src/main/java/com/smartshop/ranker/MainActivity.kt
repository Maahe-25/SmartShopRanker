package com.smartshop.ranker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.gemini.GeminiBridge
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.llm.LlamaBridge
import com.smartshop.ranker.llm.ModelManager
import com.smartshop.ranker.memory.AppDatabase
import com.smartshop.ranker.memory.ProductEntity
import com.smartshop.ranker.memory.WatchlistEntity
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import com.smartshop.ranker.service.SmartShopAccessibilityService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)
        setContent { MaterialTheme { SmartShopV41Screen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val kw = SmartShopAccessibilityService.currentKeyword.ifBlank { "Shared" }
            val c = ProductParser.parseSharedText(shared, kw) ?: return
            val dao = AppDatabase.getInstance(applicationContext).dao()
            lifecycleScope.launch {
                dao.insertProduct(ProductEntity(keyword = c.keyword, category = c.category, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, reviewCount = c.reviewCount, productUrl = c.productUrl, itemId = c.itemId, capturedAt = c.capturedAt))
            }
            Toast.makeText(this, "Captured exact listing!", Toast.LENGTH_SHORT).show()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopV41Screen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }

    val products by db.dao().observeProducts().collectAsState(initial = emptyList())
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isScanning by SmartShopAccessibilityService.isScanning.collectAsState()
    val scanDoneCount by SmartShopAccessibilityService.scanCompleteCounter.collectAsState()
    val modelState by ModelManager.state.collectAsState()
    val modelProgress by ModelManager.progress.collectAsState()

    var input by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf("") }
    var activeMaxHkd by remember { mutableStateOf<Double?>(null) }
    val selectedMarketplaces = remember { mutableStateListOf(Marketplace.TAOBAO) }
    var showWhy by remember { mutableStateOf(false) }
    var showFiltered by remember { mutableStateOf(false) }
    var showCompare by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }
    var cloudCalls by remember { mutableIntStateOf(0) }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(false, "Ready! Pick Taobao / Amazon / Flipkart above, then just type naturally like \"jacket\", \"jacket under 100\", or ask me anything.")
        )
    }

    val audit = remember(products, activeQuery, activeMaxHkd) {
        val domain = products.map { e ->
            ProductCandidate(id = e.id, keyword = e.keyword, category = e.category, marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO), title = e.title, currencySymbol = e.currencySymbol, totalPrice = e.totalPrice, landedCostHkd = e.landedCostHkd, rating = e.rating, salesVolume = e.salesVolume, reviewCount = e.reviewCount, productUrl = e.productUrl, itemId = e.itemId, capturedAt = e.capturedAt)
        }
        IntelligenceSuite.auditPool(domain, activeQuery.ifBlank { "general" }, IntelligenceConfig(maxHkdBudget = activeMaxHkd))
    }

    val finalPick = audit.top20.firstOrNull()

    // Auto-run real llama.cpp Top-3 audit whenever a scan finishes!
    LaunchedEffect(scanDoneCount) {
        if (scanDoneCount > 0) {
            if (audit.top20.isEmpty()) {
                messages += ChatMessage(false, "Scan finished, but 0 valid listings passed filters. ${audit.replanSuggestion ?: ""}")
            } else {
                isThinking = true
                val llmAudit = LlamaBridge.auditTop3(context, activeQuery, audit.top20)
                isThinking = false
                if (llmAudit != null) {
                    messages += ChatMessage(false, "🧠 Qwen Top-3 Audit:\n$llmAudit")
                } else {
                    val top3Text = audit.top20.take(3).mapIndexed { i, r ->
                        "${i + 1}. [${r.candidate.marketplace.displayName}] ${r.candidate.title.take(38)} — HK$${r.candidate.landedCostHkd.toInt()} (${r.candidate.salesVolume ?: "N/A"} sold, Risk ${r.candidate.riskTier})"
                    }.joinToString("\n")
                    messages += ChatMessage(false, "Scan complete (${audit.top20.size} shortlisted, ${audit.rejectedTotal} filtered):\n$top3Text")
                }
            }
        }
    }

    fun sendMessage(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        messages += ChatMessage(true, text)
        input = ""

        when (val action = RuleRouter.route(text)) {
            is RouteAction.ExportCsv -> {
                if (audit.top20.isNotEmpty()) GeminiBridge.exportAndShareCsv(context, audit.top20)
                messages += ChatMessage(false, if (audit.top20.isNotEmpty()) "Exported Top ${audit.top20.size} CSV (v${GeminiBridge.CSV_SCHEMA_VERSION})." else "Nothing to export yet.")
            }
            is RouteAction.CompareTop3 -> { showCompare = true; messages += ChatMessage(false, "Showing #1 vs #2 comparison delta on the card.") }
            is RouteAction.ShowCheapest -> {
                val c = audit.top20.minByOrNull { it.candidate.landedCostHkd }
                messages += ChatMessage(false, c?.let { "Cheapest: ${it.candidate.title.take(45)} at HK$${it.candidate.landedCostHkd.toInt()} [${it.candidate.marketplace.displayName}]." } ?: "No items yet.")
            }
            is RouteAction.ShowFiltered -> {
                showFiltered = true
                messages += ChatMessage(false, "Filtered out ${audit.rejectedTotal}: ${audit.rejectedCountsByReason.entries.joinToString { "${it.key}: ${it.value}" }}")
            }
            is RouteAction.StopScan -> { SmartShopAccessibilityService.stopScan(); messages += ChatMessage(false, "Scan stopped.") }
            is RouteAction.OpenPick -> {
                val url = audit.top20.getOrNull(action.rank - 1)?.candidate?.productUrl
                if (!url.isNullOrBlank()) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
                else messages += ChatMessage(false, "No direct URL stored for #${action.rank}.")
            }
            is RouteAction.WhyNot -> {
                val r = audit.top20.getOrNull(action.rank - 1)
                messages += ChatMessage(false, r?.evidenceLines?.joinToString(" • ") ?: "Item #${action.rank} not found.")
            }
            is RouteAction.AskSeller -> {
                val q = audit.top20.getOrNull(action.rank - 1)?.sellerQuestionsZh?.joinToString("\n")
                if (q != null) {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AskSellerZH", q))
                    messages += ChatMessage(false, "Copied ZH questions:\n$q")
                }
            }
            is RouteAction.WatchItem -> {
                audit.top20.getOrNull(action.rank - 1)?.candidate?.let { c ->
                    scope.launch { db.dao().upsertWatch(WatchlistEntity("${c.marketplace.name}_${c.itemId ?: c.title.take(24)}", c.title, c.marketplace.name, c.landedCostHkd, c.landedCostHkd, c.productUrl)) }
                    messages += ChatMessage(false, "Added \"${c.title.take(30)}\" to watchlist.")
                }
            }
            is RouteAction.StartScan -> {
                activeQuery = action.query
                activeMaxHkd = action.maxHkd
                val targets = action.explicitMarketplaces ?: selectedMarketplaces.toList().ifEmpty { listOf(Marketplace.TAOBAO) }
                if (!SmartShopAccessibilityService.isBound) {
                    messages += ChatMessage(false, "Tap Accessibility: OFF above to enable scanning first.")
                } else {
                    scope.launch { db.dao().clearProducts() }
                    SmartShopAccessibilityService.startScan(action.query, targets, perMp = 50)
                    val budgetNote = action.maxHkd?.let { " under HK$${it.toInt()}" } ?: ""
                    messages += ChatMessage(false, "Scanning ${targets.joinToString(" → ") { it.displayName }} for \"${action.query}\"$budgetNote…")
                }
            }
            is RouteAction.GeneralChat -> {
                scope.launch {
                    isThinking = true
                    val llmReply = LlamaBridge.chat(context, text, activeQuery, audit.top20)
                    isThinking = false
                    messages += if (llmReply != null) {
                        ChatMessage(false, llmReply)
                    } else {
                        ChatMessage(false, "Brain isn't loaded yet — tap Get Brain (350 MB) above, or just type a product name like \"jacket under 100\".")
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop v4.1", fontWeight = FontWeight.Bold) },
                actions = {
                    AssistChip(onClick = {}, label = { Text(if (cloudCalls == 0) "Offline" else "$cloudCalls cloud") })
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(10.dp)) {
            // Row 1: Permissions & Brain
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val bound = SmartShopAccessibilityService.isBound
                AssistChip(
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) },
                    label = { Text(if (bound) "Accessibility: ON" else "Accessibility: OFF", maxLines = 1, color = if (bound) Color(0xFF1B5E20) else Color(0xFFB71C1C)) }
                )
                AssistChip(
                    onClick = { scope.launch { ModelManager.downloadResumable(context) } },
                    label = { Text(if (ModelManager.isModelReady(context)) "Brain: Ready" else "Get Brain (350 MB)", maxLines = 1) }
                )
                if (isScanning) {
                    TextButton(onClick = { SmartShopAccessibilityService.stopScan() }) { Text("Stop", maxLines = 1) }
                }
            }

            // Row 2: Multi-select marketplace toggles (1, 2, or all 3!)
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Marketplace.entries.forEach { mp ->
                    val isSelected = mp in selectedMarketplaces
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            if (isSelected && selectedMarketplaces.size > 1) selectedMarketplaces.remove(mp)
                            else if (!isSelected) selectedMarketplaces.add(mp)
                        },
                        label = { Text(mp.displayName, maxLines = 1) }
                    )
                }
                TextButton(onClick = {
                    selectedMarketplaces.clear()
                    selectedMarketplaces.addAll(Marketplace.entries)
                }) { Text("All", maxLines = 1) }
            }

            if (modelProgress in 0.01f..0.99f) {
                LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth())
            }
            Text("$statusText • $modelState${if (isThinking) " • Thinking…" else ""}", style = MaterialTheme.typography.labelSmall, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)

            Spacer(Modifier.height(6.dp))

            // Pinned Final Pick Card (with horizontalScroll button bar so CSV never wraps vertically!)
            if (finalPick != null) {
                val c = finalPick.candidate
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFF3EDF7))) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("🎯 FINAL PICK [${c.marketplace.displayName}]", fontWeight = FontWeight.Bold, color = Color(0xFF4A148C))
                        Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text("HK$${c.landedCostHkd.toInt()} • ${c.rating ?: "N/A"}★ • ${c.salesVolume ?: "N/A"} sold • Risk ${c.riskTier}", style = MaterialTheme.typography.bodySmall)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { showWhy = !showWhy }) { Text(if (showWhy) "Hide Why?" else "Why?", maxLines = 1) }
                            TextButton(onClick = { showFiltered = !showFiltered }) { Text("Filtered (${audit.rejectedTotal})", maxLines = 1) }
                            TextButton(onClick = { showCompare = !showCompare }) { Text("Compare", maxLines = 1) }
                            TextButton(onClick = { GeminiBridge.exportAndShareCsv(context, audit.top20) }) { Text("CSV", maxLines = 1) }
                        }
                        if (showWhy) {
                            Text(finalPick.evidenceLines.joinToString(" • "), style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = { cloudCalls++; GeminiBridge.sendSingleQueryToCloudGemini(context, activeQuery, audit.top20) }) {
                                Text("Try cloud (1 query)", maxLines = 1)
                            }
                        }
                        if (showFiltered) {
                            Text(audit.rejectedCountsByReason.entries.joinToString(" · ") { "${it.key}: ${it.value}" }.ifBlank { "No items rejected." }, style = MaterialTheme.typography.labelSmall, color = Color(0xFFB71C1C))
                        }
                        if (showCompare && audit.top20.size >= 2) {
                            Text(IntelligenceSuite.compareDeltaSummary(finalPick, audit.top20[1]), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // Chat Stream
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(messages) { msg ->
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart) {
                        Text(
                            text = msg.text,
                            modifier = Modifier.background(if (msg.isUser) Color(0xFF6750A4) else Color(0xFFECE6F0), RoundedCornerShape(10.dp)).padding(9.dp),
                            color = if (msg.isUser) Color.White else Color.Black,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Input bar
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("jacket, jacket under 100, or ask anything...") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(onClick = { sendMessage(input) }) { Text("Send", maxLines = 1) }
            }
        }
    }
}