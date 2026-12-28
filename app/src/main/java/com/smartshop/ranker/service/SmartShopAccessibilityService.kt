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
                if (mp == Marketplace.TAOBAO && !itemId.isNullOrBlank()) {
                    add("taobao://item.taobao.com/item.htm?id=$itemId")
                    add("tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=${Uri.encode("https://item.taobao.com/item.htm?id=$itemId")}")
                }
                if (!productUrl.isNullOrBlank()) {
                    if (mp == Marketplace.TAOBAO) {
                        add("tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=${Uri.encode(productUrl)}")
                    }
                    add(productUrl)
                }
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

            (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(
                ClipData.newPlainText("SmartShopQuery", safeQuery)
            )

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
        _statusText.value = "Co-Pilot Armed"
    }

    private fun runAutonomousScan(query: String, marketplaces: List<Marketplace>, targetTotal: Int) {
        cancelScan()
        _isScanning.value = true
        _scannedCount.value = 0
        currentKeyword = query

        (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(
            ClipData.newPlainText("SmartShopQuery", query)
        )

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

                    // Capture direct links for top 3 items while still on Taobao
                    if (mp == Marketplace.TAOBAO && isActive) {
                        _statusText.value = "Capturing direct product links..."
                        val topTitles = dao.getTopTitlesForKeyword(query, limit = 3)
                        for (t in topTitles) {
                            if (!isActive) break
                            captureDirectLinkFromTopCard(mp, t, dao)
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
        dao: com.smartshop.ranker.memory.SmartShopDao
    ) {
        if (mp != Marketplace.TAOBAO) return
        val root = rootInActiveWindow ?: return
        val match = findNodeContainingText(root, targetTitle.take(14)) ?: return
        val rect = Rect()
        match.getBoundsInScreen(rect)
        if (rect.isEmpty) return

        tapAt(rect.exactCenterX(), rect.exactCenterY())
        delay(1700)

        val shareNode = rootInActiveWindow?.let {
            findNodeContainingText(it, "Share") ?: findNodeContainingText(it, "分享")
        }
        if (shareNode != null) {
            val sRect = Rect()
            shareNode.getBoundsInScreen(sRect)
            tapAt(sRect.exactCenterX(), sRect.exactCenterY())
            delay(850)

            val copyNode = rootInActiveWindow?.let {
                findNodeContainingText(it, "Copy link")
                    ?: findNodeContainingText(it, "复制链接")
                    ?: findNodeContainingText(it, "Copy")
            }
            if (copyNode != null) {
                val cRect = Rect()
                copyNode.getBoundsInScreen(cRect)
                tapAt(cRect.exactCenterX(), cRect.exactCenterY())
                delay(500)

                val clip = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                val urlMatch = Regex("https?://[^\\s\\u4e00-\\u9fa5]+").find(clip)?.value
                val idMatch = Regex("(?:[?&]id=|item\\.htm\\?id=)(\\d{8,16})").find(clip)?.groupValues?.getOrNull(1)
                if (urlMatch != null || idMatch != null) {
                    dao.updateProductLink(targetTitle, urlMatch, idMatch)
                }
            }
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
        delay(650)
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

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun returnToSmartShop() {
        val returnIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        } ?: return

        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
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

    private fun tryFillSearchInput(query: String) {
        val root = rootInActiveWindow ?: return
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
        takeScreenshot(Display.DEFAULT_DISPLAY, ocrExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                result.hardwareBuffer.close()
                deferred.complete(bmp)
            }
            override fun onFailure(errorCode: Int) { deferred.complete(null) }
        })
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
                dao.insertItem(
                    ScannedItemEntity(
                        keyword = query,
                        marketplace = c.marketplace.name,
                        title = c.title,
                        currencySymbol = c.currencySymbol,
                        totalPrice = c.totalPrice,
                        landedCostHkd = c.landedCostHkd,
                        rating = c.rating,
                        salesVolume = c.salesVolume,
                        productUrl = c.productUrl,
                        itemId = c.itemId
                    )
                )
                dao.insertPriceSnapshot(
                    PriceHistoryEntity(
                        itemKey = c.itemId ?: c.title.take(28),
                        marketplace = c.marketplace.name,
                        landedHkd = c.landedCostHkd
                    )
                )
            }
        }
    }

    private fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _statusText.value = "Stopped"
    }

    private fun performScrollDown() {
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
                dao.insertItem(
                    ScannedItemEntity(
                        keyword = kw,
                        marketplace = c.marketplace.name,
                        title = c.title,
                        currencySymbol = c.currencySymbol,
                        totalPrice = c.totalPrice,
                        landedCostHkd = c.landedCostHkd,
                        rating = c.rating,
                        salesVolume = c.salesVolume,
                        productUrl = c.productUrl,
                        itemId = c.itemId
                    )
                )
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
        instance = null
        super.onDestroy()
    }
}
