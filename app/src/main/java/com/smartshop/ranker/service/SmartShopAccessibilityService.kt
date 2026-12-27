package com.smartshop.ranker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.smartshop.ranker.data.AppDatabase
import com.smartshop.ranker.data.ProductEntity
import com.smartshop.ranker.domain.DeviceQueueItem
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.extraction.TextBlock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SmartShopAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runnerJob: Job? = null

    companion object {
        @Volatile var instance: SmartShopAccessibilityService? = null
        @Volatile var isBound: Boolean = false
        @Volatile var currentKeyword: String = ""
        @Volatile var isAutoCaptureEnabled: Boolean = true
        @Volatile var targetPerItem: Int = 100

        private val _statusText = MutableStateFlow("Idle")
        val statusText: StateFlow<String> = _statusText

        private val _isRunningQueue = MutableStateFlow(false)
        val isRunningQueue: StateFlow<Boolean> = _isRunningQueue

        fun startAutonomousQueue(
            items: List<DeviceQueueItem>,
            marketplace: Marketplace = Marketplace.TAOBAO,
            perItem: Int = 100
        ) {
            targetPerItem = perItem
            instance?.runQueue(items, marketplace)
        }

        fun stopAutonomousQueue() {
            instance?.cancelQueue()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isBound = true
        _statusText.value = "Co-Pilot Bound & Ready"
    }

    private fun runQueue(items: List<DeviceQueueItem>, marketplace: Marketplace) {
        cancelQueue()
        if (items.isEmpty()) return
        _isRunningQueue.value = true

        runnerJob = scope.launch {
            val dao = AppDatabase.getInstance(applicationContext).dao()
            for ((index, item) in items.withIndex()) {
                if (!isActive) break
                currentKeyword = item.deviceName
                dao.updateQueueStatus(item.id, "SCANNING")
                _statusText.value = "Opening ${marketplace.displayName} (${index + 1}/${items.size}): ${item.deviceName}"

                val encoded = Uri.encode(item.searchQuery())
                val searchUrl = when (marketplace) {
                    Marketplace.TAOBAO -> "https://s.taobao.com/search?q=$encoded"
                    Marketplace.AMAZON -> "https://www.amazon.com/s?k=$encoded"
                    Marketplace.FLIPKART -> "https://www.flipkart.com/search?q=$encoded"
                }

                withContext(Dispatchers.Main) {
                    val launched = marketplace.packageNames.any { pkg ->
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)).apply {
                                setPackage(pkg)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(intent)
                        }.isSuccess
                    }
                    if (!launched) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }
                    }
                }

                delay(3000)

                var scrolls = 0
                val maxScrolls = 25
                while (isActive && scrolls < maxScrolls) {
                    val count = dao.countForKeyword(item.deviceName)
                    _statusText.value = "${item.deviceName}: $count / $targetPerItem scanned (scroll ${scrolls + 1}/$maxScrolls)"
                    if (count >= targetPerItem) break

                    withContext(Dispatchers.Main) { performScrollDown() }
                    scrolls++
                    delay(1600)
                }

                val finalCount = dao.countForKeyword(item.deviceName)
                dao.updateQueueStatus(
                    item.id,
                    if (finalCount >= targetPerItem) "DONE ($finalCount/$targetPerItem)" else "DONE ($finalCount scanned)"
                )
            }

            _isRunningQueue.value = false
            _statusText.value = "Queue complete! Return to SmartShop Ranker to export CSV or send Top 20 to Gemini."
        }
    }

    private fun cancelQueue() {
        runnerJob?.cancel()
        runnerJob = null
        _isRunningQueue.value = false
        _statusText.value = "Stopped"
    }

    private fun performScrollDown() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val startY = dm.heightPixels * 0.78f
        val endY = dm.heightPixels * 0.25f

        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 420)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !isAutoCaptureEnabled) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        val marketplace = when {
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

        val captcha = ProductParser.detectCaptchaOrLogin(blocks.map { it.text })
        if (captcha != null) {
            _statusText.value = "Paused: captcha/login detected ($captcha)"
            return
        }

        val candidates = ProductParser.parseScreenBlocks(blocks, marketplace, kw)
        if (candidates.isEmpty()) return

        val dao = AppDatabase.getInstance(applicationContext).dao()
        scope.launch {
            for (c in candidates) {
                dao.insertProduct(
                    ProductEntity(
                        keyword = kw,
                        marketplace = c.marketplace.name,
                        title = c.title,
                        currencySymbol = c.currencySymbol,
                        totalPrice = c.totalPrice,
                        landedCostHkd = c.landedCostHkd,
                        rating = c.rating,
                        salesVolume = c.salesVolume,
                        reviewCount = c.reviewCount,
                        sellerDsr = c.sellerDsr,
                        shippingHours = c.shippingHours,
                        refundProtection = c.refundProtection,
                        productUrl = c.productUrl,
                        itemId = c.itemId,
                        capturedAt = c.capturedAt
                    )
                )
            }
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<TextBlock>) {
        if (node == null) return
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            out += TextBlock(text, rect.left, rect.top, rect.right, rect.bottom)
        }
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), out)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        cancelQueue()
        isBound = false
        instance = null
        super.onDestroy()
    }
}
