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
import com.smartshop.ranker.llm.LlamaBridge
import com.smartshop.ranker.llm.ModelManager
import com.smartshop.ranker.memory.AppDatabase
import com.smartshop.ranker.memory.PriceAlertEntity
import com.smartshop.ranker.memory.ReceiptVaultEntity
import com.smartshop.ranker.memory.ScannedItemEntity
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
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
                SmartShopV110App()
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
                    dao.insertItem(ScannedItemEntity(keyword = c.keyword, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl, itemId = c.itemId))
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
fun SmartShopV110App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val db = remember { AppDatabase.getInstance(context) }

    val rawItems by db.dao().observeItems().collectAsState(initial = emptyList())
    val receipts by db.dao().observeReceipts().collectAsState(initial = emptyList())
    val alerts by db.dao().observeAlerts().collectAsState(initial = emptyList())
    val statusText by SmartShopAccessibilityService.statusText.collectAsState()
    val isScanning by SmartShopAccessibilityService.isScanning.collectAsState()
    val scanDoneCount by SmartShopAccessibilityService.scanCompleteCounter.collectAsState()
    val modelState by ModelManager.state.collectAsState()
    val modelProgress by ModelManager.progress.collectAsState()

    var currentFolder by remember { mutableStateOf(AppFolder.HOME) }
    var selectedPriority by remember { mutableStateOf(ShoppingPriority.BALANCED) }
    var agentPhase by remember { mutableStateOf(AgentPhase.IDLE) }
    var riskTolerance by remember { mutableStateOf(0.5f) }
    var dutyPercent by remember { mutableStateOf(0.0) }
    var input by remember { mutableStateOf("") }
    var debateInput by remember { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf("") }
    var activeMaxHkd by remember { mutableStateOf<Double?>(null) }
    var bomInput by remember { mutableStateOf("design a drone") }
    var useTeluguVoice by remember { mutableStateOf(false) }
    var activeCardVisa by remember { mutableStateOf(true) }
    var activeCardAlipay by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }
    val selectedStores = remember { mutableStateListOf(Marketplace.TAOBAO) }
    val compareIds = remember { mutableStateListOf<Long>() }

    val activeCards = buildList {
        if (activeCardVisa) add(CardPerk("Visa 5%", 5.0, fxFeePercent = 1.95))
        if (activeCardAlipay) add(CardPerk("AlipayHK 3%", 3.0, fxFeePercent = 0.0))
    }

    val pipeline = remember(rawItems, activeCardVisa, activeCardAlipay, activeMaxHkd, selectedPriority, riskTolerance, dutyPercent) {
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
        IntelligenceSuite.runPipeline(domain, activeCards, maxHkdBudget = activeMaxHkd, priority = selectedPriority, riskTolerance = riskTolerance, dutyPercent = dutyPercent)
    }

    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status -> if (status == TextToSpeech.SUCCESS) instance?.language = Locale.US }
        instance
    }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(false, "SmartShop AI v11.0 (4-Layer Agentic Core) ready! Say \"can you find a shirt under 150\" — I'll strip filler, capture direct Taobao links, run forensic trust checks, and defend rankings in Co-Pilot Debate.")
        )
    }

    val debateMessages = remember {
        mutableStateListOf(
            ChatMessage(false, "Co-Pilot Debate Sandbox ready! Ask \"Why #1 over #2?\", \"Cheapest?\", \"Safest?\", or any question about your Top 5.")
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
                        messages += ChatMessage(false, "📷 Extracted from image: ${c.title.take(40)}")
                    } ?: run {
                        messages += ChatMessage(false, "Could not detect a product price inside that image.")
                    }
                } else {
                    val content = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: "" }.getOrDefault("")
                    val lines = content.lines().filter { it.isNotBlank() }.take(8)
                    messages += ChatMessage(false, "📄 Loaded file (${lines.size} lines preview). Ready in Project Planner.")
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
                tts?.speak(
                    "Scan complete. Your number one pick is ${winner.title.take(40)} on ${winner.marketplace.displayName} for HK ${winner.effectiveCostHkd.toInt()} dollars.",
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    null
                )
            }
            isThinking = true
            val verdict = LlamaBridge.rankTop100ToTop5(context, activeQuery, selectedPriority, pipeline.top100)
            isThinking = false
            agentPhase = AgentPhase.IDLE
            if (verdict != null) {
                messages += ChatMessage(false, "🧠 Brain Top-5 Picks (${selectedPriority.label}):\n$verdict")
            }
        }
    }

    fun sendMessage(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        messages += ChatMessage(true, text)
        input = ""
        agentPhase = AgentPhase.PERCEPTION
        when (val action = RuleRouter.route(text)) {
            is RouteAction.StopScan -> {
                SmartShopAccessibilityService.stopScan()
                agentPhase = AgentPhase.IDLE
                messages += ChatMessage(false, "Scan stopped.")
            }
            is RouteAction.OpenFolder -> {
                currentFolder = action.folder
                agentPhase = AgentPhase.IDLE
                messages += ChatMessage(false, "Opened ${action.folder.title}.")
            }
            is RouteAction.BuildBom -> {
                bomInput = action.goal
                currentFolder = AppFolder.BOM
                agentPhase = AgentPhase.IDLE
            }
            is RouteAction.StartAutonomousScan -> {
                agentPhase = AgentPhase.STRATEGY
                activeQuery = action.query
                activeMaxHkd = action.maxHkd
                action.detectedPriority?.let { selectedPriority = it }
                val targets = action.explicitMarketplaces ?: selectedStores.toList().ifEmpty { listOf(Marketplace.TAOBAO) }
                if (!SmartShopAccessibilityService.isBound) {
                    agentPhase = AgentPhase.IDLE
                    messages += ChatMessage(false, "Tap ● OFF at the top right to arm Co-Pilot in Accessibility Settings first.")
                    return
                }
                scope.launch { db.dao().clearItems() }
                agentPhase = AgentPhase.EXECUTING
                SmartShopAccessibilityService.startAutonomousScan(action.query, targets, targetTotal = 120)
                messages += ChatMessage(false, "Layer 1 cleaned → \"${action.query}\" | Layer 3 hunting ${targets.joinToString(" + ") { it.displayName }} + capturing direct links for Top 3...")
            }
            is RouteAction.GeneralChat -> {
                scope.launch {
                    isThinking = true
                    val reply = LlamaBridge.chat(context, text, pipeline.top5)
                        ?: ComparisonAnalyzer.defendRanking(pipeline.top5, text)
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
                sendMessage(RuleRouter.normalizeToEnglish(spoken))
            }
        }
    }

    fun exportCsv() {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "smartshop_top100.csv")
        val header = "Rank,Marketplace,Title,EffectiveHKD,UnitHKD,Packs,Sales,Forensic,Sustainability,DirectLink,Score\n"
        val rows = pipeline.top100.mapIndexed { i, c ->
            "${i + 1},${c.marketplace.displayName},\"${c.title.replace("\"", "'")}\",${c.effectiveCostHkd.toInt()},${c.unitPriceHkd.toInt()},${c.packCount},${c.salesVolume ?: 0},${(c.forensicScore * 100).toInt()}%,${(c.sustainabilityScore * 100).toInt()}%,${c.hasDirectLink},${c.finalScore.toInt()}"
        }.joinToString("\n")
        file.writeText(header + rows)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(share, "Export Top 100 CSV"))
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = CardDark, modifier = Modifier.width(270.dp)) {
                Column(modifier = Modifier.statusBarsPadding().padding(16.dp)) {
                    Text("SmartShop AI v11.0", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                    Text("4-Layer Agentic Core", color = AccentEmerald, fontSize = 11.sp)
                    Spacer(Modifier.height(14.dp))
                    AppFolder.entries.forEach { folder ->
                        val selected = currentFolder == folder
                        NavigationDrawerItem(
                            label = { Text("${folder.icon}  ${folder.title}", color = TextPrimary, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                            selected = selected,
                            onClick = {
                                currentFolder = folder
                                scope.launch { drawerState.close() }
                            },
                            colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF312E81), unselectedContainerColor = Color.Transparent),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { exportCsv() }, modifier = Modifier.fillMaxWidth()) {
                        Text("📤 Export Top 100 CSV", color = AccentEmerald, fontSize = 12.sp)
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
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Text("☰", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(currentFolder.title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text("${agentPhase.label} • ${selectedPriority.label}", color = AccentEmerald, fontSize = 10.sp, maxLines = 1, softWrap = false)
                    }
                    val armed = SmartShopAccessibilityService.isBound
                    Surface(
                        shape = CircleShape,
                        color = if (armed) Color(0xFF064E3B) else Color(0xFF7F1D1D),
                        modifier = Modifier.clickable {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                        }
                    ) {
                        Text(
                            text = if (armed) "● ON" else "● OFF",
                            color = if (armed) AccentEmerald else Color(0xFFFCA5A5),
                            fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = CircleShape, color = CardElevated,
                        modifier = Modifier.clickable { currentFolder = AppFolder.SETTINGS }
                    ) {
                        Text(
                            text = if (ModelManager.isModelReady(context)) "🧠" else "⬇",
                            fontSize = 13.sp, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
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
                                    ) {
                                        Text(if (active) "✓ ${mp.displayName}" else mp.displayName, color = TextPrimary, fontSize = 12.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                                    }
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
                                    ) {
                                        Text(p.shortTag, color = if (active) Color.White else TextMuted, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                    }
                                }
                            }

                            Spacer(Modifier.height(6.dp))

                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isScanning) "⚡ $statusText" else "${pipeline.totalScanned} scanned • Top ${pipeline.top100.size} • Top ${pipeline.top5.size}",
                                            color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                        Text("$modelState${if (isThinking) " • Brain analyzing…" else ""}", color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (isScanning) {
                                        TextButton(onClick = { SmartShopAccessibilityService.stopScan() }) { Text("Stop", color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    } else if (pipeline.top100.isNotEmpty()) {
                                        TextButton(onClick = { currentFolder = AppFolder.CHATBOT }) { Text("Debate", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    }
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
                                                    Text("$badge • ${c.marketplace.displayName}${if (c.hasDirectLink) " 🔗" else ""}", color = if (idx == 0) AccentAmber else TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp)
                                                    Text("${c.finalScore.toInt()}/100", color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                                Text(c.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 4.dp))
                                                val packTag = if (c.packCount > 1) " (${c.packCount}-pk • HK$${c.unitPriceHkd.toInt()}/ea)" else ""
                                                Text("HK$${c.effectiveCostHkd.toInt()}$packTag • ${c.salesVolume ?: "N/A"} sold • ${c.durabilityHint}", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                Spacer(Modifier.height(4.dp))
                                                ScoreBar("Price", c.priceScore, Color(0xFF10B981))
                                                ScoreBar("Sales", c.salesScore, Color(0xFF3B82F6))
                                                ScoreBar("Trust", c.trustScore, Color(0xFFF59E0B))
                                                ScoreBar("Safety", c.safetyScore, Color(0xFF8B5CF6))
                                                ScoreBar("Forensic", c.forensicScore, Color(0xFF06B6D4))
                                                ScoreBar("Returns", c.returnSafetyScore, Color(0xFFEC4899))
                                                ScoreBar("Sustain", c.sustainabilityScore, Color(0xFF22C55E))
                                                Spacer(Modifier.height(4.dp))
                                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    FilledTonalButton(
                                                        onClick = { SmartShopAccessibilityService.openProductNative(context, c.marketplace, c.title, c.itemId, c.productUrl) },
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                                    ) { Text("Open App", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                                    TextButton(onClick = {
                                                        val b = IntelligenceSuite.suggestBargainMessage(c.title)
                                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Bargain", b))
                                                        Toast.makeText(context, "Copied coupon request!", Toast.LENGTH_SHORT).show()
                                                    }) { Text("Bargain", color = TextPrimary, fontSize = 11.sp) }
                                                    TextButton(onClick = {
                                                        val qZh = IntelligenceSuite.askSellerZh(c.title, "${c.currencySymbol}${c.totalPrice}")
                                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AskZH", qZh))
                                                        Toast.makeText(context, "Copied Chinese check!", Toast.LENGTH_SHORT).show()
                                                    }) { Text("Ask ZH", color = TextPrimary, fontSize = 11.sp) }
                                                    TextButton(onClick = {
                                                        scope.launch { db.dao().saveReceipt(ReceiptVaultEntity(title = c.title, marketplace = c.marketplace.name, paidHkd = c.effectiveCostHkd)) }
                                                        Toast.makeText(context, "Saved to Vault!", Toast.LENGTH_SHORT).show()
                                                    }) { Text("Bought", color = TextPrimary, fontSize = 11.sp) }
                                                    TextButton(onClick = {
                                                        if (c.id !in compareIds && compareIds.size < 3) compareIds.add(c.id)
                                                        Toast.makeText(context, "Added to Compare (${compareIds.size}/3)", Toast.LENGTH_SHORT).show()
                                                    }) { Text("Compare", color = TextPrimary, fontSize = 11.sp) }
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
                                Surface(
                                    shape = CircleShape, color = CardElevated,
                                    modifier = Modifier.size(42.dp).clickable {
                                        filePicker.launch(arrayOf("image/*", "text/csv", "text/plain", "application/pdf"))
                                    }
                                ) { Box(contentAlignment = Alignment.Center) { Text("+", color = AccentEmerald, fontSize = 22.sp, fontWeight = FontWeight.Bold) } }
                                Surface(
                                    shape = CircleShape, color = CardElevated,
                                    modifier = Modifier.size(42.dp).clickable {
                                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (useTeluguVoice) "te-IN" else "en-IN")
                                        }
                                        runCatching { voiceLauncher.launch(intent) }.onFailure { Toast.makeText(context, "Voice unavailable", Toast.LENGTH_SHORT).show() }
                                    }
                                ) { Box(contentAlignment = Alignment.Center) { Text("🎤", fontSize = 16.sp) } }
                                OutlinedTextField(
                                    value = input, onValueChange = { input = it },
                                    placeholder = { Text("Ask, speak, or tap + to upload...", color = TextMuted, fontSize = 12.sp) },
                                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, focusedBorderColor = AccentEmerald, unfocusedBorderColor = Color(0xFF334155))
                                )
                                Button(
                                    onClick = { sendMessage(input) }, shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgDark),
                                    modifier = Modifier.height(50.dp)
                                ) { Text("Go", fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }

                    AppFolder.CHATBOT -> {
                        Column(modifier = Modifier.fillMaxSize()) {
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
                                OutlinedTextField(
                                    value = debateInput, onValueChange = { debateInput = it },
                                    placeholder = { Text("Ask: Why #1 over #2? Cheapest? Safest?", color = TextMuted, fontSize = 12.sp) },
                                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, focusedBorderColor = AccentEmerald, unfocusedBorderColor = Color(0xFF334155))
                                )
                                Button(
                                    onClick = {
                                        val q = debateInput.trim()
                                        if (q.isNotEmpty()) {
                                            debateMessages += ChatMessage(true, q)
                                            debateInput = ""
                                            scope.launch {
                                                val ans = LlamaBridge.chat(context, q, pipeline.top5)
                                                    ?: ComparisonAnalyzer.defendRanking(pipeline.top5, q)
                                                debateMessages += ChatMessage(false, ans)
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgDark)
                                ) { Text("Ask", fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }

                    AppFolder.TOP_100 -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(pipeline.top100) { i, c ->
                                Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("#${i + 1} [${c.marketplace.displayName}] ${c.title}", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("HK$${c.effectiveCostHkd.toInt()} • ${c.salesVolume ?: 0} sold • Forensic ${(c.forensicScore * 100).toInt()}% • ${c.finalScore.toInt()} pts", color = AccentEmerald, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { SmartShopAccessibilityService.openProductNative(context, c.marketplace, c.title, c.itemId, c.productUrl) }) {
                                            Text("Open", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.COMPARE -> {
                        val chosen = if (compareIds.size >= 2) pipeline.top100.filter { it.id in compareIds } else pipeline.top5.take(3)
                        val insight = remember(chosen, selectedPriority) { ComparisonAnalyzer.analyze(chosen, selectedPriority) }
                        if (insight == null) {
                            Text("Run a scan first so I have at least 2 items to analyze.", color = TextMuted)
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                item {
                                    Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF064E3B), border = BorderStroke(1.dp, AccentEmerald), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Text("🧠 AI VERDICT (${selectedPriority.label})", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                            Spacer(Modifier.height(4.dp))
                                            Text(insight.headline, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                            Spacer(Modifier.height(4.dp))
                                            TextButton(onClick = { tts?.speak("${insight.headline}. ${insight.keyDifferences.joinToString(". ")}", TextToSpeech.QUEUE_FLUSH, null, null) }) {
                                                Text("🔊 Read Full Trade-Offs", color = AccentEmerald, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                                item {
                                    Surface(shape = RoundedCornerShape(14.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("Key Differences & Trade-Offs", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            insight.keyDifferences.forEach { diff -> Text("• $diff", color = TextMuted, fontSize = 12.sp) }
                                        }
                                    }
                                }
                                items(chosen) { c ->
                                    val (pro, con) = insight.perItemTradeoffs[c.id] ?: ("Solid choice" to "Check size chart")
                                    Surface(shape = RoundedCornerShape(14.dp), color = CardElevated, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(c.marketplace.displayName, color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                Text("HK$${c.effectiveCostHkd.toInt()} • ${c.finalScore.toInt()}/100", color = AccentEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                            Text(c.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text("✅ Best for: $pro", color = AccentEmerald, fontSize = 11.sp)
                                            Text("⚠️ Watch out: $con", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.BOM -> {
                        val parts = IntelligenceSuite.buildProjectBom(bomInput)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = bomInput, onValueChange = { bomInput = it }, label = { Text("Project Goal (e.g. design a drone, ESP32-S3)") }, modifier = Modifier.fillMaxWidth())
                            parts.forEach { (part, note) ->
                                Surface(shape = RoundedCornerShape(10.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(part, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            Text(note, color = AccentEmerald, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { currentFolder = AppFolder.HOME; sendMessage(part) }) {
                                            Text("Hunt", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.VAULT -> {
                        if (receipts.isEmpty()) Text("No purchases saved yet. Tap 'Bought' on any Top-5 card.", color = TextMuted)
                        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(receipts) { r ->
                                Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("${r.marketplace} • HK$${r.paidHkd.toInt()}", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(r.title, color = TextPrimary, fontSize = 13.sp, maxLines = 2)
                                        TextButton(onClick = {
                                            val msg = IntelligenceSuite.draftDisputeMessage(r.title, "item issue", if (useTeluguVoice) "te" else "en")
                                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Dispute", msg))
                                            Toast.makeText(context, "Copied dispute draft!", Toast.LENGTH_SHORT).show()
                                        }) { Text("Copy Dispute Draft", color = AccentAmber, fontSize = 11.sp) }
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
                            }) { Text("Save Price-Drop Sentinel Alert") }
                            alerts.forEach { a ->
                                Surface(shape = RoundedCornerShape(10.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("🔔 ${a.query} ≤ HK$${a.targetHkd.toInt()}", color = TextPrimary, fontWeight = FontWeight.Bold)
                                        Text(a.marketplacesCsv, color = TextMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }

                    AppFolder.SETTINGS -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("On-Device AI Brain (Qwen2.5-0.5B Q4_0)", color = TextPrimary, fontWeight = FontWeight.Bold)
                                    Text(modelState, color = TextMuted, fontSize = 12.sp)
                                    if (modelProgress in 0.01f..0.99f) LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth(), color = AccentEmerald)
                                    Button(onClick = { scope.launch { ModelManager.downloadResumable(context) } }) {
                                        Text(if (ModelManager.isModelReady(context)) "Re-verify Brain" else "Download Brain (350 MB)")
                                    }
                                }
                            }
                            Surface(shape = RoundedCornerShape(12.dp), color = CardDark, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Risk Tolerance Slider (${(riskTolerance * 100).toInt()}% aggressive)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("Left = strict safety • Right = aggressive lowest price", color = TextMuted, fontSize = 11.sp)
                                    Slider(value = riskTolerance, onValueChange = { riskTolerance = it }, valueRange = 0f..1f)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = activeCardVisa, onClick = { activeCardVisa = !activeCardVisa }, label = { Text("Visa 5% (-1.95% FX)") })
                                FilterChip(selected = activeCardAlipay, onClick = { activeCardAlipay = !activeCardAlipay }, label = { Text("AlipayHK 3%") })
                            }
                            FilterChip(selected = useTeluguVoice, onClick = { useTeluguVoice = !useTeluguVoice }, label = { Text(if (useTeluguVoice) "Voice: Telugu (తె)" else "Voice: English (EN)") })
                        }
                    }
                }
            }
        }
    }
}
