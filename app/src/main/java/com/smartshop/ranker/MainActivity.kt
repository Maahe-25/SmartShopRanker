package com.smartshop.ranker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartshop.ranker.domain.*
import com.smartshop.ranker.gemini.GeminiBridge
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.llm.LlamaBridge
import com.smartshop.ranker.llm.ModelManager
import com.smartshop.ranker.memory.AppDatabase
import com.smartshop.ranker.memory.OwnedGearEntity
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import com.smartshop.ranker.service.SmartShopAccessibilityService
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SmartShopV42Screen() } }
    }
}

@Composable
private fun ScoreBar(label: String, value: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(52.dp))
        Box(modifier = Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFE0E0E0))) {
            Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0.05f, 1f)).background(color))
        }
        Text(" ${(value * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(34.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopV42Screen() {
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
    var useTeluguVoice by remember { mutableStateOf(false) }
    var pendingVoiceConfirm by remember { mutableStateOf<RouteAction.StartScan?>(null) }
    var pinnedProduct by remember { mutableStateOf<String?>(null) }
    val selectedMarketplaces = remember { mutableStateListOf(Marketplace.TAOBAO) }
    var isThinking by remember { mutableStateOf(false) }
    var cloudCalls by remember { mutableIntStateOf(0) }

    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) instance?.language = Locale.US
        }
        instance
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val action = RuleRouter.route(spoken)
                if (action is RouteAction.StartScan) {
                    pendingVoiceConfirm = action
                } else {
                    input = spoken
                }
            }
        }
    }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                false,
                "SmartShop Manager v4.2 ready! Tap the Mic (EN / తె) or type naturally like \"jacket under 200 rupees\" or \"ESP32-S3\". I scan, auto-return, and rank your Top 3 visually."
            )
        )
    }

    val audit = remember(products, activeQuery, activeMaxHkd) {
        val domain = products.map { e ->
            ProductCandidate(id = e.id, keyword = e.keyword, category = e.category, marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO), title = e.title, currencySymbol = e.currencySymbol, totalPrice = e.totalPrice, landedCostHkd = e.landedCostHkd, rating = e.rating, salesVolume = e.salesVolume, capturedAt = e.capturedAt)
        }
        IntelligenceSuite.auditPool(domain, activeQuery.ifBlank { "general" }, IntelligenceConfig(maxHkdBudget = activeMaxHkd))
    }

    val top3 = audit.top20.take(3)

    // Auto-run electronics Top 5 applications / summary on scan finish
    LaunchedEffect(scanDoneCount) {
        if (scanDoneCount > 0 && top3.isNotEmpty()) {
            val winner = top3.first().candidate
            messages += ChatMessage(false, "Scan complete! Found ${audit.top20.size} legit items (${audit.rejectedTotal} filtered). Top 3 visual podium is ready above.")
            if (winner.category.startsWith("electronics") || winner.category.startsWith("audio")) {
                isThinking = true
                val guide = LlamaBridge.deepDiveElectronics(context, winner.title)
                isThinking = false
                if (guide != null) messages += ChatMessage(false, "🔬 Top 5 Applications & Specs (${winner.title.take(28)}):\n$guide")
            }
        } else if (scanDoneCount > 0) {
            messages += ChatMessage(false, "Scan finished, 0 valid items passed filters. ${audit.replanSuggestion ?: ""}")
        }
    }

    fun startScanAction(action: RouteAction.StartScan) {
        activeQuery = action.query
        activeMaxHkd = action.maxHkd
        val targets = action.explicitMarketplaces ?: selectedMarketplaces.toList().ifEmpty { listOf(Marketplace.TAOBAO) }
        if (!SmartShopAccessibilityService.isBound) {
            messages += ChatMessage(false, "Tap Accessibility: OFF above to enable scanning first.")
            return
        }
        scope.launch { db.dao().clearProducts() }
        SmartShopAccessibilityService.startScan(action.query, targets, perMp = 40)
        val bText = action.maxHkd?.let { " (≤ HK$${it.toInt()})" } ?: ""
        messages += ChatMessage(false, "Scanning ${targets.joinToString(" → ") { it.displayName }} for \"${action.query}\"$bText. I'll return automatically with your Top 3!")
    }

    fun sendMessage(raw: String) {
        val text = raw.trim(); if (text.isEmpty()) return
        messages += ChatMessage(true, text); input = ""
        when (val action = RuleRouter.route(text)) {
            is RouteAction.ExportCsv -> {
                if (audit.top20.isNotEmpty()) GeminiBridge.exportAndShareCsv(context, audit.top20)
                messages += ChatMessage(false, "Exported CSV (${audit.top20.size} items).")
            }
            is RouteAction.StopScan -> { SmartShopAccessibilityService.stopScan(); messages += ChatMessage(false, "Scan stopped.") }
            is RouteAction.ShowFiltered -> messages += ChatMessage(false, "Filtered out ${audit.rejectedTotal}: ${audit.rejectedCountsByReason.entries.joinToString { "${it.key}: ${it.value}" }}")
            is RouteAction.ShowCheapest -> messages += ChatMessage(false, top3.minByOrNull { it.candidate.landedCostHkd }?.let { "Cheapest: ${it.candidate.title.take(40)} (HK$${it.candidate.landedCostHkd.toInt()})" } ?: "No items yet.")
            is RouteAction.CompareTop3 -> {
                if (top3.size >= 2) messages += ChatMessage(false, IntelligenceSuite.whyWinnerBeatsRunnerUp(top3[0], top3[1]))
            }
            is RouteAction.StartScan -> startScanAction(action)
            is RouteAction.GeneralChat -> {
                scope.launch {
                    isThinking = true
                    val reply = LlamaBridge.chat(context, text, activeQuery, top3, pinnedProduct)
                    isThinking = false
                    messages += ChatMessage(false, reply ?: "Tap Get Brain (350 MB) above to enable offline Llama chat, or type a product name like \"jacket under 200 rupees\".")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop Manager v4.2", fontWeight = FontWeight.Bold) },
                actions = { AssistChip(onClick = {}, label = { Text(if (cloudCalls == 0) "Offline" else "$cloudCalls cloud") }) }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(10.dp)) {
            // Controls row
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
                FilterChip(selected = useTeluguVoice, onClick = { useTeluguVoice = !useTeluguVoice }, label = { Text(if (useTeluguVoice) "Voice: తె" else "Voice: EN", maxLines = 1) })
                if (isScanning) TextButton(onClick = { SmartShopAccessibilityService.stopScan() }) { Text("Stop", maxLines = 1) }
            }

            // Marketplace toggles
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Marketplace.entries.forEach { mp ->
                    val sel = mp in selectedMarketplaces
                    FilterChip(
                        selected = sel,
                        onClick = { if (sel && selectedMarketplaces.size > 1) selectedMarketplaces.remove(mp) else if (!sel) selectedMarketplaces.add(mp) },
                        label = { Text(mp.displayName, maxLines = 1) }
                    )
                }
            }

            if (modelProgress in 0.01f..0.99f) LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth())
            Text("$statusText • $modelState${if (isThinking) " • Thinking…" else ""}", style = MaterialTheme.typography.labelSmall, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)

            // Voice Confirmation Card (for Telugu / English clarity!)
            pendingVoiceConfirm?.let { confirm ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8E1))) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Confirm Voice Search", fontWeight = FontWeight.Bold)
                        Text("Search for \"${confirm.query}\"${confirm.maxHkd?.let { " under HK$${it.toInt()}" } ?: ""}?", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { pendingVoiceConfirm = null; startScanAction(confirm) }) { Text("Yes, Search") }
                            TextButton(onClick = { input = confirm.query; pendingVoiceConfirm = null }) { Text("Edit") }
                        }
                    }
                }
            }

            // Top-3 Visual Podium with Compose Score Bars!
            if (top3.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    itemsIndexed(top3) { index, report ->
                        val c = report.candidate
                        val badgeColor = when (index) { 0 -> Color(0xFF6A1B9A); 1 -> Color(0xFF1565C0); else -> Color(0xFF2E7D32) }
                        val badgeTitle = when (index) { 0 -> "🏆 #1 WINNER"; 1 -> "🥈 #2 RUNNER-UP"; else -> "🥉 #3 BUDGET" }
                        Card(modifier = Modifier.width(270.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF6F2FA))) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("$badgeTitle [${c.marketplace.displayName}]", fontWeight = FontWeight.Bold, color = badgeColor, style = MaterialTheme.typography.labelMedium)
                                Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                Text("HK$${c.landedCostHkd.toInt()} • ${c.salesVolume ?: "N/A"} sold • Score ${c.finalScore.toInt()}/100", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                if (index == 0 && top3.size >= 2) {
                                    Text(IntelligenceSuite.whyWinnerBeatsRunnerUp(report, top3[1]), style = MaterialTheme.typography.labelSmall, color = Color(0xFF1B5E20))
                                }
                                Spacer(Modifier.height(4.dp))
                                ScoreBar("Price", c.priceScore, Color(0xFF10B981))
                                ScoreBar("Sales", c.salesScore, Color(0xFF3B82F6))
                                ScoreBar("Trust", c.trustScore, Color(0xFFF59E0B))
                                ScoreBar("Safety", c.safetyScore, Color(0xFF8B5CF6))
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TextButton(onClick = { pinnedProduct = c.title; messages += ChatMessage(false, "Discussing #${index + 1}: \"${c.title.take(32)}\". Ask me anything about it!") }) { Text("Discuss", maxLines = 1) }
                                    TextButton(onClick = {
                                        scope.launch { db.dao().markOwned(OwnedGearEntity(title = c.title, marketplace = c.marketplace.name, paidHkd = c.landedCostHkd)) }
                                        Toast.makeText(context, "Saved to Owned Gear!", Toast.LENGTH_SHORT).show()
                                    }) { Text("Bought", maxLines = 1) }
                                    TextButton(onClick = { tts?.speak("${badgeTitle}. ${c.title}. HK ${c.landedCostHkd.toInt()} dollars.", TextToSpeech.QUEUE_FLUSH, null, null) }) { Text("Read", maxLines = 1) }
                                }
                            }
                        }
                    }
                }
            }

            // Chat stream
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(messages) { msg ->
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart) {
                        Text(
                            text = msg.text,
                            modifier = Modifier.background(if (msg.isUser) Color(0xFF4F46E5) else Color(0xFFECE6F0), RoundedCornerShape(10.dp)).padding(9.dp),
                            color = if (msg.isUser) Color.White else Color.Black,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Input + Voice Mic + Send
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (useTeluguVoice) "te-IN" else "en-IN")
                        putExtra(RecognizerIntent.EXTRA_PROMPT, if (useTeluguVoice) "తెలుగులో చెప్పండి..." else "Speak your shopping request...")
                    }
                    runCatching { voiceLauncher.launch(intent) }.onFailure { Toast.makeText(context, "Voice recognizer unavailable", Toast.LENGTH_SHORT).show() }
                }) { Text("🎤") }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("jacket under 200 rupees, ESP32-S3...") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(onClick = { sendMessage(input) }) { Text("Send", maxLines = 1) }
            }
        }
    }
}
