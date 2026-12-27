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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
        setContent {
            MaterialTheme { SmartShopV40Screen() }
        }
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
                dao.insertProduct(
                    ProductEntity(
                        keyword = c.keyword,
                        category = c.category,
                        marketplace = c.marketplace.name,
                        title = c.title,
                        currencySymbol = c.currencySymbol,
                        totalPrice = c.totalPrice,
                        landedCostHkd = c.landedCostHkd,
                        rating = c.rating,
                        salesVolume = c.salesVolume,
                        reviewCount = c.reviewCount,
                        productUrl = c.productUrl,
                        itemId = c.itemId,
                        capturedAt = c.capturedAt
                    )
                )
            }
            Toast.makeText(this, "Captured exact listing!", Toast.LENGTH_SHORT).show()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopV40Screen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }

    val products by db.dao().observeProducts().collectAsState(initial = emptyList())
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isScanning by SmartShopAccessibilityService.isScanning.collectAsState()
    val modelState by ModelManager.state.collectAsState()
    val modelProgress by ModelManager.progress.collectAsState()

    var input by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf("jacket") }
    var showWhy by remember { mutableStateOf(false) }
    var showFiltered by remember { mutableStateOf(false) }
    var showCompare by remember { mutableStateOf(false) }
    var cloudCalls by remember { mutableIntStateOf(0) }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                false,
                "Hi! Tell me what to find (e.g. \"find waterproof jacket under HK$120\"). Offline-first — I scan Taobao, Amazon & Flipkart, filter scams, and give you one Final Pick."
            )
        )
    }

    val audit = remember(products, activeQuery) {
        val domain = products.map { e ->
            ProductCandidate(
                id = e.id,
                keyword = e.keyword,
                category = e.category,
                marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO),
                title = e.title,
                currencySymbol = e.currencySymbol,
                totalPrice = e.totalPrice,
                landedCostHkd = e.landedCostHkd,
                rating = e.rating,
                salesVolume = e.salesVolume,
                reviewCount = e.reviewCount,
                productUrl = e.productUrl,
                itemId = e.itemId,
                capturedAt = e.capturedAt
            )
        }
        IntelligenceSuite.auditPool(domain, activeQuery)
    }

    val finalPick = audit.top20.firstOrNull()

    fun sendMessage(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        messages += ChatMessage(true, text)
        when (val action = RuleRouter.route(text)) {
            is RouteAction.ExportCsv -> {
                if (audit.top20.isNotEmpty()) GeminiBridge.exportAndShareCsv(context, audit.top20)
                messages += ChatMessage(
                    false,
                    if (audit.top20.isNotEmpty()) "Exported Top ${audit.top20.size} CSV (schema v${GeminiBridge.CSV_SCHEMA_VERSION})." else "Nothing to export yet."
                )
            }
            is RouteAction.CompareTop3 -> {
                showCompare = true
                messages += ChatMessage(false, "Opened side-by-side comparison table below.")
            }
            is RouteAction.ShowCheapest -> {
                val c = audit.top20.minByOrNull { it.candidate.landedCostHkd }
                messages += ChatMessage(
                    false,
                    c?.let { "Cheapest non-bait: ${it.candidate.title.take(45)} at HK$${it.candidate.landedCostHkd.toInt()} [${it.candidate.marketplace.displayName}]." }
                        ?: "No items yet."
                )
            }
            is RouteAction.ShowFiltered -> {
                showFiltered = true
                messages += ChatMessage(
                    false,
                    "Filtered out ${audit.rejectedTotal} items: ${audit.rejectedCountsByReason.entries.joinToString { "${it.key}: ${it.value}" }}"
                )
            }
            is RouteAction.StopScan -> {
                SmartShopAccessibilityService.stopScan()
                messages += ChatMessage(false, "Scan stopped. Partial results kept.")
            }
            is RouteAction.OpenPick -> {
                val target = audit.top20.getOrNull(action.rank - 1)?.candidate
                val url = target?.productUrl
                if (!url.isNullOrBlank()) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                    }
                } else {
                    messages += ChatMessage(false, "No direct link saved for #${action.rank} yet.")
                }
            }
            is RouteAction.WhyNot -> {
                val r = audit.top20.getOrNull(action.rank - 1)
                messages += ChatMessage(false, r?.evidenceLines?.joinToString(" • ") ?: "Item #${action.rank} not found.")
            }
            is RouteAction.AskSeller -> {
                val r = audit.top20.getOrNull(action.rank - 1)
                val q = r?.sellerQuestionsZh?.joinToString("\n")
                if (q != null) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("AskSellerZH", q))
                    messages += ChatMessage(false, "Copied ZH verification questions to clipboard:\n$q")
                }
            }
            is RouteAction.WatchItem -> {
                val c = audit.top20.getOrNull(action.rank - 1)?.candidate
                if (c != null) {
                    scope.launch {
                        db.dao().upsertWatch(
                            WatchlistEntity(
                                "${c.marketplace.name}_${c.itemId ?: c.title.take(24)}",
                                c.title,
                                c.marketplace.name,
                                c.landedCostHkd,
                                c.landedCostHkd,
                                c.productUrl
                            )
                        )
                    }
                    messages += ChatMessage(false, "Added \"${c.title.take(30)}\" to your watchlist for price drops.")
                }
            }
            is RouteAction.StartScan -> {
                activeQuery = action.query
                if (!SmartShopAccessibilityService.isBound) {
                    messages += ChatMessage(false, "Enable Accessibility first using the chip at the top so I can open Taobao/Amazon/Flipkart automatically.")
                } else {
                    SmartShopAccessibilityService.startScan(action.query, Marketplace.entries, perMp = 50)
                    messages += ChatMessage(false, "Scanning Taobao → Amazon → Flipkart for \"${action.query}\". I'll merge results into one Top-20 list.")
                }
            }
            is RouteAction.GeneralChat -> {
                messages += ChatMessage(
                    false,
                    "Try: \"find jacket under HK$120\", \"compare\", \"cheapest\", \"filtered\", \"ask seller\", or \"export csv\"."
                )
            }
        }
        input = ""
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop v4.0", fontWeight = FontWeight.Bold) },
                actions = {
                    AssistChip(
                        onClick = {},
                        label = { Text(if (cloudCalls == 0) "Offline" else "$cloudCalls cloud call(s)") }
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(10.dp)) {
            // Status chips row
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val bound = SmartShopAccessibilityService.isBound
                AssistChip(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                    },
                    label = {
                        Text(
                            if (bound) "Accessibility: ON" else "Accessibility: OFF",
                            color = if (bound) Color(0xFF1B5E20) else Color(0xFFB71C1C)
                        )
                    }
                )
                AssistChip(
                    onClick = { scope.launch { ModelManager.downloadResumable(context) } },
                    label = { Text(if (ModelManager.isModelReady(context)) "Brain: Ready" else "Get Brain (350 MB)", maxLines = 1) }
                )
                if (isScanning) {
                    TextButton(onClick = { SmartShopAccessibilityService.stopScan() }) { Text("Stop") }
                }
            }

            if (modelProgress in 0.01f..0.99f) {
                LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth())
            }
            Text("$statusText • $modelState", style = MaterialTheme.typography.labelSmall, color = Color.DarkGray)

            Spacer(Modifier.height(6.dp))

            // Pinned Final Pick Card
            if (finalPick != null) {
                val c = finalPick.candidate
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF3EDF7))
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("🎯 FINAL PICK [${c.marketplace.displayName}]", fontWeight = FontWeight.Bold, color = Color(0xFF4A148C))
                        Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(
                            "HK$${c.landedCostHkd.toInt()} landed • ${c.rating ?: "N/A"}★ • ${c.salesVolume ?: "N/A"} sold • Risk ${c.riskTier} • Conf ${c.confidence}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(finalPick.plainEnglishVerdict, style = MaterialTheme.typography.bodySmall)

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { showWhy = !showWhy }) { Text(if (showWhy) "Hide Why?" else "Why this one?") }
                            TextButton(onClick = { showFiltered = !showFiltered }) { Text("Filtered (${audit.rejectedTotal})") }
                            TextButton(onClick = { showCompare = !showCompare }) { Text("Compare") }
                            TextButton(onClick = { GeminiBridge.exportAndShareCsv(context, audit.top20) }) { Text("CSV") }
                        }

                        if (showWhy) {
                            Text(finalPick.evidenceLines.joinToString("\n"), style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = {
                                cloudCalls++
                                GeminiBridge.sendSingleQueryToCloudGemini(context, activeQuery, audit.top20)
                            }) {
                                Text("Try cloud for deeper reasoning (1 query)")
                            }
                        }

                        if (showFiltered) {
                            Text(
                                audit.rejectedCountsByReason.entries.joinToString(" · ") { "${it.key}: ${it.value}" }.ifBlank { "No items rejected." },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFB71C1C)
                            )
                        }

                        if (showCompare && audit.top20.size >= 2) {
                            val second = audit.top20[1]
                            Text(
                                IntelligenceSuite.compareDeltaSummary(finalPick, second),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            } else if (audit.replanSuggestion != null && products.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(audit.replanSuggestion, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(6.dp))
            }

            // Chat stream
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(messages) { msg ->
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart
                    ) {
                        Text(
                            text = msg.text,
                            modifier = Modifier
                                .background(
                                    color = if (msg.isUser) Color(0xFF6750A4) else Color(0xFFECE6F0),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .padding(9.dp),
                            color = if (msg.isUser) Color.White else Color.Black,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Input bar
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("find jacket under HK$120...") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(onClick = { sendMessage(input) }) { Text("Send") }
            }
        }
    }
}
