package com.smartshop.ranker

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.llm.LlamaBridge
import com.smartshop.ranker.llm.ModelManager
import com.smartshop.ranker.memory.AppDatabase
import com.smartshop.ranker.memory.ReceiptVaultEntity
import com.smartshop.ranker.memory.ScannedItemEntity
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import com.smartshop.ranker.service.SmartShopAccessibilityService
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

private val BgDark = Color(0xFF0B1120)
private val CardDark = Color(0xFF162032)
private val CardElevated = Color(0xFF1E293B)
private val AccentEmerald = Color(0xFF10B981)
private val AccentIndigo = Color(0xFF6366F1)
private val AccentAmber = Color(0xFFF59E0B)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingShare(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BgDark, surface = CardDark, primary = AccentEmerald)) {
                SmartShopExecutiveDashboard()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShare(intent)
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val dao = AppDatabase.getInstance(applicationContext).dao()
        when {
            intent.type == "text/plain" -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val c = ProductParser.parseSharedText(shared) ?: return
                lifecycleScope.launch {
                    dao.insertItem(
                        ScannedItemEntity(
                            keyword = c.keyword,
                            marketplace = c.marketplace.name,
                            title = c.title,
                            currencySymbol = c.currencySymbol,
                            totalPrice = c.totalPrice,
                            landedCostHkd = c.landedCostHkd,
                            rating = c.rating,
                            salesVolume = c.salesVolume,
                            productUrl = c.productUrl,
                            itemId = null
                        )
                    )
                }
                Toast.makeText(this, "Imported link into pipeline!", Toast.LENGTH_SHORT).show()
            }
            intent.type?.startsWith("image/") == true -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
                lifecycleScope.launch {
                    val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                    runCatching {
                        val text = recognizer.process(InputImage.fromFilePath(applicationContext, uri)).await().text
                        ProductParser.parseSharedText(text, "Screenshot")?.let { c ->
                            dao.insertItem(
                                ScannedItemEntity(
                                    keyword = c.keyword,
                                    marketplace = c.marketplace.name,
                                    title = c.title,
                                    currencySymbol = c.currencySymbol,
                                    totalPrice = c.totalPrice,
                                    landedCostHkd = c.landedCostHkd,
                                    rating = c.rating,
                                    salesVolume = c.salesVolume,
                                    productUrl = c.productUrl,
                                    itemId = null
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SleekScoreBar(label: String, value: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = TextMuted, fontSize = 11.sp, modifier = Modifier.width(46.dp))
        Box(modifier = Modifier.weight(1f).height(6.dp).clip(CircleShape).background(Color(0xFF0F172A))) {
            Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0.06f, 1f)).clip(CircleShape).background(color))
        }
        Text(" ${(value * 100).toInt()}%", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(34.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopExecutiveDashboard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }

    val rawItems by db.dao().observeItems().collectAsState(initial = emptyList())
    val receipts by db.dao().observeReceipts().collectAsState(initial = emptyList())
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isScanning by SmartShopAccessibilityService.isScanning.collectAsState()
    val scannedCount by SmartShopAccessibilityService.scannedCount.collectAsState()
    val scanDoneCount by SmartShopAccessibilityService.scanCompleteCounter.collectAsState()
    val modelState by ModelManager.state.collectAsState()
    val modelProgress by ModelManager.progress.collectAsState()

    var input by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf("") }
    var activeMaxHkd by remember { mutableStateOf<Double?>(null) }
    var useTeluguVoice by remember { mutableStateOf(false) }
    var blindBuyOnly by remember { mutableStateOf(false) }
    var showTop20Drawer by remember { mutableStateOf(false) }
    var activeCardVisa by remember { mutableStateOf(true) }
    var isThinking by remember { mutableStateOf(false) }
    var brainVerdict by remember { mutableStateOf<String?>(null) }
    val selectedStores = remember { mutableStateListOf(Marketplace.TAOBAO) }

    val activeCards = if (activeCardVisa) listOf(CardPerk("Visa 5%", 5.0)) else emptyList()

    val pipeline = remember(rawItems, activeCardVisa, activeMaxHkd) {
        val domain = rawItems.map { e ->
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
                productUrl = e.productUrl,
                itemId = e.itemId,
                capturedAt = e.capturedAt
            )
        }
        IntelligenceSuite.runPipeline(domain, activeCards, maxHkdBudget = activeMaxHkd)
    }

    val displayedWinners = if (blindBuyOnly) pipeline.top3.take(1) else pipeline.top3

    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status -> if (status == TextToSpeech.SUCCESS) instance?.language = Locale.US }
        instance
    }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(false, "Ready. Tell me what you want (e.g., \"shoes under 40 HKD\" or \"jacket under 100\"). I will scan up to 100 listings, filter scams, rank the Top 20, and use your on-device Brain to pick the Top 3.")
        )
    }

    // Automatically pass Top 20 into Qwen2.5-0.5B Brain when scan completes!
    LaunchedEffect(scanDoneCount) {
        if (scanDoneCount > 0 && pipeline.top20.isNotEmpty()) {
            messages += ChatMessage(false, "Scanned ${pipeline.totalScanned} items → filtered ${pipeline.rejectedCount} bad listings → sending Top ${pipeline.top20.size} to Qwen2.5 Brain...")
            isThinking = true
            val verdict = LlamaBridge.rankTop20ToTop3(context, activeQuery, pipeline.top20)
            isThinking = false
            brainVerdict = verdict
            if (verdict != null) {
                messages += ChatMessage(false, "🧠 Brain Top-3 Decision:\n$verdict")
$verdict")
            } else {
                messages += ChatMessage(false, "Top 3 visual podium is ready above! (Tap Get Brain in the top bar for AI reasoning commentary.)")
            }
        } else if (scanDoneCount > 0) {
            messages += ChatMessage(false, "Scan finished (${pipeline.totalScanned} seen), 0 items matched your budget/safety rules. Try raising your budget slightly.")
        }
    }

    fun sendMessage(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        messages += ChatMessage(true, text)
        input = ""
        when (val action = RuleRouter.route(text)) {
            is RouteAction.StopScan -> {
                SmartShopAccessibilityService.stopScan()
                messages += ChatMessage(false, "Scan stopped.")
            }
            is RouteAction.BuildBom -> {
                val parts = IntelligenceSuite.buildProjectBom(action.goal)
                messages += ChatMessage(false, "🔧 Project BOM:\n" + parts.joinToString("\n") { "• ${it.first} (${it.second})" })
            }
            is RouteAction.StartAutonomousScan -> {
                activeQuery = action.query
                activeMaxHkd = action.maxHkd
                brainVerdict = null
                val targets = action.explicitMarketplaces ?: selectedStores.toList().ifEmpty { listOf(Marketplace.TAOBAO) }

                if (!SmartShopAccessibilityService.isBound) {
                    messages += ChatMessage(false, "Tap the red Co-Pilot: OFF pill at the top first so I can scroll and collect 100 items automatically.")
                    return
                }

                scope.launch { db.dao().clearItems() }
                SmartShopAccessibilityService.startAutonomousScan(action.query, targets, targetTotal = 100)
                val bText = action.maxHkd?.let { " ≤ HK$${it.toInt()}" } ?: ""
                messages += ChatMessage(false, "Launching autonomous 100-item hunt across ${targets.joinToString(" + ") { it.displayName }} for \"${action.query}\"$bText...")
            }
            is RouteAction.GeneralChat -> {
                scope.launch {
                    isThinking = true
                    val reply = LlamaBridge.chat(context, text, pipeline.top3)
                    isThinking = false
                    messages += ChatMessage(false, reply ?: "Type a product request like \"jacket under 100\" or tap Get Brain to enable offline AI chat.")
                }
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                sendMessage(RuleRouter.normalizeToEnglish(spoken))
            }
        }
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("SmartShop AI", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                    Text("100 Scanned → Top 20 → Brain Top 3", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val armed = SmartShopAccessibilityService.isBound
                    Surface(
                        shape = CircleShape,
                        color = if (armed) Color(0xFF064E3B) else Color(0xFF7F1D1D),
                        modifier = Modifier.clickable {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                        }
                    ) {
                        Text(
                            text = if (armed) "● Co-Pilot ON" else "● Co-Pilot OFF",
                            color = if (armed) AccentEmerald else Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = CardElevated,
                        modifier = Modifier.clickable { scope.launch { ModelManager.downloadResumable(context) } }
                    ) {
                        Text(
                            text = if (ModelManager.isModelReady(context)) "🧠 Ready" else "⬇ Brain",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
            // Store Selector Bar (Taobao, Amazon, Flipkart, Pinduoduo)
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Marketplace.entries.forEach { mp ->
                    val active = mp in selectedStores
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AccentIndigo else CardDark,
                        border = BorderStroke(1.dp, if (active) Color(0xFF818CF8) else Color(0xFF334155)),
                        modifier = Modifier.clickable {
                            if (active && selectedStores.size > 1) selectedStores.remove(mp)
                            else if (!active) selectedStores.add(mp)
                        }
                    ) {
                        Text(
                            text = if (active) "✓ ${mp.displayName}" else mp.displayName,
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (activeCardVisa) Color(0xFF064E3B) else CardDark,
                    modifier = Modifier.clickable { activeCardVisa = !activeCardVisa }
                ) {
                    Text("Visa -5%", color = if (activeCardVisa) AccentEmerald else TextMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (useTeluguVoice) Color(0xFF312E81) else CardDark,
                    modifier = Modifier.clickable { useTeluguVoice = !useTeluguVoice }
                ) {
                    Text(if (useTeluguVoice) "Mic: తె" else "Mic: EN", color = TextPrimary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }

            Spacer(Modifier.height(8.dp))

            // Pipeline Status Banner
            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isScanning) "⚡ $statusText" else "Pipeline: ${pipeline.totalScanned} scanned • Top ${pipeline.top20.size} • Vault ${receipts.size}",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("$modelState${if (isThinking) " • Brain analyzing Top 20…" else ""}", color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (modelProgress in 0.01f..0.99f) {
                            LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), color = AccentEmerald)
                        }
                    }
                    if (isScanning) {
                        TextButton(onClick = { SmartShopAccessibilityService.stopScan() }) { Text("Stop", color = Color(0xFFF87171), fontWeight = FontWeight.Bold) }
                    } else if (pipeline.top20.isNotEmpty()) {
                        Row {
                            TextButton(onClick = { blindBuyOnly = !blindBuyOnly }) { Text(if (blindBuyOnly) "Top 3" else "#1 Only", color = AccentEmerald, fontSize = 11.sp) }
                            TextButton(onClick = { showTop20Drawer = !showTop20Drawer }) { Text("Top 20 (${pipeline.top20.size})", color = Color(0xFF93C5FD), fontSize = 11.sp) }
                        }
                    }
                }
            }

            // Hero Top-3 Visual Podium
            if (displayedWinners.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    itemsIndexed(displayedWinners) { idx, c ->
                        val medalColor = when (idx) { 0 -> AccentAmber; 1 -> Color(0xFFCBD5E1); else -> Color(0xFFD97706) }
                        val medalTitle = when (idx) { 0 -> "🏆 #1 WINNER"; 1 -> "🥈 #2 RUNNER-UP"; else -> "🥉 #3 VALUE" }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = CardElevated,
                            border = BorderStroke(1.dp, if (idx == 0) AccentEmerald else Color(0xFF334155)),
                            modifier = Modifier.width(if (blindBuyOnly) 340.dp else 290.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text("$medalTitle • ${c.marketplace.displayName}", color = medalColor, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp)
                                    Text("${c.finalScore.toInt()}/100", color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(c.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                Text("HK$${c.effectiveCostHkd.toInt()} effective • ${c.salesVolume ?: "N/A"} sold • ${c.durabilityHint}", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(6.dp))
                                SleekScoreBar("Price", c.priceScore, Color(0xFF10B981))
                                SleekScoreBar("Sales", c.salesScore, Color(0xFF3B82F6))
                                SleekScoreBar("Trust", c.trustScore, Color(0xFFF59E0B))
                                SleekScoreBar("Safety", c.safetyScore, Color(0xFF8B5CF6))
                                Spacer(Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            val targetUrl = c.productUrl ?: "https://s.taobao.com/search?q=${Uri.encode(c.title)}"
                                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                    ) { Text("Open", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    TextButton(onClick = {
                                        val qZh = IntelligenceSuite.askSellerZh(c.title, "${c.currencySymbol}${c.totalPrice}")
                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AskZH", qZh))
                                        Toast.makeText(context, "Copied Chinese check!", Toast.LENGTH_SHORT).show()
                                    }) { Text("Ask ZH", color = TextPrimary, fontSize = 11.sp) }
                                    TextButton(onClick = {
                                        scope.launch { db.dao().saveReceipt(ReceiptVaultEntity(title = c.title, marketplace = c.marketplace.name, paidHkd = c.effectiveCostHkd)) }
                                        Toast.makeText(context, "Saved to Receipt Vault!", Toast.LENGTH_SHORT).show()
                                    }) { Text("Bought", color = TextPrimary, fontSize = 11.sp) }
                                    TextButton(onClick = {
                                        tts?.speak("$medalTitle. ${c.title}. Effective price HK ${c.effectiveCostHkd.toInt()} dollars.", TextToSpeech.QUEUE_FLUSH, null, null)
                                    }) { Text("Read", color = TextPrimary, fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            }

            // Expandable Top 20 Shortlist (what was sent to the Brain)
            if (showTop20Drawer && pipeline.top20.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp)) {
                    LazyColumn(modifier = Modifier.padding(8.dp)) {
                        itemsIndexed(pipeline.top20) { i, item ->
                            Text(
                                text = "#${i + 1} [${item.marketplace.displayName}] HK$${item.effectiveCostHkd.toInt()} • ${item.title.take(42)} (${item.finalScore.toInt()} pts)",
                                color = if (i < 3) AccentEmerald else TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Assistant Conversation Stream
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(messages) { msg ->
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (msg.isUser) Brush.horizontalGradient(listOf(AccentIndigo, Color(0xFF4F46E5)))
                                    else Brush.horizontalGradient(listOf(CardDark, CardElevated))
                                )
                                .padding(11.dp)
                        ) {
                            Text(text = msg.text, color = TextPrimary, fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Bottom Command Bar (Voice Mic + Input + Send)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = CircleShape,
                    color = CardElevated,
                    modifier = Modifier.size(46.dp).clickable {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (useTeluguVoice) "te-IN" else "en-IN")
                        }
                        runCatching { voiceLauncher.launch(intent) }.onFailure { Toast.makeText(context, "Voice unavailable", Toast.LENGTH_SHORT).show() }
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) { Text("🎤", fontSize = 18.sp) }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("shoes under 40 HKD, jacket under 100...", color = TextMuted, fontSize = 13.sp) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentEmerald,
                        unfocusedBorderColor = Color(0xFF334155)
                    )
                )
                Button(
                    onClick = { sendMessage(input) },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgDark),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text("Go", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}
