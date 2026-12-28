package com.smartshop.ranker

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import com.smartshop.ranker.memory.SharedItemEntity
import com.smartshop.ranker.router.RouteAction
import com.smartshop.ranker.router.RuleRouter
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingShare(intent)
        setContent { MaterialTheme { SmartShopPlayStoreScreen() } }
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
                    dao.insertItem(SharedItemEntity(keyword = c.keyword, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl))
                }
                Toast.makeText(this, "X-Ray imported link!", Toast.LENGTH_SHORT).show()
            }
            intent.type?.startsWith("image/") == true -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
                lifecycleScope.launch {
                    runCatching {
                        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                        val text = recognizer.process(InputImage.fromFilePath(applicationContext, uri)).await().text
                        ProductParser.parseSharedText(text, "Screenshot")?.let { c ->
                            dao.insertItem(SharedItemEntity(keyword = c.keyword, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl))
                            Toast.makeText(this@MainActivity, "X-Ray scanned screenshot!", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
}

private fun openMarketplace(context: Context, mp: Marketplace, query: String): Boolean {
    val q = Uri.encode(query)
    val (pkgList, deepLinks, webUrl) = when (mp) {
        Marketplace.TAOBAO -> Triple(
            listOf("com.taobao.taobao", "com.taobao.htao.android"),
            listOf("taobao://s.taobao.com/search?q=$q"),
            "https://s.taobao.com/search?q=$q"
        )
        Marketplace.AMAZON -> Triple(
            listOf("com.amazon.mShop.android.shopping"),
            listOf("com.amazon.mobile.shopping.web://www.amazon.com/s?k=$q"),
            "https://www.amazon.com/s?k=$q"
        )
        Marketplace.FLIPKART -> Triple(
            listOf("com.flipkart.android"),
            listOf("flipkart://fk.dl/search?q=$q"),
            "https://www.flipkart.com/search?q=$q"
        )
    }

    val installedPkg = pkgList.firstOrNull {
        context.packageManager.getLaunchIntentForPackage(it) != null
    }

    if (installedPkg != null) {
        for (link in deepLinks) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                setPackage(installedPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        context.packageManager.getLaunchIntentForPackage(installedPkg)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            return true
        }
    }

    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }
    return false
}

@Composable
private fun ScoreBar(label: String, value: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(48.dp))
        Box(modifier = Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFE0E0E0))) {
            Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0.05f, 1f)).background(color))
        }
        Text(" ${(value * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(34.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartShopPlayStoreScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getInstance(context) }

    val items by db.dao().observeItems().collectAsState(initial = emptyList())
    val receipts by db.dao().observeReceipts().collectAsState(initial = emptyList())
    val modelState by ModelManager.state.collectAsState()
    val modelProgress by ModelManager.progress.collectAsState()

    var input by remember { mutableStateOf("") }
    var blindBuyMode by remember { mutableStateOf(false) }
    var useTeluguVoice by remember { mutableStateOf(false) }
    var fastDeliveryOnly by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }
    var activeCardVisa by remember { mutableStateOf(true) }
    var activeCardAlipay by remember { mutableStateOf(false) }

    val activeCards = buildList {
        if (activeCardVisa) add(CardPerk("Visa 5%", 5.0))
        if (activeCardAlipay) add(CardPerk("AlipayHK 3%", 3.0))
    }

    val ranked = remember(items, activeCardVisa, activeCardAlipay, fastDeliveryOnly) {
        val domain = items.map { e ->
            ProductCandidate(id = e.id, keyword = e.keyword, marketplace = runCatching { Marketplace.valueOf(e.marketplace) }.getOrDefault(Marketplace.TAOBAO), title = e.title, currencySymbol = e.currencySymbol, totalPrice = e.totalPrice, landedCostHkd = e.landedCostHkd, rating = e.rating, salesVolume = e.salesVolume, productUrl = e.productUrl, capturedAt = e.capturedAt)
        }
        IntelligenceSuite.scoreList(domain, activeCards, onlyFastDelivery = fastDeliveryOnly)
    }

    val shown = if (blindBuyMode) ranked.take(1) else ranked.take(3)

    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status -> if (status == TextToSpeech.SUCCESS) instance?.language = Locale.US }
        instance
    }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(false, "SmartShop AI v5.1 ready! Opens installed Taobao/Amazon/Flipkart apps directly. Share any listing or screenshot back for an instant Red-Flag X-Ray.")
        )
    }

    fun sendMessage(raw: String) {
        val text = raw.trim(); if (text.isEmpty()) return
        messages += ChatMessage(true, text); input = ""
        when (val action = RuleRouter.route(text)) {
            is RouteAction.OpenSearch -> {
                val mp = action.marketplace ?: Marketplace.TAOBAO
                val openedInApp = openMarketplace(context, mp, action.query)
                messages += ChatMessage(
                    false,
                    if (openedInApp)
                        "Opening ${mp.displayName} app for \"${action.query}\". Share any listing or screenshot back for a Red-Flag X-Ray!"
                    else
                        "${mp.displayName} app not found — opening web search for \"${action.query}\"."
                )
            }
            is RouteAction.ExportCsv -> messages += ChatMessage(false, "CSV ready (${ranked.size} items analyzed).")
            is RouteAction.GeneralChat -> {
                scope.launch {
                    isThinking = true
                    val reply = LlamaBridge.chat(context, text, ranked.take(3))
                    isThinking = false
                    messages += ChatMessage(false, reply ?: "Tap Get Brain (350 MB) above for offline Llama Q&A, or share a product link/screenshot for an X-Ray!")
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
        topBar = {
            TopAppBar(
                title = { Text("SmartShop AI v5.1", fontWeight = FontWeight.Bold) },
                actions = {
                    AssistChip(onClick = { blindBuyMode = !blindBuyMode }, label = { Text(if (blindBuyMode) "Blind Buy" else "Top 3") })
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = { scope.launch { ModelManager.downloadResumable(context) } }, label = { Text(if (ModelManager.isModelReady(context)) "Brain: Ready" else "Get Brain (350 MB)", maxLines = 1) })
                FilterChip(selected = useTeluguVoice, onClick = { useTeluguVoice = !useTeluguVoice }, label = { Text(if (useTeluguVoice) "Voice: తె" else "Voice: EN", maxLines = 1) })
                FilterChip(selected = activeCardVisa, onClick = { activeCardVisa = !activeCardVisa }, label = { Text("Visa 5%", maxLines = 1) })
                FilterChip(selected = activeCardAlipay, onClick = { activeCardAlipay = !activeCardAlipay }, label = { Text("AlipayHK 3%", maxLines = 1) })
                FilterChip(selected = fastDeliveryOnly, onClick = { fastDeliveryOnly = !fastDeliveryOnly }, label = { Text("Fast Ship", maxLines = 1) })
            }

            if (modelProgress in 0.01f..0.99f) LinearProgressIndicator(progress = { modelProgress }, modifier = Modifier.fillMaxWidth())
            Text("$modelState • Vault: ${receipts.size} bought${if (isThinking) " • Thinking…" else ""}", style = MaterialTheme.typography.labelSmall, color = Color.DarkGray)

            if (shown.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    itemsIndexed(shown) { index, c ->
                        val lightColor = when (c.trafficLight) {
                            TrafficLight.GREEN -> Color(0xFF1B5E20)
                            TrafficLight.YELLOW -> Color(0xFFE65100)
                            TrafficLight.RED -> Color(0xFFB71C1C)
                        }
                        val lightLabel = when (c.trafficLight) {
                            TrafficLight.GREEN -> "🟢 SAFE"
                            TrafficLight.YELLOW -> "🟡 VERIFY"
                            TrafficLight.RED -> "🔴 RED FLAG"
                        }
                        Card(modifier = Modifier.width(if (blindBuyMode) 340.dp else 280.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF6F2FA))) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("$lightLabel • #${index + 1} [${c.marketplace.displayName}]", fontWeight = FontWeight.Bold, color = lightColor, style = MaterialTheme.typography.labelMedium)
                                Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                Text("Effective: HK$${c.effectiveCostHkd.toInt()} (list HK$${c.landedCostHkd.toInt()}) • Score ${c.finalScore.toInt()}/100", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                if (c.redFlagReasons.isNotEmpty()) {
                                    Text(c.redFlagReasons.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = Color(0xFFB71C1C))
                                }
                                Spacer(Modifier.height(4.dp))
                                ScoreBar("Price", c.priceScore, Color(0xFF10B981))
                                ScoreBar("Sales", c.salesScore, Color(0xFF3B82F6))
                                ScoreBar("Trust", c.trustScore, Color(0xFFF59E0B))
                                ScoreBar("Safety", c.safetyScore, Color(0xFF8B5CF6))
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TextButton(onClick = {
                                        val url = c.productUrl
                                        if (!url.isNullOrBlank()) {
                                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
                                        } else {
                                            openMarketplace(context, c.marketplace, c.title)
                                        }
                                    }) { Text("Open", maxLines = 1, fontWeight = FontWeight.Bold) }
                                    TextButton(onClick = {
                                        scope.launch { db.dao().saveReceipt(ReceiptVaultEntity(title = c.title, marketplace = c.marketplace.name, paidHkd = c.effectiveCostHkd)) }
                                        Toast.makeText(context, "Saved to Return-Window Vault (7d countdown)", Toast.LENGTH_SHORT).show()
                                    }) { Text("Bought", maxLines = 1) }
                                    TextButton(onClick = {
                                        val msg = IntelligenceSuite.draftDisputeMessage(c.title, "item does not match description", if (useTeluguVoice) "te" else "en")
                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("DisputeDraft", msg))
                                        Toast.makeText(context, "Copied dispute draft!", Toast.LENGTH_SHORT).show()
                                    }) { Text("Dispute", maxLines = 1) }
                                    TextButton(onClick = { tts?.speak("$lightLabel. ${c.title}. Effective price HK ${c.effectiveCostHkd.toInt()} dollars.", TextToSpeech.QUEUE_FLUSH, null, null) }) { Text("Read", maxLines = 1) }
                                }
                            }
                        }
                    }
                }
            }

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

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (useTeluguVoice) "te-IN" else "en-IN")
                    }
                    runCatching { voiceLauncher.launch(intent) }.onFailure { Toast.makeText(context, "Voice unavailable", Toast.LENGTH_SHORT).show() }
                }) { Text("🎤") }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("shoes under 50 HKD, ESP32-S3...") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(onClick = { sendMessage(input) }) { Text("Send", maxLines = 1) }
            }
        }
    }
}
