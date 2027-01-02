package com.smartshop.ranker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.extraction.TextBlock
import com.smartshop.ranker.memory.AppDatabase
import com.smartshop.ranker.memory.PriceHistoryEntity
import com.smartshop.ranker.memory.ScannedItemEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import java.util.concurrent.Executors

class SmartShopAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null
    private val ocrExecutor = Executors.newSingleThreadExecutor()
    private val recognizer by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }

    companion object {
        @Volatile var instance: SmartShopAccessibilityService? = null
        @Volatile var isBound: Boolean = false
        @Volatile var currentKeyword: String = ""

        private val _isBoundFlow = MutableStateFlow(false)
        val isBoundFlow: StateFlow<Boolean> = _isBoundFlow

        private val _statusText = MutableStateFlow("Ready")
        val statusText: StateFlow<String> = _statusText

        private val _isScanning = MutableStateFlow(false)
        val isScanning: StateFlow<Boolean> = _isScanning

        private val _scannedCount = MutableStateFlow(0)
        val scannedCount: StateFlow<Int> = _scannedCount

        private val _scanCompleteCounter = MutableStateFlow(0)
        val scanCompleteCounter: StateFlow<Int> = _scanCompleteCounter

        fun startAutonomousScan(query: String, marketplaces: List<Marketplace>, targetTotal: Int = 120) {
            instance?.runAutonomousScan(query, marketplaces, targetTotal)
        }

        fun stopScan() { instance?.cancelScan() }

        fun openProductNative(context: Context, mp: Marketplace, title: String, itemId: String?, productUrl: String?) {
            val safeQuery = if (title.contains("store chat wishlist", ignoreCase = true) || title.length < 6) {
                currentKeyword.ifBlank { title }
            } else {
                title.take(36)
            }
            val q = Uri.encode(safeQuery)
            val deepLinks = buildList {
                // 1. Highest priority: exact Taobao item ID deep-link
                if (mp == Marketplace.TAOBAO && !itemId.isNullOrBlank()) {
                    add("taobao://item.taobao.com/item.htm?id=$itemId")
                    add("tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=${Uri.encode("https://item.taobao.com/item.htm?id=$itemId")}")
                }
                // 2. Next priority: exact product URL (supports m.tb.cn, e.tb.cn, item.taobao.com)
                if (!productUrl.isNullOrBlank()) {
                    add(productUrl)
                    if (mp == Marketplace.TAOBAO) {
                        add("tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=${Uri.encode(productUrl)}")
                    }
                }
                // 3. Fallback: search page only if no direct link was captured
                when (mp) {
                    Marketplace.TAOBAO -> {
                        add("taobao://s.taobao.com/search?q=$q")
                        add("tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=${Uri.encode("https://s.taobao.com/search?q=$q")}")
                    }
                    Marketplace.AMAZON -> add("com.amazon.mobile.shopping.web://www.amazon.com/s?k=$q")
                    Marketplace.FLIPKART -> add("flipkart://fk.dl/search?q=$q")
                    Marketplace.PINDUODUO -> add("pinduoduo://com.xunmeng.pinduoduo/search_result.html?search_key=$q")
                }
            }
            val webUrl = productUrl ?: when (mp) {
                Marketplace.TAOBAO -> "https://s.taobao.com/search?q=$q"
                Marketplace.AMAZON -> "https://www.amazon.com/s?k=$q"
                Marketplace.FLIPKART -> "https://www.flipkart.com/search?q=$q"
                Marketplace.PINDUODUO -> "https://mobile.yangkeduo.com/search_result.html?search_key=$q"
            }

            runCatching {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(
                    ClipData.newPlainText("SmartShopQuery", safeQuery)
                )
            }

            val installedPkg = mp.packageNames.firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }
            if (installedPkg != null) {
                for (link in deepLinks) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                        setPackage(installedPkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (runCatching { context.startActivity(intent) }.isSuccess) return
                }
                context.packageManager.getLaunchIntentForPackage(installedPkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(it)
                    return
                }
            }
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isBound = true
        _isBoundFlow.value = true
        _statusText.value = "Co-Pilot Armed"
    }

    private fun runAutonomousScan(query: String, marketplaces: List<Marketplace>, targetTotal: Int) {
        cancelScan()
        _isScanning.value = true
        _scannedCount.value = 0
        currentKeyword = query

        runCatching {
            (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(
                ClipData.newPlainText("SmartShopQuery", query)
            )
        }

        scanJob = scope.launch {
            val dao = AppDatabase.getInstance(applicationContext).dao()
            try {
                val perStoreTarget = (targetTotal / marketplaces.size.coerceAtLeast(1)).coerceAtLeast(40)
                for (mp in marketplaces) {
                    if (!isActive) break
                    _statusText.value = "Opening ${mp.displayName} for \"$query\"..."
                    openProductNative(this@SmartShopAccessibilityService, mp, query, null, null)
                    delay(2800)
                    withContext(Dispatchers.Main) { tryFillSearchInput(query) }
                    delay(1400)

                    // Capture direct links while the top results are actually on screen (scroll 0)
                    if (mp == Marketplace.TAOBAO && isActive) {
                        _statusText.value = "Capturing direct links from top results..."
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            runOcrScreenshot(mp, query, dao)
                        }
                        val topTitles = dao.getTopTitlesForKeyword(query, limit = 5)
                        for ((idx, t) in topTitles.withIndex()) {
                            if (!isActive) break
                            captureDirectLinkFromTopCard(mp, t, idx, dao)
                        }
                    }

                    var scrolls = 0
                    val maxScrolls = 45
                    var storeCount = 0
                    var lastCount = 0
                    var stalledPasses = 0

                    while (isActive && scrolls < maxScrolls && storeCount < perStoreTarget) {
                        val totalNow = dao.countForKeyword(query)
                        _scannedCount.value = totalNow
                        _statusText.value = "Scanning ${mp.displayName}: $totalNow / $targetTotal (pass ${scrolls + 1}/$maxScrolls)"

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            runOcrScreenshot(mp, query, dao)
                        }

                        withContext(Dispatchers.Main) { performScrollDown() }
                        scrolls++
                        delay(1600)

                        storeCount = dao.countForKeyword(query)
                        if (storeCount == lastCount) {
                            stalledPasses++
                            if (stalledPasses >= 6) break
                        } else {
                            stalledPasses = 0
                            lastCount = storeCount
                        }
                    }
                }
            } finally {
                _scannedCount.value = dao.countForKeyword(query)
                _isScanning.value = false
                _statusText.value = "Collected ${_scannedCount.value} items → Returning..."
                _scanCompleteCounter.value += 1
                withContext(NonCancellable) {
                    delay(250)
                    returnToSmartShop()
                }
            }
        }
    }

    private suspend fun captureDirectLinkFromTopCard(
        mp: Marketplace,
        targetTitle: String,
        slotIndex: Int,
        dao: com.smartshop.ranker.memory.SmartShopDao
    ) = runCatching {
        if (mp != Marketplace.TAOBAO) return@runCatching

        val dm = resources.displayMetrics
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val previousClip = runCatching { cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty() }.getOrDefault("")

        // 1. Try accessibility node match first (first 6 clean alphanumeric/CJK chars)
        val cleanNeedle = targetTitle.replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5]"), "").take(6)
        val root = rootInActiveWindow
        val match = if (cleanNeedle.length >= 3) findNodeContainingText(root, cleanNeedle) else null

        if (match != null) {
            val rect = Rect()
            match.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                tapAt(rect.exactCenterX(), rect.exactCenterY())
            } else {
                tapGridSlot(dm.widthPixels, dm.heightPixels, slotIndex)
            }
        } else {
            // Coordinate fallback for Taobao 2-column search grid
            tapGridSlot(dm.widthPixels, dm.heightPixels, slotIndex)
        }

        delay(2200)

        // 2. Tap Share button (text/desc match, else top-right hotspot on Taobao PDP)
        val shareNode = rootInActiveWindow?.let {
            findNodeContainingText(it, "Share")
                ?: findNodeContainingText(it, "分享")
        }
        if (shareNode != null) {
            val sRect = Rect()
            shareNode.getBoundsInScreen(sRect)
            if (!sRect.isEmpty) tapAt(sRect.exactCenterX(), sRect.exactCenterY())
        } else {
            tapAt(dm.widthPixels * 0.90f, dm.heightPixels * 0.08f)
        }
        delay(1200)

        // 3. Tap "Copy link" / "复制链接" in the share sheet
        val copyNode = rootInActiveWindow?.let {
            findNodeContainingText(it, "Copy link")
                ?: findNodeContainingText(it, "复制链接")
                ?: findNodeContainingText(it, "Copy")
        }
        if (copyNode != null) {
            val cRect = Rect()
            copyNode.getBoundsInScreen(cRect)
            if (!cRect.isEmpty) tapAt(cRect.exactCenterX(), cRect.exactCenterY())
            delay(800)
        }

        // 4. Read clipboard and verify it actually changed to a Taobao URL / item ID
        val newClip = runCatching { cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty() }.getOrDefault("")
        if (newClip.isNotBlank() && newClip != previousClip) {
            val urlMatch = Regex("https?://[^\\s\\u4e00-\\u9fa5]+").find(newClip)?.value
            val idMatch = Regex("(?:[?&]id=|item\\.htm\\?id=)(\\d{8,16})").find(newClip)?.groupValues?.getOrNull(1)
            if (urlMatch != null || idMatch != null) {
                dao.updateProductLink(targetTitle, urlMatch, idMatch)
                _statusText.value = "Captured direct link: ${idMatch ?: urlMatch?.take(24)}"
            }
        }

        performGlobalAction(GLOBAL_ACTION_BACK)
        delay(800)
    }

    private fun tapGridSlot(widthPx: Int, heightPx: Int, slotIndex: Int) {
        val (xFrac, yFrac) = when (slotIndex % 4) {
            0 -> 0.25f to 0.35f
            1 -> 0.75f to 0.35f
            2 -> 0.25f to 0.72f
            else -> 0.75f to 0.72f
        }
        tapAt(widthPx * xFrac, heightPx * yFrac)
    }

    private fun findNodeContainingText(node: AccessibilityNodeInfo?, needle: String): AccessibilityNodeInfo? {
        if (node == null || needle.isBlank()) return null
        val txt = node.text?.toString() ?: node.contentDescription?.toString() ?: ""
        if (txt.contains(needle, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            findNodeContainingText(node.getChild(i), needle)?.let { return it }
        }
        return null
    }

    private fun tapAt(x: Float, y: Float) = runCatching {
        val path = Path().apply { moveTo(x, y) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 80)).build(), null, null)
    }

    private fun returnToSmartShop() {
        val returnIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } ?: return
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                startActivity(returnIntent, opts.toBundle())
            } else {
                startActivity(returnIntent)
            }
            true
        }.getOrDefault(false)
        if (!started) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            runCatching { startActivity(returnIntent) }
        }
    }

    private fun tryFillSearchInput(query: String) = runCatching {
        val root = rootInActiveWindow ?: return@runCatching
        fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable) return node
            for (i in 0 until node.childCount) findEditable(node.getChild(i))?.let { return it }
            return null
        }
        findEditable(root)?.let { edit ->
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query) }
            edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
    }

    private suspend fun runOcrScreenshot(mp: Marketplace, query: String, dao: com.smartshop.ranker.memory.SmartShopDao) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val deferred = CompletableDeferred<Bitmap?>()
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, ocrExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    result.hardwareBuffer.close()
                    deferred.complete(bmp)
                }
                override fun onFailure(errorCode: Int) { deferred.complete(null) }
            })
        }.onFailure { deferred.complete(null) }
        val bmp = withTimeoutOrNull(2200) { deferred.await() } ?: return
        runCatching {
            val softBmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
            bmp.recycle()
            val visionText = recognizer.process(InputImage.fromBitmap(softBmp, 0)).await()
            softBmp.recycle()
            val blocks = visionText.textBlocks.flatMap { tb ->
                tb.lines.map { line ->
                    val box = line.boundingBox ?: Rect()
                    TextBlock(line.text, box.left, box.top, box.right, box.bottom)
                }
            }
            val parsed = ProductParser.parseScreenBlocks(blocks, mp, query)
            for (c in parsed) {
                dao.insertItem(ScannedItemEntity(keyword = query, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl, itemId = c.itemId))
                dao.insertPriceSnapshot(PriceHistoryEntity(itemKey = c.itemId ?: c.title.take(28), marketplace = c.marketplace.name, landedHkd = c.landedCostHkd))
            }
        }
    }

    private fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _statusText.value = "Stopped"
    }

    private fun performScrollDown() = runCatching {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val path = Path().apply {
            moveTo(x, dm.heightPixels * 0.80f)
            lineTo(x, dm.heightPixels * 0.22f)
        }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 360)).build(), null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !_isScanning.value) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg.contains("smartshop")) return
        val mp = when {
            pkg.contains("taobao") || pkg.contains("tmall") -> Marketplace.TAOBAO
            pkg.contains("amazon") -> Marketplace.AMAZON
            pkg.contains("flipkart") -> Marketplace.FLIPKART
            pkg.contains("pinduoduo") -> Marketplace.PINDUODUO
            else -> return
        }
        val root = rootInActiveWindow ?: return
        val kw = currentKeyword.ifBlank { return }
        val blocks = mutableListOf<TextBlock>()
        collectNodes(root, blocks)
        if (blocks.isEmpty() || ProductParser.isSelfScreenText(blocks.map { it.text })) return
        ProductParser.detectCaptchaOrLogin(blocks.map { it.text })?.let {
            _statusText.value = "Paused: verify screen ($it)"
            return
        }
        val candidates = ProductParser.parseScreenBlocks(blocks, mp, kw)
        if (candidates.isEmpty()) return
        val dao = AppDatabase.getInstance(applicationContext).dao()
        scope.launch {
            for (c in candidates) {
                dao.insertItem(ScannedItemEntity(keyword = kw, marketplace = c.marketplace.name, title = c.title, currencySymbol = c.currencySymbol, totalPrice = c.totalPrice, landedCostHkd = c.landedCostHkd, rating = c.rating, salesVolume = c.salesVolume, productUrl = c.productUrl, itemId = c.itemId))
            }
            _scannedCount.value = dao.countForKeyword(kw)
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<TextBlock>) {
        if (node == null) return
        val t = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (t != null) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            out += TextBlock(t, rect.left, rect.top, rect.right, rect.bottom)
        }
        for (i in 0 until node.childCount) collectNodes(node.getChild(i), out)
    }

    override fun onInterrupt() {}
    override fun onDestroy() {
        cancelScan()
        ocrExecutor.shutdown()
        isBound = false
        _isBoundFlow.value = false
        instance = null
        super.onDestroy()
    }
}
