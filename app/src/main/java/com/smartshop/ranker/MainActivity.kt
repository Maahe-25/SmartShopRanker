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
import androidx.activity.enableEdgeToEdge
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
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.smartshop.ranker.domain.*
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.intelligence.ComparisonAnalyzer
import com.smartshop.ranker.intelligence.IntelligenceSuite
import com.smartshop.ranker.intelligence.LifeUpgradesCatalog
import com.smartshop.ranker.llm.LlamaBridge
import com.smartshop.ranker.llm.ModelManager
import com.smartshop.ranker.memory.*
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import com.smartshop.ranker.security.AgentSecurityGateway
import com.smartshop.ranker.service.SmartShopAccessibilityService
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File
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
        enableEdgeToEdge()
        handleIncomingShare(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BgDark, surface = CardDark, primary = AccentEmerald)) {
                SmartShopV130App()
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
                val check = AgentSecurityGateway.validateIncomingPayload(shared)
                val c = ProductParser.parseSharedText(check.sanitizedPayload) ?: return
                lifecycleScope.launch {
                    dao.insertItem(ScannedItemEntity(keyword = c.keyword, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl, itemId = c.itemId))
                }
                Toast.makeText(this, "Imported verified product link!", Toast.LENGTH_SHORT).show()
            }
            intent.type?.startsWith("image/") == true -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
                lifecycleScope.launch {
                    val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                    runCatching {
                        val text = recognizer.process(InputImage.fromFilePath(applicationContext, uri)).await().text
                        ProductParser.parseSharedText(text, "Screenshot")?.let { c ->
                            dao.insertItem(ScannedItemEntity(keyword = c.keyword, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl, itemId = c.itemId))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreBar(label: String, value: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, color = TextMuted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.width(52.dp))
        Box(modifier = Modifier.weight(1f).height(5.dp).clip(CircleShape).background(Color(0xFF0F172A))) {
            Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0.06f, 1f)).clip(CircleShape).background(color))
        }
        Text(" ${(value * 100).toInt()}%", color = TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.width(34.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopV130App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val db = remember { AppDatabase.getInstance(context) }

    val rawItems by db.dao().observeItems().collectAsState(initial = emptyList())
    val cartEntities by db.dao().observeCart().collectAsState(initial = emptyList())
    val receipts by db.dao().observeReceipts().collectAsState(initial = emptyList())
    val alerts by db.dao().observeAlerts().collectAsState(initial = emptyList())
    val armed by SmartShopAccessibilityService.isBoundFlow.collectAsState()
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isScanning by SmartShopAccessibilityService.isScanning.collectAsState()
    val scanDoneCount by SmartShopAccessibilityService.scanCompleteCounter.collectAsState()
    val modelState by ModelManager.state.collectAsState()
    val modelProgress by ModelManager.progress.collectAsState()

    var currentFolder by remember { mutableStateOf(AppFolder.HOME) }
    var selectedPriority by remember { mutableStateOf(ShoppingPriority.BALANCED) }
    var voiceLang by remember { mutableStateOf(VoiceLanguage.ENGLISH) }
    var voiceTargetIsDebate by remember { mutableStateOf(false) }
    var agentPhase by remember { mutableStateOf(AgentPhase.IDLE) }
    var riskTolerance by remember { mutableStateOf(0.5f) }
    var hitlThresholdHkd by remember { mutableStateOf(300.0) }
    var input by remember { mutableStateOf("") }
    var debateInput by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf("") }
    var activeMaxHkd by remember { mutableStateOf<Double?>(null) }
    var bomInput by remember { mutableStateOf("design a drone") }
    var activeCardVisa by remember { mutableStateOf(true) }
    var activeCardAlipay by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }
    var shadowPlan by remember { mutableStateOf<ShadowCheckoutPlan?>(null) }
    var sandboxInput by remember { mutableStateOf("") }
    var sandboxResult by remember { mutableStateOf("Paste any payload to test Zero-Trust validation.") }
    val selectedStores = remember { mutableStateListOf(Marketplace.TAOBAO) }
    val compareIds = remember { mutableStateListOf<Long>() }

    val approvals = remember {
        mutableStateListOf(
            ApprovalRequest("a1", "CHECKOUT", "Shadow-mode cart auto-buy above HK$300", "HIGH"),
            ApprovalRequest("a2", "EMAIL", "Draft cancellation for unused subscription", "MED")
        )
    }
    val feedCards = remember { mutableStateListOf(*LifeUpgradesCatalog.defaultProactiveFeed().toTypedArray()) }

    val activeCards = buildList {
        if (activeCardVisa) add(CardPerk("Visa 5%", 5.0, fxFeePercent = 1.95))
        if (activeCardAlipay) add(CardPerk("AlipayHK 3%", 3.0, fxFeePercent = 0.0))
    }

    val pipeline = remember(rawItems, activeCardVisa, activeCardAlipay, activeMaxHkd, selectedPriority, riskTolerance) {
        val domain = rawItems.map { e ->
            ProductCandidate(
                id = e.id, keyword = e.keyword,
                marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO),
                title = e.title, currencySymbol = e.currencySymbol, totalPrice = e.totalPrice,
                landedCostHkd = e.landedCostHkd, rating = e.rating, salesVolume = e.salesVolume,
                productUrl = e.productUrl, itemId = e.itemId, capturedAt = e.capturedAt
            )
        }
        IntelligenceSuite.runPipeline(domain, activeCards, maxHkdBudget = activeMaxHkd, priority = selectedPriority, riskTolerance = riskTolerance)
    }

    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status -> if (status == TextToSpeech.SUCCESS) instance?.language = Locale.US }
        instance
    }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(false, "SmartShop AI v13.0 ready! Explore ⚡ Feed, 💡 10 Life Upgrades, ✅ Approvals, 🇭🇰 HK Local Hub, and direct-link-prioritized Top 5.")
        )
    }
    val debateMessages = remember {
        mutableStateListOf(
            ChatMessage(false, "Co-Pilot Debate ready! Tap the 🎤 mic (EN/TE/ZH/DE) or type to question your Top 5.")
        )
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val mime = context.contentResolver.getType(uri) ?: ""
                if (mime.startsWith("image/")) {
                    val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                    val text = runCatching { recognizer.process(InputImage.fromFilePath(context, uri)).await().text }.getOrDefault("")
                    ProductParser.parseSharedText(text, "UploadedImage")?.let { c ->
                        db.dao().insertItem(ScannedItemEntity(keyword = c.keyword, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl, itemId = c.itemId))
                        messages += ChatMessage(false, "📷 Extracted: ${c.title.take(40)}")
                    }
                } else {
                    messages += ChatMessage(false, "📄 Loaded file into Project Planner.")
                }
            }
        }
    }

    LaunchedEffect(scanDoneCount) {
        if (scanDoneCount > 0 && pipeline.top100.isNotEmpty()) {
            agentPhase = AgentPhase.SYNTHESIS
            val winner = pipeline.top5.firstOrNull()
            messages += ChatMessage(false, "${pipeline.transparencyReport}\nTop ${pipeline.top5.size} ready!")
            if (winner != null) {
                tts?.speak("Scan complete. Top pick is ${winner.title.take(36)} on ${winner.marketplace.displayName} for HK ${winner.effectiveCostHkd.toInt()} dollars.", TextToSpeech.QUEUE_FLUSH, null, null)
            }
            isThinking = true
            val verdict = LlamaBridge.rankTop100ToTop5(context, activeQuery, selectedPriority, pipeline.top100)
            isThinking = false
            agentPhase = AgentPhase.IDLE
            if (verdict != null) messages += ChatMessage(false, "🧠 Brain Top-5 Picks:\n$verdict")
        }
    }

    fun sendDebate(raw: String) {
        val check = AgentSecurityGateway.validateIncomingPayload(raw)
        val q = check.sanitizedPayload.trim()
        if (q.isEmpty()) return
        debateMessages += ChatMessage(true, q)
        debateInput = ""
        scope.launch {
            val ans = LlamaBridge.chat(context, q, pipeline.top5) ?: ComparisonAnalyzer.defendRanking(pipeline.top5, q)
            debateMessages += ChatMessage(false, ans)
        }
    }

    fun sendMessage(raw: String) {
        val check = AgentSecurityGateway.validateIncomingPayload(raw)
        val text = check.sanitizedPayload.trim()
        if (text.isEmpty()) return
        messages += ChatMessage(true, text)
        if (!check.safe) messages += ChatMessage(false, "🛡️ Zero-Trust Gateway stripped: ${check.blockedPatterns.joinToString()}")
        input = ""
        agentPhase = AgentPhase.PERCEPTION
        when (val action = RuleRouter.route(text)) {
            is RouteAction.StopScan -> { SmartShopAccessibilityService.stopScan(); agentPhase = AgentPhase.IDLE }
            is RouteAction.OpenFolder -> { currentFolder = action.folder; agentPhase = AgentPhase.IDLE }
            is RouteAction.BuildBom -> { bomInput = action.goal; currentFolder = AppFolder.BOM; agentPhase = AgentPhase.IDLE }
            is RouteAction.StartAutonomousScan -> {
                agentPhase = AgentPhase.STRATEGY
                activeQuery = action.query
                activeMaxHkd = action.maxHkd
                action.detectedPriority?.let { selectedPriority = it }
                val targets = action.explicitMarketplaces ?: selectedStores.toList().ifEmpty { listOf(Marketplace.TAOBAO) }
                if (!armed) {
                    agentPhase = AgentPhase.IDLE
                    messages += ChatMessage(false, "Tap ● OFF at top right to arm Co-Pilot in Accessibility Settings first.")
                    return
                }
                scope.launch { db.dao().clearItems() }
                agentPhase = AgentPhase.EXECUTING
                SmartShopAccessibilityService.startAutonomousScan(action.query, targets, targetTotal = 120)
                messages += ChatMessage(false, "Layer 1 cleaned → \"${action.query}\" | Capturing Top 5 direct links...")
            }
            is RouteAction.GeneralChat -> {
                scope.launch {
                    isThinking = true
                    val reply = LlamaBridge.chat(context, text, pipeline.top5) ?: ComparisonAnalyzer.defendRanking(pipeline.top5, text)
                    isThinking = false
                    agentPhase = AgentPhase.IDLE
                    messages += ChatMessage(false, reply)
                }
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                val normalized = RuleRouter.normalizeToEnglish(spoken)
                if (voiceTargetIsDebate) sendDebate(normalized) else sendMessage(normalized)
            }
        }
    }

    fun launchVoice(forDebate: Boolean) {
        voiceTargetIsDebate = forDebate
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, voiceLang.bcp47)
        }
        runCatching { voiceLauncher.launch(intent) }.onFailure { Toast.makeText(context, "Voice unavailable", Toast.LENGTH_SHORT).show() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = CardDark, modifier = Modifier.width(275.dp)) {
                LazyColumn(modifier = Modifier.statusBarsPadding().padding(12.dp)) {
                    item {
                        Text("SmartShop AI v13.0", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                        Text("Life-Ops • Zero-Trust • Direct Links", color = AccentEmerald, fontSize = 10.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    items(AppFolder.entries) { folder ->
                        val selected = currentFolder == folder
                        val badge = when {
                            folder == AppFolder.CART && cartEntities.isNotEmpty() -> " (${cartEntities.size})"
                            folder == AppFolder.APPROVALS && approvals.any { it.status == "PENDING" } -> " (${approvals.count { it.status == "PENDING" }})"
                            else -> ""
                        }
                        NavigationDrawerItem(
                            label = { Text("${folder.icon}  ${folder.title}$badge", color = TextPrimary, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                            selected = selected,
                            onClick = { currentFolder = folder; scope.launch { drawerState.close() } },
                            colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF312E81), unselectedContainerColor = Color.Transparent),
                            modifier = Modifier.padding(vertical = 1.dp)
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            containerColor = BgDark,
            topBar = {
                Row(
                    modifier = Modifier.fillMaxWidth().background(CardDark).statusBarsPadding().padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) { Text("☰", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(currentFolder.title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text("${agentPhase.label} • ${voiceLang.shortCode} • ${selectedPriority.shortTag}", color = AccentEmerald, fontSize = 10.sp, maxLines = 1, softWrap = false)
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (armed) Color(0xFF064E3B) else Color(0xFF7F1D1D),
                        modifier = Modifier.clickable { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
                    ) {
                        Text(if (armed) "● ON" else "● OFF", color = if (armed) AccentEmerald else Color(0xFFFCA5A5), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Surface(shape = CircleShape, color = CardElevated, modifier = Modifier.clickable { currentFolder = AppFolder.SETTINGS }) {
                        Text(if (ModelManager.isModelReady(context)) "🧠" else "⬇", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                    }
                }
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                when (currentFolder) {
                    AppFolder.HOME -> {
                        Column(modifier = Modifier.fillMaxSize()) {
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
                                    ) { Text(if (active) "✓ ${mp.displayName}" else mp.displayName, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)) }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ShoppingPriority.entries.forEach { p ->
                                    val active = selectedPriority == p
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (active) Color(0xFF065F46) else CardDark,
                                        border = BorderStroke(1.dp, if (active) AccentEmerald else Color(0xFF334155)),
                                        modifier = Modifier.clickable { selectedPriority = p }
                                    ) { Text(p.shortTag, color = if (active) Color.White else TextMuted, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(if (isScanning) "⚡ $statusText" else "${pipeline.totalScanned} scanned • Top ${pipeline.top100.size} • ${pipeline.top5.count { it.hasDirectLink }}/5 🔗", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("$modelState${if (isThinking) " • Thinking…" else ""}", color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (isScanning) TextButton(onClick = { SmartShopAccessibilityService.stopScan() }) { Text("Stop", color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    else TextButton(onClick = { currentFolder = AppFolder.IDEAS }) { Text("Ideas", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            if (pipeline.top5.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    itemsIndexed(pipeline.top5) { idx, c ->
                                        val badge = when (idx) { 0 -> "🏆 #1"; 1 -> "🥈 #2"; 2 -> "🥉 #3"; else -> "#${idx + 1}" }
                                        Surface(
                                            shape = RoundedCornerShape(16.dp), color = CardElevated,
                                            border = BorderStroke(1.dp, if (idx == 0) AccentEmerald else Color(0xFF334155)),
                                            modifier = Modifier.width(292.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(12.dp)) {
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text("$badge • ${c.marketplace.displayName}${if (c.hasDirectLink) " 🔗 DIRECT" else ""}", color = if (c.hasDirectLink) AccentEmerald else AccentAmber, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp)
                                                    Text("${c.finalScore.toInt()}/100", color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                                Text(c.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 4.dp))
                                                Text("HK$${c.effectiveCostHkd.toInt()} • ${c.salesVolume ?: "N/A"} sold • ${c.durabilityHint}", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                Spacer(Modifier.height(4.dp))
                                                ScoreBar("Price", c.priceScore, Color(0xFF10B981))
                                                ScoreBar("Sales", c.salesScore, Color(0xFF3B82F6))
                                                ScoreBar("Safety", c.safetyScore, Color(0xFF8B5CF6))
                                                ScoreBar("Forensic", c.forensicScore, Color(0xFF06B6D4))
                                                Spacer(Modifier.height(4.dp))
                                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    FilledTonalButton(
                                                        onClick = { SmartShopAccessibilityService.openProductNative(context, c.marketplace, c.title, c.itemId, c.productUrl) },
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                                    ) { Text(if (c.hasDirectLink) "Open Page" else "Search", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                                    TextButton(onClick = {
                                                        scope.launch { db.dao().addToCart(CartItemEntity(marketplace = c.marketplace.name, title = c.title, effectiveCostHkd = c.effectiveCostHkd, productUrl = c.productUrl, itemId = c.itemId)) }
                                                        Toast.makeText(context, "Added to Cart!", Toast.LENGTH_SHORT).show()
                                                    }) { Text("+ Cart", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                                    TextButton(onClick = {
                                                        val b = IntelligenceSuite.suggestBargainMessage(c.title)
                                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Bargain", b))
                                                        Toast.makeText(context, "Copied coupon request!", Toast.LENGTH_SHORT).show()
                                                    }) { Text("Bargain", color = TextPrimary, fontSize = 11.sp) }
                                                    TextButton(onClick = {
                                                        scope.launch { db.dao().saveReceipt(ReceiptVaultEntity(title = c.title, marketplace = c.marketplace.name, paidHkd = c.effectiveCostHkd)) }
                                                        Toast.makeText(context, "Saved to Vault!", Toast.LENGTH_SHORT).show()
                                                    }) { Text("Bought", color = TextPrimary, fontSize = 11.sp) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(messages) { msg ->
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart) {
                                        Box(
                                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(
                                                if (msg.isUser) Brush.horizontalGradient(listOf(AccentIndigo, Color(0xFF4F46E5)))
                                                else Brush.horizontalGradient(listOf(CardDark, CardElevated))
                                            ).padding(10.dp)
                                        ) { Text(msg.text, color = TextPrimary, fontSize = 13.sp) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(shape = CircleShape, color = CardElevated, modifier = Modifier.size(42.dp).clickable { filePicker.launch(arrayOf("image/*", "text/csv", "text/plain", "application/pdf")) }) {
                                    Box(contentAlignment = Alignment.Center) { Text("+", color = AccentEmerald, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                                }
                                Surface(shape = CircleShape, color = CardElevated, modifier = Modifier.size(42.dp).clickable { launchVoice(forDebate = false) }) {
                                    Box(contentAlignment = Alignment.Center) { Text("🎤", fontSize = 16.sp) }
                                }
                                OutlinedTextField(
                                    value = input, onValueChange = { input = it },
                                    placeholder = { Text("Speak (${voiceLang.shortCode}) or type...", color = TextMuted, fontSize = 12.sp) },
                                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, focusedBorderColor = AccentEmerald, unfocusedBorderColor = Color(0xFF334155))
                                )
                                Button(onClick = { sendMessage(input) }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgDark), modifier = Modifier.height(50.dp)) { Text("Go", fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }

                    AppFolder.FEED -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(feedCards) { card ->
                                Surface(shape = RoundedCornerShape(14.dp), color = CardDark, border = BorderStroke(1.dp, Color(0xFF334155)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(card.category, color = AccentAmber, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                        Text(card.title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text(card.detail, color = TextMuted, fontSize = 12.sp)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = { currentFolder = AppFolder.HOME; sendMessage(card.actionQuery) }) { Text(card.actionLabel, fontSize = 11.sp) }
                                            TextButton(onClick = { feedCards.remove(card) }) { Text("Dismiss", color = TextMuted, fontSize = 11.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.IDEAS -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LifeUpgradesCatalog.tenAcceptedLies) { item ->
                                Surface(shape = RoundedCornerShape(14.dp), color = CardDark, border = BorderStroke(1.dp, Color(0xFF334155)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("Replace: ${item.oldHabit}", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                                        Text(item.upgradeName, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text(item.whyBetter, color = TextMuted, fontSize = 12.sp)
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text("Target ≤ HK$${item.targetHkd.toInt()}", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            Button(onClick = {
                                                currentFolder = AppFolder.HOME
                                                sendMessage("${item.searchQuery} under ${item.targetHkd.toInt()} HKD")
                                            }) { Text("Hunt Upgrade", fontSize = 11.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.APPROVALS -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(approvals) { idx, req ->
                                Surface(shape = RoundedCornerShape(14.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("${req.type} • Risk: ${req.riskLevel} • ${req.status}", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(req.summary, color = TextPrimary, fontSize = 13.sp)
                                        if (req.status == "PENDING") {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Button(onClick = { approvals[idx] = req.copy(status = "ALLOWED_ONCE") }) { Text("Allow Once", fontSize = 11.sp) }
                                                OutlinedButton(onClick = { approvals[idx] = req.copy(status = "DENIED") }) { Text("Deny", color = Color(0xFFFCA5A5), fontSize = 11.sp) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.HK_LOCAL -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LifeUpgradesCatalog.hkLocalConnectors) { conn ->
                                Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${conn.name} • ${conn.category}", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            Text(conn.description, color = TextMuted, fontSize = 11.sp)
                                        }
                                        Button(onClick = {
                                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(conn.url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
                                        }) { Text("Open", fontSize = 11.sp) }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.CHATBOT -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                VoiceLanguage.entries.forEach { lang ->
                                    FilterChip(selected = voiceLang == lang, onClick = { voiceLang = lang }, label = { Text(lang.shortCode, fontSize = 11.sp) })
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(debateMessages) { msg ->
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart) {
                                        Box(
                                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(
                                                if (msg.isUser) Brush.horizontalGradient(listOf(AccentIndigo, Color(0xFF4F46E5)))
                                                else Brush.horizontalGradient(listOf(CardDark, CardElevated))
                                            ).padding(12.dp)
                                        ) { Text(msg.text, color = TextPrimary, fontSize = 13.sp) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Surface(shape = CircleShape, color = CardElevated, modifier = Modifier.size(42.dp).clickable { launchVoice(forDebate = true) }) {
                                    Box(contentAlignment = Alignment.Center) { Text("🎤", fontSize = 16.sp) }
                                }
                                OutlinedTextField(
                                    value = debateInput, onValueChange = { debateInput = it },
                                    placeholder = { Text("Speak (${voiceLang.shortCode}) or ask: Why #1 over #2?", color = TextMuted, fontSize = 12.sp) },
                                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, focusedBorderColor = AccentEmerald, unfocusedBorderColor = Color(0xFF334155))
                                )
                                Button(onClick = { sendDebate(debateInput) }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgDark)) { Text("Ask", fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }

                    AppFolder.CART -> {
                        val domainCart = cartEntities.map { e ->
                            ProductCandidate(
                                id = e.id, keyword = "Cart",
                                marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO),
                                title = e.title, totalPrice = e.effectiveCostHkd, effectiveCostHkd = e.effectiveCostHkd,
                                productUrl = e.productUrl, itemId = e.itemId
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                            if (domainCart.isEmpty()) Text("Universal Cart is empty. Tap '+ Cart' on any Top-5 card.", color = TextMuted)
                            else {
                                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(domainCart) { c ->
                                        Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text("[${c.marketplace.displayName}] ${c.title}", color = TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text("HK$${c.effectiveCostHkd.toInt()}", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                }
                                                TextButton(onClick = { scope.launch { db.dao().removeFromCart(c.id) } }) { Text("Remove", color = Color(0xFFFCA5A5), fontSize = 11.sp) }
                                            }
                                        }
                                    }
                                }
                                Button(onClick = { shadowPlan = AgentSecurityGateway.buildShadowCheckout(domainCart, hitlThresholdHkd) }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Simulate Shadow-Mode Checkout (${domainCart.size} items)")
                                }
                                shadowPlan?.let { plan ->
                                    Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF064E3B), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text("Token: ${plan.virtualCardToken}", color = TextPrimary, fontSize = 11.sp)
                                            Text("Total: HK$${plan.totalHkd.toInt()} (saved HK$${plan.estimatedDiscountHkd.toInt()})", color = AccentEmerald, fontWeight = FontWeight.Bold)
                                            Text("HITL: ${if (plan.requiresHitlApproval) "REQUIRED • Code ${plan.confirmationCode}" else "AUTO"}", color = AccentAmber, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.TOP_100 -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(pipeline.top100) { i, c ->
                                Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("#${i + 1} [${c.marketplace.displayName}]${if (c.hasDirectLink) " 🔗" else ""} ${c.title}", color = TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("HK$${c.effectiveCostHkd.toInt()} • ${c.salesVolume ?: 0} sold • ${c.finalScore.toInt()} pts", color = AccentEmerald, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { SmartShopAccessibilityService.openProductNative(context, c.marketplace, c.title, c.itemId, c.productUrl) }) {
                                            Text(if (c.hasDirectLink) "Open" else "Search", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.COMPARE -> {
                        val chosen = if (compareIds.size >= 2) pipeline.top100.filter { it.id in compareIds } else pipeline.top5.take(3)
                        val insight = remember(chosen, selectedPriority) { ComparisonAnalyzer.analyze(chosen, selectedPriority) }
                        if (insight == null) Text("Run a scan first.", color = TextMuted)
                        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF064E3B), modifier = Modifier.fillMaxWidth()) {
                                Text(insight.headline, color = TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp))
                            }
                            chosen.forEach { c ->
                                Surface(shape = RoundedCornerShape(12.dp), color = CardElevated, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("${c.marketplace.displayName} • HK$${c.effectiveCostHkd.toInt()} • ${c.finalScore.toInt()}/100", color = AccentEmerald, fontSize = 11.sp)
                                        Text(c.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2)
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.BOM -> {
                        val parts = IntelligenceSuite.buildProjectBom(bomInput)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = bomInput, onValueChange = { bomInput = it }, label = { Text("Project Goal") }, modifier = Modifier.fillMaxWidth())
                            parts.forEach { (part, note) ->
                                Surface(shape = RoundedCornerShape(10.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(part, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            Text(note, color = AccentEmerald, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { currentFolder = AppFolder.HOME; sendMessage(part) }) { Text("Hunt", color = AccentAmber) }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.VAULT -> {
                        if (receipts.isEmpty()) Text("No purchases saved yet.", color = TextMuted)
                        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(receipts) { r ->
                                Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("${r.marketplace} • HK$${r.paidHkd.toInt()}", color = AccentEmerald, fontSize = 11.sp)
                                        Text(r.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2)
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.ALERTS -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (activeQuery.isNotBlank()) {
                                    scope.launch { db.dao().saveAlert(PriceAlertEntity(query = activeQuery, targetHkd = activeMaxHkd ?: 100.0, marketplacesCsv = selectedStores.joinToString(",") { it.name })) }
                                    Toast.makeText(context, "Saved alert!", Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("Save Price-Drop Alert") }
                            alerts.forEach { a ->
                                Surface(shape = RoundedCornerShape(10.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Text("🔔 ${a.query} ≤ HK$${a.targetHkd.toInt()}", color = TextPrimary, modifier = Modifier.padding(12.dp))
                                }
                            }
                        }
                    }

                    AppFolder.SECURITY -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("🛡️ Active Security Guardrails (v13.0)", color = AccentEmerald, fontWeight = FontWeight.Bold)
                                    Text("• Zero-Trust Schema Gateway: Active", color = TextPrimary, fontSize = 12.sp)
                                    Text("• Single-Use Virtual Tokens: VTOK-*", color = TextPrimary, fontSize = 12.sp)
                                    Text("• HITL Approval Limit: HK$${hitlThresholdHkd.toInt()}", color = TextPrimary, fontSize = 12.sp)
                                }
                            }
                            OutlinedTextField(value = sandboxInput, onValueChange = { sandboxInput = it }, label = { Text("Test payload") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = {
                                val res = AgentSecurityGateway.validateIncomingPayload(sandboxInput)
                                sandboxResult = if (res.safe) "✅ CLEAN" else "⚠️ BLOCKED: ${res.blockedPatterns.joinToString()}"
                            }) { Text("Run Schema Check") }
                            Text(sandboxResult, color = AccentAmber, fontSize = 12.sp)
                        }
                    }

                    AppFolder.SETTINGS -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("On-Device AI Brain (Qwen2.5-0.5B Q4_0)", color = TextPrimary, fontWeight = FontWeight.Bold)
                                    Text(modelState, color = TextMuted, fontSize = 12.sp)
                                    if (modelProgress in 0.01f..0.99f) LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth(), color = AccentEmerald)
                                    Button(onClick = { scope.launch { ModelManager.downloadResumable(context) } }) { Text(if (ModelManager.isModelReady(context)) "Re-verify Brain" else "Download Brain (350 MB)") }
                                }
                            }
                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Risk Tolerance: ${(riskTolerance * 100).toInt()}%", color = TextPrimary, fontSize = 12.sp)
                                    Slider(value = riskTolerance, onValueChange = { riskTolerance = it }, valueRange = 0f..1f)
                                    Text("HITL Threshold: HK$${hitlThresholdHkd.toInt()}", color = TextPrimary, fontSize = 12.sp)
                                    Slider(value = hitlThresholdHkd.toFloat(), onValueChange = { hitlThresholdHkd = it.toDouble() }, valueRange = 50f..2000f)
                                }
                            }
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                VoiceLanguage.entries.forEach { lang -> FilterChip(selected = voiceLang == lang, onClick = { voiceLang = lang }, label = { Text(lang.shortCode) }) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = activeCardVisa, onClick = { activeCardVisa = !activeCardVisa }, label = { Text("Visa 5% (-1.95% FX)") })
                                FilterChip(selected = activeCardAlipay, onClick = { activeCardAlipay = !activeCardAlipay }, label = { Text("AlipayHK 3%") })
                            }
                        }
                    }
                }
            }
        }
    }
}
