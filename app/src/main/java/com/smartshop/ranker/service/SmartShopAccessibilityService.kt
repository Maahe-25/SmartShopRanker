package com.smartshop.ranker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.extraction.TextBlock
import com.smartshop.ranker.memory.AppDatabase
import com.smartshop.ranker.memory.PriceHistoryEntity
import com.smartshop.ranker.memory.ProductEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SmartShopAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null

    companion object {
        @Volatile var instance: SmartShopAccessibilityService? = null
        @Volatile var isBound: Boolean = false
        @Volatile var currentKeyword: String = ""
        @Volatile var targetPerMarketplace: Int = 50

        private val _statusText = MutableStateFlow("Ready")
        val statusText: StateFlow<String> = _statusText

        private val _isScanning = MutableStateFlow(false)
        val isScanning: StateFlow<Boolean> = _isScanning

        fun startScan(query: String, marketplaces: List<Marketplace>, perMp: Int = 50) {
            targetPerMarketplace = perMp
            instance?.runMultiMarketplaceScan(query, marketplaces)
        }

        fun stopScan() {
            instance?.cancelScan()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isBound = true
        _statusText.value = "Co-Pilot Ready"
    }

    private fun runMultiMarketplaceScan(query: String, marketplaces: List<Marketplace>) {
        cancelScan()
        _isScanning.value = true
        currentKeyword = query

        scanJob = scope.launch {
            val dao = AppDatabase.getInstance(applicationContext).dao()
            for (mp in marketplaces) {
                if (!isActive) break
                _statusText.value = "Opening ${mp.displayName} for \"$query\"..."
                openMarketplaceNative(mp, query)
                delay(2800)

                var scrolls = 0
                val maxScrolls = 12
                while (isActive && scrolls < maxScrolls) {
                    val count = dao.countForKeyword(query)
                    _statusText.value = "Scanning ${mp.displayName}: $count / $targetPerMarketplace (scroll ${scrolls + 1}/$maxScrolls)"
                    if (count >= targetPerMarketplace) break
                    withContext(Dispatchers.Main) { performScrollDown() }
                    scrolls++
                    delay(1500)
                }
            }
            _isScanning.value = false
            _statusText.value = "Scan complete. Return to SmartShop Ranker."
        }
    }

    private fun openMarketplaceNative(marketplace: Marketplace, query: String) {
        val encoded = Uri.encode(query)
        val webUrl = when (marketplace) {
            Marketplace.TAOBAO -> "https://s.taobao.com/search?q=$encoded"
            Marketplace.AMAZON -> "https://www.amazon.com/s?k=$encoded"
            Marketplace.FLIPKART -> "https://www.flipkart.com/search?q=$encoded"
        }
        val deepLinks = when (marketplace) {
            Marketplace.TAOBAO -> listOf(
                "taobao://s.taobao.com/search?q=$encoded",
                "tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&module=h5&h5Url=${Uri.encode(webUrl)}"
            )
            Marketplace.AMAZON -> listOf("com.amazon.mobile.shopping.web://www.amazon.com/s?k=$encoded", webUrl)
            Marketplace.FLIPKART -> listOf("flipkart://fk.dl/search?q=$encoded", webUrl)
        }
        val installedPkg = marketplace.packageNames.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        var launched = false
        if (installedPkg != null) {
            for (link in deepLinks) {
                if (runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                            setPackage(installedPkg)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }.isSuccess
                ) { launched = true; break }
            }
            if (!launched) {
                packageManager.getLaunchIntentForPackage(installedPkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(it)
                    launched = true
                }
            }
        }
        if (!launched) {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

    private fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        _statusText.value = "Stopped (partial results kept)"
    }

    private fun performScrollDown() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val path = Path().apply {
            moveTo(x, dm.heightPixels * 0.78f)
            lineTo(x, dm.heightPixels * 0.25f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 400))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        val mp = when {
            pkg.contains("taobao") || pkg.contains("tmall") -> Marketplace.TAOBAO
            pkg.contains("amazon") -> Marketplace.AMAZON
            pkg.contains("flipkart") -> Marketplace.FLIPKART
            else -> return
        }
        val kw = currentKeyword.ifBlank { return }
        val root = rootInActiveWindow ?: return
        val blocks = mutableListOf<TextBlock>()
        collectNodes(root, blocks)
        if (blocks.isEmpty()) return

        ProductParser.detectCaptchaOrLogin(blocks.map { it.text })?.let {
            _statusText.value = "Paused: captcha/login ($it)"
            return
        }

        val candidates = ProductParser.parseScreenBlocks(blocks, mp, kw)
        if (candidates.isEmpty()) return
        val dao = AppDatabase.getInstance(applicationContext).dao()
        scope.launch {
            for (c in candidates) {
                dao.insertProduct(
                    ProductEntity(
                        keyword = kw,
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
                val key = "${c.marketplace.name}_${c.itemId ?: c.title.take(24)}"
                dao.insertPriceSnapshot(PriceHistoryEntity(itemKey = key, marketplace = c.marketplace.name, landedHkd = c.landedCostHkd))
            }
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<TextBlock>) {
        if (node == null) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { t ->
            val rect = Rect()
            node.getBoundsInScreen(rect)
            out += TextBlock(t, rect.left, rect.top, rect.right, rect.bottom)
        }
        for (i in 0 until node.childCount) collectNodes(node.getChild(i), out)
    }

    override fun onInterrupt() {}
    override fun onDestroy() {
        cancelScan()
        isBound = false
        instance = null
        super.onDestroy()
    }
}
